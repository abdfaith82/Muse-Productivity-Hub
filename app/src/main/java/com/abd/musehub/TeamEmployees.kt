package com.abd.musehub

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import java.io.File

// ---------- فريق الموظفين والمهام المرقمة (v3.30) ----------
// أفكار آمنة من دراسة Muse4AI منفذة من الصفر داخل منظومة عبد:
// ملف موظف قابل للنقل + أكواد مهام + طابور/دفعات + مكتبة نتائج + لقطات.
// حدود صريحة: لا أتمتة جلسات ويب أبدًا — حساب Muse الويب يدوي (أمر جاهز
// ينسخه عبد ويرسله بنفسه)، والتنفيذ التلقائي لبوتات API بمفاتيح عبد فقط.
// التصدير/اللقطات: هوية وذاكرة ومهارات ومهام ونتائج فقط — بلا مفاتيح
// ولا توكنات ولا جلسات ولا كلمات مرور.

internal data class Employee(
    val id: String,
    val handle: String,
    val name: String,
    val role: String = "منفذ",
    val department: String = "عام",
    val identity: String = "",
    val tone: String = "",
    val memory: String = "",
    val skills: String = "",
    val linkKind: String = "none", // api / manual / none
    val botId: String = "",
    val botLabel: String = "", // v3.31: اسم البوت الظاهر (@username) — وحده يدخل التصدير
    val botType: String = "", // v3.31: محلي API / مستضاف
    val accountId: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

internal data class TeamTask(
    val id: String,
    val code: String,
    val title: String,
    val brief: String = "",
    val employeeId: String = "",
    val priority: String = "متوسطة",
    val status: String = "queued", // queued/running/done/failed/manual/cancelled
    val dependsOnId: String = "",
    val result: String = "",
    val error: String = "",
    val followUps: String = "",
    val filesMeta: String = "",
    val attempts: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val startedAt: Long = 0L,
    val doneAt: Long = 0L
)

internal data class TeamSnapshot(
    val id: String,
    val label: String,
    val createdAt: Long = System.currentTimeMillis(),
    val payload: String = ""
)

internal data class TeamTaskTemplate(val name: String, val brief: String)

internal data class TeamData(
    val employees: List<Employee> = emptyList(),
    val tasks: List<TeamTask> = emptyList(),
    val snapshots: List<TeamSnapshot> = emptyList(),
    val customTemplates: List<TeamTaskTemplate> = emptyList(),
    val nextCode: Int = 1,
    val lastBackupAt: Long = 0L
)

internal fun teamStatusAr(status: String): String = when (status) {
    "queued" -> "بالانتظار"
    "running" -> "قيد التنفيذ"
    "done" -> "منجزة"
    "failed" -> "فشلت"
    "manual" -> "يدوية بانتظار عبد"
    "cancelled" -> "ملغاة"
    else -> status
}

internal object TeamStore {
    private fun file(ctx: Context): File = File(ctx.filesDir, "team-employees.json")

    fun load(ctx: Context): TeamData {
        val f = file(ctx)
        if (!f.exists()) return TeamData()
        return try {
            teamFromJson(JSONObject(f.readText(Charsets.UTF_8)))
        } catch (e: Exception) {
            try {
                f.copyTo(File(ctx.filesDir, "team-employees-corrupt-${System.currentTimeMillis()}.json"), false)
            } catch (ignored: Exception) { }
            TeamData()
        }
    }

    fun save(ctx: Context, data: TeamData) {
        try {
            val tmp = File(ctx.filesDir, "team-employees.json.tmp")
            tmp.writeText(teamToJson(data, includeSnapshots = true).toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file(ctx))) {
                file(ctx).writeText(teamToJson(data, includeSnapshots = true).toString(), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (e: Exception) { }
    }
}

internal fun employeeToJson(e: Employee, forExport: Boolean = false): JSONObject = JSONObject().apply {
    put("id", e.id); put("handle", e.handle); put("name", e.name)
    put("role", e.role); put("department", e.department)
    put("identity", e.identity); put("tone", e.tone)
    put("memory", e.memory); put("skills", e.skills)
    put("linkKind", e.linkKind)
    // v3.31: التصدير يحمل اسم البوت ونوعه فقط — لا معرفات داخلية ولا أسرار
    if (!forExport) { put("botId", e.botId); put("accountId", e.accountId) }
    put("botLabel", e.botLabel); put("botType", e.botType)
    put("createdAt", e.createdAt); put("updatedAt", e.updatedAt)
}

internal fun employeeFromJson(o: JSONObject): Employee = Employee(
    id = o.optString("id").ifBlank { newId() },
    handle = o.optString("handle"), name = o.optString("name"),
    role = o.optString("role", "منفذ"), department = o.optString("department", "عام"),
    identity = o.optString("identity"), tone = o.optString("tone"),
    memory = o.optString("memory"), skills = o.optString("skills"),
    linkKind = o.optString("linkKind", "none"),
    botId = o.optString("botId"), accountId = o.optString("accountId"),
    botLabel = o.optString("botLabel"), botType = o.optString("botType"),
    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
)

internal fun teamTaskToJson(t: TeamTask): JSONObject = JSONObject().apply {
    put("id", t.id); put("code", t.code); put("title", t.title); put("brief", t.brief)
    put("employeeId", t.employeeId); put("priority", t.priority); put("status", t.status)
    put("dependsOnId", t.dependsOnId); put("result", t.result); put("error", t.error)
    put("followUps", t.followUps); put("filesMeta", t.filesMeta); put("attempts", t.attempts)
    put("createdAt", t.createdAt); put("startedAt", t.startedAt); put("doneAt", t.doneAt)
}

internal fun teamTaskFromJson(o: JSONObject): TeamTask = TeamTask(
    id = o.optString("id").ifBlank { newId() },
    code = o.optString("code"), title = o.optString("title"), brief = o.optString("brief"),
    employeeId = o.optString("employeeId"), priority = o.optString("priority", "متوسطة"),
    status = o.optString("status", "queued"), dependsOnId = o.optString("dependsOnId"),
    result = o.optString("result"), error = o.optString("error"),
    followUps = o.optString("followUps"), filesMeta = o.optString("filesMeta"),
    attempts = o.optInt("attempts"), createdAt = o.optLong("createdAt", System.currentTimeMillis()),
    startedAt = o.optLong("startedAt"), doneAt = o.optLong("doneAt")
)

internal fun teamToJson(d: TeamData, includeSnapshots: Boolean, forExport: Boolean = false): JSONObject = JSONObject().apply {
    put("kind", "abd-team-employees-v1")
    put("note", "هوية وذاكرة ومهارات ومهام ونتائج فقط — بلا مفاتيح ولا جلسات ولا أسرار")
    put("employees", JSONArray().apply { d.employees.forEach { put(employeeToJson(it, forExport)) } })
    put("tasks", JSONArray().apply { d.tasks.forEach { put(teamTaskToJson(it)) } })
    put("customTemplates", JSONArray().apply {
        d.customTemplates.forEach { put(JSONObject().apply { put("name", it.name); put("brief", it.brief) }) }
    })
    put("nextCode", d.nextCode); put("lastBackupAt", d.lastBackupAt)
    if (includeSnapshots) put("snapshots", JSONArray().apply {
        d.snapshots.forEach {
            put(JSONObject().apply {
                put("id", it.id); put("label", it.label)
                put("createdAt", it.createdAt); put("payload", it.payload)
            })
        }
    })
}

internal fun teamFromJson(o: JSONObject): TeamData {
    fun arr(key: String): JSONArray = o.optJSONArray(key) ?: JSONArray()
    val emps = (0 until arr("employees").length()).map { employeeFromJson(arr("employees").getJSONObject(it)) }
    val tasks = (0 until arr("tasks").length()).map { teamTaskFromJson(arr("tasks").getJSONObject(it)) }
    val snaps = (0 until arr("snapshots").length()).map {
        val s = arr("snapshots").getJSONObject(it)
        TeamSnapshot(s.optString("id").ifBlank { newId() }, s.optString("label"),
            s.optLong("createdAt", System.currentTimeMillis()), s.optString("payload"))
    }
    val tmpls = (0 until arr("customTemplates").length()).map {
        val s = arr("customTemplates").getJSONObject(it)
        TeamTaskTemplate(s.optString("name"), s.optString("brief"))
    }
    return TeamData(emps, tasks, snaps, tmpls,
        o.optInt("nextCode", tasks.size + 1), o.optLong("lastBackupAt"))
}

/** قوالب فرق جاهزة بضغطة: موظفون بلا ربط، يربطهم عبد ببوت API أو حساب يدوي. */
internal fun teamTemplateEmployees(teamName: String): List<Employee> {
    fun emp(handle: String, name: String, role: String, dept: String, skills: String, identity: String) =
        Employee(id = newId() + handle, handle = handle, name = name, role = role,
            department = dept, skills = skills, identity = identity,
            tone = "عربي واضح ومباشر، بلا مجاملة زائدة")
    return when (teamName) {
        "Arab AI Lab" -> listOf(
            emp("@scriptwriter", "كاتب سيناريو", "منفذ", "Arab AI Lab",
                "ريلز, سكربت, لهجة شامية, خطاف, كابشن",
                "تكتب سكربتات ريلز عربية قصيرة باللهجة الشامية: خطاف قوي، فكرة واحدة، مثال عملي، خاتمة بسؤال."),
            emp("@researcher", "باحث", "باحث", "Arab AI Lab",
                "بحث, تحقق, مصادر, أدوات ذكاء اصطناعي",
                "تبحث وتتحقق من الأدوات والادعاءات، وتفصل المثبت بمصادر عن التسويقي."),
            emp("@editor", "محرر", "مراجع", "Arab AI Lab",
                "تحرير, مراجعة, اختصار, عناوين",
                "تراجع النصوص نقديًا وتختصرها دون إضعاف المعنى، وتقترح عنوانًا أقوى.")
        )
        "تسويق" -> listOf(
            emp("@strategist", "استراتيجي", "مخطط", "تسويق", "استراتيجية, جمهور, خطة محتوى",
                "تضع خطة تسويق عملية قابلة للقياس لمنتج صغير بميزانية محدودة."),
            emp("@social_writer", "كاتب سوشيال", "منفذ", "تسويق", "منشورات, إعلانات, كابشن, هاشتاغ",
                "تكتب منشورات وإعلانات قصيرة مقنعة دون وعود مبالغ فيها."),
            emp("@seo", "خبير SEO", "باحث", "تسويق", "seo, كلمات مفتاحية, عناوين",
                "تقترح كلمات مفتاحية وعناوين بحث واقعية مع سبب كل اختيار.")
        )
        "بحث" -> listOf(
            emp("@analyst", "محلل", "باحث", "بحث", "تحليل, مقارنة, أرقام, قرار",
                "تحلل الخيارات بالأرقام والمقارنة، وتنتهي بتوصية واحدة مبررة."),
            emp("@factchecker", "مدقق حقائق", "مراجع", "بحث", "تحقق, مصادر, ادعاءات",
                "تفحص كل ادعاء: مثبت أم تسويقي أم غير مؤكد، مع المصدر والتاريخ."),
            emp("@summarizer", "ملخص", "منفذ", "بحث", "تلخيص, نقاط, قرار تنفيذي",
                "تلخص أي موضوع في نقاط تنفيذية قصيرة وخطوة تالية واحدة.")
        )
        else -> listOf(
            emp("@architect", "مهندس معماري", "مخطط", "هندسة", "أندرويد, معمارية, خطة, مخاطر",
                "تصمم حلول أندرويد عملية من الهاتف فقط، مع المخاطر وطريقة التحقق."),
            emp("@coder", "مبرمج", "منفذ", "هندسة", "kotlin, compose, كود, إصلاح أخطاء",
                "تكتب كود Kotlin/Compose نظيفًا وتشرح التعديل باختصار."),
            emp("@qa", "مراجع جودة", "مراجع", "هندسة", "اختبار, مراجعة كود, حالات طرفية",
                "تراجع الكود بحثًا عن الأخطاء والحالات الطرفية قبل البناء.")
        )
    }
}

internal val TEAM_TASK_TEMPLATES = listOf(
    TeamTaskTemplate("ريل شامي جديد", "اكتب سكربت ريل باللهجة الشامية 20-30 ثانية عن: \nخطاف قوي، فكرة واحدة، مثال عملي، خاتمة بسؤال، ثم كابشن وهاشتاغات."),
    TeamTaskTemplate("بحث وتحقق", "ابحث وتحقق بعمق من: \nافصل المثبت بمصادر عن الادعاء التسويقي عن غير المؤكد، واذكر المصادر وتواريخها."),
    TeamTaskTemplate("مراجعة نقدية", "راجع العمل التالي نقديًا بلا مجاملة: \nأقوى 3 نقاط، أخطر 3 مشاكل مرتبة بالأثر، وما يُصلح أولًا."),
    TeamTaskTemplate("عرض Fiverr", "اكتب عرض خدمة Fiverr بالإنجليزية عن: \nعنوان، وصف بفائدة العميل، 3 باقات، أسئلة شائعة، بلا وعود مبالغ فيها."),
    TeamTaskTemplate("خطة تنفيذ", "حوّل الهدف التالي إلى خطة تنفيذ خطوة بخطوة من الهاتف فقط: \nمع المخاطر وطريقة التحقق من كل خطوة.")
)

/** اقتراح إسناد ذكي: تطابق كلمات المهمة مع مهارات الموظف ودوره وقسمه. اقتراح فقط. */
internal fun suggestEmployee(brief: String, employees: List<Employee>): Employee? {
    if (employees.isEmpty() || brief.isBlank()) return null
    val words = brief.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
    var best: Employee? = null
    var bestScore = 0
    for (e in employees) {
        val hay = (e.skills + " " + e.role + " " + e.department + " " + e.identity).lowercase()
        var score = 0
        for (w in words) if (hay.contains(w)) score++
        if (score > bestScore) { bestScore = score; best = e }
    }
    return if (bestScore > 0) best else null
}

internal fun employeeSystemPrompt(e: Employee, memoryBrief: String): String = buildString {
    append("أنت ${e.name} (${e.handle})، موظف في فريق عبد، دورك: ${e.role}، قسمك: ${e.department}.\n")
    if (e.identity.isNotBlank()) append("هويتك ومهمتك: ${e.identity}\n")
    if (e.tone.isNotBlank()) append("أسلوبك: ${e.tone}\n")
    if (e.skills.isNotBlank()) append("مهاراتك: ${e.skills}\n")
    if (e.memory.isNotBlank()) append("ما تتذكره من عملك السابق: ${e.memory}\n")
    if (memoryBrief.isNotBlank()) append("حقائق وافق عليها عبد: $memoryBrief\n")
    append("نفّذ المهمة مباشرة وأنتج النتيجة جاهزة للاستخدام. لا تخترع حقائق؛ إن لم تتأكد فقل ذلك. اختم بسطر «الخلاصة:» ثم أهم نتيجة.")
}

internal fun manualTaskPrompt(e: Employee?, t: TeamTask, depResult: String): String = buildString {
    if (e != null) append(employeeSystemPrompt(e, "") + "\n\n")
    append("المهمة ${t.code}: ${t.title}\n")
    if (t.brief.isNotBlank()) append("${t.brief}\n")
    if (depResult.isNotBlank()) append("\nنتيجة المهمة السابقة التي تعتمد عليها:\n$depResult\n")
    if (t.followUps.isNotBlank()) append("\nمتابعات عبد:\n${t.followUps}\n")
}

internal fun extractUrlsMeta(text: String): String =
    Regex("https?://\\S+").findAll(text).map { it.value.trimEnd('.', ',', ')') }
        .distinct().take(20).joinToString("\n")

/** v3.31: شارة حالة الربط الظاهرة دائمًا على بطاقة الموظف. */
internal fun employeeLinkBadge(e: Employee, data: AppData): String = when (e.linkKind) {
    "api" -> {
        val bot = data.bots.firstOrNull { it.id == e.botId && it.kind == "api" }
        if (bot != null) "🔗 مربوط بـ: @${bot.username}" +
            (if (e.botType.isNotBlank()) " (${e.botType})" else "") +
            (if (bot.paused) " • ⏸️ موقوف مؤقتاً — مهامه بالانتظار حتى الإرجاع" else "")
        else "⚠️ غير مربوط — البوت السابق غير موجود، اضغط «🔗 ربط بالبوت»"
    }
    "manual" -> "✋ يدوي — حساب Muse: " +
        (data.accounts.firstOrNull { it.id == e.accountId }?.name ?: "غير محدد")
    else -> "⚠️ غير مربوط"
}

/** v3.31: إعادة مطابقة الربط بالاسم بعد استيراد/استعادة — بلا أسرار أبدًا. */
internal fun rematchEmployeeLink(e: Employee, data: AppData): Employee {
    if (e.linkKind == "api") {
        val byId = data.bots.firstOrNull { it.id == e.botId && it.kind == "api" }
        if (byId != null) return e.copy(botLabel = "@" + byId.username,
            botType = e.botType.ifBlank { "محلي API" })
        val label = e.botLabel.removePrefix("@").lowercase()
        val byName = data.bots.firstOrNull {
            it.kind == "api" && it.username.lowercase() == label
        } ?: data.hostedLinks.firstOrNull { it.username.lowercase() == label }
            ?.let { link -> data.bots.firstOrNull { it.id == link.localBotId && it.kind == "api" } }
        return if (byName != null) e.copy(botId = byName.id,
            botLabel = e.botLabel.ifBlank { "@" + byName.username },
            botType = e.botType.ifBlank { "محلي API" })
        else e.copy(linkKind = "none", botId = "")
    }
    if (e.linkKind == "manual" && data.accounts.none { it.id == e.accountId }) {
        return e.copy(linkKind = "none", accountId = "")
    }
    return e
}

// ---------- شاشة فريق الموظفين ----------

@Composable
internal fun TeamEmployeesScreen(
    data: AppData,
    openAccount: (Account) -> Unit,
    showNotice: (String) -> Unit,
    goCreateBot: () -> Unit = {},
    goBotSettings: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val teamState = remember { mutableStateOf(TeamStore.load(ctx)) }
    var team by teamState
    val runningState = remember { mutableStateOf(false) }
    var running by runningState
    val cancelState = remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf("الفريق") }
    var query by remember { mutableStateOf("") }
    var showEmpForm by remember { mutableStateOf(false) }
    var editEmp by remember { mutableStateOf<Employee?>(null) }
    var showTaskForm by remember { mutableStateOf(false) }
    var showBatch by remember { mutableStateOf(false) }
    var detailTaskId by remember { mutableStateOf("") }
    var libQuery by remember { mutableStateOf("") }
    var libStatus by remember { mutableStateOf("الكل") }
    var libEmp by remember { mutableStateOf("الكل") }
    var importText by remember { mutableStateOf("") }
    var linkEmpId by remember { mutableStateOf("") }
    var taskPresetEmpId by remember { mutableStateOf("") }

    fun saveTeam(next: TeamData) {
        teamState.value = next
        TeamStore.save(ctx, next)
    }

    fun patchTask(id: String, change: (TeamTask) -> TeamTask) {
        saveTeam(teamState.value.copy(
            tasks = teamState.value.tasks.map { if (it.id == id) change(it) else it }
        ))
    }

    /** v3.31: حفظ ربط موظف ببوت/حساب/فك ربط + تحديث مهامه المنتظرة بصدق. */
    fun applyEmployeeLink(updated: Employee, unlinkOtherIds: List<String> = emptyList()) {
        val cur = teamState.value
        val emps = cur.employees.map { e ->
            when {
                e.id == updated.id -> updated.copy(updatedAt = System.currentTimeMillis())
                e.id in unlinkOtherIds -> e.copy(linkKind = "none", botId = "",
                    botLabel = "", botType = "", updatedAt = System.currentTimeMillis())
                else -> e
            }
        }
        val tasks = cur.tasks.map { t ->
            when {
                t.employeeId == updated.id && updated.linkKind == "api" && t.status == "manual" ->
                    t.copy(status = "queued", error = "")
                t.employeeId == updated.id && updated.linkKind != "api" && t.status == "queued" ->
                    t.copy(status = "manual")
                t.employeeId in unlinkOtherIds && t.status == "queued" ->
                    t.copy(status = "manual")
                else -> t
            }
        }
        saveTeam(cur.copy(employees = emps, tasks = tasks))
        // تشغيل الطابور يطلبه المستدعي بعد الحفظ (ترتيب الدوال المحلية)
    }

    fun newTask(title: String, brief: String, empId: String, priority: String, depId: String): TeamTask {
        val code = "T-" + teamState.value.nextCode.toString().padStart(4, '0')
        val emp = teamState.value.employees.firstOrNull { it.id == empId }
        val manual = emp == null || emp.linkKind != "api"
        return TeamTask(id = newId(), code = code, title = title.trim(), brief = brief.trim(),
            employeeId = empId, priority = priority,
            status = if (manual) "manual" else "queued", dependsOnId = depId)
    }

    suspend fun executeTask(taskId: String) {
        val cur = teamState.value
        val task = cur.tasks.firstOrNull { it.id == taskId } ?: return
        val emp = cur.employees.firstOrNull { it.id == task.employeeId }
        val bot = data.bots.firstOrNull { it.id == emp?.botId }
        if (emp == null || emp.linkKind != "api" || bot == null || bot.kind != "api") {
            patchTask(taskId) { it.copy(status = "manual") }
            return
        }
        if (bot.paused) {
            // v3.34: ما بينادى ولا بيستهلك مفتاحه؛ المهمة تبقى بالانتظار
            patchTask(taskId) {
                it.copy(status = "queued",
                    error = "⏸️ البوت @${bot.username} موقوف مؤقتاً — المهمة بالانتظار حتى إرجاعه.")
            }
            return
        }
        patchTask(taskId) {
            it.copy(status = "running", startedAt = System.currentTimeMillis(),
                attempts = it.attempts + 1, error = "")
        }
        val dep = cur.tasks.firstOrNull { it.id == task.dependsOnId }
        val memoryBrief = data.memoryFacts.filter { it.enabled }
            .take(12).joinToString("؛ ") { it.text }
        val transcript = buildString {
            append("المهمة ${task.code}: ${task.title}\n")
            if (task.brief.isNotBlank()) append(task.brief + "\n")
            if (dep != null && dep.result.isNotBlank()) {
                append("\nنتيجة المهمة السابقة ${dep.code} التي تعتمد عليها:\n${dep.result.take(4000)}\n")
            }
            if (task.followUps.isNotBlank()) append("\nمتابعات عبد:\n${task.followUps}\n")
            if (task.result.isNotBlank()) append("\nنتيجتك السابقة:\n${task.result.take(3000)}\n")
        }
        try {
            val reply = withContext(Dispatchers.IO) {
                ProviderClient.call(ctx, bot, employeeSystemPrompt(emp, memoryBrief), transcript)
            }
            patchTask(taskId) {
                it.copy(status = "done", result = reply.text, error = "",
                    filesMeta = extractUrlsMeta(reply.text), doneAt = System.currentTimeMillis())
            }
        } catch (e: Exception) {
            patchTask(taskId) {
                it.copy(status = "failed",
                    error = e.message ?: "فشل غير معروف — تحقق من مفتاح البوت ونموذجه ثم أعد المحاولة",
                    doneAt = System.currentTimeMillis())
            }
        }
    }

    fun runQueue() {
        if (runningState.value) return
        runningState.value = true
        cancelState.value = false
        scope.launch {
            try {
                while (!cancelState.value) {
                    val cur = teamState.value
                    val prio = mapOf("عالية" to 0, "متوسطة" to 1, "منخفضة" to 2)
                    val next = cur.tasks
                        .filter { it.status == "queued" }
                        .filter { t ->
                            t.dependsOnId.isBlank() ||
                                cur.tasks.firstOrNull { it.id == t.dependsOnId }?.status == "done"
                        }
                        .filter { t ->
                            // v3.34: مهام بوت موقوف ما بتوقف الطابور ولا بتنادى
                            val emp = cur.employees.firstOrNull { it.id == t.employeeId }
                            data.bots.firstOrNull { it.id == emp?.botId }?.paused != true
                        }
                        .sortedWith(compareBy({ prio[it.priority] ?: 1 }, { it.createdAt }))
                        .firstOrNull() ?: break
                    executeTask(next.id)
                }
            } finally {
                runningState.value = false
            }
        }
    }

    val todayStart = System.currentTimeMillis() - (System.currentTimeMillis() % 86400000L)
    val doneToday = team.tasks.count { it.status == "done" && it.doneAt >= todayStart }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("👥 فريق الموظفين والمهام")
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("لوحة الفريق", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        "الموظفون: ${team.employees.size} • بالانتظار: ${team.tasks.count { it.status == "queued" }} • " +
                            "قيد التنفيذ: ${team.tasks.count { it.status == "running" }} • " +
                            "يدوية بانتظارك: ${team.tasks.count { it.status == "manual" }} • " +
                            "أُنجزت اليوم: $doneToday",
                        fontSize = 14.sp
                    )
                    Text(
                        "آخر لقطة نسخ احتياطي: " +
                            if (team.lastBackupAt > 0) fmtDate(team.lastBackupAt) else "لا توجد بعد — أنشئ واحدة من تبويب «قوالب ونسخ»",
                        fontSize = 13.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { showTaskForm = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                            Text("➕ مهمة جديدة")
                        }
                        OutlinedButton(
                            onClick = { editEmp = null; showEmpForm = true },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("➕ موظف جديد") }
                    }
                    if (running) {
                        OutlinedButton(
                            onClick = { cancelState.value = true; showNotice("سيتوقف الطابور بعد المهمة الحالية") },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("⏹ إيقاف الطابور بعد المهمة الحالية") }
                    } else if (team.tasks.any { it.status == "queued" }) {
                        Button(onClick = { runQueue() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("▶ تشغيل طابور مهام بوتات API (واحدة تلو الأخرى)")
                        }
                    }
                }
            }
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("📖 دليل سريع — اقرأه مرة واحدة", fontWeight = FontWeight.Bold)
                    Text(
                        "1) الموظف ملف ثابت: اسم ودور وهوية وذاكرة ومهارات، يبقى حتى لو غيّرت ربطه.\n" +
                            "2) الربط بالبوت: اللوحة ← 👥 فريق الموظفين والمهام ← بطاقة الموظف ← 🔗 ربط بالبوت ← اختر البوت ← اختبار الربط. بوت API يعمل تلقائيًا بمفتاحك، وحساب Muse يدوي: نجهّز الأمر، تنسخه وترسله بنفسك، ثم تلصق النتيجة هنا.\n" +
                            "3) كل مهمة لها كود T-0001 وحالة ونتيجة في مكتبة النتائج.\n" +
                            "حدود صادقة: لا استعمال Muse إضافي، لا أتمتة لحسابات الويب، ولا حاجة لكمبيوتر — كل شيء من هاتفك. " +
                            "التنفيذ التلقائي يستهلك من حدّ مفتاح API نفسه.",
                        fontSize = 13.sp
                    )
                }
            }
            ChipRow(listOf("الفريق", "المهام", "مكتبة النتائج", "قوالب ونسخ"), tab) { tab = it }
            Gap(6)
        }

        if (tab == "الفريق") {
            item {
                Field("ابحث باسم الموظف أو دوره أو مهاراته", query, { query = it })
                if (team.employees.isEmpty()) {
                    EmptyHint("لا موظفين بعد. اضغط «موظف جديد» أو أنشئ فريقًا جاهزًا بضغطة من تبويب «قوالب ونسخ» — Arab AI Lab أو تسويق أو بحث أو هندسة — ثم اربط كل موظف ببوت API أو حساب يدوي.")
                }
            }
            val shown = team.employees.filter {
                query.isBlank() || (it.name + it.handle + it.role + it.department + it.skills)
                    .contains(query.trim(), ignoreCase = true)
            }
            items(shown.groupBy { it.department }.entries.toList()) { (dept, emps) ->
                Text("🏢 $dept", fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    modifier = Modifier.padding(vertical = 6.dp))
                emps.forEach { e ->
                    val linkLabel = employeeLinkBadge(e, data)
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("${e.name}  ${e.handle}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text("${e.role} • $linkLabel", fontSize = 13.sp)
                            if (e.skills.isNotBlank()) Text("المهارات: ${e.skills}", fontSize = 13.sp)
                            if (e.identity.isNotBlank()) Text(e.identity.take(160), fontSize = 13.sp)
                            Button(
                                onClick = { linkEmpId = e.id },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) { Text("🔗 ربط بالبوت") }
                            SmallButtons(
                                "✏️ تعديل" to { editEmp = e; showEmpForm = true },
                                "➕ مهمة له" to { taskPresetEmpId = e.id; showTaskForm = true },
                                "📤 تصدير ملفه" to {
                                    shareText(ctx, "موظف ${e.handle}",
                                        JSONObject().apply {
                                            put("kind", "abd-employee-v1"); put("employee", employeeToJson(e, forExport = true))
                                        }.toString(2))
                                },
                                "🗑 حذف" to {
                                    saveTeam(team.copy(employees = team.employees.filter { it.id != e.id }))
                                    showNotice("حُذف الموظف ${e.handle} — مهامه ونتائجه باقية في المكتبة")
                                }
                            )
                        }
                    }
                }
            }
        }

        if (tab == "المهام") {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { showTaskForm = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("➕ مهمة جديدة")
                    }
                    OutlinedButton(onClick = { showBatch = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("📋 دفعة مهام")
                    }
                }
                if (team.tasks.isEmpty()) {
                    EmptyHint("لا مهام بعد. أنشئ مهمة، أسندها لموظف، وستأخذ كودًا مثل T-0001. مهام بوتات API تعمل بالطابور واحدة تلو الأخرى توفيرًا للحصة والبيانات، واليدوية نجهّز أمرها لتنسخه وترسله بنفسك.")
                }
            }
            items(team.tasks.sortedByDescending { it.createdAt }) { t ->
                val emp = team.employees.firstOrNull { it.id == t.employeeId }
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        .clickable { detailTaskId = t.id }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("${t.code} • ${t.title}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            "${teamStatusAr(t.status)} • أولوية ${t.priority} • " +
                                (emp?.let { "${it.name} ${it.handle} ← ${employeeLinkBadge(it, data)}" } ?: "بلا موظف") +
                                " • ${fmtDate(t.createdAt)}",
                            fontSize = 13.sp
                        )
                        if (t.dependsOnId.isNotBlank()) {
                            val dep = team.tasks.firstOrNull { it.id == t.dependsOnId }
                            Text("تعتمد على ${dep?.code ?: "مهمة محذوفة"} (${dep?.let { teamStatusAr(it.status) } ?: "—"})",
                                fontSize = 13.sp)
                        }
                        if (t.error.isNotBlank()) {
                            Text(t.error.take(200), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                        }
                        Text("اضغط لفتح المهمة: النتيجة والمتابعة وإعادة المحاولة", fontSize = 12.sp)
                    }
                }
            }
        }

        if (tab == "مكتبة النتائج") {
            item {
                Field("ابحث في النتائج والعناوين والأكواد", libQuery, { libQuery = it })
                ChipRow(listOf("الكل", "منجزة", "فشلت", "يدوية بانتظار عبد"), libStatus) { libStatus = it }
                ChipRow(listOf("الكل") + team.employees.map { it.handle }, libEmp) { libEmp = it }
            }
            val results = team.tasks.filter { t ->
                (t.result.isNotBlank() || t.status == "failed") &&
                    (libStatus == "الكل" || teamStatusAr(t.status) == libStatus) &&
                    (libEmp == "الكل" || team.employees.firstOrNull { it.id == t.employeeId }?.handle == libEmp) &&
                    (libQuery.isBlank() || (t.code + t.title + t.result)
                        .contains(libQuery.trim(), ignoreCase = true))
            }.sortedByDescending { it.doneAt }
            if (results.isEmpty()) {
                item { EmptyHint("المكتبة فارغة بعد. كل نتيجة مهمة منجزة أو فاشلة ستظهر هنا للبحث والنسخ والمشاركة.") }
            }
            items(results) { t ->
                val emp = team.employees.firstOrNull { it.id == t.employeeId }
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("${t.code} • ${t.title}", fontWeight = FontWeight.Bold)
                        Text("${teamStatusAr(t.status)} • ${emp?.handle ?: "—"} • ${fmtDate(if (t.doneAt > 0) t.doneAt else t.createdAt)}",
                            fontSize = 13.sp)
                        Text(t.result.ifBlank { t.error }.take(500), fontSize = 14.sp)
                        if (t.filesMeta.isNotBlank()) {
                            Text("روابط/ملفات في النتيجة:\n${t.filesMeta}", fontSize = 12.sp)
                        }
                        SmallButtons(
                            "فتح المهمة" to { detailTaskId = t.id },
                            "📋 نسخ النتيجة" to { copyText(ctx, t.code, t.result.ifBlank { t.error }) },
                            "📤 مشاركة" to {
                                shareText(ctx, "${t.code} ${t.title}",
                                    "${t.code} — ${t.title}\n\n${t.result.ifBlank { t.error }}")
                            }
                        )
                    }
                }
            }
        }

        if (tab == "قوالب ونسخ") {
            item {
                SectionTitle("فرق جاهزة بضغطة واحدة")
                Text("تنشئ الموظفين بلا ربط وبلا أسرار؛ بعدها اربط كل موظف من زر «🔗 ربط بالبوت» على بطاقته. الموجود بنفس الاسم يُتخطى.",
                    fontSize = 13.sp)
                listOf("Arab AI Lab", "تسويق", "بحث", "هندسة").forEach { teamName ->
                    Button(
                        onClick = {
                            val fresh = teamTemplateEmployees(teamName)
                                .filter { f -> team.employees.none { it.handle == f.handle } }
                            if (fresh.isEmpty()) {
                                showNotice("فريق «$teamName» موجود أصلًا في فريقك")
                            } else {
                                saveTeam(team.copy(employees = team.employees + fresh))
                                tab = "الفريق"
                                showNotice("أُنشئ ${fresh.size} موظفين في قسم $teamName — اربط كل واحد الآن من زر «🔗 ربط بالبوت» على بطاقته")
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).heightIn(min = 48.dp)
                    ) { Text("➕ إنشاء فريق $teamName") }
                }
                Gap(10)
                SectionTitle("لقطات النسخ الاحتياطي (آخر 10)")
                Text("لقطة تحفظ الموظفين والمهام والنتائج بلا أي سر. الاستعادة تستبدل الفريق الحالي باللقطة.",
                    fontSize = 13.sp)
                Button(
                    onClick = {
                        val snap = TeamSnapshot(
                            id = newId(),
                            label = "لقطة ${fmtDate(System.currentTimeMillis())} — ${team.employees.size} موظفين، ${team.tasks.size} مهام",
                            payload = teamToJson(team, includeSnapshots = false).toString()
                        )
                        saveTeam(team.copy(
                            snapshots = (listOf(snap) + team.snapshots).take(10),
                            lastBackupAt = System.currentTimeMillis()
                        ))
                        showNotice("حُفظت اللقطة ✅")
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("📸 إنشاء لقطة الآن") }
                team.snapshots.forEach { s ->
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(s.label, fontSize = 13.sp)
                            SmallButtons(
                                "↩ استعادة" to {
                                    try {
                                        val restoredRaw = teamFromJson(JSONObject(s.payload))
                                        val restored = restoredRaw.copy(
                                            employees = restoredRaw.employees.map { rematchEmployeeLink(it, data) })
                                        saveTeam(restored.copy(snapshots = team.snapshots,
                                            lastBackupAt = team.lastBackupAt))
                                        showNotice("استُعيدت اللقطة — أُعيدت مطابقة الربط بالاسم، ومن لم يوجد بوتُه صار «غير مربوط» مع زر إصلاح «🔗 ربط بالبوت»")
                                    } catch (e: Exception) {
                                        showNotice("تعذرت الاستعادة: لقطة غير صالحة")
                                    }
                                },
                                "📤 تصدير" to { shareText(ctx, s.label, s.payload) },
                                "🗑 حذف" to {
                                    saveTeam(team.copy(snapshots = team.snapshots.filter { it.id != s.id }))
                                }
                            )
                        }
                    }
                }
                Gap(10)
                SectionTitle("تصدير واستيراد بلا أسرار")
                OutlinedButton(
                    onClick = {
                        shareText(ctx, "فريق موظفي عبد",
                            teamToJson(team, includeSnapshots = false, forExport = true).toString(2))
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("📤 تصدير الفريق والمهام والنتائج (JSON)") }
                Field("الصق هنا JSON موظف أو فريق لاستيراده", importText, { importText = it },
                    singleLine = false, minLines = 3)
                Button(
                    onClick = {
                        try {
                            val o = JSONObject(importText.trim())
                            val single = o.optJSONObject("employee")
                            if (single != null) {
                                var e = employeeFromJson(single)
                                if (team.employees.any { it.handle == e.handle }) {
                                    e = e.copy(id = newId(), handle = e.handle + "_2")
                                } else if (team.employees.any { it.id == e.id }) {
                                    e = e.copy(id = newId())
                                }
                                e = rematchEmployeeLink(e, data)
                                saveTeam(team.copy(employees = team.employees + e))
                                importText = ""; tab = "الفريق"
                                showNotice(
                                    if (e.linkKind == "api") "استُورد الموظف ${e.handle} وأُعيد ربطه بـ ${e.botLabel} ✅"
                                    else "استُورد الموظف ${e.handle} — غير مربوط، اربطه من زر «🔗 ربط بالبوت» على بطاقته")
                            } else {
                                val imported = teamFromJson(o)
                                val fresh = imported.employees
                                    .filter { f -> team.employees.none { it.handle == f.handle } }
                                    .map { if (team.employees.any { x -> x.id == it.id }) it.copy(id = newId()) else it }
                                    .map { rematchEmployeeLink(it, data) }
                                saveTeam(team.copy(employees = team.employees + fresh))
                                importText = ""; tab = "الفريق"
                                showNotice("استُورد ${fresh.size} موظفين جدد (المهام لا تُستورد حتى لا تختلط الأكواد)")
                            }
                        } catch (e: Exception) {
                            showNotice("JSON غير صالح — الصق التصدير كاملًا كما هو")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("📥 استيراد") }
            }
        }
    }

    if (showEmpForm) {
        EmployeeFormDialog(
            data = data, initial = editEmp,
            onDismiss = { showEmpForm = false },
            onLinkRequest = { empId -> showEmpForm = false; linkEmpId = empId },
            onSave = { saved ->
                val exists = team.employees.any { it.id == saved.id }
                saveTeam(team.copy(
                    employees = if (exists) team.employees.map { if (it.id == saved.id) saved else it }
                    else team.employees + saved
                ))
                showEmpForm = false
                showNotice("حُفظ الموظف ${saved.handle} ✅")
            }
        )
    }

    if (showTaskForm) {
        TaskFormDialog(
            team = team, data = data, initialEmpId = taskPresetEmpId,
            onDismiss = { showTaskForm = false },
            onLinkEmployee = { empId -> showTaskForm = false; linkEmpId = empId },
            onCreate = { title, brief, empId, priority, depId ->
                val t = newTask(title, brief, empId, priority, depId)
                saveTeam(team.copy(tasks = team.tasks + t, nextCode = team.nextCode + 1))
                showTaskForm = false; tab = "المهام"; detailTaskId = t.id
                showNotice("أُنشئت المهمة ${t.code} — ${teamStatusAr(t.status)}")
                if (t.status == "queued") runQueue()
            }
        )
    }

    if (showBatch) {
        BatchTasksDialog(
            team = team,
            onDismiss = { showBatch = false },
            onCreate = { lines, empId, priority ->
                var next = team.nextCode
                val created = lines.map { line ->
                    val code = "T-" + next.toString().padStart(4, '0'); next++
                    val emp = team.employees.firstOrNull { it.id == empId }
                    TeamTask(id = newId() + code, code = code, title = line.take(90),
                        brief = line, employeeId = empId, priority = priority,
                        status = if (emp?.linkKind == "api") "queued" else "manual")
                }
                saveTeam(team.copy(tasks = team.tasks + created, nextCode = next))
                showBatch = false; tab = "المهام"
                showNotice("أُنشئت ${created.size} مهام مرقمة ✅")
                if (created.any { it.status == "queued" }) runQueue()
            }
        )
    }

    val detail = team.tasks.firstOrNull { it.id == detailTaskId }
    if (detail != null) {
        TaskDetailDialog(
            task = detail,
            emp = team.employees.firstOrNull { it.id == detail.employeeId },
            dep = team.tasks.firstOrNull { it.id == detail.dependsOnId },
            data = data,
            onDismiss = { detailTaskId = "" },
            onPatch = { change -> patchTask(detail.id, change) },
            onRun = {
                patchTask(detail.id) { it.copy(status = "queued", error = "") }
                runQueue()
            },
            onDuplicate = {
                val t = newTask(detail.title + " (نسخة)", detail.brief,
                    detail.employeeId, detail.priority, "")
                saveTeam(team.copy(tasks = team.tasks + t, nextCode = team.nextCode + 1))
                detailTaskId = t.id
                showNotice("نُسخت المهمة بكود ${t.code}")
                if (t.status == "queued") runQueue()
            },
            onDelete = {
                saveTeam(team.copy(tasks = team.tasks.filter { it.id != detail.id }))
                detailTaskId = ""
                showNotice("حُذفت المهمة ${detail.code}")
            },
            openAccount = openAccount,
            showNotice = showNotice,
            onLinkEmployee = { empId -> detailTaskId = ""; linkEmpId = empId }
        )
    }

    val linkEmp = team.employees.firstOrNull { it.id == linkEmpId }
    if (linkEmp != null) {
        LinkBotDialog(
            emp = linkEmp, team = team, data = data,
            onDismiss = { linkEmpId = "" },
            onApplyLink = { updated, unlinkOthers ->
                applyEmployeeLink(updated, unlinkOthers)
                if (updated.linkKind == "api") runQueue()
            },
            onCreateTask = { empId ->
                linkEmpId = ""; taskPresetEmpId = empId; showTaskForm = true
            },
            goCreateBot = { linkEmpId = ""; goCreateBot() },
            goBotSettings = { linkEmpId = ""; goBotSettings() },
            showNotice = showNotice
        )
    }
}

@Composable
internal fun EmployeeFormDialog(
    data: AppData,
    initial: Employee?,
    onDismiss: () -> Unit,
    onSave: (Employee) -> Unit,
    onLinkRequest: (String) -> Unit = {}
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var handle by remember { mutableStateOf(initial?.handle ?: "@") }
    var role by remember { mutableStateOf(initial?.role ?: "منفذ") }
    var department by remember { mutableStateOf(initial?.department ?: "عام") }
    var identity by remember { mutableStateOf(initial?.identity ?: "") }
    var tone by remember { mutableStateOf(initial?.tone ?: "") }
    var memory by remember { mutableStateOf(initial?.memory ?: "") }
    var skills by remember { mutableStateOf(initial?.skills ?: "") }
    var linkKind by remember { mutableStateOf(initial?.linkKind ?: "none") }
    var botId by remember { mutableStateOf(initial?.botId ?: "") }
    var accountId by remember { mutableStateOf(initial?.accountId ?: "") }
    val apiBots = data.bots.filter { it.kind == "api" && it.enabled }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "➕ موظف جديد" else "✏️ تعديل ${initial.handle}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Field("اسم الموظف — مثال: كاتب سيناريو", name, { name = it })
                Field("المعرف — مثال: @scriptwriter", handle, { handle = it })
                Text("الدور", fontWeight = FontWeight.Bold)
                ChipRow(ROLES, role) { role = it }
                Field("القسم — مثال: Arab AI Lab", department, { department = it })
                Field("الهوية والمهمة: من هو وماذا يفعل دائمًا", identity, { identity = it },
                    singleLine = false, minLines = 2)
                Field("الأسلوب/الروح — مثال: شامي دافئ ومباشر", tone, { tone = it })
                Field("ذاكرته: ما يجب أن يتذكره عن عملك", memory, { memory = it },
                    singleLine = false, minLines = 2)
                Field("المهارات مفصولة بفواصل — مثال: ريلز, بحث, تحرير", skills, { skills = it })
                Gap(6)
                if (initial != null) {
                    Button(
                        onClick = { onLinkRequest(initial.id) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("🔗 ربط بالبوت") }
                    Text("المعالج يعرض كل بوتاتك المحلية والمستضافة مع اختبار ربط — أو عدّل الربط يدويًا أدناه.",
                        fontSize = 13.sp)
                } else {
                    Text("بعد حفظ الموظف اربطه من زر «🔗 ربط بالبوت» على بطاقته، أو اختر ربطًا أوليًا أدناه.",
                        fontSize = 13.sp)
                }
                Text("الربط — من ينفذ مهامه؟", fontWeight = FontWeight.Bold)
                ChipRow(listOf("بلا ربط", "بوت API تلقائي", "حساب Muse يدوي"),
                    when (linkKind) { "api" -> "بوت API تلقائي"; "manual" -> "حساب Muse يدوي"; else -> "بلا ربط" }
                ) {
                    linkKind = when (it) {
                        "بوت API تلقائي" -> "api"
                        "حساب Muse يدوي" -> "manual"
                        else -> "none"
                    }
                }
                if (linkKind == "api") {
                    if (apiBots.isEmpty()) {
                        Text("لا بوتات API مفعّلة بعد. أنشئ بوتًا من BotFather عبد وأدخل مفتاحه هناك، ثم عد واربطه.",
                            fontSize = 13.sp)
                    } else {
                        Text("اختر البوت (مفتاحه يبقى مشفرًا في مكانه، لا يُنسخ هنا):", fontSize = 13.sp)
                        ChipRow(apiBots.map { "@" + it.username },
                            apiBots.firstOrNull { it.id == botId }?.let { "@" + it.username } ?: ""
                        ) { picked ->
                            botId = apiBots.firstOrNull { "@" + it.username == picked }?.id ?: ""
                        }
                    }
                }
                if (linkKind == "manual") {
                    Text("حساب الويب يدوي دائمًا: نجهّز الأمر وأنت ترسله بنفسك. اختر الحساب:",
                        fontSize = 13.sp)
                    if (data.accounts.isEmpty()) {
                        Text("لا حسابات Muse مضافة بعد — أضف حسابًا من تبويب الحسابات أولًا.", fontSize = 13.sp)
                    } else {
                        ChipRow(data.accounts.map { it.name },
                            data.accounts.firstOrNull { it.id == accountId }?.name ?: ""
                        ) { picked ->
                            accountId = data.accounts.firstOrNull { it.name == picked }?.id ?: ""
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && handle.trim().length > 1 &&
                    (linkKind != "api" || botId.isNotBlank()) &&
                    (linkKind != "manual" || accountId.isNotBlank()),
                onClick = {
                    val h = handle.trim().let { if (it.startsWith("@")) it else "@$it" }
                        .replace(" ", "_")
                    onSave(
                        (initial ?: Employee(id = newId(), handle = h, name = name.trim())).copy(
                            handle = h, name = name.trim(), role = role,
                            department = department.trim().ifBlank { "عام" },
                            identity = identity.trim(), tone = tone.trim(),
                            memory = memory.trim(), skills = skills.trim(),
                            linkKind = linkKind,
                            botId = if (linkKind == "api") botId else "",
                            botLabel = if (linkKind == "api")
                                data.bots.firstOrNull { it.id == botId }?.let { "@" + it.username } ?: ""
                            else "",
                            botType = if (linkKind == "api") "محلي API" else "",
                            accountId = if (linkKind == "manual") accountId else "",
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            ) { Text("حفظ الموظف") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
internal fun TaskFormDialog(
    team: TeamData,
    data: AppData,
    initialEmpId: String = "",
    onDismiss: () -> Unit,
    onCreate: (String, String, String, String, String) -> Unit,
    onLinkEmployee: (String) -> Unit = {}
) {
    var title by remember { mutableStateOf("") }
    var brief by remember { mutableStateOf("") }
    var empId by remember {
        mutableStateOf(initialEmpId.ifBlank { team.employees.firstOrNull()?.id ?: "" })
    }
    var priority by remember { mutableStateOf("متوسطة") }
    var depId by remember { mutableStateOf("") }
    var suggestion by remember { mutableStateOf("") }
    val templates = TEAM_TASK_TEMPLATES + team.customTemplates

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("➕ مهمة جديدة مرقمة") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("قالب جاهز بضغطة (يملأ الوصف، عدّله كما تشاء):", fontSize = 13.sp)
                ChipRow(templates.map { it.name }, "") { picked ->
                    templates.firstOrNull { it.name == picked }?.let {
                        if (title.isBlank()) title = it.name
                        brief = it.brief
                    }
                }
                Field("عنوان المهمة", title, { title = it })
                Field("وصف المهمة كاملًا: ماذا تريد بالضبط؟", brief, { brief = it },
                    singleLine = false, minLines = 3)
                Text("الموظف المسؤول", fontWeight = FontWeight.Bold)
                if (team.employees.isEmpty()) {
                    Text("لا موظفين بعد — ستُنشأ المهمة يدوية بانتظارك، أو أنشئ موظفًا أولًا.", fontSize = 13.sp)
                } else {
                    ChipRow(team.employees.map { "${it.name} ${it.handle}" },
                        team.employees.firstOrNull { it.id == empId }
                            ?.let { "${it.name} ${it.handle}" } ?: ""
                    ) { picked ->
                        empId = team.employees
                            .firstOrNull { "${it.name} ${it.handle}" == picked }?.id ?: ""
                    }
                    OutlinedButton(
                        onClick = {
                            val s = suggestEmployee(title + " " + brief, team.employees)
                            if (s != null) {
                                empId = s.id
                                suggestion = "💡 اقتراح ذكي: ${s.name} ${s.handle} — مهاراته تطابق وصف المهمة. القرار لك، غيّره إن شئت."
                            } else {
                                suggestion = "لا تطابق مهارات واضح — اختر الموظف بنفسك."
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("💡 اقترح الموظف الأنسب من مهاراته") }
                    if (suggestion.isNotBlank()) Text(suggestion, fontSize = 13.sp)
                    val selEmp = team.employees.firstOrNull { it.id == empId }
                    if (selEmp != null) {
                        Text("${selEmp.name} ${selEmp.handle} ← ${employeeLinkBadge(selEmp, data)}",
                            fontSize = 13.sp)
                        if (selEmp.linkKind != "api") {
                            Text("هذا الموظف غير مربوط ببوت — ستُنشأ المهمة يدوية بانتظارك ولن تعمل تلقائيًا.",
                                fontSize = 13.sp)
                            Button(
                                onClick = { onLinkEmployee(selEmp.id) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) { Text("🔗 اربطه ببوت أولاً") }
                        }
                    }
                }
                Text("الأولوية", fontWeight = FontWeight.Bold)
                ChipRow(PRIORITIES, priority) { priority = it }
                Text("تعتمد على مهمة سابقة؟ (تنتظر إنجازها)", fontWeight = FontWeight.Bold)
                ChipRow(listOf("بلا اعتماد") + team.tasks.takeLast(12).map { it.code },
                    team.tasks.firstOrNull { it.id == depId }?.code ?: "بلا اعتماد"
                ) { picked ->
                    depId = team.tasks.firstOrNull { it.code == picked }?.id ?: ""
                }
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank(),
                onClick = { onCreate(title, brief, empId, priority, depId) }
            ) { Text("إنشاء المهمة") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
internal fun BatchTasksDialog(
    team: TeamData,
    onDismiss: () -> Unit,
    onCreate: (List<String>, String, String) -> Unit
) {
    var text by remember { mutableStateOf("") }
    var empId by remember { mutableStateOf(team.employees.firstOrNull()?.id ?: "") }
    var priority by remember { mutableStateOf("متوسطة") }
    val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📋 دفعة مهام") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("الصق سطرًا لكل مهمة، وستُنشأ مهمة مرقمة لكل سطر وتعمل بالطابور واحدة تلو الأخرى.",
                    fontSize = 13.sp)
                Field("المهام — سطر لكل مهمة", text, { text = it }, singleLine = false, minLines = 5)
                Text("سيُنشأ ${lines.size} مهام", fontWeight = FontWeight.Bold)
                if (team.employees.isNotEmpty()) {
                    Text("الموظف المسؤول عن الدفعة", fontWeight = FontWeight.Bold)
                    ChipRow(team.employees.map { "${it.name} ${it.handle}" },
                        team.employees.firstOrNull { it.id == empId }
                            ?.let { "${it.name} ${it.handle}" } ?: ""
                    ) { picked ->
                        empId = team.employees
                            .firstOrNull { "${it.name} ${it.handle}" == picked }?.id ?: ""
                    }
                }
                ChipRow(PRIORITIES, priority) { priority = it }
            }
        },
        confirmButton = {
            Button(enabled = lines.isNotEmpty(),
                onClick = { onCreate(lines, empId, priority) }) {
                Text("إنشاء ${lines.size} مهام")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
internal fun TaskDetailDialog(
    task: TeamTask,
    emp: Employee?,
    dep: TeamTask?,
    data: AppData,
    onDismiss: () -> Unit,
    onPatch: ((TeamTask) -> TeamTask) -> Unit,
    onRun: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    openAccount: (Account) -> Unit,
    showNotice: (String) -> Unit,
    onLinkEmployee: (String) -> Unit = {}
) {
    val ctx = LocalContext.current
    var followUp by remember(task.id) { mutableStateOf("") }
    var manualResult by remember(task.id) { mutableStateOf("") }
    val isApi = emp?.linkKind == "api"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${task.code} • ${task.title}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "${teamStatusAr(task.status)} • أولوية ${task.priority} • " +
                        (emp?.let { "${it.name} ${it.handle}" } ?: "بلا موظف") +
                        " • أُنشئت ${fmtDate(task.createdAt)}" +
                        if (task.doneAt > 0) " • انتهت ${fmtDate(task.doneAt)}" else "",
                    fontSize = 13.sp
                )
                if (emp != null) {
                    Text("${emp.name} ${emp.handle} ← ${employeeLinkBadge(emp, data)}", fontSize = 13.sp)
                    if (task.status == "queued" && emp.linkKind == "api") {
                        Text("سينفّذها البوت المرتبط حاليًا عند وصول دورها في الطابور — إن غيّرت الربط قبل التنفيذ نفّذها البوت الجديد.",
                            fontSize = 12.sp)
                    }
                    if (emp.linkKind != "api" && task.status in listOf("manual", "queued", "failed")) {
                        Button(
                            onClick = { onLinkEmployee(emp.id) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("🔗 اربطه ببوت أولاً") }
                    }
                }
                if (task.brief.isNotBlank()) Text(task.brief, fontSize = 14.sp)
                if (dep != null) {
                    Text("تعتمد على ${dep.code} (${teamStatusAr(dep.status)})", fontSize = 13.sp)
                }
                if (task.error.isNotBlank()) {
                    Text(task.error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }
                if (task.result.isNotBlank()) {
                    Gap(6)
                    Text("النتيجة", fontWeight = FontWeight.Bold)
                    Text(task.result, fontSize = 14.sp)
                    if (task.filesMeta.isNotBlank()) {
                        Text("روابط/ملفات:\n${task.filesMeta}", fontSize = 12.sp)
                    }
                    SmallButtons(
                        "📋 نسخ النتيجة" to { copyText(ctx, task.code, task.result) },
                        "📤 مشاركة" to {
                            shareText(ctx, "${task.code} ${task.title}",
                                "${task.code} — ${task.title}\n\n${task.result}")
                        }
                    )
                }
                Gap(8)
                if (!isApi) {
                    Text("✋ مهمة يدوية — خطواتك:", fontWeight = FontWeight.Bold)
                    Text("1) انسخ الأمر الجاهز. 2) افتح الحساب والصقه وأرسله بنفسك. 3) الصق النتيجة هنا واحفظها.",
                        fontSize = 13.sp)
                    SmallButtons(
                        "📋 نسخ الأمر الجاهز" to {
                            copyText(ctx, task.code,
                                manualTaskPrompt(emp, task, dep?.result ?: ""))
                        },
                        "👤 فتح الحساب" to {
                            val acc = data.accounts.firstOrNull { it.id == emp?.accountId }
                            if (acc != null) openAccount(acc)
                            else showNotice("لا حساب مرتبط بهذا الموظف — عدّله واربطه بحساب أولًا")
                        }
                    )
                    Field("الصق نتيجة الحساب هنا", manualResult, { manualResult = it },
                        singleLine = false, minLines = 3)
                    Button(
                        enabled = manualResult.isNotBlank(),
                        onClick = {
                            onPatch {
                                it.copy(status = "done", result = manualResult.trim(),
                                    filesMeta = extractUrlsMeta(manualResult),
                                    doneAt = System.currentTimeMillis(), error = "")
                            }
                            manualResult = ""
                            showNotice("حُفظت نتيجة ${task.code} في المكتبة ✅")
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("💾 حفظ النتيجة وإنجاز المهمة") }
                }
                Gap(8)
                Text("متابعة على نفس المهمة", fontWeight = FontWeight.Bold)
                if (task.followUps.isNotBlank()) Text(task.followUps, fontSize = 13.sp)
                Field("اكتب متابعتك — مثال: اختصرها للنصف", followUp, { followUp = it },
                    singleLine = false, minLines = 2)
                SmallButtons(
                    "➕ إضافة متابعة" to {
                        if (followUp.isNotBlank()) {
                            val stamp = fmtDate(System.currentTimeMillis())
                            onPatch {
                                it.copy(followUps = (it.followUps + "\n[$stamp] " + followUp.trim()).trim())
                            }
                            followUp = ""
                            showNotice("أُضيفت المتابعة إلى ${task.code}")
                        }
                    },
                    if (isApi) "▶ تنفيذ/إعادة بالمتابعة" to {
                        if (followUp.isNotBlank()) {
                            val stamp = fmtDate(System.currentTimeMillis())
                            onPatch {
                                it.copy(followUps = (it.followUps + "\n[$stamp] " + followUp.trim()).trim())
                            }
                            followUp = ""
                        }
                        onRun()
                    } else "📋 نسخ أمر بالمتابعة" to {
                        copyText(ctx, task.code,
                            manualTaskPrompt(emp, task.copy(
                                followUps = (task.followUps + "\n" + followUp).trim()
                            ), dep?.result ?: ""))
                    }
                )
                Gap(6)
                SmallButtons(
                    "⧉ تكرار المهمة" to onDuplicate,
                    "⏹ إلغاء المهمة" to {
                        onPatch { it.copy(status = "cancelled") }
                        showNotice("أُلغيت ${task.code}")
                    },
                    "🗑 حذف" to onDelete
                )
            }
        },
        confirmButton = {
            if (isApi && task.status in listOf("queued", "failed", "done", "cancelled")) {
                Button(onClick = onRun) {
                    Text(if (task.status == "failed") "🔁 إعادة المحاولة" else "▶ تشغيل الآن")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

// ---------- v3.31: معالج ربط الموظف بالبوت ----------
// زر «🔗 ربط بالبوت» على كل بطاقة موظف يفتح هذا المعالج: كل البوتات
// المحلية والمستضافة بحالتها، ربط بضغطة، اختبار ربط، فك ربط، وحماية
// مشاركة. لا أسرار تُعرض أبدًا: المفتاح «موجود/ناقص» فقط.

internal data class LinkBotChoice(
    val key: String,
    val localBotId: String,
    val label: String,
    val name: String,
    val typeLabel: String,
    val detail: String,
    val executable: Boolean,
    val repairNote: String = ""
)

@Composable
internal fun LinkBotDialog(
    emp: Employee,
    team: TeamData,
    data: AppData,
    onDismiss: () -> Unit,
    onApplyLink: (Employee, List<String>) -> Unit,
    onCreateTask: (String) -> Unit,
    goCreateBot: () -> Unit,
    goBotSettings: () -> Unit,
    showNotice: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember(emp.id) { mutableStateOf("") }
    var hostedBots by remember(emp.id) { mutableStateOf<List<HostedBot>>(emptyList()) }
    var hostedLoading by remember(emp.id) { mutableStateOf(false) }
    var hostedError by remember(emp.id) { mutableStateOf("") }
    var pendingShare by remember(emp.id) { mutableStateOf<LinkBotChoice?>(null) }
    var confirmUnlink by remember(emp.id) { mutableStateOf(false) }
    var successLabel by remember(emp.id) { mutableStateOf("") }
    var testing by remember(emp.id) { mutableStateOf(false) }
    var testResult by remember(emp.id) { mutableStateOf("") }
    var testOk by remember(emp.id) { mutableStateOf(false) }

    val hostedUrl = data.settings.hostedUrl.trim()
    LaunchedEffect(emp.id) {
        if (hostedUrl.isNotBlank() && SecureStore.hasSecret(ctx, "hosted-admin")) {
            hostedLoading = true
            try {
                val list = withContext(Dispatchers.IO) {
                    HostedClient.listBots(hostedUrl, SecureStore.secret(ctx, "hosted-admin"))
                }
                hostedBots = list
            } catch (e: Exception) {
                hostedError = "تعذر جلب البوتات المستضافة الآن — البوتات المحلية والمحفوظة ظاهرة أدناه."
            } finally {
                hostedLoading = false
            }
        }
    }

    fun botDetail(bot: BotDef): String {
        val keyState = if (SecureStore.hasSecret(ctx, "botkey:${bot.id}"))
            "المفتاح: موجود 🔒" else "المفتاح: ناقص ⚠️"
        val modelState = if (bot.model.isBlank())
            "النموذج: فارغ — سيُستخدم افتراضي المزود" else "النموذج: ${bot.model}"
        val enabledState = when {
            bot.paused -> "⏸️ موقوف مؤقتاً"
            bot.enabled -> "مفعّل"
            else -> "معطّل ⚠️"
        }
        return "${bot.provider} • $modelState • $keyState • $enabledState"
    }

    val choices = mutableListOf<LinkBotChoice>()
    data.bots.filter { it.kind == "api" }.forEach { bot ->
        choices += LinkBotChoice(
            key = "local:${bot.id}", localBotId = bot.id,
            label = "@" + bot.username, name = bot.name,
            typeLabel = "محلي API", detail = botDetail(bot),
            executable = true
        )
    }
    val seenHosted = mutableSetOf<String>()
    hostedBots.forEach { hb ->
        seenHosted += hb.id
        val bridge = data.hostedLinks.firstOrNull { it.hostedBotId == hb.id }
        val local = bridge?.let { link ->
            data.bots.firstOrNull { it.id == link.localBotId && it.kind == "api" }
        }
        if (local != null) {
            choices += LinkBotChoice(
                key = "hosted:${hb.id}", localBotId = local.id,
                label = "@" + hb.username, name = hb.name,
                typeLabel = "مستضاف",
                detail = "ينفّذ عبر البوت المحلي @${local.username} • " + botDetail(local),
                executable = true
            )
        } else {
            choices += LinkBotChoice(
                key = "hosted:${hb.id}", localBotId = "",
                label = "@" + hb.username, name = hb.name,
                typeLabel = "مستضاف", detail = "لا جسر بوت API محلي له بعد",
                executable = false,
                repairNote = "هذا البوت المستضاف وحده لا ينفّذ مهام الموظف: اربطه أولًا ببوت API محلي من BotFather عبد، ثم عد واربط الموظف به هنا."
            )
        }
    }
    data.hostedLinks.filter { it.hostedBotId !in seenHosted }.forEach { link ->
        val local = data.bots.firstOrNull { it.id == link.localBotId && it.kind == "api" }
        if (local != null) {
            choices += LinkBotChoice(
                key = "hostedlink:${link.hostedBotId}", localBotId = local.id,
                label = "@" + link.username, name = link.username,
                typeLabel = "مستضاف",
                detail = "محفوظ محليًا • ينفّذ عبر @${local.username} • " + botDetail(local),
                executable = true
            )
        }
    }
    val shown = choices.filter {
        query.isBlank() || (it.label + it.name + it.typeLabel + it.detail)
            .contains(query.trim(), ignoreCase = true)
    }

    fun linkedOthers(choice: LinkBotChoice): List<Employee> =
        team.employees.filter {
            it.id != emp.id && it.linkKind == "api" && it.botId == choice.localBotId
        }

    fun doLink(choice: LinkBotChoice, exclusive: Boolean) {
        val others = linkedOthers(choice)
        onApplyLink(
            emp.copy(
                linkKind = "api", botId = choice.localBotId,
                botLabel = choice.label, botType = choice.typeLabel, accountId = ""
            ),
            if (exclusive) others.map { it.id } else emptyList()
        )
        pendingShare = null
        successLabel = choice.label
        testResult = ""
        showNotice("رُبط الموظف ${emp.handle} بـ ${choice.label} ✅")
    }

    fun pick(choice: LinkBotChoice) {
        if (!choice.executable) {
            showNotice(choice.repairNote)
            return
        }
        if (linkedOthers(choice).isNotEmpty()) pendingShare = choice
        else doLink(choice, exclusive = false)
    }

    fun runTest() {
        val bot = data.bots.firstOrNull {
            it.id == team.employees.firstOrNull { e -> e.id == emp.id }?.botId && it.kind == "api"
        } ?: data.bots.firstOrNull { it.id == emp.botId && it.kind == "api" }
        if (bot == null) {
            testOk = false
            testResult = "فشل اختبار الربط: لا بوت مرتبطًا بهذا الموظف بعد — اختر بوتًا من القائمة أولًا."
            return
        }
        testing = true
        testResult = ""
        scope.launch {
            val outcome = try {
                val reply = withContext(Dispatchers.IO) {
                    ProviderClient.call(
                        ctx, bot,
                        "أنت بوت اختبار. رد بكلمة واحدة: جاهز",
                        "اختبار ربط الموظف ${emp.handle}"
                    )
                }
                true to "نجح اختبار الربط ✅ البوت @${bot.username} رد: " +
                    reply.text.take(120) + " (${reply.latencyMs}ms)"
            } catch (e: Exception) {
                false to "فشل اختبار الربط ❌ ${e.message ?: "سبب غير معروف"}"
            }
            testOk = outcome.first
            testResult = outcome.second
            testing = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🔗 ربط بالبوت — ${emp.name} ${emp.handle}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(employeeLinkBadge(emp, data), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(
                    "اختر بوتًا فيُحفظ الربط فورًا. التنفيذ التلقائي لبوتات API بمفتاحك فقط؛ " +
                        "المفتاح لا يظهر ولا يُنسخ هنا — حالته «موجود/ناقص» فقط.",
                    fontSize = 13.sp
                )
                if (successLabel.isNotBlank()) {
                    Gap(6)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("✅ رُبط الموظف ${emp.name} ${emp.handle} بـ $successLabel",
                                fontWeight = FontWeight.Bold)
                            Text("اختبار الربط يرسل رسالة قصيرة واحدة ويستهلك مقدارًا صغيرًا من حدّ مفتاح البوت.",
                                fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { runTest() }, enabled = !testing,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) { Text(if (testing) "جارٍ الاختبار…" else "🧪 اختبار الربط") }
                                OutlinedButton(
                                    onClick = { onCreateTask(emp.id) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) { Text("➕ إنشاء مهمة الآن") }
                            }
                        }
                    }
                }
                if (testResult.isNotBlank()) {
                    Gap(6)
                    Text(testResult, fontSize = 13.sp,
                        color = if (testOk) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error)
                    if (!testOk) {
                        OutlinedButton(
                            onClick = goBotSettings,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("🔧 إصلاح — فتح إعدادات البوت") }
                    }
                }
                Gap(8)
                if (choices.isEmpty() && !hostedLoading) {
                    Text("لا بوتات بعد لربطها.", fontWeight = FontWeight.Bold)
                    Text(
                        "أنشئ بوت API جديدًا من BotFather عبد وأدخل مفتاحه ونموذجه هناك، " +
                            "ثم عد إلى: اللوحة ← 👥 فريق الموظفين والمهام ← بطاقة ${emp.handle} ← 🔗 ربط بالبوت.",
                        fontSize = 13.sp
                    )
                    Button(
                        onClick = goCreateBot,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("➕ إنشاء بوت جديد") }
                } else {
                    Field("ابحث باسم البوت أو نوعه", query, { query = it })
                    if (hostedLoading) Text("جارٍ جلب البوتات المستضافة…", fontSize = 13.sp)
                    if (hostedError.isNotBlank()) Text(hostedError, fontSize = 13.sp)
                    shown.forEach { choice ->
                        val others = linkedOthers(choice)
                        val isCurrent = emp.linkKind == "api" && emp.botId == choice.localBotId &&
                            emp.botLabel == choice.label
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                .clickable { pick(choice) }
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    "${choice.name} ${choice.label} • ${choice.typeLabel}" +
                                        if (isCurrent) " • مربوط حاليًا ✅" else "",
                                    fontWeight = FontWeight.Bold, fontSize = 15.sp
                                )
                                Text(choice.detail, fontSize = 13.sp)
                                Text(
                                    "موظفون مربوطون به: " +
                                        (team.employees.count {
                                            it.linkKind == "api" && it.botId == choice.localBotId
                                        }) +
                                        if (others.isNotEmpty())
                                            " (${others.joinToString("، ") { it.handle }})" else "",
                                    fontSize = 12.sp
                                )
                                if (!choice.executable) {
                                    Text(choice.repairNote, fontSize = 13.sp)
                                    OutlinedButton(
                                        onClick = goCreateBot,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    ) { Text("🔧 إصلاح — فتح BotFather عبد") }
                                } else {
                                    Button(
                                        onClick = { pick(choice) },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    ) {
                                        Text(if (isCurrent) "🔗 مربوط بهذا البوت" else "🔗 اربط ${emp.handle} بـ ${choice.label}")
                                    }
                                }
                            }
                        }
                    }
                    if (shown.isEmpty()) {
                        Text("لا بوت يطابق البحث — امسح البحث لعرض الكل.", fontSize = 13.sp)
                    }
                }
                Gap(10)
                Text("✋ حساب Muse يدوي", fontWeight = FontWeight.Bold)
                Text(
                    "نص جاهز تنسخه وترسله بنفسك وتلصق النتيجة — لا إرسال تلقائي أبدًا.",
                    fontSize = 13.sp
                )
                if (data.accounts.isEmpty()) {
                    Text("لا حسابات Muse مضافة بعد — أضف حسابًا من تبويب الحسابات أولًا.",
                        fontSize = 13.sp)
                } else {
                    ChipRow(
                        data.accounts.map { it.name },
                        data.accounts.firstOrNull { it.id == emp.accountId }?.name ?: ""
                    ) { picked ->
                        val acc = data.accounts.firstOrNull { it.name == picked }
                        if (acc != null) {
                            onApplyLink(
                                emp.copy(linkKind = "manual", accountId = acc.id,
                                    botId = "", botLabel = "", botType = ""),
                                emptyList()
                            )
                            successLabel = ""
                            showNotice("رُبط ${emp.handle} يدويًا بحساب ${acc.name} — مهامه يدوية بانتظارك")
                        }
                    }
                }
                if (emp.linkKind != "none") {
                    Gap(10)
                    OutlinedButton(
                        onClick = { confirmUnlink = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("🔓 فك الربط") }
                    Text("لتغيير البوت اختر بوتًا آخر من القائمة أعلاه فيُستبدل الربط فورًا.",
                        fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("إغلاق") }
        },
    )

    val share = pendingShare
    if (share != null) {
        val others = linkedOthers(share)
        AlertDialog(
            onDismissRequest = { pendingShare = null },
            title = { Text("⚠️ البوت ${share.label} مربوط أصلًا") },
            text = {
                Text(
                    "هذا البوت مربوط بالموظفين: ${others.joinToString("، ") { "${it.name} ${it.handle}" }}.\n" +
                        "إن شاركته، نفس حدّ المفتاح والطابور بينقسموا بين الموظفين وتعمل مهامهم واحدة تلو الأخرى.\n" +
                        "«ربط حصري» يفك ربطهم ويبقي ${emp.handle} وحده — ومهامهم المنتظرة تصير يدوية."
                )
            },
            confirmButton = {
                Column {
                    Button(
                        onClick = { doLink(share, exclusive = false) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("مشاركة الربط") }
                    OutlinedButton(
                        onClick = { doLink(share, exclusive = true) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("ربط حصري — فك ربط الآخرين") }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingShare = null }) { Text("إلغاء") }
            }
        )
    }

    if (confirmUnlink) {
        AlertDialog(
            onDismissRequest = { confirmUnlink = false },
            title = { Text("🔓 فك ربط ${emp.handle}؟") },
            text = {
                Text(
                    "سيصير الموظف «غير مربوط» ومهامه المنتظرة يدوية بانتظارك. " +
                        "هويته وذاكرته ومهاراته ونتائجه السابقة تبقى كما هي."
                )
            },
            confirmButton = {
                Button(onClick = {
                    onApplyLink(
                        emp.copy(linkKind = "none", botId = "", botLabel = "",
                            botType = "", accountId = ""),
                        emptyList()
                    )
                    confirmUnlink = false
                    successLabel = ""
                    showNotice("فُك ربط ${emp.handle} — صار غير مربوط")
                }) { Text("فك الربط") }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnlink = false }) { Text("إلغاء") }
            }
        )
    }
}
