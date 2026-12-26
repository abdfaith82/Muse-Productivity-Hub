package com.abd.musehub

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- BotFather عبد 👑 — نظام مستقل ملك عبد بالكامل (v3.4) ----------
// البوتات والتوكنات والغرف ملك عبد: محليًا في هاتفه أو على محركه المستضاف.
// لا حساب خارجي ولا خدمة طرف ثالث لازمة لإنشاء بوت أو إصدار توكنه أو إدارته؛
// الجسور الخارجية اختيارية جانبية وليست أساس النظام. التوكن يظهر مرة واحدة
// ويُحفظ مجزأً فقط، وتدويره/إلغاؤه يقتل القديم فورًا.

private data class FatherMsg(val mine: Boolean, val text: String)

private val FATHER_COMMANDS = listOf(
    "/newbot" to "إنشاء بوت جديد خطوة بخطوة",
    "/mybots" to "كل بوتات عبد وحالتها وغرفها",
    "/setname" to "تغيير اسم البوت المحدد",
    "/setdescription" to "وصف البوت",
    "/setabouttext" to "النبذة القصيرة",
    "/setcommands" to "قائمة أوامر البوت",
    "/setprivacy" to "وضع الخصوصية: منشن فقط أو قراءة الكل",
    "/setjoingroups" to "السماح بالانضمام للغرف",
    "/token" to "حالة التوكن وتدويره",
    "/revoke" to "إلغاء التوكن الحالي وإصدار بديل",
    "/deletebot" to "حذف البوت نهائيًا",
    "/cancel" to "إلغاء الخطوة الحالية"
)

private fun fatherAlias(cmd: String): String = when (cmd.lowercase()) {
    "/بوت_جديد", "/جديد", "/انشاء" -> "/newbot"
    "/بوتاتي", "/قائمة" -> "/mybots"
    "/الاسم" -> "/setname"
    "/الوصف" -> "/setdescription"
    "/النبذة" -> "/setabouttext"
    "/الاوامر", "/الأوامر" -> "/setcommands"
    "/الخصوصية" -> "/setprivacy"
    "/الانضمام" -> "/setjoingroups"
    "/التوكن" -> "/token"
    "/الغاء_التوكن", "/إلغاء_التوكن" -> "/revoke"
    "/حذف" -> "/deletebot"
    "/الغاء", "/إلغاء" -> "/cancel"
    "/مساعدة", "/help", "/start" -> "/help"
    else -> cmd.lowercase()
}

private fun hostedConfigOf(bot: HostedBot): HostedBotConfig = HostedBotConfig(
    name = bot.name, username = bot.username, role = bot.role,
    description = bot.description, shortDescription = bot.shortDescription,
    avatar = bot.avatar, color = bot.color, commands = bot.commands,
    allowJoinGroups = bot.allowJoinGroups, privacyMode = bot.privacyMode,
    inlineMode = bot.inlineMode, canRead = bot.canRead, canSend = bot.canSend,
    canMentions = bot.canMentions, listenMode = bot.listenMode,
    listenKeywords = bot.listenKeywords, listenContextSize = bot.listenContextSize,
    listenIgnoreBots = bot.listenIgnoreBots, listenSenderFilter = bot.listenSenderFilter
)

