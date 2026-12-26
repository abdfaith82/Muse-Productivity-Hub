package com.abd.musehub

// v3.32: لوحة «⏸️ إيقاف محرك عبد» لكل تطبيق (ديوان/المجلس/المنظومة)
// مع حفظ الرسائل — تخفيف استهلاك المحرك بلا فقدان أي رسالة. إيقاف
// المنظومة نفسها يوقف polling وفحص الخلفية فورًا على الهاتف كمان،
// والمحلي يبقى شغالًا. الحالة محفوظة محليًا وتبقى بعد إعادة الفتح،
// وعند الاستئناف تُسحب الرسائل المحفوظة. الحد الصريح: رسالة تيليجرام
// الواصلة طلب Worker واحد حتى مع الرد الفوري؛ التوفير polling+قاعدة+ذكاء.
//
// v3.33: قسم «🔑 مفاتيح إيقاف التطبيقات» (محرك v3.47): إنشاء/تدوير/
// إلغاء مفتاح إيقاف ديوان والمجلس بتوكن الإدارة. المفتاح يظهر مرة
// واحدة بعد الإنشاء بحالة واجهة عابرة فقط — لا يُحفظ على الهاتف أبدًا
// (لا SharedPreferences ولا سجل)؛ يُلصق مرة واحدة بالتطبيق نفسه.
// ومزامنة علم المنظومة مع المحرك مرة واحدة عند فتح التطبيق/اللوحة
// حتى لا يعلق علم ولا يبقى إيقاف محلي كاذب.

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** حالة إيقاف المنظومة على الهاتف: محفوظة محليًا وتبقى بعد إعادة
 *  الفتح حتى لو ما في شبكة، وخدمة الخلفية تقرأها فلا تفحص المحرك. */
internal object EnginePauseStore {
    var hubPaused by mutableStateOf(false)
        private set
    private var loaded = false

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("engine-pause", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        if (loaded) return
        hubPaused = prefs(ctx).getBoolean("hubPaused", false)
        loaded = true
    }

    /** قراءة مباشرة من الحفظ لخيط الخلفية (بلا اعتماد على حالة واجهة). */
    fun hubPausedPersisted(ctx: Context): Boolean =
        prefs(ctx).getBoolean("hubPaused", false)

    fun setHubPaused(ctx: Context, paused: Boolean) {
        hubPaused = paused
        loaded = true
        prefs(ctx).edit().putBoolean("hubPaused", paused).apply()
        HubBackgroundService.refreshNotification(ctx)
    }
}

internal data class AppPauseInfo(
    val paused: Boolean,
    val pausedAt: Long,
    val autoThreshold: Int
)

/** حالة مفتاح إيقاف تطبيق كما يرجعها المحرك — بلا المفتاح ولا بصمته. */
internal data class PauseKeyInfo(
    val exists: Boolean,
    val created: Long,
    val lastUsed: Long
)

internal data class EnginePauseStatus(
    val apps: Map<String, AppPauseInfo>,
    val usagePercentToday: Double,
    val note: String,
    val keys: Map<String, PauseKeyInfo> = emptyMap()
)

internal fun parseEnginePause(j: JSONObject): EnginePauseStatus {
    val appsObj = j.optJSONObject("apps") ?: JSONObject()
    val apps = mutableMapOf<String, AppPauseInfo>()
    for (app in listOf("diwan", "majlis", "hub")) {
        val o = appsObj.optJSONObject(app) ?: JSONObject()
        apps[app] = AppPauseInfo(
            paused = o.optBoolean("paused", false),
            pausedAt = o.optLong("paused_at", 0L),
            autoThreshold = o.optInt("auto_threshold", 0)
        )
    }
    val keysObj = j.optJSONObject("keys") ?: JSONObject()
    val keys = mutableMapOf<String, PauseKeyInfo>()
    for (app in listOf("diwan", "majlis")) {
        val o = keysObj.optJSONObject(app) ?: JSONObject()
        keys[app] = PauseKeyInfo(
            exists = o.optBoolean("exists", false),
            created = o.optLong("created", 0L),
            lastUsed = o.optLong("last_used", 0L)
        )
    }
    return EnginePauseStatus(
        apps = apps,
        usagePercentToday = j.optDouble("usage_percent_today", 0.0),
        note = j.optString("note"),
        keys = keys
    )
}

