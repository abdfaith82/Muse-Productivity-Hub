package com.abd.musehub

// v3.27: معالج ربط MCP بضغطة واحدة + مفاتيح عمال مستقلة + تشخيص صحة المحرك.
// بناء مستقل بهويتنا من دراسة فيديو Muse Hub — لا أصول أو كود خارجي.
// قواعد: المفتاح يظهر مرة واحدة مقنّعًا، لا يُشارك في محادثة، خزنة مشفرة
// اختيارية في الهاتف، قراءة فقط افتراضيًا، وكتابة بموافقة عبد قبل التنفيذ.

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal fun hostedPair(data: AppData, ctx: Context): Pair<String, String>? {
    val url = data.settings.hostedUrl.trim()
    val admin = SecureStore.secret(ctx, "hosted-admin")
    return if (url.isBlank() || admin.isBlank()) null else url to admin
}

internal fun syncMcpSnapshot(data: AppData, url: String, admin: String): Int {
    val items = JSONArray()
    data.memoryFacts.filter { it.enabled }.forEach { f ->
        items.put(JSONObject().apply {
            put("kind", "memory"); put("ref_id", f.id)
            put("title", "[${f.kind}] ${f.text.take(100)}")
            put("body", f.text.take(2000))
        })
    }
    data.tasks.forEach { t ->
        items.put(JSONObject().apply {
            put("kind", "task"); put("ref_id", t.id); put("title", t.title)
            put(
                "body", listOf(t.status, t.priority, t.due, t.goal, t.notes)
                    .filter { it.isNotBlank() }.joinToString(" • ").take(2000)
            )
        })
    }
    data.attachments.forEach { a ->
        items.put(JSONObject().apply {
            put("kind", "file"); put("ref_id", a.id); put("title", a.fileName)
            put(
                "body", listOf(a.kind, a.mime, "${a.sizeBytes} بايت", a.outline)
                    .filter { it.isNotBlank() }.joinToString(" • ").take(2000)
            )
        })
    }
    val res = HostedClient.adminJson(
        url, "/api/mcp/sync", admin, JSONObject().put("items", items)
    )
    return res.optInt("synced", items.length())
}

/** نداء MCP JSON-RPC حقيقي بمفتاح العامل — للاختبار داخل المعالج والخزنة. */
internal fun mcpRpc(base: String, token: String, method: String): JSONObject {
    val endpoint = base.trim().trimEnd('/') + "/mcp"
    val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 20000
        readTimeout = 30000
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
    }
    try {
        val body = JSONObject().apply {
            put("jsonrpc", "2.0"); put("id", 1); put("method", method)
            if (method == "initialize") put("params", JSONObject().apply {
                put("protocolVersion", "2025-03-26")
                put("capabilities", JSONObject())
                put("clientInfo", JSONObject().apply {
                    put("name", "abd-productivity-hub"); put("version", "3.27")
                })
            })
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText()?.take(1000000) ?: ""
        val json = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
        if (code !in 200..299) {
            val msg = json.optJSONObject("error")?.optString("message")
                ?: json.optString("error", text.take(200))
            throw HostedHttpException(code, "MCP رد بخطأ $code: $msg")
        }
        json.optJSONObject("error")?.let {
            throw IllegalStateException("MCP: ${it.optString("message", "خطأ غير معروف")}")
        }
        return json.optJSONObject("result") ?: JSONObject()
    } finally {
        conn.disconnect()
    }
}

internal fun mcpConfigText(endpoint: String, token: String): String =
    "{\n  \"mcpServers\": {\n    \"abd-engine\": {\n" +
        "      \"url\": \"$endpoint\",\n" +
        "      \"headers\": { \"Authorization\": \"Bearer $token\" }\n" +
        "    }\n  }\n}"

internal fun fmtJordan(ts: Long): String {
    if (ts <= 0L) return "غير معروف"
    val f = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    f.timeZone = TimeZone.getTimeZone("Asia/Amman")
    return f.format(Date(ts)) + " بتوقيت الأردن"
}

// fmtBytes موجودة في SmartSuite.kt — لا نكررها هنا حتى لا يتعارض البناء.

