package com.abd.musehub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

// ---------- النماذج ----------

internal data class Account(
    val id: String,
    val name: String,
    val emailLabel: String = "",
    val role: String = "منفذ",
    val group: String = "عام",
    val colorHex: String = "#0E7C66",
    val notes: String = "",
    val status: String = "جاهز",
    val lastOpened: Long = 0L
)

internal data class TaskItem(
    val id: String,
    val title: String,
    val goal: String = "",
    val priority: String = "متوسطة",
    val due: String = "",
    val status: String = "قيد الانتظار",
    val accountId: String = "",
    val dependsOnId: String = "",
    val checklist: List<String> = emptyList(),
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

internal data class RoomMember(val accountId: String, val role: String)

internal data class Room(
    val id: String,
    val name: String,
    val goal: String = "",
    val members: List<RoomMember> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

internal data class QueueItem(
    val id: String,
    val roomId: String,
    val accountId: String,
    val role: String,
    val prompt: String,
    val status: String = "بانتظار الإرسال",
    val createdAt: Long = System.currentTimeMillis()
)

internal data class PromptTemplate(
    val id: String,
    val title: String,
    val category: String = "عام",
    val body: String,
    val builtin: Boolean = false
)

internal data class ResultItem(
    val id: String,
    val title: String,
    val body: String,
    val taskId: String = "",
    val accountId: String = "",
    val rating: Int = 0,
    val tags: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

internal data class Settings(
    val darkMode: Boolean? = null,
    val maxActiveSessions: Int = 3,
    val secureScreen: Boolean = false,
    val pinHash: String = ""
)

internal data class AppData(
    val accounts: List<Account> = emptyList(),
    val tasks: List<TaskItem> = emptyList(),
    val rooms: List<Room> = emptyList(),
    val queue: List<QueueItem> = emptyList(),
    val templates: List<PromptTemplate> = emptyList(),
    val results: List<ResultItem> = emptyList(),
    val mergeNote: String = "",
    val settings: Settings = Settings()
)

internal val ROLES = listOf("مخطط", "باحث", "منفذ", "مراجع", "وسائط", "مخصص")
internal val ACCOUNT_STATUSES = listOf("جاهز", "مشغول", "يحتاج تسجيل دخول", "موقوف مؤقتًا")
internal val TASK_STATUSES = listOf("قيد الانتظار", "جارية", "بانتظار نتيجة", "منجزة", "مؤجلة")
internal val PRIORITIES = listOf("عالية", "متوسطة", "منخفضة")
internal val QUEUE_STATUSES = listOf("بانتظار الإرسال", "أُرسل", "تم", "تخطي")
internal val ACCOUNT_COLORS = listOf("#0E7C66", "#1565C0", "#6A1B9A", "#C62828", "#EF6C00", "#2E7D32", "#00838F", "#5D4037")

internal fun newId(): String = System.currentTimeMillis().toString(36) + "-" + (1000..9999).random().toString()

internal fun sha256(text: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(("musehub-pin:" + text).toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
}

internal fun builtinTemplates(): List<PromptTemplate> = listOf(
    PromptTemplate(
        id = "builtin-app",
        title = "تطوير تطبيق أندرويد",
        category = "تطوير",
        body = "أنت مهندس أندرويد خبير. الهدف: {الهدف}\nالسياق: {السياق}\nالمطلوب: خطة تنفيذ عملية خطوة بخطوة، ثم الكود أو التعديلات اللازمة، مع ذكر المخاطر وكيف نتحقق من النجاح على الهاتف.\nالمخرجات: {المخرجات}\nلا تخترع واجهات برمجية غير موجودة؛ إن لم تكن متأكدًا من API فقل ذلك واقترح التحقق منها.",
        builtin = true
    ),
    PromptTemplate(
        id = "builtin-research",
        title = "بحث وتحقق من ادعاء",
        category = "بحث",
        body = "ابحث وتحقق بعمق من: {الهدف}\nالسياق: {السياق}\nافصل بين: ما هو مثبت بمصادر، وما هو ادعاء تسويقي، وما لم يمكن التحقق منه. اذكر المصادر وتواريخها، ولا تعتمد على منشور واحد.\nالمخرجات: {المخرجات}",
        builtin = true
    ),
    PromptTemplate(
        id = "builtin-reel",
        title = "ريل عربي قصير",
        category = "محتوى",
        body = "اكتب سكربت ريل عربي باللهجة الشامية مدته 20-30 ثانية عن: {الهدف}\nالسياق: {السياق}\nالمطلوب: خطاف قوي في أول 3 ثوانٍ، فكرة واحدة فقط، مثال عملي، وخاتمة بسؤال للمتابعين. أضف نص الكابشن المقترح والهاشتاغات.\nالمخرجات: {المخرجات}",
        builtin = true
    ),
    PromptTemplate(
        id = "builtin-review",
        title = "مراجعة نقدية صريحة",
        category = "مراجعة",
        body = "راجع العمل التالي نقديًا وبصراحة، دون مجاملة: {الهدف}\nالسياق: {السياق}\nاذكر: أقوى 3 نقاط، أخطر 3 مشاكل مرتبة بالأثر، وما الذي يجب إصلاحه أولًا قبل أي شيء آخر، مع نسخة محسنة من أضعف جزء.\nالمخرجات: {المخرجات}",
        builtin = true
    ),
    PromptTemplate(
        id = "builtin-fiverr",
        title = "عرض Fiverr احترافي",
        category = "عمل حر",
        body = "اكتب عرض خدمة Fiverr احترافيًا بالإنجليزية عن: {الهدف}\nالسياق: {السياق}\nالمطلوب: عنوان واضح، وصف يركز على فائدة العميل، 3 باقات بأسعار ومدد، أسئلة شائعة، دون وعود مبالغ فيها.\nالمخرجات: {المخرجات}",
        builtin = true
    ),
    PromptTemplate(
        id = "builtin-summary",
        title = "تلخيص تنفيذي واتخاذ قرار",
        category = "إدارة",
        body = "لخص الموضوع التالي تلخيصًا تنفيذيًا: {الهدف}\nالسياق: {السياق}\nالمطلوب: الخلاصة في 3 أسطر، أهم الحقائق، الخيارات المتاحة مع مزايا وعيوب كل خيار، وتوصية واحدة مبررة والخطوة التالية مباشرة.\nالمخرجات: {المخرجات}",
        builtin = true
    )
)

internal fun rolePrompt(role: String, roomName: String, goal: String): String {
    val roleInstruction = when (role) {
        "مخطط" -> "دورك مخطط: حوّل الهدف إلى خطة عملية مرتبة بالخطوات والأولويات، واذكر ما يحتاجه كل دور آخر من مدخلات."
        "باحث" -> "دورك باحث: اجمع الحقائق والمصادر ذات الصلة، وتحقق من الادعاءات، وافصل المثبت عن غير المؤكد."
        "منفذ" -> "دورك منفذ: نفّذ المطلوب مباشرة وأنتج المخرجات النهائية جاهزة للاستخدام، مع شرح موجز لما فعلته."
        "مراجع" -> "دورك مراجع نقدي: افحص النتائج والخطة بحثًا عن الأخطاء والمخاطر والثغرات، واقترح إصلاحات محددة مرتبة بالأثر."
        "وسائط" -> "دورك وسائط: أنتج أو صِف بدقة الصور/الفيديو/الصوت المطلوب، مع نصوص بديلة وكابشنات جاهزة للنشر."
        else -> "دورك مخصص: ساهم بأفضل ما تستطيع لتحقيق الهدف، واذكر حدود ما تستطيع فعله بصراحة."
    }
    return "أنت عضو في غرفة عمل «$roomName» ضمن منظومة إنتاجية.\n$roleInstruction\nالهدف المشترك: $goal\nالتزم بدورك فقط، واختم ردك بسطر «الخلاصة:» ثم أهم نتيجة، وسطر «التالي:» ثم الخطوة المقترحة التالية."
}

internal fun fillTemplate(body: String, goal: String, context: String, outputs: String): String =
    body.replace("{الهدف}", goal.ifBlank { "—" })
        .replace("{السياق}", context.ifBlank { "—" })
        .replace("{المخرجات}", outputs.ifBlank { "—" })

// ---------- الحفظ المحلي JSON ----------

internal object Store {
    private fun file(ctx: Context): File = File(ctx.filesDir, "hub-data.json")

    fun load(ctx: Context): AppData {
        val f = file(ctx)
        if (!f.exists()) {
            val fresh = AppData(templates = builtinTemplates())
            save(ctx, fresh)
            return fresh
        }
        return try {
            fromJson(JSONObject(f.readText(Charsets.UTF_8)))
        } catch (e: Exception) {
            AppData(templates = builtinTemplates())
        }
    }

    fun save(ctx: Context, data: AppData) {
        try {
            file(ctx).writeText(toJson(data).toString(), Charsets.UTF_8)
        } catch (e: Exception) {
            // الحفظ المحلي فشل؛ تبقى البيانات في الذاكرة لهذه الجلسة
        }
    }

    fun exportJson(data: AppData): String = toJson(data, includePin = false).toString(2)

    fun importJson(text: String): AppData? = try {
        fromJson(JSONObject(text))
    } catch (e: Exception) {
        null
    }

    private fun toJson(d: AppData, includePin: Boolean = true): JSONObject {
        val o = JSONObject()
        o.put("version", 1)
        o.put("note", "بيانات وصفية فقط — لا كوكيز ولا جلسات ولا كلمات مرور")
        o.put("accounts", JSONArray().apply {
            d.accounts.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id); put("name", a.name); put("emailLabel", a.emailLabel)
                    put("role", a.role); put("group", a.group); put("colorHex", a.colorHex)
                    put("notes", a.notes); put("status", a.status); put("lastOpened", a.lastOpened)
                })
            }
        })
        o.put("tasks", JSONArray().apply {
            d.tasks.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id); put("title", t.title); put("goal", t.goal)
                    put("priority", t.priority); put("due", t.due); put("status", t.status)
                    put("accountId", t.accountId); put("dependsOnId", t.dependsOnId)
                    put("checklist", JSONArray(t.checklist)); put("notes", t.notes)
                    put("createdAt", t.createdAt)
                })
            }
        })
        o.put("rooms", JSONArray().apply {
            d.rooms.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("name", r.name); put("goal", r.goal)
                    put("createdAt", r.createdAt)
                    put("members", JSONArray().apply {
                        r.members.forEach { m ->
                            put(JSONObject().apply { put("accountId", m.accountId); put("role", m.role) })
                        }
                    })
                })
            }
        })
        o.put("queue", JSONArray().apply {
            d.queue.forEach { q ->
                put(JSONObject().apply {
                    put("id", q.id); put("roomId", q.roomId); put("accountId", q.accountId)
                    put("role", q.role); put("prompt", q.prompt); put("status", q.status)
                    put("createdAt", q.createdAt)
                })
            }
        })
        o.put("templates", JSONArray().apply {
            d.templates.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id); put("title", t.title); put("category", t.category)
                    put("body", t.body); put("builtin", t.builtin)
                })
            }
        })
        o.put("results", JSONArray().apply {
            d.results.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("title", r.title); put("body", r.body)
                    put("taskId", r.taskId); put("accountId", r.accountId)
                    put("rating", r.rating); put("tags", r.tags); put("createdAt", r.createdAt)
                })
            }
        })
        o.put("mergeNote", d.mergeNote)
        o.put("settings", JSONObject().apply {
            put("darkMode", d.settings.darkMode?.toString() ?: "system")
            put("maxActiveSessions", d.settings.maxActiveSessions)
            put("secureScreen", d.settings.secureScreen)
            if (includePin) put("pinHash", d.settings.pinHash)
        })
        return o
    }

    private fun fromJson(o: JSONObject): AppData {
        fun arr(key: String): JSONArray = o.optJSONArray(key) ?: JSONArray()
        val accounts = mutableListOf<Account>()
        val aa = arr("accounts")
        for (i in 0 until aa.length()) {
            val a = aa.getJSONObject(i)
            accounts += Account(
                id = a.optString("id", newId()), name = a.optString("name"),
                emailLabel = a.optString("emailLabel"), role = a.optString("role", "منفذ"),
                group = a.optString("group", "عام"), colorHex = a.optString("colorHex", "#0E7C66"),
                notes = a.optString("notes"), status = a.optString("status", "جاهز"),
                lastOpened = a.optLong("lastOpened", 0L)
            )
        }
        val tasks = mutableListOf<TaskItem>()
        val ta = arr("tasks")
        for (i in 0 until ta.length()) {
            val t = ta.getJSONObject(i)
            val cl = mutableListOf<String>()
            val cla = t.optJSONArray("checklist") ?: JSONArray()
            for (j in 0 until cla.length()) cl += cla.optString(j)
            tasks += TaskItem(
                id = t.optString("id", newId()), title = t.optString("title"),
                goal = t.optString("goal"), priority = t.optString("priority", "متوسطة"),
                due = t.optString("due"), status = t.optString("status", "قيد الانتظار"),
                accountId = t.optString("accountId"), dependsOnId = t.optString("dependsOnId"),
                checklist = cl, notes = t.optString("notes"), createdAt = t.optLong("createdAt", 0L)
            )
        }
        val rooms = mutableListOf<Room>()
        val ra = arr("rooms")
        for (i in 0 until ra.length()) {
            val r = ra.getJSONObject(i)
            val members = mutableListOf<RoomMember>()
            val ma = r.optJSONArray("members") ?: JSONArray()
            for (j in 0 until ma.length()) {
                val m = ma.getJSONObject(j)
                members += RoomMember(m.optString("accountId"), m.optString("role", "منفذ"))
            }
            rooms += Room(
                id = r.optString("id", newId()), name = r.optString("name"),
                goal = r.optString("goal"), members = members, createdAt = r.optLong("createdAt", 0L)
            )
        }
        val queue = mutableListOf<QueueItem>()
        val qa = arr("queue")
        for (i in 0 until qa.length()) {
            val q = qa.getJSONObject(i)
            queue += QueueItem(
                id = q.optString("id", newId()), roomId = q.optString("roomId"),
                accountId = q.optString("accountId"), role = q.optString("role", "منفذ"),
                prompt = q.optString("prompt"), status = q.optString("status", "بانتظار الإرسال"),
                createdAt = q.optLong("createdAt", 0L)
            )
        }
        val templates = mutableListOf<PromptTemplate>()
        val pa = arr("templates")
        for (i in 0 until pa.length()) {
            val t = pa.getJSONObject(i)
            templates += PromptTemplate(
                id = t.optString("id", newId()), title = t.optString("title"),
                category = t.optString("category", "عام"), body = t.optString("body"),
                builtin = t.optBoolean("builtin", false)
            )
        }
        val results = mutableListOf<ResultItem>()
        val sa = arr("results")
        for (i in 0 until sa.length()) {
            val r = sa.getJSONObject(i)
            results += ResultItem(
                id = r.optString("id", newId()), title = r.optString("title"),
                body = r.optString("body"), taskId = r.optString("taskId"),
                accountId = r.optString("accountId"), rating = r.optInt("rating", 0),
                tags = r.optString("tags"), createdAt = r.optLong("createdAt", 0L)
            )
        }
        val so = o.optJSONObject("settings") ?: JSONObject()
        val darkRaw = so.optString("darkMode", "system")
        val settings = Settings(
            darkMode = when (darkRaw) { "true" -> true; "false" -> false; else -> null },
            maxActiveSessions = so.optInt("maxActiveSessions", 3).coerceIn(1, 10),
            secureScreen = so.optBoolean("secureScreen", false),
            pinHash = so.optString("pinHash", "")
        )
        return AppData(
            accounts = accounts, tasks = tasks, rooms = rooms, queue = queue,
            templates = if (templates.isEmpty()) builtinTemplates() else templates,
            results = results, mergeNote = o.optString("mergeNote"), settings = settings
        )
    }
}