@Composable
internal fun AbdBotFatherScreen(
    data: AppData,
    update: (AppData) -> Unit,
    showNotice: (String) -> Unit,
    goBots: () -> Unit,
    goRooms: () -> Unit,
    goHosted: () -> Unit,
    goBridge: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dataState = rememberUpdatedState(data)
    val hostedUrl = data.settings.hostedUrl.trim()

    var msgs by remember {
        mutableStateOf(
            listOf(
                FatherMsg(
                    false,
                    "أهلًا عبد 👑 أنا BotFather عبد، نظامك المستقل لإنشاء البوتات وإصدار توكناتها وإدارتها.\n" +
                        "بوتاتك وتوكناتك وغرفك ملكك: في هاتفك أو على محركك المستضاف، دون أي حساب خارجي.\n" +
                        "اكتب /newbot لإنشاء بوت، أو /mybots لعرض بوتاتك، أو /help لكل الأوامر."
                )
            )
        )
    }
    var input by remember { mutableStateOf("") }
    var step by remember { mutableStateOf("") } // new_name/new_username/new_type/edit
    var pendingCmd by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var newUsername by remember { mutableStateOf("") }
    var selLocalId by remember { mutableStateOf("") }
    var selHostedId by remember { mutableStateOf("") }
    var lastToken by remember { mutableStateOf("") }
    var lastTokenFor by remember { mutableStateOf("") }
    var confirmAction by remember { mutableStateOf("") } // revoke/delete
    var busy by remember { mutableStateOf(false) }

    var hostedBots by remember { mutableStateOf<List<HostedBot>>(emptyList()) }
    var hostedRooms by remember { mutableStateOf<List<HostedRoom>>(emptyList()) }
    var tgLinks by remember { mutableStateOf<List<TgLink>>(emptyList()) }
    var tgBots by remember { mutableStateOf<List<TgBot>>(emptyList()) }
    var hostedNote by remember { mutableStateOf("") }
    var auditLines by remember { mutableStateOf<List<String>>(emptyList()) }

    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("الكل") }

    fun say(text: String) { msgs = (msgs + FatherMsg(false, text)).takeLast(120) }
    fun adminToken(): String = SecureStore.secret(ctx, "hosted-admin")
    fun hostedReady(): Boolean = hostedUrl.isNotBlank() && adminToken().isNotBlank()
    fun selLocal(): BotDef? = dataState.value.bots.firstOrNull { it.id == selLocalId }
    fun selHosted(): HostedBot? = hostedBots.firstOrNull { it.id == selHostedId }
    fun selLabel(): String = selLocal()?.let { "@${it.username} (محلي)" }
        ?: selHosted()?.let { "@${it.username} (مستضاف)" } ?: "لا بوت محدد"

    fun refreshHosted(quiet: Boolean = true) {
        if (!hostedReady()) {
            hostedNote = if (hostedUrl.isBlank()) {
                "المحرك المستضاف غير مضبوط بعد — البوتات المحلية تعمل كاملة دون إنترنت. لربط محرك عبد افتح «المحرك المستضاف»."
            } else {
                "توكن إدارة المحرك غير محفوظ — أدخله في «المحرك المستضاف» لتظهر البوتات المستضافة هنا."
            }
            return
        }
        busy = true
        scope.launch(Dispatchers.IO) {
            try {
                val bots = HostedClient.listBots(hostedUrl, adminToken())
                val rooms = try { HostedClient.listRooms(hostedUrl, adminToken()) } catch (e: Exception) { emptyList() }
                val tgState = try { HostedClient.telegramState(hostedUrl, adminToken()) } catch (e: Exception) { TgBridgeState() }
                val links = tgState.links
                withContext(Dispatchers.Main) {
                    hostedBots = bots; hostedRooms = rooms; tgLinks = links; tgBots = tgState.bots
                    hostedNote = ""; busy = false
                    if (!quiet) say("حُدّثت القائمة: ${bots.size} بوت مستضاف، ${rooms.size} غرفة مستضافة.")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    busy = false
                    hostedNote = "تعذر جلب بوتات المحرك المستضاف: ${hostedErrorAr(e)} البوتات المحلية تعمل كالمعتاد."
                }
            }
        }
    }

    LaunchedEffect(Unit) { refreshHosted() }

    fun selectLocal(bot: BotDef) {
        selLocalId = bot.id; selHostedId = ""
        say("حددت @${bot.username} — ${bot.name} (${botKindAr(bot.kind)}، ${if (bot.enabled) "مفعّل" else "معطّل"}).\nالآن /setname /setdescription /setabouttext /setcommands /setprivacy /setjoingroups /token /revoke /deletebot تعمل عليه.")
    }

    fun selectHosted(bot: HostedBot) {
        selHostedId = bot.id; selLocalId = ""
        say("حددت @${bot.username} — ${bot.name} (مستضاف على محرك عبد، ${if (bot.disabled) "معطّل" else "مفعّل"}، خصوصية ${if (bot.privacyMode) "مفعّلة: منشن فقط" else "مطفأة: يقرأ كل الرسائل"}).\nالأوامر نفسها تعمل عليه الآن.")
    }

    fun myBotsText(): String {
        val d = dataState.value
        val sb = StringBuilder()
        sb.append("بوتات عبد 👑\n")
        if (d.bots.isEmpty()) sb.append("\nمحلية: لا بوتات بعد.\n")
        d.bots.forEach { b ->
            val rooms = d.chatRooms.filter { b.id in it.memberBotIds }.map { it.name }
            sb.append("\n• @${b.username} — ${b.name} [${botKindAr(b.kind)}] ${if (b.enabled) "✅" else "⛔"}")
            sb.append("\n  غرف: ${if (rooms.isEmpty()) "—" else rooms.joinToString("، ")} • رسائل: ${b.msgCount} • أخطاء: ${b.errorCount}")
        }
        if (hostedBots.isNotEmpty()) {
            sb.append("\n\nمستضافة على محرك عبد:")
            hostedBots.forEach { b ->
                val rooms = hostedRooms.filter { b.id in it.memberBotIds }.map { it.name }
                sb.append("\n• @${b.username} — ${b.name} ${if (b.disabled) "⛔" else "✅"} خصوصية ${if (b.privacyMode) "مفعّلة" else "مطفأة"}")
                sb.append("\n  غرف: ${if (rooms.isEmpty()) "—" else rooms.joinToString("، ")}")
                if (b.lastUsedAt.isNotBlank()) sb.append(" • آخر استخدام: ${b.lastUsedAt}")
            }
        }
        if (tgLinks.isNotEmpty()) {
            sb.append("\n\nمرتبطة عبر الجسر الاختياري: ")
            sb.append(tgLinks.map { "@${it.botUsername} ← «${it.roomName}»" }.joinToString("، "))
        }
        sb.append("\n\nاختر بوتًا من الأزرار أسفل المحادثة أو اكتب @username لتحديده.")
        return sb.toString()
    }

    fun finishLocalCreate(kind: String) {
        val token = generateBotToken()
        val bot = BotDef(
            id = newId(), name = newName, username = newUsername,
            kind = kind, description = "", tokenHash = sha256Raw(token),
            provider = if (kind == "api") "gemini" else "openai",
            baseUrl = if (kind == "api") "https://generativelanguage.googleapis.com/v1beta" else "https://api.openai.com/v1",
            model = if (kind == "api") defaultModelForLabel("Gemini") else "",
            privacyMode = true, allowJoinGroups = true
        )
        val d = dataState.value
        update(d.copy(bots = d.bots + bot).logEngine("BotFather عبد: أُنشئ بوت محلي @${bot.username} (${botKindAr(kind)})."))
        selLocalId = bot.id; selHostedId = ""
        lastToken = token; lastTokenFor = "@${bot.username}"
        step = ""
        say(
            "تم إنشاء @${bot.username} (${botKindAr(kind)}) على هاتفك 👑\n" +
                "توكنه في البطاقة أسفل المحادثة — يظهر مرة واحدة، انسخه الآن. يُحفظ مجزأً فقط ولا يمكن استرجاعه؛ إن ضاع استخدم /revoke.\n" +
                when (kind) {
                    "api" -> "الخطوة التالية: افتح تحريره من بطاقته أسفل الشاشة، اختر المزود والصق مفتاحه واضغط «جلب النماذج المتاحة» لاختيار نموذجه، ثم أضفه لغرفة."
                    "webhook" -> "الخطوة التالية: افتح «البوتات» لضبط رابط Webhook، ثم أضفه لغرفة."
                    else -> "أضفه لغرفة من بطاقته أسفل الشاشة واذكره بمنشن ليرد بقواعده."
                }
        )
    }

    fun finishHostedCreate() {
        if (!hostedReady()) {
            step = ""
            say("لإنشاء بوت مستضاف اضبط رابط محرك عبد وتوكن إدارته أولًا من «المحرك المستضاف»، أو أعد /newbot واختر نوعًا محليًا يعمل فورًا دون إنترنت.")
            return
        }
        busy = true
        val cfg = HostedBotConfig(
            name = newName, username = newUsername, role = "منفذ",
            privacyMode = true, allowJoinGroups = true, listenMode = "mention"
        )
        scope.launch(Dispatchers.IO) {
            try {
                val (bot, token) = HostedClient.createHostedBot(hostedUrl, adminToken(), cfg)
                withContext(Dispatchers.Main) {
                    busy = false; step = ""
                    lastToken = token; lastTokenFor = "@${bot.username}"
                    selHostedId = bot.id; selLocalId = ""
                    say(
                        "تم إنشاء @${bot.username} على محرك عبد المستضاف 👑\n" +
                            "توكنه في البطاقة أسفل المحادثة — يظهر مرة واحدة، انسخه الآن والصقه في تطبيقك/وكيلك أو صفحة /connect. يُحفظ في المحرك مجزأً فقط.\n" +
                            "أضفه لغرفة (مثل Muse agents) من بطاقته أسفل الشاشة، وأطفئ الخصوصية بـ /setprivacy إن أردته يقرأ كل الرسائل."
                    )
                    refreshHosted()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    busy = false
                    say("تعذر إنشاء البوت المستضاف: ${hostedErrorAr(e)}\nأعد /newbot أو اختر نوعًا محليًا.")
                    step = ""
                }
            }
        }
    }

    fun applyEditValue(cmd: String, value: String) {
        val local = selLocal()
        val hosted = selHosted()
        if (local == null && hosted == null) {
            say("حدد بوتًا أولًا: /mybots ثم اختره من الأزرار أو اكتب @username.")
            return
        }
        if (local != null) {
            val edited = when (cmd) {
                "/setname" -> local.copy(name = value)
                "/setdescription" -> local.copy(description = value)
                "/setabouttext" -> local.copy(shortDescription = value)
                "/setcommands" -> local.copy(commands = value)
                else -> local
            }
            val d = dataState.value
            update(d.copy(bots = d.bots.map { if (it.id == local.id) edited else it })
                .logEngine("BotFather عبد: $cmd على @${local.username}."))
            say("تم ✅ $cmd على @${local.username}.")
            return
        }
        val bot = hosted!!
        val base = hostedConfigOf(bot)
        val cfg = when (cmd) {
            "/setname" -> base.copy(name = value)
            "/setdescription" -> base.copy(description = value)
            "/setabouttext" -> base.copy(shortDescription = value)
            "/setcommands" -> base.copy(commands = value.lines().mapNotNull { line ->
                val clean = line.trim().removePrefix("/")
                if (clean.isBlank()) null else {
                    val parts = clean.split(Regex("\\s+-\\s+|\\s+"), limit = 2)
                    HostedBotCommand(parts[0].lowercase(), parts.getOrElse(1) { "" })
                }
            })
            else -> base
        }
        busy = true
        scope.launch(Dispatchers.IO) {
            try {
                HostedClient.updateBot(hostedUrl, adminToken(), bot.id, cfg)
                withContext(Dispatchers.Main) {
                    busy = false
                    say("تم ✅ $cmd على @${bot.username} في محرك عبد.")
                    refreshHosted()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    busy = false
                    say("تعذر التنفيذ: ${hostedErrorAr(e)}")
                }
            }
        }
    }

    fun setPrivacy(on: Boolean) {
        val local = selLocal(); val hosted = selHosted()
        when {
            local != null -> {
                val d = dataState.value
                update(d.copy(bots = d.bots.map { if (it.id == local.id) it.copy(privacyMode = on) else it }))
                say(if (on) "خصوصية @${local.username} مفعّلة: يرى المنشن والأوامر والردود عليه فقط."
                    else "خصوصية @${local.username} مطفأة: يقرأ كل رسائل غرفه العادية ويقرر بذكاء متى يرد.")
            }
            hosted != null -> {
                busy = true
                scope.launch(Dispatchers.IO) {
                    try {
                        HostedClient.updateBot(hostedUrl, adminToken(), hosted.id,
                            hostedConfigOf(hosted).copy(privacyMode = on))
                        withContext(Dispatchers.Main) {
                            busy = false
                            say(if (on) "خصوصية @${hosted.username} مفعّلة: منشن وأوامر فقط."
                                else "خصوصية @${hosted.username} مطفأة: يقرأ كل رسائل غرفه العادية.")
                            refreshHosted()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { busy = false; say("تعذر: ${hostedErrorAr(e)}") }
                    }
                }
            }
            else -> say("حدد بوتًا أولًا بـ /mybots.")
        }
    }

    fun setJoinGroups(on: Boolean) {
        val local = selLocal(); val hosted = selHosted()
        when {
            local != null -> {
                val d = dataState.value
                update(d.copy(bots = d.bots.map { if (it.id == local.id) it.copy(allowJoinGroups = on) else it }))
                say("انضمام @${local.username} للغرف: ${if (on) "مسموح ✅" else "ممنوع ⛔"}")
            }
            hosted != null -> {
                busy = true
                scope.launch(Dispatchers.IO) {
                    try {
                        HostedClient.updateBot(hostedUrl, adminToken(), hosted.id,
                            hostedConfigOf(hosted).copy(allowJoinGroups = on))
                        withContext(Dispatchers.Main) {
                            busy = false
                            say("انضمام @${hosted.username} للغرف: ${if (on) "مسموح ✅" else "ممنوع ⛔"}")
                            refreshHosted()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { busy = false; say("تعذر: ${hostedErrorAr(e)}") }
                    }
                }
            }
            else -> say("حدد بوتًا أولًا بـ /mybots.")
        }
    }

    fun rotateSelected(revoke: Boolean) {
        val local = selLocal(); val hosted = selHosted()
        when {
            local != null -> {
                val token = generateBotToken()
                val d = dataState.value
                update(d.copy(bots = d.bots.map {
                    if (it.id == local.id) it.copy(tokenHash = sha256Raw(token)) else it
                }).logEngine("BotFather عبد: ${if (revoke) "إلغاء" else "تدوير"} توكن @${local.username}."))
                lastToken = token; lastTokenFor = "@${local.username}"
                say("أُلغي توكن @${local.username} القديم فورًا، والجديد في البطاقة أسفل المحادثة — يظهر مرة واحدة فانسخه الآن.")
            }
            hosted != null -> {
                busy = true
                val link = dataState.value.hostedLinks.firstOrNull { it.hostedBotId == hosted.id }
                scope.launch(Dispatchers.IO) {
                    try {
                        val token = HostedClient.rotateBotToken(hostedUrl, adminToken(), hosted.id)
                        if (link != null) SecureStore.saveSecret(ctx, "hostedbot:${link.localBotId}", token)
                        withContext(Dispatchers.Main) {
                            busy = false
                            lastToken = token; lastTokenFor = "@${hosted.username}"
                            say("أُلغي توكن @${hosted.username} القديم فورًا على محرك عبد، والجديد في البطاقة أسفل المحادثة — يظهر مرة واحدة فانسخه الآن." +
                                if (link != null) " وحُدّث جسر النماذج تلقائيًا." else "")
                            refreshHosted()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { busy = false; say("تعذر: ${hostedErrorAr(e)}") }
                    }
                }
            }
            else -> say("حدد بوتًا أولًا بـ /mybots.")
        }
    }

    fun deleteSelected() {
        val local = selLocal(); val hosted = selHosted()
        when {
            local != null -> {
                val d = dataState.value
                SecureStore.saveSecret(ctx, "botkey:${local.id}", "")
                SecureStore.saveSecret(ctx, "webhook:${local.id}", "")
                update(d.copy(
                    bots = d.bots.filter { it.id != local.id },
                    chatRooms = d.chatRooms.map { it.copy(memberBotIds = it.memberBotIds - local.id) },
                    hostedLinks = d.hostedLinks.filter { it.localBotId != local.id }
                ).logEngine("BotFather عبد: حُذف البوت المحلي @${local.username}."))
                selLocalId = ""
                say("حُذف @${local.username} نهائيًا من هاتفك، وأُزيل من غرفه ومفاتيحه المحفوظة.")
            }
            hosted != null -> {
                busy = true
                val link = dataState.value.hostedLinks.firstOrNull { it.hostedBotId == hosted.id }
                scope.launch(Dispatchers.IO) {
                    try {
                        HostedClient.deleteBot(hostedUrl, adminToken(), hosted.id)
                        if (link != null) SecureStore.saveSecret(ctx, "hostedbot:${link.localBotId}", "")
                        withContext(Dispatchers.Main) {
                            busy = false; selHostedId = ""
                            if (link != null) {
                                val d = dataState.value
                                update(d.copy(hostedLinks = d.hostedLinks.filter { it.hostedBotId != hosted.id }))
                            }
                            say("حُذف @${hosted.username} نهائيًا من محرك عبد، وتوكنه مات معه.")
                            refreshHosted()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { busy = false; say("تعذر الحذف: ${hostedErrorAr(e)}") }
                    }
                }
            }
            else -> say("حدد بوتًا أولًا بـ /mybots.")
        }
    }

    fun usernameTaken(u: String): Boolean =
        dataState.value.bots.any { it.username.equals(u, true) } ||
            hostedBots.any { it.username.equals(u, true) }

    fun handleInput(raw: String) {
        val text = raw.trim()
        if (text.isBlank()) return
        msgs = (msgs + FatherMsg(true, text)).takeLast(120)
        val first = text.split(Regex("\\s+"), limit = 2)
        val cmd = fatherAlias(first[0])
        val arg = first.getOrElse(1) { "" }.trim()

        if (cmd == "/cancel") {
            step = ""; pendingCmd = ""
            say("أُلغيت الخطوة الحالية. اكتب /help للأوامر.")
            return
        }
        // خطوات حوار الإنشاء
        if (step == "new_name" && !text.startsWith("/")) {
            newName = text; step = "new_username"
            say("حسنًا، اسم البوت «$text».\nالآن اختر @username: حروف إنجليزية وأرقام و_، ويجب أن ينتهي بـ bot، مثل abd_helper_bot")
            return
        }
        if (step == "new_username" && !text.startsWith("/")) {
            val u = text.removePrefix("@").lowercase()
            when {
                !u.matches(Regex("[a-z][a-z0-9_]{3,31}")) ->
                    say("@username غير صالح: يبدأ بحرف إنجليزي، 4-32 خانة، حروف وأرقام و_ فقط. جرّب آخر أو /cancel")
                !u.endsWith("bot") ->
                    say("يجب أن ينتهي @username بـ bot. اضغط زر «استخدم ${u}bot» أسفل المحادثة أو اكتب اسمًا آخر.")
                usernameTaken(u) ->
                    say("@$u مستخدم من بوت آخر عندك. اختر غيره.")
                else -> {
                    newUsername = u; step = "new_type"
                    say("ممتاز، @$u متاح ✅\nاختر نوع البوت من الأزرار أسفل المحادثة:\n• مستضاف: يعيش على محرك عبد ويعمل حتى وهاتفك مغلق، توكنه لوكيلك/تطبيق الويب.\n• نموذج API: يرد بنموذجك ومفتاحك من داخل التطبيق.\n• محلي/قواعد: يرد بقواعدك دون إنترنت.\n• Webhook: يرسل لوكيلك الخارجي وينتظر رده.")
                }
            }
            return
        }
        if (step == "edit" && !text.startsWith("/")) {
            val c = pendingCmd
            step = ""; pendingCmd = ""
            applyEditValue(c, text)
            return
        }
        // تحديد بوت بكتابة @username
        if (text.startsWith("@") && !text.contains(" ")) {
            val u = text.removePrefix("@")
            val local = dataState.value.bots.firstOrNull { it.username.equals(u, true) }
            val hosted = hostedBots.firstOrNull { it.username.equals(u, true) }
            when {
                local != null && hosted != null ->
                    say("يوجد @$u محليًا ومستضافًا — اختر المقصود من أزرار بوتاتك أسفل المحادثة.")
                local != null -> selectLocal(local)
                hosted != null -> selectHosted(hosted)
                else -> say("لا بوت عندك باسم @$u. /mybots لعرض بوتاتك.")
            }
            return
        }
        when (cmd) {
            "/help" -> say(
                "أوامر BotFather عبد 👑\n" +
                    FATHER_COMMANDS.joinToString("\n") { "${it.first} — ${it.second}" } +
                    "\nوتُقبل بالعربية أيضًا: /بوت_جديد /بوتاتي /الخصوصية /التوكن /حذف /إلغاء"
            )
            "/newbot" -> {
                step = "new_name"; newName = ""; newUsername = ""
                say("لننشئ بوتًا جديدًا ملكك 👑\nما اسم البوت الذي سيظهر للناس؟ اكتبه الآن، أو /cancel للإلغاء.")
            }
            "/mybots" -> { say(myBotsText()); refreshHosted() }
            "/setname", "/setdescription", "/setabouttext", "/setcommands" -> {
                if (selLocal() == null && selHosted() == null) {
                    say("حدد بوتًا أولًا: /mybots ثم اختره أو اكتب @username.")
                } else if (arg.isNotBlank()) {
                    applyEditValue(cmd, arg)
                } else {
                    pendingCmd = cmd; step = "edit"
                    say(
                        when (cmd) {
                            "/setname" -> "اكتب الاسم الجديد لـ ${selLabel()}:"
                            "/setdescription" -> "اكتب وصف ${selLabel()} (يظهر في صفحته):"
                            "/setabouttext" -> "اكتب النبذة القصيرة لـ ${selLabel()}:"
                            else -> "اكتب أوامر ${selLabel()}، كل أمر في سطر بصيغة: start - بدء المحادثة"
                        } + "\nأو /cancel للإلغاء."
                    )
                }
            }
            "/setprivacy" -> {
                if (selLocal() == null && selHosted() == null) say("حدد بوتًا أولًا بـ /mybots.")
                else say("وضع خصوصية ${selLabel()}:\nمفعّلة = يرى المنشن والأوامر والردود عليه فقط.\nمطفأة = يقرأ كل رسائل غرفه العادية ويقرر بذكاء.\nاختر من الأزرار أسفل المحادثة.")
            }
            "/setjoingroups" -> {
                if (selLocal() == null && selHosted() == null) say("حدد بوتًا أولًا بـ /mybots.")
                else say("انضمام ${selLabel()} للغرف: اختر سماح أو منع من الأزرار أسفل المحادثة.")
            }
            "/token" -> {
                val local = selLocal(); val hosted = selHosted()
                when {
                    local != null -> say(
                        "توكن @${local.username}: ${if (local.tokenHash.isBlank()) "غير صادر بعد" else "صادر ومحفوظ مجزأً في هاتفك، لا يمكن عرضه مجددًا"}.\n" +
                            "لإصدار جديد وإلغاء القديم فورًا اضغط «تدوير التوكن» أسفل المحادثة أو اكتب /revoke."
                    )
                    hosted != null -> say(
                        "توكن @${hosted.username}: صادر ومحفوظ مجزأً في محرك عبد، لا يمكن عرضه مجددًا" +
                            (if (hosted.lastUsedAt.isNotBlank()) "، آخر استخدام ${hosted.lastUsedAt}" else "") +
                            (if (hosted.expiresAt.isNotBlank()) "، ينتهي ${hosted.expiresAt}" else "، بلا انتهاء") +
                            ".\nللتدوير اضغط الزر أسفل المحادثة أو اكتب /revoke."
                    )
                    else -> say("حدد بوتًا أولًا بـ /mybots.")
                }
            }
            "/revoke" -> {
                if (selLocal() == null && selHosted() == null) say("حدد بوتًا أولًا بـ /mybots.")
                else confirmAction = "revoke"
            }
            "/deletebot" -> {
                if (selLocal() == null && selHosted() == null) say("حدد بوتًا أولًا بـ /mybots.")
                else confirmAction = "delete"
            }
            else -> say("لم أفهم «$text». اكتب /help لعرض أوامر BotFather عبد، أو /newbot للبدء.")
        }
    }

    fun copyDefinitionLocal(b: BotDef) {
        val rooms = dataState.value.chatRooms.filter { b.id in it.memberBotIds }.map { it.name }
        copyText(ctx, "تعريف بوت", buildString {
            appendLine("بوت عبد 👑 @${b.username}")
            appendLine("الاسم: ${b.name}")
            appendLine("النوع: ${botKindAr(b.kind)} (محلي)")
            if (b.description.isNotBlank()) appendLine("الوصف: ${b.description}")
            if (b.shortDescription.isNotBlank()) appendLine("النبذة: ${b.shortDescription}")
            appendLine("الخصوصية: ${if (b.privacyMode) "مفعّلة" else "مطفأة"} • الانضمام للغرف: ${if (b.allowJoinGroups) "مسموح" else "ممنوع"}")
            appendLine("الغرف: ${rooms.joinToString("، ").ifBlank { "—" }}")
            appendLine("الأوامر:\n${b.commands}")
        })
        showNotice("نُسخ تعريف @${b.username} دون أي أسرار.")
    }

    fun copyDefinitionHosted(b: HostedBot) {
        val rooms = hostedRooms.filter { b.id in it.memberBotIds }.map { it.name }
        copyText(ctx, "تعريف بوت", buildString {
            appendLine("بوت عبد 👑 @${b.username}")
            appendLine("الاسم: ${b.name}")
            appendLine("النوع: مستضاف على محرك عبد")
            if (b.description.isNotBlank()) appendLine("الوصف: ${b.description}")
            if (b.shortDescription.isNotBlank()) appendLine("النبذة: ${b.shortDescription}")
            appendLine("الخصوصية: ${if (b.privacyMode) "مفعّلة" else "مطفأة"} • الاستماع: ${listenModeAr(b.listenMode)}")
            appendLine("الغرف: ${rooms.joinToString("، ").ifBlank { "—" }}")
            appendLine("الأوامر: ${b.commands.joinToString("، ") { "/" + it.command }}")
            appendLine("ربط وكيل: ${hostedUrl.trimEnd('/')}/connect بتوكن البوت")
        })
        showNotice("نُسخ تعريف @${b.username} دون أي أسرار.")
    }

    fun toggleLocalPaused(bot: BotDef) {
        val d = dataState.value
        update(d.withLocalBotPaused(bot.id, !bot.paused)
            .logEngine(
                if (bot.paused) "▶️ أُرجع البوت المحلي @${bot.username} من الإيقاف المؤقت."
                else "⏸️ أُوقف البوت المحلي @${bot.username} مؤقتاً — إعداداته ومفتاحه محفوظة."
            ))
        say(
            if (bot.paused) "▶️ رجع @${bot.username} يشتغل — بلا إعادة إدخال أي شي."
            else "⏸️ @${bot.username} موقوف مؤقتاً — ما بينادى ولا بيستهلك مفتاحه، وكل شي محفوظ للإرجاع بكبسة واحدة."
        )
    }

    fun toggleHostedPaused(bot: HostedBot) {
        if (!hostedReady()) {
            showNotice("اضبط المحرك المستضاف وتوكن إدارته أولًا.")
            return
        }
        busy = true
        scope.launch(Dispatchers.IO) {
            try {
                val (_, msg) = HostedClient.setBotPaused(
                    hostedUrl, adminToken(), bot.id, !bot.paused)
                withContext(Dispatchers.Main) {
                    busy = false
                    say(msg.ifBlank {
                        if (bot.paused) "▶️ رجع @${bot.username} يشتغل — المحفوظ بيوصله مرة واحدة."
                        else "⏸️ @${bot.username} موقوف مؤقتاً على المحرك — الوارد محفوظ حتى الإرجاع."
                    })
                    refreshHosted()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    busy = false
                    say("تعذر ${if (bot.paused) "إرجاع" else "إيقاف"} @${bot.username}: ${hostedErrorAr(e)}")
                }
            }
        }
    }

    fun toggleTgPaused(bot: TgBot) {
        if (!hostedReady()) {
            showNotice("اضبط المحرك المستضاف وتوكن إدارته أولًا.")
            return
        }
        busy = true
        scope.launch(Dispatchers.IO) {
            try {
                val (_, drained, msg) = HostedClient.telegramSetBotPaused(
                    hostedUrl, adminToken(), bot.id, !bot.paused)
                withContext(Dispatchers.Main) {
                    busy = false
                    say(msg.ifBlank {
                        if (bot.paused) "▶️ رجع بوت الجسر @${bot.username} يشتغل."
                        else "⏸️ بوت الجسر @${bot.username} موقوف مؤقتاً — الوارد محفوظ held."
                    } + if (bot.paused && drained > 0) " رُحّلت $drained رسالة محفوظة." else "")
                    refreshHosted()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    busy = false
                    say("تعذر ${if (bot.paused) "إرجاع" else "إيقاف"} بوت الجسر @${bot.username}: ${hostedErrorAr(e)}")
                }
            }
        }
    }

    fun toggleLocalRoom(bot: BotDef, room: ChatRoomDef) {
        val join = bot.id !in room.memberBotIds
        if (join && !bot.allowJoinGroups) {
            showNotice("انضمام @${bot.username} للغرف ممنوع من /setjoingroups — اسمح أولًا.")
            return
        }
        val d = dataState.value
        update(d.copy(chatRooms = d.chatRooms.map {
            if (it.id == room.id) it.copy(
                memberBotIds = if (join) (it.memberBotIds + bot.id).distinct()
                else it.memberBotIds - bot.id
            ) else it
        }))
        say(if (join) "أُضيف @${bot.username} عضوًا في غرفة «${room.name}» ✅ اذكره بمنشن فيها ليرد."
            else "أُزيل @${bot.username} من غرفة «${room.name}».")
    }

    fun toggleHostedRoom(bot: HostedBot, room: HostedRoom) {
        val join = bot.id !in room.memberBotIds
        if (join && !bot.allowJoinGroups) {
            showNotice("انضمام @${bot.username} للغرف ممنوع من /setjoingroups — اسمح أولًا.")
            return
        }
        busy = true
        val members = if (join) (room.memberBotIds + bot.id).distinct()
        else room.memberBotIds - bot.id
        scope.launch(Dispatchers.IO) {
            try {
                HostedClient.setMembers(hostedUrl, adminToken(), room.id, members)
                withContext(Dispatchers.Main) {
                    busy = false
                    say(if (join) "أُضيف @${bot.username} عضوًا في «${room.name}» ✅"
                        else "أُزيل @${bot.username} من «${room.name}».")
                    refreshHosted()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { busy = false; say("تعذر: ${hostedErrorAr(e)}") }
            }
        }
    }

    if (confirmAction.isNotBlank()) {
        val isDelete = confirmAction == "delete"
        ConfirmDialog(
            title = if (isDelete) "حذف ${selLabel()} نهائيًا؟" else "إلغاء توكن ${selLabel()}؟",
            text = if (isDelete) {
                "سيُحذف البوت ويُزال من غرفه ويموت توكنه. لا تراجع."
            } else {
                "سيُلغى التوكن الحالي فورًا ويصدر بديل يظهر مرة واحدة. أي وكيل يستخدم القديم سيتوقف حتى تلصق الجديد."
            },
            confirmLabel = if (isDelete) "احذف نهائيًا" else "ألغِ وأصدر جديدًا",
            onConfirm = {
                val action = confirmAction
                confirmAction = ""
                if (action == "delete") deleteSelected() else rotateSelected(revoke = true)
            },
            onDismiss = { confirmAction = "" }
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("BotFather عبد 👑", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(
                    "نظامك المستقل لإنشاء البوتات وإصدار توكناتها وإدارتها. البوتات والتوكنات والغرف ملكك: " +
                        "محليًا في هاتفك أو على محركك المستضاف، وتعمل دون أي حساب خارجي. " +
                        "الجسر الخارجي اختياري جانبي وليس أساس النظام.",
                    fontSize = 14.sp
                )
                Gap(6)
                Text(
                    "المحدد الآن: ${selLabel()} • محلية: ${data.bots.size} • مستضافة: ${hostedBots.size} • غرف محلية: ${data.chatRooms.size} • غرف مستضافة: ${hostedRooms.size}",
                    fontSize = 13.sp, fontWeight = FontWeight.Bold
                )
                if (hostedNote.isNotBlank()) {
                    Text(hostedNote, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SmallButtons(
                    "＋ /newbot" to { handleInput("/newbot") },
                    "👑 /mybots" to { handleInput("/mybots") },
                    "🔄 تحديث المستضافة" to { refreshHosted(quiet = false) },
                    "🤖 البوتات" to goBots,
                    "💬 الغرف" to goRooms,
                    "☁️ المحرك المستضاف" to goHosted,
                    "🌉 الجسر الاختياري" to goBridge
                )
            }
        }

        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(msgs) { m ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = if (m.mine) Arrangement.Start else Arrangement.End
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.88f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (m.mine) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .padding(12.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                m.text, fontSize = 14.sp,
                                color = if (m.mine) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (lastToken.isNotBlank()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("توكن $lastTokenFor 🔑 يظهر مرة واحدة", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            MaskedSecretText(lastToken)
                            Text(
                                "انسخه الآن واحفظه ككلمة مرور. لا يُحفظ في التطبيق ولا يمكن عرضه مجددًا؛ إن ضاع ألغه بـ /revoke وأصدر غيره.",
                                fontSize = 12.sp
                            )
                            SmallButtons(
                                "📋 نسخ التوكن" to { copyText(ctx, "توكن بوت عبد", lastToken) },
                                "إخفاء نهائيًا" to { lastToken = ""; lastTokenFor = "" }
                            )
                        }
                    }
                }
            }

            item {
                // أزرار inline بحسب الخطوة الحالية
                when (step) {
                    "new_type" -> {
                        Text("اختر نوع @$newUsername:", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                        SmallButtons(
                            "☁️ مستضاف على محرك عبد" to { finishHostedCreate() },
                            "🧠 نموذج API" to { finishLocalCreate("api") },
                            "🏠 محلي/قواعد" to { finishLocalCreate("local") },
                            "🔗 Webhook" to { finishLocalCreate("webhook") },
                            "✖ /cancel" to { handleInput("/cancel") }
                        )
                    }
                    "new_username" -> {
                        val typed = input.trim().removePrefix("@").lowercase()
                        if (typed.isNotBlank() && !typed.endsWith("bot") &&
                            typed.matches(Regex("[a-z][a-z0-9_]{2,28}"))
                        ) {
                            SmallButtons(
                                "استخدم @${typed}bot" to { input = ""; handleInput("${typed}bot") },
                                "✖ /cancel" to { handleInput("/cancel") }
                            )
                        } else {
                            SmallButtons("✖ /cancel" to { handleInput("/cancel") })
                        }
                    }
                    "new_name", "edit" -> SmallButtons("✖ /cancel" to { handleInput("/cancel") })
                    else -> {
                        if (selLocal() != null || selHosted() != null) {
                            Text("إدارة ${selLabel()}:", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                            SmallButtons(
                                "الاسم" to { handleInput("/setname") },
                                "الوصف" to { handleInput("/setdescription") },
                                "النبذة" to { handleInput("/setabouttext") },
                                "الأوامر" to { handleInput("/setcommands") },
                                "🔑 /token" to { handleInput("/token") },
                                "🔄 تدوير التوكن" to { rotateSelected(revoke = false) },
                                "⛔ /revoke" to { handleInput("/revoke") },
                                "🗑 /deletebot" to { handleInput("/deletebot") }
                            )
                            SmallButtons(
                                "خصوصية مفعّلة (منشن فقط)" to { setPrivacy(true) },
                                "خصوصية مطفأة (يقرأ الكل)" to { setPrivacy(false) },
                                "سماح الانضمام للغرف" to { setJoinGroups(true) },
                                "منع الانضمام للغرف" to { setJoinGroups(false) }
                            )
                        }
                        Text("أوامر سريعة:", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FATHER_COMMANDS.forEach { (cmd, _) ->
                                OutlinedButton(onClick = { handleInput(cmd) }, enabled = !busy) {
                                    Text(cmd, fontSize = 13.sp)
                                }
                            }
                        }
                        if (data.bots.isNotEmpty() || hostedBots.isNotEmpty()) {
                            Text("اختر بوتًا لتحديده:", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                data.bots.forEach { b ->
                                    OutlinedButton(onClick = { selectLocal(b) }) {
                                        Text("${b.icon} @${b.username}", fontSize = 13.sp)
                                    }
                                }
                                hostedBots.forEach { b ->
                                    OutlinedButton(onClick = { selectHosted(b) }) {
                                        Text("${b.avatar} @${b.username} ☁️", fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                if (busy) Text("جارٍ التنفيذ على محرك عبد…", fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            }

            // ---------- لوحة إدارة موحدة لكل بوتات عبد ----------
            item {
                SectionTitle("لوحة بوتات عبد الموحدة 👑")
                Text(
                    "كل بوتاتك في مكان واحد: محلية في هاتفك، مستضافة على محركك، ومرتبطة عبر الجسر الاختياري. " +
                        "انسخ التعريف دون أسرار، وأضف البوت لغرفه، وراقب رسائله وأخطاءه وآخر نشاطه.",
                    fontSize = 13.sp
                )
                OutlinedTextField(
                    value = search, onValueChange = { search = it },
                    label = { Text("بحث بالاسم أو @username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                )
                ChipRow(
                    options = listOf("الكل", "محلية", "مستضافة", "الجسر الاختياري", "موقوفة مؤقتاً", "معطّلة"),
                    selected = filter, onSelect = { filter = it }
                )
                val totalMsgs = data.bots.sumOf { it.msgCount }
                val totalErr = data.bots.sumOf { it.errorCount }
                val relayed = tgLinks.sumOf { it.relayCount }
                Text(
                    "إحصاءات: رسائل بوتات محلية $totalMsgs • أخطاء $totalErr • مرحّلة عبر الجسر $relayed • " +
                        "مفعّلة ${data.bots.count { it.enabled } + hostedBots.count { !it.disabled }} • " +
                        "موقوفة مؤقتاً ⏸️ ${data.bots.count { it.paused } + hostedBots.count { it.paused } + tgBots.count { it.paused }} • " +
                        "معطّلة ${data.bots.count { !it.enabled } + hostedBots.count { it.disabled }}",
                    fontSize = 13.sp, fontWeight = FontWeight.Bold
                )
            }

            val q = search.trim().lowercase()
            val localShown = data.bots.filter { b ->
                (filter == "الكل" || filter == "محلية" || (filter == "معطّلة" && !b.enabled) ||
                    (filter == "موقوفة مؤقتاً" && b.paused)) &&
                    (q.isBlank() || b.name.lowercase().contains(q) || b.username.lowercase().contains(q))
            }
            val hostedShown = hostedBots.filter { b ->
                (filter == "الكل" || filter == "مستضافة" || (filter == "معطّلة" && b.disabled) ||
                    (filter == "موقوفة مؤقتاً" && b.paused)) &&
                    (q.isBlank() || b.name.lowercase().contains(q) || b.username.lowercase().contains(q))
            }
            val tgShown = tgLinks.filter { l ->
                (filter == "الكل" || filter == "الجسر الاختياري" ||
                    (filter == "موقوفة مؤقتاً" &&
                        tgBots.any { it.id == l.botRef && it.paused })) &&
                    (q.isBlank() || l.botUsername.lowercase().contains(q) || l.roomName.lowercase().contains(q))
            }

            if (localShown.isEmpty() && hostedShown.isEmpty() && tgShown.isEmpty()) {
                item { EmptyHint("لا بوتات مطابقة. اكتب /newbot لإنشاء أول بوت مستقل ملكك.") }
            }

            items(localShown) { b ->
                val rooms = data.chatRooms.filter { b.id in it.memberBotIds }
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
                        .clickable { selectLocal(b) }
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ColorDot(b.colorHex)
                            HGap(8)
                            Text("${b.icon} ${b.name}  @${b.username}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        Text(
                            "${botKindAr(b.kind)} • محلي في هاتفك • " +
                                "${when { b.paused -> "⏸️ موقوف مؤقتاً"; b.enabled -> "مفعّل ✅"; else -> "معطّل ⛔" }} • " +
                                "خصوصية ${if (b.privacyMode) "مفعّلة" else "مطفأة: يقرأ الكل"} • انضمام ${if (b.allowJoinGroups) "مسموح" else "ممنوع"}",
                            fontSize = 13.sp
                        )
                        if (b.paused) BotPausedBadge(
                            if (b.pausedAt > 0) fmtDate(b.pausedAt) else "")
                        if (b.description.isNotBlank()) Text(b.description, fontSize = 13.sp)
                        Text(
                            "غرف: ${rooms.joinToString("، ") { it.name }.ifBlank { "—" }} • رسائل: ${b.msgCount} • " +
                                "tokens: ${b.totalTokens} • أخطاء: ${b.errorCount}" +
                                if (b.lastError.isNotBlank()) " • آخر خطأ: ${b.lastError}" else "",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SmallButtons(
                            (if (b.paused) "▶️ إرجاع" else "⏸️ إيقاف مؤقت") to {
                                toggleLocalPaused(b)
                            },
                            "تحديد للإدارة" to { selectLocal(b) },
                            "📋 نسخ تعريف دون أسرار" to { copyDefinitionLocal(b) },
                            if (b.enabled) "تعطيل" to {
                                update(dataState.value.copy(bots = dataState.value.bots.map {
                                    if (it.id == b.id) it.copy(enabled = false) else it
                                }))
                            } else "تفعيل" to {
                                update(dataState.value.copy(bots = dataState.value.bots.map {
                                    if (it.id == b.id) it.copy(enabled = true) else it
                                }))
                            }
                        )
                        if (data.chatRooms.isNotEmpty()) {
                            Text("عضوية الغرف المحلية:", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                data.chatRooms.forEach { room ->
                                    val member = b.id in room.memberBotIds
                                    OutlinedButton(onClick = { toggleLocalRoom(b, room) }) {
                                        Text("${if (member) "✅" else "＋"} ${room.name}", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            items(hostedShown) { b ->
                val rooms = hostedRooms.filter { b.id in it.memberBotIds }
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
                        .clickable { selectHosted(b) }
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ColorDot(b.color)
                            HGap(8)
                            Text("${b.avatar} ${b.name}  @${b.username} ☁️", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        Text(
                            "مستضاف على محرك عبد • " +
                                "${when { b.paused -> "⏸️ موقوف مؤقتاً"; b.disabled -> "معطّل ⛔"; else -> "مفعّل ✅" }} • " +
                                "خصوصية ${if (b.privacyMode) "مفعّلة" else "مطفأة: يقرأ الكل"} • استماع: ${listenModeAr(b.listenMode)} • " +
                                "انضمام ${if (b.allowJoinGroups) "مسموح" else "ممنوع"}",
                            fontSize = 13.sp
                        )
                        if (b.paused) BotPausedBadge(b.pausedAt)
                        if (b.description.isNotBlank()) Text(b.description, fontSize = 13.sp)
                        Text(
                            "غرف: ${rooms.joinToString("، ") { it.name }.ifBlank { "—" }}" +
                                (if (b.lastUsedAt.isNotBlank()) " • آخر استخدام: ${b.lastUsedAt}" else "") +
                                (if (b.expiresAt.isNotBlank()) " • ينتهي التوكن: ${b.expiresAt}" else ""),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SmallButtons(
                            (if (b.paused) "▶️ إرجاع" else "⏸️ إيقاف مؤقت") to {
                                toggleHostedPaused(b)
                            },
                            "تحديد للإدارة" to { selectHosted(b) },
                            "📋 نسخ تعريف دون أسرار" to { copyDefinitionHosted(b) },
                            "🔗 نسخ رابط /connect" to {
                                copyText(ctx, "رابط ربط بوت عبد", hostedUrl.trimEnd('/') + "/connect")
                                showNotice("نُسخ رابط الربط — يفتح بتوكن البوت فقط.")
                            },
                            "🧩 نسخ مقتطف JavaScript" to {
                                copyText(ctx, "مقتطف ربط بوت عبد", hostedJsSnippet(hostedUrl, b.username))
                                showNotice("نُسخ المقتطف — الصق فيه توكن البوت ومعرّف الغرفة.")
                            }
                        )
                        if (hostedRooms.isNotEmpty()) {
                            Text("عضوية الغرف المستضافة:", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                hostedRooms.forEach { room ->
                                    val member = b.id in room.memberBotIds
                                    OutlinedButton(onClick = { toggleHostedRoom(b, room) }, enabled = !busy) {
                                        Text("${if (member) "✅" else "＋"} ${room.name}", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            items(tgShown) { l ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("🌉 @${l.botUsername} ← غرفة «${l.roomName}»", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            "مرتبط عبر الجسر الاختياري • ${if (l.enabled) "رابط مفعّل ✅" else "رابط معطّل ⛔"} • مرحّلة: ${l.relayCount}" +
                                (if (l.lastRelayAt.isNotBlank()) " • آخر ترحيل: ${l.lastRelayAt}" else "") +
                                (if (l.lastError.isNotBlank()) " • آخر خطأ: ${l.lastError}" else ""),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        tgBots.firstOrNull { it.id == l.botRef }?.let { tgBot ->
                            if (tgBot.paused) BotPausedBadge(tgBot.pausedAt)
                            SmallButtons(
                                (if (tgBot.paused) "▶️ إرجاع" else "⏸️ إيقاف مؤقت") to {
                                    toggleTgPaused(tgBot)
                                },
                                "إدارة الجسر الاختياري" to goBridge
                            )
                        } ?: SmallButtons("إدارة الجسر الاختياري" to goBridge)
                    }
                }
            }

            item {
                SectionTitle("سجل تدقيق BotFather عبد")
                Text(
                    "أحداث الإنشاء والتدوير والإلغاء والحذف دون أي توكنات أو أسرار.",
                    fontSize = 13.sp
                )
                SmallButtons(
                    "📜 جلب سجل محرك عبد المستضاف" to {
                        if (!hostedReady()) {
                            showNotice("اضبط المحرك المستضاف وتوكن إدارته أولًا.")
                        } else {
                            busy = true
                            scope.launch(Dispatchers.IO) {
                                try {
                                    val lines = HostedClient.auditLog(hostedUrl, adminToken())
                                    withContext(Dispatchers.Main) { busy = false; auditLines = lines }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        busy = false
                                        showNotice("تعذر جلب السجل: ${hostedErrorAr(e)}")
                                    }
                                }
                            }
                        }
                    }
                )
                if (auditLines.isNotEmpty()) {
                    Text("محرك عبد المستضاف:", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    auditLines.takeLast(20).forEach { line ->
                        Text("• $line", fontSize = 12.sp)
                    }
                }
                val localLogs = data.engineLogs.takeLast(15).reversed()
                if (localLogs.isNotEmpty()) {
                    Text("هاتف عبد:", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    localLogs.forEach { log ->
                        Text(
                            "• ${fmtDate(log.createdAt)} — ${log.text}",
                            fontSize = 12.sp,
                            color = if (log.isError) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Gap(16)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = {
                    Text(
                        when (step) {
                            "new_name" -> "اسم البوت الجديد"
                            "new_username" -> "@username ينتهي بـ bot"
                            "new_type" -> "اختر النوع من الأزرار أعلاه"
                            "edit" -> "القيمة الجديدة أو /cancel"
                            else -> "اكتب أمرًا مثل /newbot أو @username"
                        }
                    )
                },
                singleLine = step != "edit" || pendingCmd != "/setcommands",
                modifier = Modifier.weight(1f)
            )
            HGap(8)
            Button(
                onClick = {
                    val text = input
                    input = ""
                    handleInput(text)
                },
                enabled = !busy && input.isNotBlank()
            ) { Text("إرسال") }
        }
    }
}
