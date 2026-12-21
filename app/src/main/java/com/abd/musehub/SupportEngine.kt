package com.abd.musehub

// v3.28: محرك الدعم — مرآة Turso + ملفات R2 + وضع قراءة احتياطي.
// الأسلم والأبسط لعبد: توكن Turso يبقى داخل التطبيق فقط مشفرًا بـ
// SecureStore، والمزامنة من الهاتف مجمعة كل دقائق، فلا أسرار جديدة في
// Cloudflare ولا حسابات متعددة للتحايل على الحصص — حساب واحد لكل مزود.
// المرآة نسخة دعم لا أصل وحيد: عند استنفاد حصة المحرك الأساسي يقرأ
// التطبيق منها ويحفظ رسائل عبد في طابور هاتفه حتى عودة الأساسي.

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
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

internal data class SupportStatus(
    val lastSyncAt: Long = 0L,
    val lastError: String = "",
    val counts: String = "",
    val queueSize: Int = 0,
    val fallback: Boolean = false
)

internal data class MirrorRoom(val id: String, val name: String, val topic: String = "")
internal data class MirrorMsg(
    val id: String, val roomId: String, val fromName: String,
    val text: String, val created: Long
)
internal data class MirrorData(
    val rooms: List<MirrorRoom> = emptyList(),
    val messages: List<MirrorMsg> = emptyList(),
    val tasks: List<String> = emptyList(),
    val memory: List<String> = emptyList()
)

internal object SupportStore {
    private const val PREFS = "support-engine"

    fun status(ctx: Context): SupportStatus {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return SupportStatus(
            lastSyncAt = p.getLong("lastSyncAt", 0L),
            lastError = p.getString("lastError", "") ?: "",
            counts = p.getString("counts", "") ?: "",
            queueSize = queue(ctx).size,
            fallback = p.getBoolean("fallback", false)
        )
    }

    fun saveStatus(ctx: Context, counts: String, error: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("lastSyncAt", if (error.isBlank()) System.currentTimeMillis() else
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("lastSyncAt", 0L))
            .putString("counts", counts)
            .putString("lastError", error)
            .apply()
    }

    fun setFallback(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("fallback", on).apply()
    }

    fun queue(ctx: Context): List<JSONObject> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("queue", "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    fun saveQueue(ctx: Context, items: List<JSONObject>) {
        val arr = JSONArray()
        items.takeLast(200).forEach { arr.put(it) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("queue", arr.toString()).apply()
    }

    fun enqueue(ctx: Context, roomId: String, roomName: String, text: String) {
        val items = queue(ctx).toMutableList()
        items.add(JSONObject().apply {
            put("id", "q" + System.currentTimeMillis() + "-" + items.size)
            put("roomId", roomId); put("roomName", roomName)
            put("text", text); put("created", System.currentTimeMillis())
        })
        saveQueue(ctx, items)
    }
}

internal object TursoClient {
    fun normalizeUrl(raw: String): String {
        var u = raw.trim().trimEnd('/')
        if (u.startsWith("libsql://")) u = "https://" + u.removePrefix("libsql://")
        if (u.startsWith("turso://")) u = "https://" + u.removePrefix("turso://")
        return u
    }

    private fun arg(v: Any?): JSONObject = when (v) {
        null -> JSONObject().put("type", "null")
        is Int, is Long -> JSONObject().put("type", "integer").put("value", v.toString())
        is Double, is Float -> JSONObject().put("type", "float").put("value", v.toString())
        is Boolean -> JSONObject().put("type", "integer").put("value", if (v) "1" else "0")
        else -> JSONObject().put("type", "text").put("value", v.toString())
    }