/** سحب المحفوظ عند استئناف المنظومة: الغرف وآخر رسائلها إلى الكاش
 *  المحلي، فيظهر ما وصل أثناء الإيقاف بلا انتظار دورة فحص. */
internal fun pullHeldHosted(ctx: Context, url: String, token: String): Int {
    var fresh = 0
    val rooms = HostedClient.listRooms(url, token)
    for (room in rooms) {
        val page = HostedClient.messagesPage(url, token, room.id, limit = 50)
        if (page.messages.isEmpty()) continue
        val cached = HostedCache.load(ctx, room.id)
        val known = cached.messages.map { it.id }.toSet()
        fresh += page.messages.count { it.id !in known }
        val merged = (cached.messages + page.messages)
            .associateBy { it.id }.values
            .sortedWith(compareBy<HostedMsg> { it.created }.thenBy { it.id })
        HostedCache.save(ctx, room.id, merged,
            maxOf(page.total, merged.size), cached.pinnedId)
    }
    return fresh
}

/** استئناف المنظومة من الشريط أو اللوحة: الخادم أولًا، بعدين المحلي،
 *  بعدين سحب المحفوظ — حتى ما يرجع polling على محرك لسا موقوف. */
internal fun resumeHubAsync(
    ctx: Context, url: String, token: String, scope: CoroutineScope,
    showNotice: (String) -> Unit, onDone: (Boolean) -> Unit = {}
) {
    if (url.isBlank() || token.isBlank()) {
        showNotice("احفظ رابط المحرك وتوكن إدارته في «المحرك المستضاف» أولًا للاستئناف.")
        onDone(false)
        return
    }
    scope.launch(Dispatchers.IO) {
        try {
            HostedClient.setAppPause(url, token, "hub", paused = false)
            val fresh = try { pullHeldHosted(ctx, url, token) } catch (e: Exception) { 0 }
            withContext(Dispatchers.Main) {
                EnginePauseStore.setHubPaused(ctx, false)
                showNotice(
                    "▶️ استُؤنف محرك عبد على المنظومة — رجع الفحص والجسر." +
                        if (fresh > 0) " سُحبت $fresh رسالة محفوظة من فترة الإيقاف."
                        else " ما في رسائل جديدة محفوظة."
                )
                onDone(true)
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                showNotice("تعذر الاستئناف: ${hostedErrorAr(e)}")
                onDone(false)
            }
        }
    }
}

/** مزامنة علم إيقاف المنظومة مع المحرك مرة واحدة عند فتح التطبيق:
 *  موقوف على المحرك لا محليًا (أُوقف من مكان آخر) ← فعّل المحلي
 *  والشريط؛ موقوف محليًا والمحرك شغال ← استأنف محليًا واسحب
 *  المحفوظ. بلا شبكة يبقى المحلي كما هو — لا إيقاف كاذب ولا علم
 *  عالق. فحص واحد عند الفتح، لا polling جديد. */
internal fun syncHubPauseOnOpen(
    ctx: Context, url: String, token: String, scope: CoroutineScope,
    showNotice: (String) -> Unit
) {
    if (url.isBlank() || token.isBlank()) return
    scope.launch(Dispatchers.IO) {
        try {
            val serverHub = parseEnginePause(HostedClient.appPause(url, token))
                .apps["hub"]?.paused ?: false
            val local = EnginePauseStore.hubPausedPersisted(ctx)
            if (serverHub == local) return@launch
            if (serverHub) {
                withContext(Dispatchers.Main) {
                    EnginePauseStore.setHubPaused(ctx, true)
                    showNotice(
                        "⏸️ محرك عبد موقوف عن المنظومة من مكان آخر — فعّلت " +
                            "الإيقاف على هاتفك كمان، والمحلي شغال. " +
                            "الاستئناف من الشريط فوق متى بدك."
                    )
                }
            } else {
                val fresh = try { pullHeldHosted(ctx, url, token) }
                    catch (e: Exception) { 0 }
                withContext(Dispatchers.Main) {
                    EnginePauseStore.setHubPaused(ctx, false)
                    showNotice(
                        "▶️ محرك عبد شغال على المنظومة (استُؤنف من مكان آخر) — " +
                            "رجع فحص الهاتف." +
                            if (fresh > 0) " سُحبت $fresh رسالة محفوظة من فترة الإيقاف."
                            else ""
                    )
                }
            }
        } catch (e: Exception) {
            // بلا شبكة أو محرك قديم: المحلي يبقى كما هو بصمت
        }
    }
}