// v3.30: صلاحيات متدرجة صريحة لمفاتيح العمال — الافتراضي قراءة فقط،
// وأي كتابة تبقى بموافقة عبد داخل التطبيق قبل التنفيذ.
internal val SCOPE_PRESETS = listOf(
    "قراءة فقط" to "read",
    "إنشاء مهام" to "read,write",
    "إدارة الفريق" to "read,write,staff"
)
internal fun scopePresetAr(scopes: String): String = when {
    scopes.contains("staff") -> "إدارة الفريق (قراءة + إنشاء مهام/رسائل بموافقتك)"
    scopes.contains("write") -> "إنشاء مهام (قراءة + كتابة بموافقتك)"
    else -> "قراءة فقط"
}
internal fun scopePresetExplain(preset: String): String = when (preset) {
    "إنشاء مهام" -> "يقرأ اللقطة المتزامنة ويقترح إنشاء مهمة أو إرسال رسالة — لا يُنفذ شيء إلا بموافقتك داخل التطبيق."
    "إدارة الفريق" -> "أعلى صلاحية: قراءة وإنشاء مهام/رسائل بموافقتك، مخصصة لوكيل تثق به كثقتك بنفسك. الموافقة والانتهاء والإلغاء الفوري باقية دائمًا."
    else -> "يقرأ فقط اللقطة المتزامنة (ذاكرة ومهام وبيانات ملفات) — لا كتابة ولا إرسال. الأفضل للبدء."
}

private val RATE_OPTIONS = listOf("30/دقيقة" to 30, "60/دقيقة" to 60, "120/دقيقة" to 120, "300/دقيقة" to 300)
private val EXPIRY_OPTIONS = listOf(
    "بلا انتهاء" to 0, "7 أيام" to 7, "30 يومًا" to 30, "90 يومًا" to 90, "سنة" to 365
)

// ---------- معالج ربط MCP بضغطة واحدة ----------