    /** خط أنابيب SQL over HTTP الرسمي: POST /v2/pipeline بتوكن قاعدة البيانات. */
    fun pipeline(
        url: String, token: String,
        statements: List<Pair<String, List<Any?>>>
    ): JSONArray {
        val base = normalizeUrl(url)
        if (!base.startsWith("https://")) {
            throw IllegalStateException("رابط قاعدة Turso يجب أن يبدأ بـ https:// أو libsql://")
        }
        if (token.isBlank()) throw IllegalStateException("توكن قاعدة Turso فارغ")
        val requests = JSONArray()
        statements.forEach { (sql, args) ->
            requests.put(JSONObject().apply {
                put("type", "execute")
                put("stmt", JSONObject().apply {
                    put("sql", sql)
                    if (args.isNotEmpty()) {
                        put("args", JSONArray().apply { args.forEach { put(arg(it)) } })
                    }
                })
            })
        }
        requests.put(JSONObject().put("type", "close"))
        val conn = URL("$base/v2/pipeline").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        conn.doOutput = true
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", "application/json")
        val body = JSONObject().put("requests", requests).toString()
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        if (code == 401 || code == 403) {
            throw IllegalStateException(
                "Turso رفض التوكن ($code): تأكد أنه توكن قاعدة البيانات نفسها " +
                    "لا توكن المنصة، وأنه لم ينتهِ"
            )
        }
        if (code !in 200..299) {
            throw IllegalStateException("Turso رد بخطأ $code: ${text.take(200)}")
        }
        val results = JSONObject(text).optJSONArray("results") ?: JSONArray()
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            if (r.optString("type") == "error") {
                val e = r.optJSONObject("error")
                throw IllegalStateException(
                    "خطأ SQL في المرآة: ${e?.optString("message") ?: "غير معروف"}"
                )
            }
        }
        return results
    }

    fun rows(results: JSONArray, index: Int): List<Map<String, String>> {
        val res = results.optJSONObject(index)
            ?.optJSONObject("response")?.optJSONObject("result") ?: return emptyList()
        val cols = res.optJSONArray("cols") ?: JSONArray()
        val names = (0 until cols.length()).map {
            cols.optJSONObject(it)?.optString("name") ?: "c$it"
        }
        val rows = res.optJSONArray("rows") ?: JSONArray()
        return (0 until rows.length()).map { r ->
            val row = rows.optJSONArray(r) ?: JSONArray()
            names.indices.associate { c ->
                val cell = row.optJSONObject(c)
                names[c] to if (cell == null || cell.optString("type") == "null") ""
                else cell.optString("value")
            }
        }
    }

    fun test(url: String, token: String): String {
        val res = pipeline(url, token, listOf("SELECT 1 AS ok" to emptyList()))
        val ok = rows(res, 0).firstOrNull()?.get("ok") ?: ""
        if (ok != "1") throw IllegalStateException("رد Turso غير متوقع عند الاختبار")
        return "اتصال Turso يعمل ✅"
    }

    fun ensureSchema(url: String, token: String) {
        pipeline(url, token, listOf(
            "CREATE TABLE IF NOT EXISTS mirror_rooms(id TEXT PRIMARY KEY, name TEXT, topic TEXT, chat_id INTEGER, updated INTEGER)" to emptyList(),
            "CREATE TABLE IF NOT EXISTS mirror_messages(id TEXT PRIMARY KEY, room_id TEXT, from_name TEXT, from_username TEXT, text TEXT, reply_to TEXT, created INTEGER, reactions TEXT, updated INTEGER)" to emptyList(),
            "CREATE INDEX IF NOT EXISTS idx_mirror_msg_room ON mirror_messages(room_id, created)" to emptyList(),
            "CREATE TABLE IF NOT EXISTS mirror_tasks(id TEXT PRIMARY KEY, title TEXT, status TEXT, body TEXT, updated INTEGER)" to emptyList(),
            "CREATE TABLE IF NOT EXISTS mirror_memory(id TEXT PRIMARY KEY, title TEXT, body TEXT, updated INTEGER)" to emptyList(),
            "CREATE TABLE IF NOT EXISTS mirror_files(id TEXT PRIMARY KEY, file_name TEXT, mime TEXT, size INTEGER, kind TEXT, room_key TEXT, updated INTEGER)" to emptyList(),
            "CREATE TABLE IF NOT EXISTS mirror_meta(key TEXT PRIMARY KEY, value TEXT)" to emptyList()
        ))
    }
}

internal object SupportEngine {
    fun configured(ctx: Context, data: AppData): Boolean =
        data.settings.tursoUrl.isNotBlank() &&
            SecureStore.secret(ctx, "turso-token").isNotBlank()