@Composable
internal fun EnginePauseBanner(
    url: String, token: () -> String,
    showNotice: (String) -> Unit, goHosted: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "⏸️ المحرك موقوف مؤقتاً عن المنظومة — المحلي شغال",
                fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            HGap(8)
            Button(
                enabled = !busy,
                onClick = {
                    if (url.isBlank() || token().isBlank()) {
                        goHosted()
                    } else {
                        busy = true
                        resumeHubAsync(ctx, url, token(), scope, showNotice) {
                            busy = false
                        }
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp)
                    .semantics { contentDescription = "استئناف محرك عبد على المنظومة" }
            ) { Text(if (busy) "جارٍ الاستئناف…" else "▶️ استئناف") }
        }
    }
}

@Composable
internal fun EnginePauseCard(
    data: AppData, update: (AppData) -> Unit,
    url: String, token: () -> String, showNotice: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dataState = rememberUpdatedState(data)
    var status by remember(url) { mutableStateOf<EnginePauseStatus?>(null) }
    var error by remember(url) { mutableStateOf("") }
    var busyApp by remember { mutableStateOf("") }
    var confirmPause by remember { mutableStateOf<Pair<String, String>?>(null) }
    // v3.33: المفتاح المنشأ حديثًا — حالة واجهة عابرة فقط، لا حفظ أبدًا
    var shownKey by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmRotate by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmRevoke by remember { mutableStateOf<Pair<String, String>?>(null) }
    // v3.34: إيقاف/إرجاع كل البوتات (محلي + مستضاف + جسر تيليجرام)
    var confirmAllBots by remember { mutableStateOf<Boolean?>(null) }
    var allBotsBusy by remember { mutableStateOf(false) }
    var allBotsResult by remember { mutableStateOf("") }

    fun applyStatus(j: JSONObject) {
        val parsed = parseEnginePause(j)
        status = parsed
        error = ""
        // حقيقة الخادم تزامن المحلي: إيقاف تلقائي أو من مكان آخر يوقف
        // polling الهاتف كمان، واستئناف خارجي يعيده.
        val serverHub = parsed.apps["hub"]?.paused ?: false
        val wasLocal = EnginePauseStore.hubPaused
        if (serverHub != wasLocal) {
            EnginePauseStore.setHubPaused(ctx, serverHub)
            // استئناف من مكان آخر ظهر هون: اسحب المحفوظ بلا انتظار
            if (!serverHub && wasLocal) {
                scope.launch(Dispatchers.IO) {
                    try { pullHeldHosted(ctx, url, token()) }
                    catch (e: Exception) { }
                }
            }
        }
    }

    fun failText(e: Exception): String =
        if (e is HostedHttpException && e.code == 404) {
            "محركك الحالي أقدم من v3.45 ولا يعرف إيقاف التطبيقات بعد. حدّث المحرك وستظهر اللوحة بنفس توكن الإدارة."
        } else {
            "تعذر الاتصال بلوحة الإيقاف: ${hostedErrorAr(e)}"
        }

    fun refresh() {
        if (url.isBlank() || token().isBlank()) {
            error = "احفظ رابط المحرك وتوكن إدارته أولًا لتظهر لوحة الإيقاف."
            return
        }
        busyApp = "refresh"
        scope.launch(Dispatchers.IO) {
            try {
                val j = HostedClient.appPause(url, token())
                withContext(Dispatchers.Main) { applyStatus(j); busyApp = "" }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { error = failText(e); busyApp = "" }
            }
        }
    }

    fun setPaused(app: String, name: String, paused: Boolean) {
        // إيقاف المنظومة يوقف polling الهاتف فورًا قبل رد الخادم؛
        // إن فشل الطلب نرجع كما كنا ونصرّح بالخطأ.
        if (app == "hub" && paused) EnginePauseStore.setHubPaused(ctx, true)
        busyApp = app
        scope.launch(Dispatchers.IO) {
            try {
                val j = HostedClient.setAppPause(url, token(), app, paused = paused)
                val fresh = if (app == "hub" && !paused) {
                    try { pullHeldHosted(ctx, url, token()) } catch (e: Exception) { 0 }
                } else 0
                withContext(Dispatchers.Main) {
                    applyStatus(j)
                    busyApp = ""
                    showNotice(
                        if (paused) {
                            "⏸️ أُوقف محرك عبد مؤقتاً عن $name — الرسائل تُحفظ وتصل عند الاستئناف." +
                                if (app == "hub") " توقف فحص الهاتف والخلفية فورًا، والمحلي شغال."
                                else ""
                        } else {
                            "▶️ استُؤنف محرك عبد على $name." +
                                if (fresh > 0) " سُحبت $fresh رسالة محفوظة." else ""
                        }
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (app == "hub" && paused) {
                        EnginePauseStore.setHubPaused(ctx, false)
                    }
                    error = failText(e)
                    busyApp = ""
                }
            }
        }
    }

    fun setThreshold(app: String, name: String, threshold: Int) {
        busyApp = app
        scope.launch(Dispatchers.IO) {
            try {
                val j = HostedClient.setAppPause(
                    url, token(), app, autoThreshold = threshold)
                withContext(Dispatchers.Main) {
                    applyStatus(j)
                    busyApp = ""
                    val nowPaused = status?.apps?.get(app)?.paused ?: false
                    showNotice(
                        if (threshold == 0) "إيقاف $name التلقائي مطفأ."
                        else "سيُوقف $name تلقائيًا عند $threshold٪ من التقدير الداخلي اليومي." +
                            if (nowPaused) " وهو موقوف الآن لأن النسبة بلغتها." else ""
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { error = failText(e); busyApp = "" }
            }
        }
    }

    fun keyAction(app: String, name: String, action: String) {
        busyApp = "key-$app"
        scope.launch(Dispatchers.IO) {
            try {
                val j = HostedClient.appPauseKey(url, token(), app, action)
                val newKey = j.optString("pause_key")
                withContext(Dispatchers.Main) {
                    applyStatus(j)
                    busyApp = ""
                    if (action == "create" && newKey.isNotBlank()) {
                        // يظهر مرة واحدة هون بس — لا حفظ على الهاتف
                        shownKey = app to newKey
                        showNotice(
                            "🔑 أُنشئ مفتاح إيقاف $name — انسخه من اللوحة " +
                                "الآن والصقه بالتطبيق، ما رح يظهر مرة تانية."
                        )
                    } else if (action == "revoke") {
                        if (shownKey?.first == app) shownKey = null
                        showNotice(
                            "🗑️ أُلغي مفتاح إيقاف $name — التطبيق ما عاد يقدر " +
                                "يضبط علم إيقافه على المحرك حتى تنشئ مفتاحًا " +
                                "جديدًا وتلصقه فيه."
                        )
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    error = if (e is HostedHttpException && e.code == 404) {
                        "محركك الحالي أقدم من v3.47 ولا يعرف مفاتيح الإيقاف " +
                            "بعد. حدّث المحرك وستظهر بنفس توكن الإدارة."
                    } else {
                        "تعذر تنفيذ عملية المفتاح: ${hostedErrorAr(e)}"
                    }
                    busyApp = ""
                }
            }
        }
    }

    /** v3.34: إيقاف/إرجاع الكل بالأنواع الثلاثة. المحلي فورًا على
     *  الهاتف، والمستضاف والجسر كلٌّ لحاله عند المحرك؛ فشل جزئي
     *  يُسمى بصدق في الملخص ولا يُدّعى نجاح الكل. لا حذف ولا إلغاء
     *  توكن ولا مساس بإيقاف التطبيقات ومفاتيحها أو webhook. */
    fun setAllBotsPaused(paused: Boolean) {
        val d = dataState.value
        val localChanged = d.bots.count { it.paused != paused }
        val localTotal = d.bots.size
        update(d.withAllLocalBotsPaused(paused).logEngine(
            if (paused) "⏸️ أُوقفت كل البوتات المحلية مؤقتاً ($localChanged تغيّرت من $localTotal)."
            else "▶️ أُرجعت كل البوتات المحلية من الإيقاف المؤقت ($localChanged تغيّرت من $localTotal)."
        ))
        allBotsBusy = true
        scope.launch(Dispatchers.IO) {
            val lines = mutableListOf<String>()
            lines += "🏠 محلي API على هاتفك: " +
                if (paused) "أُوقف $localChanged من $localTotal مؤقتاً ✅ ما بينادوا ولا بيستهلكوا مفاتيحهم."
                else "أُرجع $localChanged من $localTotal ✅ رجعوا يشتغلوا بلا إعادة إدخال."
            var failures = 0
            if (url.isBlank() || token().isBlank()) {
                failures += 2
                lines += "☁️ مستضاف BotFather عبد: ما تنفّذ — احفظ رابط المحرك وتوكن إدارته أولًا."
                lines += "🌉 جسر تيليجرام: ما تنفّذ — احفظ رابط المحرك وتوكن إدارته أولًا."
            } else {
                try {
                    val (changed, bots) =
                        HostedClient.setAllBotsPaused(url, token(), paused)
                    lines += "☁️ مستضاف BotFather عبد: " +
                        if (paused) "أُوقف $changed من ${bots.size} مؤقتاً ✅ الوارد محفوظ والإرسال 423 وWebhook التسليم واقف."
                        else "أُرجع $changed من ${bots.size} ✅ المحفوظ بيوصل كل بوت مرة واحدة."
                } catch (e: Exception) {
                    failures++
                    lines += "☁️ مستضاف BotFather عبد: فشل ❌ ${hostedErrorAr(e)}"
                }
                try {
                    val (st, changed, drained) =
                        HostedClient.telegramSetAllBotsPaused(url, token(), paused)
                    lines += "🌉 جسر تيليجرام: " +
                        if (paused) "أُوقف $changed من ${st.bots.size} مؤقتاً ✅ الوارد محفوظ held والصادر واقف."
                        else "أُرجع $changed من ${st.bots.size} ✅" +
                            if (drained > 0) " رُحّلت $drained رسالة محفوظة." else ""
                } catch (e: Exception) {
                    failures++
                    lines += "🌉 جسر تيليجرام: فشل ❌ ${hostedErrorAr(e)}"
                }
            }
            val summary = (if (failures == 0) {
                if (paused) "⏸️ أُوقفت كل البوتات مؤقتاً بالأنواع الثلاثة."
                else "▶️ أُرجعت كل البوتات بالأنواع الثلاثة."
            } else {
                "⚠️ ما اكتمل الكل: $failures من 3 أنواع ما تنفّذت — " +
                    "اللي نجح مذكور تحت، والباقي لسا على حاله."
            }) + "\n\n" + lines.joinToString("\n") +
                "\n\nالتوكنات والغرف والعضوية والاستماع والتعليمات والمفاتيح " +
                "والحدود محفوظة كلها — الإيقاف مو حذف ولا إلغاء توكن، " +
                "والإرجاع كبسة واحدة."
            withContext(Dispatchers.Main) {
                allBotsBusy = false
                allBotsResult = summary
                showNotice(summary.lineSequence().first())
            }
        }
    }

    LaunchedEffect(url) { refresh() }

    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("⏸️ إيقاف محرك عبد", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "إيقاف مؤقت لكل تطبيق مربوط بالمحرك لتخفيف الاستهلاك، مع حفظ " +
                    "الرسائل: ما بيضيع شي، والمحفوظ يوصل عند الاستئناف. " +
                    "إيقاف المنظومة بيوقف فحص الهاتف وخدمة الخلفية فورًا والمحلي بيبقى شغالًا.",
                fontSize = 12.sp
            )
            Text(
                "الحد الصريح: رسالة تيليجرام الواصلة طلب Worker واحد حتى مع " +
                    "الرد الفوري؛ التوفير في polling وقاعدة البيانات والذكاء.",
                fontSize = 12.sp, fontWeight = FontWeight.Bold
            )
            Gap(6)
            OutlinedButton(
                enabled = busyApp.isEmpty(),
                onClick = { refresh() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .semantics { contentDescription = "تحديث حالة إيقاف محرك عبد" }
            ) {
                Text(if (busyApp == "refresh") "جارٍ جلب الحالة…"
                     else "🔄 تحديث حالة الإيقاف")
            }
            if (error.isNotBlank()) {
                Text(error, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
            }
            // v3.34: كل البوتات دفعة واحدة — مستقل عن حالة إيقاف التطبيقات
            Gap(12)
            Text("🤖 إيقاف البوتات كلها مؤقتاً",
                fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(
                "بيشمل الأنواع الثلاثة: محلي API على هاتفك (ما بينادى ولا بيستهلك " +
                    "مفتاحه)، مستضاف BotFather عبد على المحرك (الوارد محفوظ والإرسال " +
                    "423)، وجسر تيليجرام (الوارد held والصادر واقف). مو حذف ولا إلغاء " +
                    "توكن: كل شي محفوظ والإرجاع كبسة واحدة. وكل بوت لحاله إله زر " +
                    "«⏸️ إيقاف مؤقت / ▶️ إرجاع» على بطاقته بقائمته.",
                fontSize = 12.sp
            )
            Text(
                "محلي على هاتفك: ${data.bots.count { it.paused }} موقوف مؤقتاً " +
                    "من ${data.bots.size}.",
                fontSize = 13.sp, fontWeight = FontWeight.Bold
            )
            Row {
                Button(
                    enabled = !allBotsBusy && busyApp.isEmpty(),
                    onClick = { confirmAllBots = true },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        .semantics {
                            contentDescription = "إيقاف كل البوتات مؤقتاً"
                        }
                ) {
                    Text(if (allBotsBusy) "جارٍ التنفيذ…" else "⏸️ إيقاف كل البوتات")
                }
                HGap(8)
                OutlinedButton(
                    enabled = !allBotsBusy && busyApp.isEmpty(),
                    onClick = { confirmAllBots = false },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        .semantics {
                            contentDescription = "إرجاع كل البوتات من الإيقاف المؤقت"
                        }
                ) { Text("▶️ إرجاع الكل") }
            }
            status?.let { st ->
                Gap(6)
                Text(
                    "استهلاك اليوم التقديري داخل المحرك: " +
                        "${"%.2f".format(st.usagePercentToday)}٪ " +
                        "(طلبات Bot API/100000 — تقدير داخلي، لا عدّاد Cloudflare الرسمي)",
                    fontSize = 13.sp, fontWeight = FontWeight.Bold
                )
                val rows = listOf(
                    Triple("diwan", "ديوان", "ضيوف ديوان وحقن Katy تُحفظ held"),
                    Triple("majlis", "المجلس", "صندوق تيليجرام يُحفظ ولا يُقرأ"),
                    Triple("hub", "المنظومة", "Bot API وMCP والجسر وفحص الهاتف يقفون")
                )
                for ((app, name, desc) in rows) {
                    val info = st.apps[app] ?: AppPauseInfo(false, 0L, 0)
                    Gap(8)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                (if (info.paused) "⏸️ " else "▶️ ") + name +
                                    if (info.paused) " — موقوف مؤقتاً" else " — شغال",
                                fontSize = 15.sp, fontWeight = FontWeight.Bold
                            )
                            Text(desc, fontSize = 12.sp)
                            if (info.paused && info.pausedAt > 0) {
                                Text("منذ ${fmtDate(info.pausedAt)}", fontSize = 12.sp)
                            }
                        }
                        Switch(
                            checked = info.paused,
                            enabled = busyApp.isEmpty(),
                            onCheckedChange = { want ->
                                if (want) confirmPause = app to name
                                else setPaused(app, name, false)
                            },
                            modifier = Modifier.semantics {
                                contentDescription = "إيقاف محرك عبد عن $name"
                            }
                        )
                    }
                    Text("إيقاف تلقائي عند بلوغ النسبة اليومية:", fontSize = 12.sp)
                    ChipRow(
                        options = listOf("مطفأ", "80٪", "90٪"),
                        selected = when (info.autoThreshold) {
                            80 -> "80٪"; 90 -> "90٪"; else -> "مطفأ"
                        }
                    ) { picked ->
                        val threshold = when (picked) {
                            "80٪" -> 80; "90٪" -> 90; else -> 0
                        }
                        if (threshold != info.autoThreshold && busyApp.isEmpty()) {
                            setThreshold(app, name, threshold)
                        }
                    }
                }
                Text(
                    "الاستئناف اليدوي ممكن دائمًا ولو فوق العتبة؛ الفحص الجديد " +
                        "(تفريغ العدّاد أو قراءة الحالة) بيعيد الإيقاف إن بقيت فوقها.",
                    fontSize = 12.sp
                )
                // v3.33: مفاتيح إيقاف ديوان/المجلس — محدودة بعلم تطبيقها بس
                Gap(12)
                Text("🔑 مفاتيح إيقاف التطبيقات",
                    fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "كل مفتاح محدود: بيضبط وبيقرأ علم إيقاف تطبيقه بس على " +
                        "المحرك، وما بيوصل لشي تاني، وقابل للإلغاء أي وقت. " +
                        "بينلصق مرة واحدة بالتطبيق وبيبقى عنده؛ هون بالمنظومة " +
                        "ما بينحفظ أبدًا بعد عرضه.",
                    fontSize = 12.sp
                )
                val keyRows = listOf(
                    Triple("diwan", "ديوان",
                        "اللصق: افتح ديوان ← الإعدادات ← قسم إيقاف المحرك، " +
                            "الصق المفتاح مرة واحدة واضغط حفظ."),
                    Triple("majlis", "المجلس",
                        "اللصق: افتح المجلس ← الإعدادات ← قسم إيقاف المحرك، " +
                            "الصق المفتاح مرة واحدة واضغط حفظ.")
                )
                for ((app, name, pasteHint) in keyRows) {
                    val key = st.keys[app] ?: PauseKeyInfo(false, 0L, 0L)
                    val keyBusy = busyApp == "key-$app"
                    Gap(8)
                    Text(
                        if (key.exists) {
                            "🔑 $name — مفتاح موجود، أُنشئ ${fmtDate(key.created)}" +
                                if (key.lastUsed > 0) {
                                    "، آخر استعمال ${fmtDate(key.lastUsed)}"
                                } else "، لسا ما استُعمل"
                        } else {
                            "⚪ $name — ما في مفتاح بعد؛ زر الإيقاف بالتطبيق " +
                                "ما بيضبط علم المحرك حتى تنشئه وتلصقه فيه."
                        },
                        fontSize = 14.sp, fontWeight = FontWeight.Bold
                    )
                    Text(pasteHint, fontSize = 12.sp)
                    shownKey?.takeIf { it.first == app }?.let { (_, plainKey) ->
                        Gap(4)
                        Text(
                            "⚠️ انسخه الآن والصقه مرة واحدة بالتطبيق — ما رح " +
                                "يظهر مرة تانية، ولا تبعته لحدا.",
                            fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                        SelectionContainer {
                            Text(plainKey, fontSize = 13.sp)
                        }
                        Row {
                            Button(
                                onClick = {
                                    copyText(ctx, "مفتاح إيقاف $name", plainKey)
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .semantics {
                                        contentDescription = "نسخ مفتاح إيقاف $name"
                                    }
                            ) { Text("📋 نسخ المفتاح") }
                            HGap(8)
                            OutlinedButton(
                                onClick = { shownKey = null },
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .semantics {
                                        contentDescription =
                                            "إخفاء مفتاح إيقاف $name بعد لصقه"
                                    }
                            ) { Text("أخفيته — لصقته بالتطبيق") }
                        }
                    }
                    Row {
                        if (key.exists) {
                            OutlinedButton(
                                enabled = busyApp.isEmpty(),
                                onClick = { confirmRotate = app to name },
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .semantics {
                                        contentDescription =
                                            "تدوير مفتاح إيقاف $name"
                                    }
                            ) {
                                Text(if (keyBusy) "جارٍ التنفيذ…"
                                     else "🔄 تدوير مفتاح إيقاف $name")
                            }
                            HGap(8)
                            OutlinedButton(
                                enabled = busyApp.isEmpty(),
                                onClick = { confirmRevoke = app to name },
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .semantics {
                                        contentDescription =
                                            "إلغاء مفتاح إيقاف $name"
                                    }
                            ) { Text("🗑️ إلغاء المفتاح") }
                        } else {
                            Button(
                                enabled = busyApp.isEmpty(),
                                onClick = { keyAction(app, name, "create") },
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .semantics {
                                        contentDescription =
                                            "إنشاء مفتاح إيقاف $name"
                                    }
                            ) {
                                Text(if (keyBusy) "جارٍ الإنشاء…"
                                     else "🔑 إنشاء مفتاح إيقاف $name")
                            }
                        }
                    }
                }
            }
        }
    }

    confirmPause?.let { (app, name) ->
        ConfirmDialog(
            title = "إيقاف محرك عبد عن $name؟",
            text = "بيتوقف مؤقتًا مع حفظ الرسائل — ما بيضيع شي، والمحفوظ " +
                "يوصل عند الاستئناف." +
                if (app == "hub") {
                    " فحص الهاتف وخدمة الخلفية بيوقفوا فورًا، والمحلي بيبقى شغالًا،" +
                        " وبيظهر شريط استئناف أعلى التطبيق."
                } else "",
            confirmLabel = "⏸️ إيقاف مع حفظ الرسائل",
            onConfirm = {
                confirmPause = null
                setPaused(app, name, true)
            },
            onDismiss = { confirmPause = null }
        )
    }

    confirmAllBots?.let { paused ->
        ConfirmDialog(
            title = if (paused) "إيقاف كل البوتات مؤقتاً؟"
                    else "إرجاع كل البوتات؟",
            text = if (paused) {
                "بيتوقف مؤقتاً كل بوت عندك بالأنواع الثلاثة: محلي API على " +
                    "هاتفك، مستضاف BotFather عبد، وجسر تيليجرام. الوارد " +
                    "بينحفظ وما بيضيع شي، والتوكنات والغرف والعضوية " +
                    "والتعليمات والمفاتيح محفوظة — مو حذف ولا إلغاء توكن. " +
                    "الإرجاع كبسة «▶️ إرجاع الكل» هون، أو كل بوت لحاله من بطاقته."
            } else {
                "بيرجع يشتغل كل بوت موقوف مؤقتاً بالأنواع الثلاثة: محلي API، " +
                    "مستضاف BotFather عبد، وجسر تيليجرام — بلا إعادة إدخال " +
                    "أي توكن أو مفتاح، والمحفوظ بيوصل مرة واحدة."
            },
            confirmLabel = if (paused) "⏸️ إيقاف كل البوتات" else "▶️ إرجاع الكل",
            onConfirm = {
                confirmAllBots = null
                setAllBotsPaused(paused)
            },
            onDismiss = { confirmAllBots = null }
        )
    }

    if (allBotsResult.isNotBlank()) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { allBotsResult = "" },
            title = { Text("نتيجة البوتات كلها 🤖") },
            text = { Text(allBotsResult) },
            confirmButton = {
                Button(onClick = { allBotsResult = "" }) { Text("تمام") }
            }
        )
    }

    confirmRotate?.let { (app, name) ->
        ConfirmDialog(
            title = "تدوير مفتاح إيقاف $name؟",
            text = "المفتاح القديم بيبطل فورًا، والتطبيق بيوقف يضبط علم " +
                "إيقافه على المحرك حتى تلصق الجديد فيه. الجديد بيظهر " +
                "مرة واحدة بس — انسخه والصقه مباشرة.",
            confirmLabel = "🔄 تدوير وإبطال القديم",
            onConfirm = {
                confirmRotate = null
                keyAction(app, name, "create")
            },
            onDismiss = { confirmRotate = null }
        )
    }

    confirmRevoke?.let { (app, name) ->
        ConfirmDialog(
            title = "إلغاء مفتاح إيقاف $name؟",
            text = "المفتاح بيبطل فورًا، والتطبيق ما عاد يقدر يضبط علم " +
                "إيقافه على المحرك حتى تنشئ مفتاحًا جديدًا وتلصقه فيه. " +
                "حالة الإيقاف الحالية ما بتتغير.",
            confirmLabel = "🗑️ إلغاء المفتاح",
            onConfirm = {
                confirmRevoke = null
                keyAction(app, name, "revoke")
            },
            onDismiss = { confirmRevoke = null }
        )
    }
}