@Composable
internal fun McpWizardScreen(
    data: AppData, update: (AppData) -> Unit,
    go: (Screen) -> Unit, showNotice: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("وكيل عبد") }
    var scopePreset by remember { mutableStateOf("قراءة فقط") }
    var rateLabel by remember { mutableStateOf("60/دقيقة") }
    var expiryLabel by remember { mutableStateOf("90 يومًا") }
    var saveVault by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var steps by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var createdToken by remember { mutableStateOf("") }
    var createdId by remember { mutableStateOf("") }
    val endpoint = data.settings.hostedUrl.trim().trimEnd('/') + "/mcp"
    val ready = data.settings.hostedUrl.isNotBlank() &&
        SecureStore.secret(ctx, "hosted-admin").isNotBlank()

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("🧭 معالج ربط MCP بضغطة واحدة")
            Text(
                "خطوات مرقمة تنشئ مفتاح عامل مستقلًا لوكيلك، وتزامن ذاكرتك ومهامك " +
                    "وبيانات ملفاتك، وتختبر الاتصال فعليًا، ثم تعطيك إعداد ربط جاهزًا. " +
                    "المفتاح يظهر مرة واحدة مقنّعًا — لا تشاركه في أي محادثة.",
                fontSize = 13.sp
            )
            Gap(8)
            if (!ready) {
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("⚠️ المحرك المستضاف غير مهيأ بعد", fontWeight = FontWeight.Bold)
                        Text(
                            "هيّئ رابط المحرك وتوكن إدارته أولًا، ثم عد هنا وأكمل بضغطة.",
                            fontSize = 13.sp
                        )
                        Button(
                            onClick = { go(Screen.HOSTED) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("🔧 إصلاح: تهيئة المحرك المستضاف") }
                    }
                }
                Gap(8)
            }
            Text("1) اسم العامل وصلاحياته", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Field("اسم العامل — مثال: وكيل البحث", name, { name = it })
            ChipRow(SCOPE_PRESETS.map { it.first }, scopePreset) { scopePreset = it }
            Text(scopePresetExplain(scopePreset), fontSize = 13.sp)
            Text(
                "ملاحظة صادقة: MCP يقرأ لقطة متزامنة تزامنها أنت، لا هاتفك مباشرة لحظة بلحظة.",
                fontSize = 12.sp
            )
            Text("2) حد المعدل لهذا المفتاح وحده", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            ChipRow(RATE_OPTIONS.map { it.first }, rateLabel) { rateLabel = it }
            Text("3) انتهاء الصلاحية", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            ChipRow(EXPIRY_OPTIONS.map { it.first }, expiryLabel) { expiryLabel = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = saveVault, onCheckedChange = { saveVault = it })
                HGap(8)
                Text(
                    "احفظ نسخة في خزنة التطبيق المشفرة (مقنّعة افتراضيًا، لا تدخل النسخ الاحتياطي)",
                    fontSize = 13.sp, modifier = Modifier.weight(1f)
                )
            }
            Gap(8)
            Text(
                "4) بضغطة واحدة: إنشاء المفتاح ← مزامنة ← اختبار initialize وtools/list فعليًا",
                fontWeight = FontWeight.Bold, fontSize = 16.sp
            )
            if (error.isNotBlank()) {
                Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }
            Button(
                enabled = ready && name.isNotBlank() && !busy,
                onClick = {
                    val pair = hostedPair(data, ctx)
                    if (pair == null) {
                        error = "هيّئ المحرك المستضاف أولًا."
                        return@Button
                    }
                    busy = true; error = ""; steps = emptyList()
                    createdToken = ""; createdId = ""
                    val rate = RATE_OPTIONS.firstOrNull { it.first == rateLabel }?.second ?: 60
                    val days = EXPIRY_OPTIONS.firstOrNull { it.first == expiryLabel }?.second ?: 90
                    val scopes = SCOPE_PRESETS.firstOrNull { it.first == scopePreset }?.second ?: "read"
                    val agentName = name.trim()
                    scope.launch(Dispatchers.IO) {
                        val done = mutableListOf<String>()
                        try {
                            val created = HostedClient.adminJson(
                                pair.first, "/api/mcp/tokens", pair.second,
                                JSONObject().apply {
                                    put("name", agentName); put("scopes", scopes)
                                    put("rate_limit", rate); put("expires_days", days)
                                }
                            )
                            val token = created.optString("token")
                            val info = created.optJSONObject("token_info") ?: JSONObject()
                            val id = info.optString("id")
                            if (token.isBlank() || id.isBlank()) {
                                throw IllegalStateException("رد إنشاء المفتاح غير مفهوم")
                            }
                            done += "✅ أُنشئ مفتاح عامل «$agentName» بصلاحية " +
                                scopePresetAr(scopes) +
                                " وحد $rate طلبًا/دقيقة."
                            val synced = syncMcpSnapshot(data, pair.first, pair.second)
                            done += "✅ زُامنت الذاكرة والمهام وبيانات الملفات ($synced بندًا) دون نصوص مرفقات كاملة."
                            val init = mcpRpc(pair.first, token, "initialize")
                            val serverName = init.optJSONObject("serverInfo")
                                ?.optString("name", "abd-engine-mcp") ?: "abd-engine-mcp"
                            done += "✅ اختبار initialize نجح: الخادم $serverName رد فعليًا."
                            val tools = mcpRpc(pair.first, token, "tools/list")
                                .optJSONArray("tools") ?: JSONArray()
                            val toolNames = (0 until tools.length()).map {
                                tools.getJSONObject(it).optString("name")
                            }.filter { it.isNotBlank() }
                            done += "✅ اختبار tools/list نجح: ${toolNames.size} أداة متاحة" +
                                if (toolNames.isNotEmpty()) " (${toolNames.joinToString("، ")})" else ""
                            if (saveVault) {
                                SecureStore.saveSecret(ctx, "mcp-vault:$id", token)
                                done += "✅ حُفظت نسخة في خزنة التطبيق المشفرة، مقنّعة افتراضيًا."
                            }
                            withContext(Dispatchers.Main) {
                                if (saveVault) {
                                    val entry = McpVaultEntry(
                                        id = id, name = agentName, scopes = scopes,
                                        rateLimit = rate,
                                        expiresAt = info.optLong("expires_at", 0L),
                                        createdAt = System.currentTimeMillis()
                                    )
                                    update(
                                        data.copy(
                                            mcpVault = data.mcpVault.filter { it.id != id } + entry
                                        )
                                    )
                                }
                                steps = done; createdToken = token; createdId = id
                                busy = false
                                showNotice("اكتمل ربط MCP بنجاح ✅")
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                steps = done; busy = false
                                error = "توقف المعالج: ${hostedErrorAr(e)}" +
                                    if (done.isNotEmpty()) " — ما اكتمل أعلاه محفوظ، أصلح السبب وأعد الضغط." else ""
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            ) { Text(if (busy) "جارٍ الربط والاختبار…" else "🚀 اربط واختبر الآن") }
            if (steps.isNotEmpty()) {
                Gap(8)
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("نتيجة المعالج", fontWeight = FontWeight.Bold)
                        steps.forEach { Text(it, fontSize = 13.sp) }
                    }
                }
            }
            if (createdToken.isNotBlank()) {
                Gap(8)
                Text("5) مفتاحك وإعداد الربط الجاهز", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                MaskedSecretText(createdToken)
                Text(
                    "انسخ إعداد الربط إلى وكيلك مباشرة. لا تلصقه في محادثة ولا تصوّر الشاشة " +
                        "والمفتاح ظاهر. QR أدناه لرابط MCP فقط، بلا أي سر.",
                    fontSize = 13.sp
                )
                SmallButtons(
                    "نسخ المفتاح" to { copyText(ctx, "مفتاح عامل MCP", createdToken) },
                    "نسخ إعداد الربط (يحمل السر)" to {
                        copyText(ctx, "إعداد MCP", mcpConfigText(endpoint, createdToken))
                    },
                    "نسخ رابط MCP فقط" to { copyText(ctx, "رابط MCP", endpoint) }
                )
                Gap(6)
                Text("رابط MCP: $endpoint", fontSize = 12.sp)
                QrImage(endpoint)
                Gap(6)
                SmallButtons(
                    "🩺 تشخيص صحة المحرك" to { go(Screen.DIAGNOSTICS) },
                    "🔌 إدارة مفاتيح العمال" to { go(Screen.MCP) }
                )
            }
        }
    }
}

// ---------- تشخيص صحة المحرك + لوحة مفاتيح العمال + الخزنة ----------

internal data class WorkerKeyUi(
    val id: String, val name: String, val scopes: String, val disabled: Boolean,
    val created: Long, val lastUsed: Long, val expiresAt: Long,
    val rateLimit: Int, val requestsTotal: Long, val minuteUsed: Int,
    val expired: Boolean
)

private fun parseWorkerKeys(arr: JSONArray): List<WorkerKeyUi> =
    (0 until arr.length()).map {
        val o = arr.getJSONObject(it)
        WorkerKeyUi(
            id = o.optString("id"), name = o.optString("name"),
            scopes = o.optString("scopes", "read"), disabled = o.optBoolean("disabled"),
            created = o.optLong("created"), lastUsed = o.optLong("last_used_at"),
            expiresAt = o.optLong("expires_at"), rateLimit = o.optInt("rate_limit", 60),
            requestsTotal = o.optLong("requests_total"),
            minuteUsed = o.optInt("minute_used"), expired = o.optBoolean("expired")
        )
    }

@Composable
internal fun DiagnosticsScreen(
    data: AppData, update: (AppData) -> Unit,
    go: (Screen) -> Unit, showNotice: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var health by remember { mutableStateOf<JSONObject?>(null) }
    var diag by remember { mutableStateOf<JSONObject?>(null) }
    var keys by remember { mutableStateOf<List<WorkerKeyUi>>(emptyList()) }
    var audit by remember { mutableStateOf<List<String>>(emptyList()) }
    var mcpProbe by remember { mutableStateOf("") }
    var rotatedToken by remember { mutableStateOf("") }
    var editKey by remember { mutableStateOf<WorkerKeyUi?>(null) }
    val ready = data.settings.hostedUrl.isNotBlank() &&
        SecureStore.secret(ctx, "hosted-admin").isNotBlank()

    fun refresh() {
        val pair = hostedPair(data, ctx)
        if (pair == null) {
            error = "هيّئ رابط المحرك المستضاف وتوكن إدارته من «المزيد ← المحرك المستضاف» أولًا."
            return
        }
        busy = true; error = ""
        scope.launch(Dispatchers.IO) {
            try {
                val h = HostedClient.adminJson(pair.first, "/health", "")
                val d = HostedClient.adminJson(pair.first, "/api/diagnostics", pair.second)
                val k = parseWorkerKeys(
                    HostedClient.adminJson(pair.first, "/api/mcp/tokens", pair.second)
                        .optJSONArray("tokens") ?: JSONArray()
                )
                val a = HostedClient.adminJson(pair.first, "/api/mcp/audit", pair.second)
                    .optJSONArray("events") ?: JSONArray()
                val parsedAudit = (0 until a.length()).map {
                    val o = a.getJSONObject(it)
                    "${fmtWhen(o.optLong("created"))} • ${o.optString("event")} • ${o.optString("detail")}"
                }
                // فحص وصول MCP بلا مفتاح: الرفض 401 هو النجاح المتوقع هنا
                val probe = try {
                    mcpRpc(pair.first, "", "tools/list")
                    "⚠️ MCP رد دون مفتاح — هذا غير متوقع، راجع المحرك"
                } catch (e: HostedHttpException) {
                    if (e.code == 401) "✅ نقطة MCP تصل وترفض بلا مفتاح كما يجب"
                    else "⚠️ نقطة MCP ردت ${e.code}"
                } catch (e: Exception) {
                    "⚠️ تعذر الوصول لنقطة MCP: ${hostedErrorAr(e)}"
                }
                withContext(Dispatchers.Main) {
                    health = h; diag = d; keys = k; audit = parsedAudit
                    mcpProbe = probe; busy = false
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    busy = false; error = "تعذر التشخيص: ${hostedErrorAr(e)}"
                }
            }
        }
    }

    LaunchedEffect(Unit) { if (ready) refresh() }

    val usage = diag?.optJSONObject("usage")
    val today = usage?.optJSONObject("today")
    val botApiToday = today?.optLong("bot_api_requests", 0L) ?: 0L
    val dailyLimit = usage?.optLong("daily_request_limit", 100000L) ?: 100000L
    val usagePct = if (dailyLimit > 0) (botApiToday * 100 / dailyLimit).toInt() else 0
    val resetAt = diag?.optLong("reset_at_ms", 0L) ?: 0L
    val mcp = diag?.optJSONObject("mcp")
    val snapshot = mcp?.optJSONObject("snapshot")
    val snapshotTotal = (snapshot?.optInt("memory", 0) ?: 0) +
        (snapshot?.optInt("task", 0) ?: 0) + (snapshot?.optInt("file", 0) ?: 0)
    val minuteTotal = keys.filter { !it.disabled && !it.expired }.sumOf { it.minuteUsed }
    val rateTotal = keys.filter { !it.disabled && !it.expired }.sumOf { it.rateLimit }

    fun reportText(): String {
        val rooms = diag?.optJSONObject("rooms")
        val bots = diag?.optJSONObject("bots")
        return listOf(
            "تقرير تشخيص محرك عبد — بلا أي سر",
            "الإصدار: ${health?.optString("version", "?") ?: "?"}",
            "الغرف المستضافة: ${rooms?.optInt("count", 0) ?: 0}",
            "البوتات: ${bots?.optInt("count", 0) ?: 0} (نشطة ${bots?.optInt("active", 0) ?: 0})",
            "مفاتيح عمال MCP: ${keys.size} (نشطة ${keys.count { !it.disabled && !it.expired }}، " +
                "منتهية ${keys.count { it.expired }}، موافقات معلقة ${mcp?.optInt("pending_approvals", 0) ?: 0})",
            "استعمال متوازٍ الآن: $minuteTotal/$rateTotal طلبًا في الدقيقة",
            "لقطة MCP: $snapshotTotal بندًا",
            "طلبات Bot API اليوم (محسوبة داخل المحرك): $botApiToday/$dailyLimit ($usagePct٪)",
            "التخزين المحسوب: ${fmtBytes(usage?.optLong("storage_bytes", 0L) ?: 0L)} من 5 GB",
            "تجدد الحصة: ${fmtJordan(resetAt)}",
            "الاتصال الحي: WebSocket + getUpdates بإيقاظ فوري، وحارس قراءة صفوف مفعّل",
            "محرك الدعم: " + if (data.settings.supportEnabled) {
                val st = SupportStore.status(ctx)
                "مفعّل، آخر مزامنة مرآة ${fmtSupportWhen(st.lastSyncAt)}، " +
                    "طابور ${st.queueSize}، R2 " +
                    if (health?.optBoolean("r2_bound", false) == true) "مربوطة" else "غير مربوطة بعد"
            } else "غير مفعّل بعد من شاشة محرك الدعم",
            mcpProbe,
            "ملاحظة: أرقام الاستهلاك محسوبة داخل محرك عبد، لا عدّاد Cloudflare الرسمي."
        ).joinToString("\n")
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("🩺 تشخيص صحة المحرك")
            Text(
                "فحص واحد مجمّع: المحرك والغرف وMCP والحصة المحسوبة ووقت التجدد " +
                    "والاتصال الحي، مع زر إصلاح لكل نقص وتقرير بلا أي سر.",
                fontSize = 13.sp
            )
            Gap(6)
            if (!ready) {
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("⚠️ المحرك المستضاف غير مهيأ", fontWeight = FontWeight.Bold)
                        Button(
                            onClick = { go(Screen.HOSTED) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("🔧 إصلاح: تهيئة المحرك المستضاف") }
                    }
                }
            }
            if (error.isNotBlank()) {
                Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                if (isQuotaError(IllegalStateException(error))) {
                    Text(
                        "الغرف المحلية تعمل كالمعتاد. لا تعيد المحاولة مرارًا؛ " +
                            "انتظر التجدد نحو 3 فجرًا بتوقيت الأردن.",
                        fontSize = 13.sp
                    )
                }
            }
            Button(
                enabled = ready && !busy, onClick = { refresh() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) { Text(if (busy) "جارٍ الفحص…" else "🩺 افحص صحة المحرك الآن") }
            if (health != null || diag != null) {
                Gap(8)
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "✅ المحرك يعمل — إصدار ${health?.optString("version", "?")}",
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "الغرف المستضافة: ${diag?.optJSONObject("rooms")?.optInt("count", 0)} • " +
                                "البوتات: ${diag?.optJSONObject("bots")?.optInt("count", 0)} " +
                                "(نشطة ${diag?.optJSONObject("bots")?.optInt("active", 0)})",
                            fontSize = 13.sp
                        )
                        Text(mcpProbe, fontSize = 13.sp)
                        Text(
                            "الاتصال الحي: WebSocket للغرفة المفتوحة وgetUpdates بإيقاظ فوري؛ " +
                                "مؤشر الغرفة نفسها هو الحكم على اتصالها اللحظي.",
                            fontSize = 13.sp
                        )
                        Text(
                            "الحصة المحسوبة اليوم: $botApiToday/$dailyLimit طلب Bot API ($usagePct٪)" +
                                when {
                                    usagePct >= 90 -> " ⚠️ قريب من الحد"
                                    usagePct >= 70 -> " ⚠️ تجاوز 70٪"
                                    else -> ""
                                },
                            fontSize = 13.sp
                        )
                        Text(
                            "التخزين المحسوب: ${fmtBytes(usage?.optLong("storage_bytes", 0L) ?: 0L)} من 5 GB • " +
                                "التجدد: ${fmtJordan(resetAt)}",
                            fontSize = 13.sp
                        )
                        Text(
                            "لقطة MCP: $snapshotTotal بندًا • موافقات معلقة: " +
                                "${mcp?.optInt("pending_approvals", 0)}",
                            fontSize = 13.sp
                        )
                        Text(
                            "الأرقام محسوبة داخل محركك، لا عدّاد Cloudflare الرسمي؛ " +
                                "قراءات الصفوف محمية بفهارس وكاش وحدود صارمة منذ v3.26.",
                            fontSize = 12.sp
                        )
                    }
                }
                SmallButtons(
                    "نسخ تقرير تشخيص بلا سر" to {
                        copyText(ctx, "تقرير تشخيص المحرك", reportText())
                    },
                    "🧭 معالج ربط MCP" to { go(Screen.MCPWIZARD) }
                )
                // إصلاحات موجهة لكل نقص
                if (keys.none { !it.disabled && !it.expired }) {
                    Gap(6)
                    OutlinedButton(
                        onClick = { go(Screen.MCPWIZARD) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("🔧 لا مفتاح عامل نشط — أنشئ واحدًا بالمعالج") }
                }
                if (snapshotTotal == 0) {
                    Gap(6)
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            val pair = hostedPair(data, ctx) ?: return@OutlinedButton
                            busy = true
                            scope.launch(Dispatchers.IO) {
                                try {
                                    val n = syncMcpSnapshot(data, pair.first, pair.second)
                                    withContext(Dispatchers.Main) {
                                        busy = false
                                        showNotice("زُامنت $n بندًا إلى MCP ✅")
                                        refresh()
                                    }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        busy = false
                                        error = "تعذرت المزامنة: ${hostedErrorAr(e)}"
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("🔧 لقطة MCP فارغة — زامِن الذاكرة والمهام والملفات") }
                }
                if ((mcp?.optInt("pending_approvals", 0) ?: 0) > 0) {
                    Gap(6)
                    OutlinedButton(
                        onClick = { go(Screen.MCP) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("🖐 موافقات MCP معلقة — راجعها واعتمد أو ارفض") }
                }
                if (keys.any { it.expired }) {
                    Gap(6)
                    Text(
                        "⚠️ مفاتيح منتهية: ${keys.filter { it.expired }.joinToString("، ") { it.name }} — دوّرها أو مدّدها أدناه.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Gap(10)
            Text("🔑 مفاتيح العمال — استعمال متوازٍ وحدود", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "مفتاح مستقل لكل وكيل بصلاحياته وحده وانتهائه. الاستعمال الآن: " +
                    "$minuteTotal/$rateTotal طلبًا في الدقيقة عبر المفاتيح النشطة.",
                fontSize = 13.sp
            )
            if (keys.isEmpty() && !busy) {
                EmptyHint("لا مفاتيح عمال بعد. أنشئ أول مفتاح بمعالج الربط.")
            }
        }
        items(keys.sortedByDescending { it.minuteUsed }, key = { it.id }) { key ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "${when { key.expired -> "⌛"; key.disabled -> "⛔"; else -> "🔑" }} ${key.name}",
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "صلاحيات: ${scopePresetAr(key.scopes)} • " +
                            "الآن ${key.minuteUsed}/${key.rateLimit} طلبًا/دقيقة • " +
                            "المجموع ${key.requestsTotal} طلبًا",
                        fontSize = 13.sp
                    )
                    Text(
                        "أُنشئ ${fmtWhen(key.created)}" +
                            (if (key.lastUsed > 0) " • آخر استعمال ${fmtWhen(key.lastUsed)}" else "") +
                            (if (key.expiresAt > 0) " • ينتهي ${fmtJordan(key.expiresAt)}" else " • بلا انتهاء"),
                        fontSize = 12.sp
                    )
                    SmallButtons(
                        "✏️ تحرير" to { editKey = key },
                        "🔁 تدوير فوري" to {
                            val pair = hostedPair(data, ctx)
                            if (pair != null) scope.launch(Dispatchers.IO) {
                                try {
                                    val j = HostedClient.adminJson(
                                        pair.first, "/api/mcp/tokens/${key.id}/rotate",
                                        pair.second, JSONObject()
                                    )
                                    withContext(Dispatchers.Main) {
                                        rotatedToken = j.optString("token")
                                        // حدّث الخزنة إن كان هذا المفتاح محفوظًا فيها
                                        if (data.mcpVault.any { it.id == key.id } &&
                                            rotatedToken.isNotBlank()
                                        ) {
                                            SecureStore.saveSecret(
                                                ctx, "mcp-vault:${key.id}", rotatedToken
                                            )
                                        }
                                        showNotice("دُوّر المفتاح ومات القديم فورًا ✅")
                                        refresh()
                                    }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        error = "تعذر التدوير: ${hostedErrorAr(e)}"
                                    }
                                }
                            }
                        },
                        (if (key.disabled) "▶️ تفعيل" else "⛔ تعطيل") to {
                            val pair = hostedPair(data, ctx)
                            if (pair != null) scope.launch(Dispatchers.IO) {
                                try {
                                    HostedClient.adminJson(
                                        pair.first, "/api/mcp/tokens/${key.id}",
                                        pair.second,
                                        JSONObject().put("disabled", !key.disabled),
                                        method = "PATCH"
                                    )
                                    withContext(Dispatchers.Main) { refresh() }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        error = "تعذر التعديل: ${hostedErrorAr(e)}"
                                    }
                                }
                            }
                        },
                        "🗑 إلغاء نهائي" to {
                            val pair = hostedPair(data, ctx)
                            if (pair != null) scope.launch(Dispatchers.IO) {
                                try {
                                    HostedClient.adminJson(
                                        pair.first, "/api/mcp/tokens/${key.id}/revoke",
                                        pair.second, JSONObject()
                                    )
                                    withContext(Dispatchers.Main) {
                                        showNotice("أُلغي المفتاح نهائيًا.")
                                        refresh()
                                    }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        error = "تعذر الإلغاء: ${hostedErrorAr(e)}"
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }
        item {
            Gap(10)
            Text("🔐 خزنة مفاتيحي في الهاتف", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "نسخ مشفرة بـAndroidKeyStore، مقنّعة افتراضيًا، ولا تدخل النسخ الاحتياطي. " +
                    "حذف نسخة الخزنة لا يلغي المفتاح من المحرك.",
                fontSize = 13.sp
            )
            if (data.mcpVault.isEmpty()) {
                EmptyHint("الخزنة فارغة. فعّل «احفظ نسخة في الخزنة» في معالج الربط.")
            }
        }
        items(data.mcpVault, key = { it.id }) { entry ->
            val secret = SecureStore.secret(ctx, "mcp-vault:${entry.id}")
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("🔐 ${entry.name}", fontWeight = FontWeight.Bold)
                    Text(
                        "صلاحيات: ${scopePresetAr(entry.scopes)} • " +
                            "حد ${entry.rateLimit}/دقيقة" +
                            if (entry.expiresAt > 0) " • ينتهي ${fmtJordan(entry.expiresAt)}" else "",
                        fontSize = 12.sp
                    )
                    if (secret.isBlank()) {
                        Text("⚠️ نسخة الخزنة مفقودة — دوّر المفتاح من لوحته أعلاه.", fontSize = 13.sp)
                    } else {
                        MaskedSecretText(secret)
                    }
                    SmallButtons(
                        "نسخ المفتاح" to {
                            if (secret.isNotBlank()) copyText(ctx, "مفتاح عامل MCP", secret)
                        },
                        "🧪 اختبار initialize" to {
                            val pair = hostedPair(data, ctx)
                            if (pair != null && secret.isNotBlank()) scope.launch(Dispatchers.IO) {
                                try {
                                    mcpRpc(pair.first, secret, "initialize")
                                    val tools = mcpRpc(pair.first, secret, "tools/list")
                                        .optJSONArray("tools")?.length() ?: 0
                                    withContext(Dispatchers.Main) {
                                        showNotice("مفتاح «${entry.name}» يعمل ✅ — $tools أداة")
                                    }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        error = "اختبار «${entry.name}» فشل: ${hostedErrorAr(e)}"
                                    }
                                }
                            }
                        },
                        "حذف نسخة الخزنة" to {
                            SecureStore.saveSecret(ctx, "mcp-vault:${entry.id}", "")
                            update(data.copy(mcpVault = data.mcpVault.filter { it.id != entry.id }))
                            showNotice("حُذفت نسخة الخزنة فقط؛ المفتاح نفسه ما زال يعمل.")
                        }
                    )
                }
            }
        }
        item {
            Gap(10)
            Text("سجل تدقيق MCP (بلا أسرار)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (audit.isEmpty()) Text("لا أحداث بعد.", fontSize = 13.sp)
            audit.take(30).forEach { Text("• $it", fontSize = 12.sp) }
        }
    }

    editKey?.let { key ->
        var editName by remember(key.id) { mutableStateOf(key.name) }
        var editPreset by remember(key.id) {
            mutableStateOf(
                when {
                    key.scopes.contains("staff") -> "إدارة الفريق"
                    key.scopes.contains("write") -> "إنشاء مهام"
                    else -> "قراءة فقط"
                }
            )
        }
        var editRate by remember(key.id) {
            mutableStateOf(
                RATE_OPTIONS.firstOrNull { it.second == key.rateLimit }?.first ?: "60/دقيقة"
            )
        }
        var editExpiry by remember(key.id) {
            mutableStateOf(
                if (key.expiresAt <= 0L) "بلا انتهاء" else "90 يومًا"
            )
        }
        AlertDialog(
            onDismissRequest = { editKey = null },
            title = { Text("تحرير مفتاح عامل") },
            text = {
                Column {
                    Field("اسم العامل", editName, { editName = it })
                    Text("الصلاحية المتدرجة", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    ChipRow(SCOPE_PRESETS.map { it.first }, editPreset) { editPreset = it }
                    Text(scopePresetExplain(editPreset), fontSize = 12.sp)
                    Text("حد المعدل", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    ChipRow(RATE_OPTIONS.map { it.first }, editRate) { editRate = it }
                    Text("الانتهاء من اليوم", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    ChipRow(EXPIRY_OPTIONS.map { it.first }, editExpiry) { editExpiry = it }
                }
            },
            confirmButton = {
                Button(
                    enabled = editName.isNotBlank(),
                    onClick = {
                        val pair = hostedPair(data, ctx)
                        val rate = RATE_OPTIONS.firstOrNull { it.first == editRate }?.second ?: 60
                        val days = EXPIRY_OPTIONS.firstOrNull { it.first == editExpiry }?.second ?: 0
                        editKey = null
                        if (pair != null) scope.launch(Dispatchers.IO) {
                            try {
                                HostedClient.adminJson(
                                    pair.first, "/api/mcp/tokens/${key.id}", pair.second,
                                    JSONObject().apply {
                                        put("name", editName.trim())
                                        put("scopes", SCOPE_PRESETS.firstOrNull { it.first == editPreset }?.second ?: "read")
                                        put("rate_limit", rate)
                                        put("expires_days", days)
                                    },
                                    method = "PATCH"
                                )
                                withContext(Dispatchers.Main) {
                                    showNotice("حُدّث مفتاح العامل ✅")
                                    refresh()
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) {
                                    error = "تعذر التحرير: ${hostedErrorAr(e)}"
                                }
                            }
                        }
                    }
                ) { Text("حفظ") }
            },
            dismissButton = {
                TextButton(onClick = { editKey = null }) { Text("إلغاء") }
            }
        )
    }

    if (rotatedToken.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { rotatedToken = "" },
            title = { Text("المفتاح الجديد — يظهر مرة واحدة") },
            text = {
                Column {
                    MaskedSecretText(rotatedToken)
                    Gap(6)
                    Text(
                        "المفتاح القديم مات فورًا. انسخ الجديد إلى وكيلك مباشرة، " +
                            "ولا تشاركه في محادثة.",
                        fontSize = 13.sp
                    )
                }
            },
            confirmButton = {
                Button(onClick = { copyText(ctx, "مفتاح عامل MCP", rotatedToken) }) {
                    Text("نسخ المفتاح")
                }
            },
            dismissButton = {
                TextButton(onClick = { rotatedToken = "" }) { Text("حفظته، إغلاق") }
            }
        )
    }
}