    /** مزامنة مجمعة من الهاتف: دفعات حتى 60 عبارة في الطلب، بمعرفات
     *  فريدة وINSERT OR REPLACE فلا تكرار عند إعادة المزامنة. */
    fun syncMirror(ctx: Context, data: AppData): String {
        val url = data.settings.tursoUrl
        val token = SecureStore.secret(ctx, "turso-token")
        if (url.isBlank() || token.isBlank()) {
            throw IllegalStateException("هيّئ رابط قاعدة Turso وتوكنها في شاشة محرك الدعم أولًا")
        }
        TursoClient.ensureSchema(url, token)
        val now = System.currentTimeMillis()
        val stmts = mutableListOf<Pair<String, List<Any?>>>()
        var rooms = 0; var msgs = 0; var tasks = 0; var memory = 0; var files = 0

        data.chatRooms.forEach { r ->
            stmts.add(
                "INSERT OR REPLACE INTO mirror_rooms(id,name,topic,chat_id,updated) VALUES(?,?,?,?,?)" to
                    listOf("local:${r.id}", r.name, r.topic, r.chatId, now)
            ); rooms++
        }
        val hostedCache = HostedCache.loadAll(ctx)
        hostedCache.keys.forEach { roomId ->
            val name = data.hostedRoomPrefs.firstOrNull { it.roomId == roomId }?.roomName
                ?.ifBlank { roomId } ?: roomId
            stmts.add(
                "INSERT OR REPLACE INTO mirror_rooms(id,name,topic,chat_id,updated) VALUES(?,?,?,?,?)" to
                    listOf("hosted:$roomId", name, "", 0L, now)
            ); rooms++
        }
        data.chatMsgs.takeLast(1000).forEach { m ->
            stmts.add(
                "INSERT OR REPLACE INTO mirror_messages(id,room_id,from_name,from_username,text,reply_to,created,reactions,updated) VALUES(?,?,?,?,?,?,?,?,?)" to
                    listOf("local:${m.id}", "local:${m.roomId}", m.fromName, "",
                        m.text.take(8000), m.replyToId, m.createdAt, m.reactions, now)
            ); msgs++
        }
        hostedCache.forEach { (roomId, cached) ->
            cached.messages.takeLast(200).forEach { m ->
                stmts.add(
                    "INSERT OR REPLACE INTO mirror_messages(id,room_id,from_name,from_username,text,reply_to,created,reactions,updated) VALUES(?,?,?,?,?,?,?,?,?)" to
                        listOf("hosted:${m.id}", "hosted:$roomId", m.fromName,
                            m.fromUsername, m.text.take(8000), m.replyTo,
                            m.created, m.reactions, now)
                ); msgs++
            }
        }
        data.tasks.forEach { t ->
            stmts.add(
                "INSERT OR REPLACE INTO mirror_tasks(id,title,status,body,updated) VALUES(?,?,?,?,?)" to
                    listOf(t.id, t.title, t.status,
                        (t.goal + "\n" + t.notes).trim().take(4000), now)
            ); tasks++
        }
        data.memoryFacts.filter { it.enabled }.forEach { f ->
            stmts.add(
                "INSERT OR REPLACE INTO mirror_memory(id,title,body,updated) VALUES(?,?,?,?)" to
                    listOf(f.id, f.kind + if (f.roomName.isNotBlank()) " — ${f.roomName}" else "",
                        f.text.take(4000), now)
            ); memory++
        }
        data.attachments.forEach { a ->
            stmts.add(
                "INSERT OR REPLACE INTO mirror_files(id,file_name,mime,size,kind,room_key,updated) VALUES(?,?,?,?,?,?,?)" to
                    listOf(a.id, a.fileName, a.mime, a.sizeBytes, a.kind, a.roomKey, now)
            ); files++
        }
        stmts.add(
            "INSERT OR REPLACE INTO mirror_meta(key,value) VALUES(?,?)" to
                listOf("last_sync_ms", now.toString())
        )
        stmts.chunked(60).forEach { chunk -> TursoClient.pipeline(url, token, chunk) }
        val counts = "غرف $rooms • رسائل $msgs • مهام $tasks • ذاكرة $memory • ملفات $files"
        SupportStore.saveStatus(ctx, counts, "")
        return counts
    }

    /** قراءة احتياطية من المرآة عند سقوط الأساسي أو استنفاد حصته. */
    fun readMirror(ctx: Context, data: AppData): MirrorData {
        val url = data.settings.tursoUrl
        val token = SecureStore.secret(ctx, "turso-token")
        if (url.isBlank() || token.isBlank()) {
            throw IllegalStateException("مرآة Turso غير مهيأة بعد")
        }
        TursoClient.ensureSchema(url, token)
        val res = TursoClient.pipeline(url, token, listOf(
            "SELECT id,name,topic FROM mirror_rooms ORDER BY name LIMIT 100" to emptyList(),
            "SELECT id,room_id,from_name,text,created FROM mirror_messages ORDER BY created DESC LIMIT 100" to emptyList(),
            "SELECT title,status FROM mirror_tasks ORDER BY updated DESC LIMIT 100" to emptyList(),
            "SELECT title,body FROM mirror_memory ORDER BY updated DESC LIMIT 100" to emptyList()
        ))
        return MirrorData(
            rooms = TursoClient.rows(res, 0).map {
                MirrorRoom(it["id"] ?: "", it["name"] ?: "", it["topic"] ?: "")
            },
            messages = TursoClient.rows(res, 1).map {
                MirrorMsg(
                    it["id"] ?: "", it["room_id"] ?: "", it["from_name"] ?: "",
                    it["text"] ?: "", it["created"]?.toLongOrNull() ?: 0L
                )
            }.sortedBy { it.created },
            tasks = TursoClient.rows(res, 2).map { "${it["title"]} — ${it["status"]}" },
            memory = TursoClient.rows(res, 3).map { "${it["title"]}: ${it["body"]}" }
        )
    }

    /** تفريغ طابور رسائل عبد إلى الأساسي عند عودته، بلا تكرار:
     *  الرسالة المرسلة تُحذف من الطابور فور تأكيد الخادم. */
    fun flushQueue(ctx: Context, data: AppData): String {
        val pair = hostedPair(data, ctx)
            ?: throw IllegalStateException("المحرك الأساسي غير مهيأ")
        val items = SupportStore.queue(ctx)
        if (items.isEmpty()) return "طابور الرسائل فارغ"
        var sent = 0
        val remaining = mutableListOf<JSONObject>()
        for (item in items) {
            if (remaining.isNotEmpty()) { remaining.add(item); continue }
            try {
                HostedClient.send(
                    pair.first, pair.second,
                    item.optString("roomId"), item.optString("text")
                )
                sent++
            } catch (e: Exception) {
                remaining.add(item)
                SupportStore.saveQueue(ctx, remaining)
                SupportStore.setFallback(ctx, true)
                throw IllegalStateException(
                    "أُرسلت $sent وبقي ${remaining.size} في الطابور: ${e.message}"
                )
            }
        }
        SupportStore.saveQueue(ctx, emptyList())
        SupportStore.setFallback(ctx, false)
        return "أُرسلت $sent رسالة من الطابور إلى المحرك الأساسي ✅"
    }

    /** مزامنة تلقائية خفيفة كل 15 دقيقة من خدمة الخلفية إن فُعّلت. */
    fun maybeAutoSync(ctx: Context) {
        try {
            val data = Store.load(ctx)
            if (!data.settings.supportEnabled || !configured(ctx, data)) return
            val last = SupportStore.status(ctx).lastSyncAt
            if (System.currentTimeMillis() - last < 15 * 60000L) return
            syncMirror(ctx, data)
            if (SupportStore.queue(ctx).isNotEmpty()) {
                try { flushQueue(ctx, data) } catch (e: Exception) { /* يبقى للمرة التالية */ }
            }
        } catch (e: Exception) {
            SupportStore.saveStatus(ctx, SupportStore.status(ctx).counts, e.message ?: "خطأ مزامنة")
        }
    }

    fun r2Bound(ctx: Context, data: AppData): Boolean? {
        val base = data.settings.hostedUrl.trim().trimEnd('/')
        if (base.isBlank()) return null
        return try {
            val conn = URL("$base/health").openConnection() as HttpURLConnection
            conn.connectTimeout = 15000; conn.readTimeout = 15000
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            JSONObject(text).optBoolean("r2_bound", false)
        } catch (e: Exception) { null }
    }
}

internal fun fmtSupportWhen(ts: Long): String =
    if (ts <= 0L) "لم تتم بعد"
    else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ts))

@Composable
internal fun SupportEngineScreen(
    data: AppData, update: (AppData) -> Unit, showNotice: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var urlField by remember { mutableStateOf(data.settings.tursoUrl) }
    var tokenField by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(SupportStore.status(ctx)) }
    var mirror by remember { mutableStateOf<MirrorData?>(null) }
    var r2 by remember { mutableStateOf<Boolean?>(null) }
    var queueRoom by remember { mutableStateOf("") }
    var queueText by remember { mutableStateOf("") }
    val hasToken = SecureStore.secret(ctx, "turso-token").isNotBlank()

    fun run(label: String, block: () -> String) {
        busy = true; error = ""; note = ""
        scope.launch(Dispatchers.IO) {
            try {
                val out = block()
                withContext(Dispatchers.Main) {
                    busy = false; note = out; status = SupportStore.status(ctx)
                    showNotice(out)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    busy = false; error = "$label: ${e.message}"
                    status = SupportStore.status(ctx)
                }
            }
        }
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("🛟 محرك الدعم — مرآة Turso وملفات R2")
            Text(
                "يساند محركك الأساسي على Cloudflare: مرآة بيانات حية في Turso " +
                    "تقرأ منها عند استنفاد الحصة، وملفات جديدة على R2 بدل " +
                    "SQLite، وطابور رسائل في هاتفك حتى عودة الأساسي. " +
                    "توكن Turso يبقى داخل التطبيق فقط مشفرًا، ولا يُطلب في المحادثة أبدًا.",
                fontSize = 14.sp
            )
            Gap(8)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = data.settings.supportEnabled,
                    onCheckedChange = { on ->
                        update(data.copy(settings = data.settings.copy(supportEnabled = on)))
                    }
                )
                Text("  تفعيل محرك الدعم والمزامنة التلقائية كل 15 دقيقة", fontSize = 15.sp)
            }
            if (status.fallback) {
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(
                        "⚠️ وضع القراءة الاحتياطي مفعّل: الأساسي متعذر، والقراءة من " +
                            "المرآة، ورسائلك في طابور الهاتف (${status.queueSize}).",
                        modifier = Modifier.padding(14.dp), fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("حالة المزامنة", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("آخر مزامنة: ${fmtSupportWhen(status.lastSyncAt)}", fontSize = 14.sp)
                    if (status.counts.isNotBlank()) Text(status.counts, fontSize = 14.sp)
                    Text("رسائل في الطابور: ${status.queueSize}", fontSize = 14.sp)
                    Text(
                        "ملفات R2: " + when (r2) {
                            true -> "مربوطة ✅ الملفات الجديدة تذهب إلى R2"
                            false -> "غير مربوطة بعد — الملفات تبقى في SQLite حتى إنشاء الحاوية"
                            null -> "اضغط «فحص R2» لمعرفة الحالة"
                        },
                        fontSize = 14.sp
                    )
                    if (status.lastError.isNotBlank()) {
                        Text("آخر خطأ: ${status.lastError}", fontSize = 14.sp)
                    }
                }
            }
            if (error.isNotBlank()) {
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(error, modifier = Modifier.padding(14.dp), fontSize = 15.sp)
                }
            }
            if (note.isNotBlank()) Text(note, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Gap(6)
            SectionTitle("1) إنشاء مرآة Turso من هاتفك (مجاني، بلا بطاقة)")
            Text(
                "أ) افتح turso.tech وسجّل بحسابك.\n" +
                    "ب) أنشئ قاعدة بيانات باسم abd-support واختر منطقة أوروبية قريبة.\n" +
                    "ج) من صفحة القاعدة انسخ رابطها (يبدأ libsql:// أو https://).\n" +
                    "د) أنشئ توكن لقاعدة البيانات نفسها (Database token) وانسخه.\n" +
                    "هـ) الصق الرابط والتوكن هنا فقط داخل التطبيق، ثم «حفظ واختبار».",
                fontSize = 14.sp
            )
            Field("رابط قاعدة Turso", urlField, { urlField = it })
            OutlinedTextField(
                value = tokenField,
                onValueChange = { tokenField = it },
                label = {
                    Text(if (hasToken) "توكن Turso (محفوظ مشفرًا — الصق جديدًا للاستبدال)"
                    else "توكن قاعدة Turso")
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            )
            Row {
                Button(
                    enabled = !busy,
                    onClick = {
                        val cleanUrl = TursoClient.normalizeUrl(urlField)
                        if (tokenField.isNotBlank()) {
                            SecureStore.saveSecret(ctx, "turso-token", tokenField.trim())
                            tokenField = ""
                        }
                        update(data.copy(settings = data.settings.copy(
                            tursoUrl = cleanUrl, supportEnabled = true
                        )))
                        run("اختبار Turso") {
                            TursoClient.test(cleanUrl, SecureStore.secret(ctx, "turso-token"))
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("حفظ واختبار الاتصال") }
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        run("المزامنة") {
                            "تمت المزامنة ✅ " + SupportEngine.syncMirror(ctx, Store.load(ctx))
                        }
                    },
                    modifier = Modifier.weight(1f).padding(start = 8.dp)
                ) { Text("🔄 زامِن الآن") }
            }
            Gap(6)
            SectionTitle("2) ملفات R2 في حساب Cloudflare نفسه")
            Text(
                "أ) افتح لوحة Cloudflare من هاتفك ← R2 Object Storage.\n" +
                    "ب) أنشئ حاوية باسم abd-bot-files بالضبط.\n" +
                    "ج) إن طلبت اللوحة وسيلة دفع للتفعيل فتوقف ولا تضف بطاقة؛ " +
                    "الملفات تبقى في SQLite وتعمل كالمعتاد، وأخبر عمر.\n" +
                    "د) بعد إنشاء الحاوية أخبر عمر ليفعّل الربط بدفعة واحدة (النشر " +
                    "يفشل إن فُعّل قبل وجود الحاوية)، ثم اضغط «فحص R2»؛ " +
                    "الملفات الجديدة تنتقل إلى R2 والقديمة تبقى تعمل.",
                fontSize = 14.sp
            )
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    run("فحص R2") {
                        val bound = SupportEngine.r2Bound(ctx, Store.load(ctx))
                        r2 = bound
                        when (bound) {
                            true -> "R2 مربوطة في المحرك ✅"
                            false -> "R2 غير مربوطة بعد: أنشئ حاوية abd-bot-files ثم أعد الفحص"
                            null -> "تعذر الوصول للمحرك الأساسي للفحص"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("فحص R2 في المحرك") }
            Gap(6)
            SectionTitle("3) وضع القراءة الاحتياطي وطابور الرسائل")
            Text(
                "عند خطأ 503 أو استنفاد الحصة اقرأ من المرآة هنا، واكتب رسالتك " +
                    "في الطابور؛ عند عودة الأساسي أرسلها بضغطة بلا تكرار.",
                fontSize = 14.sp
            )
            Row {
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true; error = ""
                        scope.launch(Dispatchers.IO) {
                            try {
                                val m = SupportEngine.readMirror(ctx, Store.load(ctx))
                                SupportStore.setFallback(ctx, true)
                                withContext(Dispatchers.Main) {
                                    mirror = m; busy = false
                                    status = SupportStore.status(ctx)
                                    if (queueRoom.isBlank()) {
                                        queueRoom = m.rooms.firstOrNull {
                                            it.id.startsWith("hosted:")
                                        }?.id?.removePrefix("hosted:") ?: ""
                                    }
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) {
                                    busy = false; error = "قراءة المرآة: ${e.message}"
                                }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("📖 اقرأ من المرآة") }
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        run("تفريغ الطابور") {
                            SupportEngine.flushQueue(ctx, Store.load(ctx))
                        }
                    },
                    modifier = Modifier.weight(1f).padding(start = 8.dp)
                ) { Text("📤 أرسل الطابور للأساسي") }
            }
            mirror?.let { m ->
                Gap(6)
                Text(
                    "من المرآة: ${m.rooms.size} غرفة • ${m.messages.size} رسالة • " +
                        "${m.tasks.size} مهمة • ${m.memory.size} ذاكرة",
                    fontWeight = FontWeight.Bold, fontSize = 15.sp
                )
                m.rooms.take(20).forEach { r ->
                    Text("💬 ${r.name}", fontSize = 14.sp)
                }
            }
            Gap(6)
            Field("معرف الغرفة المستضافة للطابور", queueRoom, { queueRoom = it })
            Field("رسالة تحفظ في الطابور", queueText, { queueText = it }, singleLine = false)
            Button(
                enabled = queueRoom.isNotBlank() && queueText.isNotBlank(),
                onClick = {
                    SupportStore.enqueue(ctx, queueRoom.trim(), "", queueText.trim())
                    queueText = ""
                    status = SupportStore.status(ctx)
                    showNotice("حُفظت الرسالة في طابور الهاتف")
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("حفظ في الطابور") }
            if (busy) Text("جارٍ العمل…", fontSize = 14.sp)
        }
        mirror?.let { m ->
            item { SectionTitle("آخر رسائل المرآة") }
            items(m.messages.takeLast(50).reversed()) { msg ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "${msg.fromName} • ${fmtSupportWhen(msg.created)}",
                            fontSize = 13.sp, fontWeight = FontWeight.Bold
                        )
                        Text(msg.text.take(600), fontSize = 15.sp)
                    }
                }
            }
            if (m.tasks.isNotEmpty()) {
                item { SectionTitle("مهام المرآة") }
                items(m.tasks.take(30)) { t -> Text("✅ $t", fontSize = 14.sp) }
            }
            if (m.memory.isNotEmpty()) {
                item { SectionTitle("ذاكرة المرآة") }
                items(m.memory.take(30)) { t -> Text("🧠 $t", fontSize = 14.sp) }
            }
        }
    }
}
