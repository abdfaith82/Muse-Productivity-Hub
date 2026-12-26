package com.abd.musehub

// v3.25: لوحة مهام موحدة Jobs + استوديو محتوى Arab AI Lab + إدارة MCP آمن.
// بناء مستقل بهويتنا من دراسة فيديو Muse Hub — لا أصول أو كود خارجي.
// قواعد: لا نشر خارجي تلقائي، موافقة عبد قبل أي فعل MCP حساس،
// وتوكن MCP مستقل يُلغى فورًا وصلاحياته قراءة فقط افتراضيًا.

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ---------- لوحة المهام الموحدة ----------

internal data class UnifiedJob(
    val key: String,
    val title: String,
    val kind: String,
    val status: String, // queued/running/done/failed/download_ready/approval/cancelled
    val detail: String = "",
    val sourceKind: String = "", // task/scheduled/approval/run/queue/relay/record/draft
    val sourceId: String = "",
    val updatedAt: Long = 0L
)

internal fun jobStatusAr(status: String): String = when (status) {
    "queued" -> "⏳ في الانتظار"
    "running" -> "▶️ يعمل"
    "done" -> "✅ اكتمل"
    "failed" -> "⚠️ فشل"
    "download_ready" -> "⬇ التنزيل جاهز"
    "approval" -> "🖐 ينتظر موافقة"
    "cancelled" -> "⏹ ملغي/مؤجل"
    else -> status
}

internal val JOB_STATUS_FILTERS = listOf(
    "الكل", "⏳ في الانتظار", "▶️ يعمل", "✅ اكتمل", "⚠️ فشل",
    "⬇ التنزيل جاهز", "🖐 ينتظر موافقة", "⏹ ملغي/مؤجل"
)

internal fun unifiedJobs(data: AppData): List<UnifiedJob> {
    val out = mutableListOf<UnifiedJob>()
    data.tasks.forEach { t ->
        out += UnifiedJob(
            key = "task:${t.id}", title = t.title.ifBlank { "مهمة بلا عنوان" },
            kind = if (t.sourceKind.isNotBlank()) "مهمة مستخرجة • ${t.sourceKind}" else "مهمة عبد",
            status = when (t.status) {
                "منجزة" -> "done"; "جارية" -> "running"
                "بانتظار نتيجة" -> "running"; "مؤجلة" -> "cancelled"
                else -> "queued"
            },
            detail = listOf(t.priority, t.due, t.sourceRoomName, t.goal)
                .filter { it.isNotBlank() }.joinToString(" • "),
            sourceKind = "task", sourceId = t.id, updatedAt = t.createdAt
        )
    }
    data.scheduledJobs.forEach { j ->
        out += UnifiedJob(
            key = "scheduled:${j.id}", title = j.title.ifBlank { "مجدول بلا عنوان" },
            kind = "جدولة • ${j.kind} • ${j.repeat}",
            status = when {
                j.lastResult.contains("بانتظار موافقة") -> "approval"
                j.lastResult.startsWith("تعذر") -> "failed"
                !j.enabled && j.lastRunAt > 0 -> "done"
                !j.enabled -> "cancelled"
                else -> "queued"
            },
            detail = listOf(j.roomName, if (j.nextAt > 0) "التالي ${fmtWhen(j.nextAt)}" else "", j.lastResult)
                .filter { it.isNotBlank() }.joinToString(" • "),
            sourceKind = "scheduled", sourceId = j.id,
            updatedAt = maxOf(j.lastRunAt, j.createdAt)
        )
    }
    data.pendingApprovals.forEach { a ->
        out += UnifiedJob(
            key = "approval:${a.id}", title = a.title.ifBlank { "موافقة مطلوبة" },
            kind = "موافقة مجدول", status = "approval",
            detail = listOf(a.roomName, a.text.take(120)).filter { it.isNotBlank() }.joinToString(" • "),
            sourceKind = "approval", sourceId = a.id, updatedAt = a.createdAt
        )
    }
    data.pendingRuns.forEach { r ->
        val roomName = data.chatRooms.firstOrNull { it.id == r.roomId }?.name ?: r.roomId
        out += UnifiedJob(
            key = "run:${r.id}", title = "سلسلة بوتات في $roomName",
            kind = "سلاسل بوتات", status = "running",
            detail = r.summary.take(160), sourceKind = "run", sourceId = r.roomId,
            updatedAt = r.createdAt
        )
    }
    data.queue.forEach { q ->
        out += UnifiedJob(
            key = "queue:${q.id}", title = q.prompt.lineSequence().firstOrNull()?.take(90) ?: "قائمة إرسال",
            kind = "قائمة إرسال حسابات • ${q.role}",
            status = when (q.status) {
                "تم" -> "done"; "تخطي" -> "cancelled"; "أُرسل" -> "running"; else -> "queued"
            },
            detail = q.status, sourceKind = "queue", sourceId = q.id, updatedAt = q.createdAt
        )
    }
    data.messages.filter { it.status in listOf("failed", "waiting", "result_received") }
        .takeLast(30).forEach { m ->
            out += UnifiedJob(
                key = "relay:${m.id}", title = m.text.lineSequence().firstOrNull()?.take(90) ?: "رسالة تراسل",
                kind = "تراسل • ${m.kind} • ${relayStatusAr(m.status)}",
                status = if (m.status == "failed") "failed" else "running",
                detail = "${m.fromRole} ← ${m.toRole}",
                sourceKind = "relay", sourceId = m.id, updatedAt = m.updatedAt
            )
        }
    data.jobRecords.forEach { j ->
        out += UnifiedJob(
            key = "record:${j.id}", title = j.title, kind = j.kind, status = j.status,
            detail = j.detail, sourceKind = "record", sourceId = j.id, updatedAt = j.updatedAt
        )
    }
    data.contentDrafts.forEach { d ->
        out += UnifiedJob(
            key = "draft:${d.id}", title = d.title.ifBlank { d.topic.ifBlank { "مسودة محتوى" } },
            kind = "استوديو محتوى",
            status = when (d.status) {
                "معتمدة" -> "done"; "مرفوضة" -> "cancelled"; else -> "approval"
            },
            detail = listOf(d.status, d.roomName).filter { it.isNotBlank() }.joinToString(" • "),
            sourceKind = "draft", sourceId = d.id, updatedAt = d.updatedAt
        )
    }
    return out.sortedByDescending { it.updatedAt }
}

internal fun jobCounts(data: AppData): Map<String, Int> =
    unifiedJobs(data).groupingBy { it.status }.eachCount()

@Composable
internal fun JobsBoardScreen(
    data: AppData, update: (AppData) -> Unit,
    go: (Screen) -> Unit, showNotice: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf("الكل") }
    var query by remember { mutableStateOf("") }
    val jobs = unifiedJobs(data)
    val counts = jobs.groupingBy { it.status }.eachCount()
    val shown = jobs.filter { job ->
        (filter == "الكل" || jobStatusAr(job.status) == filter) &&
            (query.isBlank() || (job.title + " " + job.kind + " " + job.detail)
                .contains(query.trim(), ignoreCase = true))
    }

    fun openSource(job: UnifiedJob) {
        go(
            when (job.sourceKind) {
                "task" -> Screen.TASKS
                "scheduled", "approval" -> Screen.SCHEDULE
                "run" -> Screen.CHATROOMS
                "queue", "relay" -> Screen.RELAY
                "draft" -> Screen.STUDIO
                "record" -> when (data.jobRecords.firstOrNull { it.id == job.sourceId }?.sourceScreen) {
                    "STUDIO" -> Screen.STUDIO
                    "MEDIA" -> Screen.MEDIA
                    "MCP" -> Screen.MCP
                    else -> Screen.JOBS
                }
                else -> Screen.JOBS
            }
        )
    }

    fun retry(job: UnifiedJob) {
        when (job.sourceKind) {
            "task" -> {
                update(data.copy(tasks = data.tasks.map {
                    if (it.id == job.sourceId) it.copy(status = "جارية") else it
                }))
                showNotice("أعيدت المهمة إلى «جارية».")
            }
            "scheduled" -> {
                update(data.copy(scheduledJobs = data.scheduledJobs.map {
                    if (it.id == job.sourceId) it.copy(
                        enabled = true, nextAt = System.currentTimeMillis(), lastResult = ""
                    ) else it
                }))
                scope.launch(Dispatchers.IO) { try { Scheduler.tick(ctx) } catch (e: Exception) { } }
                showNotice("أعيد تشغيل المجدول الآن — إن كان بموافقة سيصلك طلب اعتماد.")
            }
            "queue" -> {
                update(data.copy(queue = data.queue.map {
                    if (it.id == job.sourceId) it.copy(status = "بانتظار الإرسال") else it
                }))
                showNotice("أعيدت لقائمة الإرسال.")
            }
            "record" -> {
                val rec = data.jobRecords.firstOrNull { it.id == job.sourceId }
                if (rec == null || rec.retryText.isBlank() || rec.roomKey.isBlank()) {
                    showNotice("لا توجد إعادة محاولة آمنة لهذا العمل؛ افتح مصدره.")
                    return
                }
                update(data.copy(jobRecords = data.jobRecords.map {
                    if (it.id == rec.id) it.copy(
                        status = "running", updatedAt = System.currentTimeMillis()
                    ) else it
                }))
                scope.launch(Dispatchers.IO) {
                    val result = try {
                        deliverScheduled(ctx, rec.roomKey, rec.retryText)
                    } catch (e: Exception) {
                        "تعذر: ${e.message ?: "خطأ"}"
                    }
                    val fresh = Store.load(ctx)
                    val failed = result.startsWith("تعذر")
                    Store.save(ctx, fresh.copy(jobRecords = fresh.jobRecords.map {
                        if (it.id == rec.id) it.copy(
                            status = if (failed) "failed" else "done",
                            detail = result, updatedAt = System.currentTimeMillis()
                        ) else it
                    }))
                    notifyUser(
                        ctx,
                        if (failed) "⚠️ فشل عمل: ${rec.title}" else "✅ اكتمل عمل: ${rec.title}",
                        result, dest = NotifDest.screen("JOBS")
                    )
                }
            }
            else -> openSource(job)
        }
    }

    fun cancel(job: UnifiedJob) {
        when (job.sourceKind) {
            "task" -> update(data.copy(tasks = data.tasks.map {
                if (it.id == job.sourceId) it.copy(status = "مؤجلة") else it
            }))
            "scheduled" -> update(data.copy(scheduledJobs = data.scheduledJobs.map {
                if (it.id == job.sourceId) it.copy(enabled = false) else it
            }))
            "approval" -> update(data.copy(
                pendingApprovals = data.pendingApprovals.filter { it.id != job.sourceId }
            ))
            "queue" -> update(data.copy(queue = data.queue.map {
                if (it.id == job.sourceId) it.copy(status = "تخطي") else it
            }))
            "record" -> update(data.copy(jobRecords = data.jobRecords.map {
                if (it.id == job.sourceId) it.copy(
                    status = "cancelled", updatedAt = System.currentTimeMillis()
                ) else it
            }))
            "draft" -> update(data.copy(contentDrafts = data.contentDrafts.map {
                if (it.id == job.sourceId) it.copy(
                    status = "مرفوضة", updatedAt = System.currentTimeMillis()
                ) else it
            }))
            else -> { showNotice("هذا العمل يُدار من مصدره."); return }
        }
        showNotice("أُلغي/أُجّل العمل.")
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("🧾 لوحة المهام الموحدة Jobs")
            Text(
                "كل عمل في مكان واحد: مهامك المستخرجة، الجدولة، سلاسل البوتات، " +
                    "التنزيلات، الموافقات ومسودات الاستوديو — بحالته ومصدره.",
                fontSize = 13.sp
            )
            Gap(6)
            Row(modifier = Modifier.fillMaxWidth()) {
                StatCard("في الانتظار", "${counts["queued"] ?: 0}", Modifier.weight(1f))
                StatCard("يعمل", "${counts["running"] ?: 0}", Modifier.weight(1f))
                StatCard("موافقة", "${counts["approval"] ?: 0}", Modifier.weight(1f))
                StatCard("فشل", "${counts["failed"] ?: 0}", Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                StatCard("اكتمل", "${counts["done"] ?: 0}", Modifier.weight(1f))
                StatCard("تنزيل جاهز", "${counts["download_ready"] ?: 0}", Modifier.weight(1f))
                StatCard("الكل", "${jobs.size}", Modifier.weight(1f))
            }
            Field("بحث في الأعمال", query, { query = it })
            ChipRow(JOB_STATUS_FILTERS, filter) { filter = it }
            Gap(4)
        }
        if (shown.isEmpty()) {
            item { EmptyHint("لا أعمال مطابقة. جرّب مرشحًا آخر أو أنشئ مهمة/مجدولًا/مسودة استوديو.") }
        }
        items(shown, key = { it.key }) { job ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(job.title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "${jobStatusAr(job.status)} • ${job.kind}" +
                            if (job.updatedAt > 0) " • ${fmtWhen(job.updatedAt)}" else "",
                        fontSize = 12.sp,
                        color = if (job.status == "failed") MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (job.detail.isNotBlank()) Text(job.detail, fontSize = 13.sp)
                    Gap(4)
                    SmallButtons(
                        "فتح المصدر" to { openSource(job) },
                        "إعادة محاولة" to { retry(job) },
                        "إلغاء/تأجيل" to { cancel(job) }
                    )
                }
            }
        }
    }
}

/** تسجيل تنزيل في لوحة المهام (v3.25) مع إشعار عند الاكتمال أو الفشل. */
internal fun recordDownloadJob(
    ctx: android.content.Context, name: String, status: String, detail: String = ""
) {
    try {
        val data = Store.load(ctx)
        val existing = data.jobRecords.lastOrNull {
            it.kind == "تنزيل" && it.title == name && it.status == "running"
        }
        val now = System.currentTimeMillis()
        val records = if (existing != null && status != "running") {
            data.jobRecords.map {
                if (it.id == existing.id) it.copy(
                    status = status, detail = detail, updatedAt = now
                ) else it
            }
        } else {
            data.jobRecords + JobRecord(
                id = newId(), title = name, kind = "تنزيل", status = status,
                detail = detail, sourceScreen = "MEDIA"
            )
        }
        Store.save(ctx, data.copy(jobRecords = records.takeLast(500)))
        if (status == "download_ready") {
            notifyUser(ctx, "⬇ التنزيل جاهز: $name", detail.ifBlank { "في مجلد التنزيلات" },
                dest = NotifDest.screen("JOBS"))
        } else if (status == "failed") {
            notifyUser(ctx, "⚠️ فشل تنزيل: $name", detail, dest = NotifDest.screen("JOBS"))
        }
    } catch (e: Exception) { }
}

// ---------- استوديو محتوى Arab AI Lab ----------

internal val STUDIO_KINDS = listOf("شخصية", "صوت", "أسلوب", "قالب")

internal fun builtinStudioItems(): List<StudioItem> = listOf(
    StudioItem(
        id = "studio-persona-presenter", kind = "شخصية", builtin = true,
        title = "مقدم Arab AI Lab",
        body = "مقدم عربي ودود وواثق، يشرح الذكاء الاصطناعي ببساطة ومثال عملي، " +
            "لا مبالغة ولا وعود كاذبة، ويختم بسؤال للمتابعين."
    ),
    StudioItem(
        id = "studio-persona-boy", kind = "شخصية", builtin = true,
        title = "راوي قصص الأطفال",
        body = "راوٍ دافئ وبطيء، جمل قصيرة وصور حسية، عبرة واحدة لطيفة في النهاية " +
            "دون وعظ مباشر، مناسب لصوت طفل/راوٍ صغير."
    ),
    StudioItem(
        id = "studio-voice-levantine", kind = "صوت", builtin = true,
        title = "صوت شامي للريلز",
        body = "لهجة شامية واضحة، إيقاع سريع نسبيًا، وقفات قصيرة بعد الخطاف، " +
            "نطق دقيق للمصطلحات الإنجليزية مع شرحها عربيًا."
    ),
    StudioItem(
        id = "studio-voice-boy", kind = "صوت", builtin = true,
        title = "صوت الولد المعتمد",
        body = "صوت ولد صغير دافئ (الوصفة المعتمدة عند عبد)، إيقاع هادئ وتشكيل خفيف " +
            "عند الحاجة لسلامة النطق."
    ),
    StudioItem(
        id = "studio-style-hook", kind = "أسلوب", builtin = true,
        title = "خطاف 3 ثوانٍ",
        body = "ابدأ بسؤال أو نتيجة مفاجئة في أول 3 ثوانٍ، فكرة واحدة فقط، " +
            "مثال عملي، ثم خطوة تطبيق وخاتمة بسؤال."
    ),
    StudioItem(
        id = "studio-template-reel", kind = "قالب", builtin = true,
        title = "ريل شامي 20-30 ثانية",
        body = "اكتب سكربت ريل باللهجة الشامية 20-30 ثانية عن: {الموضوع}\n" +
            "الخطاف أول 3 ثوانٍ، فكرة واحدة، مثال عملي، خاتمة بسؤال.\n" +
            "أضف: نص الشاشة سطرًا سطرًا، الكابشن، و3-5 هاشتاغات. لا ادعاءات غير مثبتة."
    ),
    StudioItem(
        id = "studio-template-story", kind = "قالب", builtin = true,
        title = "قصة أطفال قصيرة",
        body = "اكتب قصة أطفال عربية قصيرة (نحو 60-90 ثانية قراءة) عن: {الموضوع}\n" +
            "بطل واحد، مشكلة بسيطة، محاولة، حل لطيف، عبرة واحدة دون وعظ. " +
            "جمل قصيرة مناسبة للتعليق الصوتي، مع تقسيم مشاهد للصور."
    ),
    StudioItem(
        id = "studio-template-post", kind = "قالب", builtin = true,
        title = "منشور Arab AI Lab",
        body = "اكتب منشورًا عربيًا قصيرًا عن: {الموضوع}\n" +
            "فائدة واحدة عملية، خطوات مرقمة، تحذير صادق إن وجد، وسؤال ختامي. " +
            "بلا روابط مخترعة وبلا وعود مبالغ فيها."
    ),
    StudioItem(
        id = "studio-template-ugc", kind = "قالب", builtin = true,
        title = "UGC تجربة أداة",
        body = "اكتب نص UGC بصيغة تجربة شخصية صادقة عن: {الموضوع}\n" +
            "المشكلة، ما جرّبته فعلًا، النتيجة، لمن ينفع ولمن لا ينفع، " +
            "ودعوة لتجربته دون ادعاء ربح أو نتيجة مضمونة."
    )
)

@Composable
internal fun StudioScreen(
    data: AppData, update: (AppData) -> Unit,
    showNotice: (String) -> Unit, go: (Screen) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var kindFilter by remember { mutableStateOf("الكل") }
    var editingItem by remember { mutableStateOf<StudioItem?>(null) }
    var creatingItem by remember { mutableStateOf(false) }
    var editingDraft by remember { mutableStateOf<ContentDraft?>(null) }
    var topic by remember { mutableStateOf("") }
    var templateId by remember { mutableStateOf("") }
    var personaId by remember { mutableStateOf("") }
    var botId by remember { mutableStateOf("") }
    var roomKey by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (data.studioItems.isEmpty()) {
            update(data.copy(studioItems = builtinStudioItems()))
        }
    }
    val items = if (data.studioItems.isEmpty()) builtinStudioItems() else data.studioItems
    val templates = items.filter { it.kind == "قالب" }
    val personas = items.filter { it.kind != "قالب" }
    val apiBots = data.bots.filter { it.kind == "api" && it.enabled && !it.paused }
    val roomOptions = listOf("" to "بلا غرفة") +
        data.chatRooms.map { it.id to it.name } +
        data.hostedRoomPrefs.map { "hosted:${it.roomId}" to "${it.roomName} ☁️" }

    fun generate() {
        if (topic.isBlank()) { showNotice("اكتب موضوع المسودة أولًا."); return }
        val template = templates.firstOrNull { it.id == templateId } ?: templates.firstOrNull()
        val persona = personas.firstOrNull { it.id == personaId }
        val bot = apiBots.firstOrNull { it.id == botId } ?: fastBot(data)
        if (bot == null) {
            showNotice("لا يوجد بوت API بمفتاح للتوليد. أضف بوتًا من BotFather عبد ثم عد.")
            return
        }
        val roomName = roomOptions.firstOrNull { it.first == roomKey }?.second ?: ""
        val jobId = newId()
        val draftId = newId()
        generating = true
        update(
            data.copy(
                studioItems = items,
                jobRecords = data.jobRecords + JobRecord(
                    id = jobId, title = "توليد مسودة: ${topic.take(60)}",
                    kind = "استوديو", status = "running", sourceScreen = "STUDIO",
                    sourceId = draftId, roomKey = roomKey
                )
            )
        )
        scope.launch(Dispatchers.IO) {
            val system = buildString {
                append("أنت كاتب محتوى Arab AI Lab. أنتج مسودة فقط لمراجعة عبد وموافقته، ")
                append("لا تنشر ولا تدّعِ أنك نشرت. التزم الصدق ولا تخترع روابط أو نتائج.\n")
                if (persona != null) append("الشخصية/الصوت/الأسلوب «${persona.title}»: ${persona.body}\n")
                val memory = memoryContext(Store.load(ctx), roomKey)
                if (memory.isNotBlank()) append(memory).append("\n")
            }
            val material = (template?.body ?: "اكتب مسودة محتوى عربية عن: {الموضوع}")
                .replace("{الموضوع}", topic.trim())
            val result = try {
                ProviderClient.call(ctx, bot.copy(maxTokens = 3072), system, material).text.trim()
            } catch (e: Exception) {
                ""
            }
            val fresh = Store.load(ctx)
            if (result.isBlank()) {
                Store.save(ctx, fresh.copy(jobRecords = fresh.jobRecords.map {
                    if (it.id == jobId) it.copy(
                        status = "failed", detail = "تعذر التوليد من ${bot.name}",
                        updatedAt = System.currentTimeMillis()
                    ) else it
                }))
                notifyUser(ctx, "⚠️ فشل توليد مسودة الاستوديو", topic.take(120),
                        dest = NotifDest.screen("STUDIO"))
            } else {
                val draft = ContentDraft(
                    id = draftId, title = topic.trim().take(80), topic = topic.trim(),
                    templateId = template?.id ?: "", personaId = persona?.id ?: "",
                    body = result, status = "مسودة", botId = bot.id,
                    roomKey = roomKey, roomName = if (roomKey.isBlank()) "" else roomName
                )
                Store.save(
                    ctx, fresh.copy(
                        contentDrafts = fresh.contentDrafts + draft,
                        jobRecords = fresh.jobRecords.map {
                            if (it.id == jobId) it.copy(
                                status = "approval", detail = "مسودة بانتظار مراجعتك",
                                updatedAt = System.currentTimeMillis()
                            ) else it
                        }
                    )
                )
                notifyUser(ctx, "🎬 مسودة استوديو جاهزة للمراجعة", draft.title,
                        dest = NotifDest.screen("STUDIO"))
            }
            withContext(Dispatchers.Main) { generating = false }
        }
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("🎬 استوديو محتوى Arab AI Lab")
            Text(
                "شخصيات وأصوات وأساليب وقوالب UGC وريلز شامية وقصص أطفال ومنشورات. " +
                    "التوليد مسودة لمراجعتك وموافقتك فقط — لا نشر تلقائي خارجي أبدًا.",
                fontSize = 13.sp
            )
            Gap(8)
            Text("توليد مسودة جديدة", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Field("الموضوع", topic, { topic = it }, singleLine = false, minLines = 2)
            Text("القالب", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            ChipRow(
                templates.map { it.title },
                templates.firstOrNull { it.id == templateId }?.title ?: templates.firstOrNull()?.title ?: ""
            ) { title -> templateId = templates.firstOrNull { it.title == title }?.id ?: "" }
            Text("الشخصية/الصوت/الأسلوب", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            ChipRow(
                listOf("بلا") + personas.map { "${it.kind}: ${it.title}" },
                personas.firstOrNull { it.id == personaId }
                    ?.let { "${it.kind}: ${it.title}" } ?: "بلا"
            ) { label ->
                personaId = personas.firstOrNull { "${it.kind}: ${it.title}" == label }?.id ?: ""
            }
            Text("بوت التوليد", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            ChipRow(
                listOf("السريع تلقائيًا") + apiBots.map { "${it.name} @${it.username}" },
                apiBots.firstOrNull { it.id == botId }
                    ?.let { "${it.name} @${it.username}" } ?: "السريع تلقائيًا"
            ) { label ->
                botId = apiBots.firstOrNull { "${it.name} @${it.username}" == label }?.id ?: ""
            }
            Text("غرفة مرتبطة (اختياري)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            ChipRow(
                roomOptions.map { it.second },
                roomOptions.firstOrNull { it.first == roomKey }?.second ?: "بلا غرفة"
            ) { label -> roomKey = roomOptions.firstOrNull { it.second == label }?.first ?: "" }
            Button(
                enabled = !generating,
                onClick = { generate() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .semantics { contentDescription = "توليد مسودة محتوى" }
            ) { Text(if (generating) "جارٍ التوليد…" else "✨ توليد مسودة للمراجعة") }
            Gap(10)
            Text("مسوداتي (${data.contentDrafts.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        if (data.contentDrafts.isEmpty()) {
            item { EmptyHint("لا مسودات بعد. اكتب موضوعًا واختر قالبًا ثم «توليد مسودة».") }
        }
        items(data.contentDrafts.sortedByDescending { it.updatedAt }, key = { it.id }) { draft ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(draft.title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "${draft.status} • ${fmtWhen(draft.updatedAt)}" +
                            if (draft.roomName.isNotBlank()) " • ${draft.roomName}" else "",
                        fontSize = 12.sp
                    )
                    Text(draft.body.take(700), fontSize = 13.sp)
                    if (draft.history.isNotBlank()) {
                        Text(
                            "نسخ سابقة محفوظة: ${draft.history.split("\n---نسخة---\n").size}",
                            fontSize = 12.sp
                        )
                    }
                    Gap(4)
                    SmallButtons(
                        "تحرير/مراجعة" to { editingDraft = draft },
                        "اعتماد ✅" to {
                            update(data.copy(contentDrafts = data.contentDrafts.map {
                                if (it.id == draft.id) it.copy(
                                    status = "معتمدة", updatedAt = System.currentTimeMillis()
                                ) else it
                            }))
                            showNotice("اعتُمدت المسودة. النشر بيدك دائمًا.")
                        },
                        "رفض" to {
                            update(data.copy(contentDrafts = data.contentDrafts.map {
                                if (it.id == draft.id) it.copy(
                                    status = "مرفوضة", updatedAt = System.currentTimeMillis()
                                ) else it
                            }))
                        },
                        "نسخ" to { copyText(ctx, draft.title, draft.body) },
                        "مشاركة" to { shareText(ctx, draft.title, draft.body) }
                    )
                    if (draft.status == "معتمدة" && draft.roomKey.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                scope.launch(Dispatchers.IO) {
                                    val result = try {
                                        deliverScheduled(ctx, draft.roomKey, draft.body)
                                    } catch (e: Exception) {
                                        "تعذر: ${e.message ?: "خطأ"}"
                                    }
                                    notifyUser(ctx, "🎬 مسودة معتمدة إلى الغرفة", result,
                                            dest = NotifDest.fromRoomKey(draft.roomKey, draft.roomName, "STUDIO"))
                                }
                                showNotice("تُرسل المسودة المعتمدة إلى غرفتها فقط، لا نشر خارجي.")
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("إرسال المعتمدة إلى غرفتها") }
                    }
                }
            }
        }
        item {
            Gap(10)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "عناصر الاستوديو", fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { creatingItem = true }) { Text("＋ عنصر") }
            }
            ChipRow(listOf("الكل") + STUDIO_KINDS, kindFilter) { kindFilter = it }
        }
        items(
            items.filter { kindFilter == "الكل" || it.kind == kindFilter },
            key = { it.id }
        ) { item ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .clickable { editingItem = item }
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("${item.kind} • ${item.title}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(item.body.take(350), fontSize = 13.sp)
                    val linkedBot = data.bots.firstOrNull { it.id == item.botId }
                    if (linkedBot != null || item.roomName.isNotBlank()) {
                        Text(
                            listOfNotNull(
                                linkedBot?.let { "بوت: ${it.name} @${it.username}" },
                                item.roomName.takeIf { it.isNotBlank() }?.let { "غرفة: $it" }
                            ).joinToString(" • "),
                            fontSize = 12.sp
                        )
                    }
                    SmallButtons(
                        "تحرير وربط" to { editingItem = item },
                        "حذف" to {
                            update(data.copy(studioItems = items.filter { it.id != item.id }))
                        }
                    )
                }
            }
        }
        item {
            Gap(6)
            OutlinedButton(
                onClick = { go(Screen.JOBS) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("🧾 متابعة أعمال الاستوديو في لوحة المهام") }
        }
    }

    if (creatingItem || editingItem != null) {
        StudioItemDialog(
            initial = editingItem,
            data = data,
            onDismiss = { creatingItem = false; editingItem = null },
            onSave = { saved ->
                val base = if (data.studioItems.isEmpty()) items else data.studioItems
                update(
                    data.copy(
                        studioItems = if (base.any { it.id == saved.id }) {
                            base.map { if (it.id == saved.id) saved else it }
                        } else base + saved
                    )
                )
                creatingItem = false; editingItem = null
            }
        )
    }
    editingDraft?.let { draft ->
        var body by remember(draft.id) { mutableStateOf(draft.body) }
        AlertDialog(
            onDismissRequest = { editingDraft = null },
            title = { Text("مراجعة مسودة: ${draft.title}") },
            text = {
                Column {
                    Text(
                        "الحفظ يبقي النسخة السابقة في السجل. الاعتماد لا ينشر شيئًا خارجيًا.",
                        fontSize = 12.sp
                    )
                    Field("نص المسودة", body, { body = it }, singleLine = false, minLines = 8)
                }
            },
            confirmButton = {
                Button(onClick = {
                    update(data.copy(contentDrafts = data.contentDrafts.map {
                        if (it.id == draft.id) it.copy(
                            body = body,
                            history = if (body != draft.body) {
                                listOf(draft.history, draft.body)
                                    .filter { h -> h.isNotBlank() }
                                    .joinToString("\n---نسخة---\n")
                            } else draft.history,
                            updatedAt = System.currentTimeMillis()
                        ) else it
                    }))
                    editingDraft = null
                }) { Text("حفظ نسخة جديدة") }
            },
            dismissButton = {
                TextButton(onClick = { editingDraft = null }) { Text("إغلاق") }
            }
        )
    }
}

@Composable
private fun StudioItemDialog(
    initial: StudioItem?, data: AppData,
    onDismiss: () -> Unit, onSave: (StudioItem) -> Unit
) {
    var kind by remember { mutableStateOf(initial?.kind ?: "شخصية") }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var body by remember { mutableStateOf(initial?.body ?: "") }
    var botId by remember { mutableStateOf(initial?.botId ?: "") }
    var roomKey by remember { mutableStateOf(initial?.roomKey ?: "") }
    val roomOptions = listOf("" to "بلا غرفة") +
        data.chatRooms.map { it.id to it.name } +
        data.hostedRoomPrefs.map { "hosted:${it.roomId}" to "${it.roomName} ☁️" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "عنصر استوديو جديد" else "تحرير عنصر استوديو") },
        text = {
            Column {
                ChipRow(STUDIO_KINDS, kind) { kind = it }
                Field("العنوان", title, { title = it })
                Field("الوصف/القالب — استخدم {الموضوع} في القوالب", body, { body = it },
                    singleLine = false, minLines = 5)
                Text("ربط ببوت", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                ChipRow(
                    listOf("بلا بوت") + data.bots.map { "${it.name} @${it.username}" },
                    data.bots.firstOrNull { it.id == botId }
                        ?.let { "${it.name} @${it.username}" } ?: "بلا بوت"
                ) { label ->
                    botId = data.bots.firstOrNull { "${it.name} @${it.username}" == label }?.id ?: ""
                }
                Text("ربط بغرفة", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                ChipRow(
                    roomOptions.map { it.second },
                    roomOptions.firstOrNull { it.first == roomKey }?.second ?: "بلا غرفة"
                ) { label -> roomKey = roomOptions.firstOrNull { it.second == label }?.first ?: "" }
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank(),
                onClick = {
                    onSave(
                        StudioItem(
                            id = initial?.id ?: newId(), kind = kind,
                            title = title.trim(), body = body.trim(), botId = botId,
                            roomKey = roomKey,
                            roomName = if (roomKey.isBlank()) "" else
                                roomOptions.firstOrNull { it.first == roomKey }?.second ?: "",
                            builtin = initial?.builtin ?: false,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            ) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

// ---------- إدارة MCP آمن ----------

internal data class McpTokenUi(
    val id: String, val name: String, val scopes: String,
    val disabled: Boolean, val created: Long, val lastUsed: Long,
    val expiresAt: Long = 0L, val rateLimit: Int = 60,
    val requestsTotal: Long = 0L, val minuteUsed: Int = 0,
    val expired: Boolean = false
)

internal data class McpApprovalUi(
    val id: String, val tool: String, val summary: String,
    val status: String, val created: Long
)

@Composable
internal fun McpScreen(
    data: AppData, update: (AppData) -> Unit, showNotice: (String) -> Unit,
    go: (Screen) -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tokens by remember { mutableStateOf<List<McpTokenUi>>(emptyList()) }
    var approvals by remember { mutableStateOf<List<McpApprovalUi>>(emptyList()) }
    var audit by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var writeScope by remember { mutableStateOf(false) }
    var createdToken by remember { mutableStateOf("") }

    fun hostedReady(): Pair<String, String>? {
        val url = data.settings.hostedUrl.trim()
        val admin = SecureStore.secret(ctx, "hosted-admin")
        if (url.isBlank() || admin.isBlank()) {
            error = "هيّئ رابط المحرك المستضاف وتوكن إدارته من «المزيد ← المحرك المستضاف» أولًا."
            return null
        }
        return url to admin
    }

    fun refresh() {
        val ready = hostedReady() ?: return
        loading = true; error = ""
        scope.launch(Dispatchers.IO) {
            try {
                val tokenArr = HostedClient.adminJson(ready.first, "/api/mcp/tokens", ready.second)
                    .optJSONArray("tokens") ?: JSONArray()
                val parsedTokens = (0 until tokenArr.length()).map {
                    val o = tokenArr.getJSONObject(it)
                    McpTokenUi(
                        o.optString("id"), o.optString("name"), o.optString("scopes"),
                        o.optBoolean("disabled"), o.optLong("created"), o.optLong("last_used_at"),
                        o.optLong("expires_at"), o.optInt("rate_limit", 60),
                        o.optLong("requests_total"), o.optInt("minute_used"),
                        o.optBoolean("expired")
                    )
                }
                val approvalArr = HostedClient.adminJson(ready.first, "/api/mcp/approvals", ready.second)
                    .optJSONArray("approvals") ?: JSONArray()
                val parsedApprovals = (0 until approvalArr.length()).map {
                    val o = approvalArr.getJSONObject(it)
                    McpApprovalUi(
                        o.optString("id"), o.optString("tool"), o.optString("summary"),
                        o.optString("status"), o.optLong("created")
                    )
                }
                val auditArr = HostedClient.adminJson(ready.first, "/api/mcp/audit", ready.second)
                    .optJSONArray("events") ?: JSONArray()
                val parsedAudit = (0 until auditArr.length()).map {
                    val o = auditArr.getJSONObject(it)
                    "${fmtWhen(o.optLong("created"))} • ${o.optString("event")} • ${o.optString("detail")}"
                }
                withContext(Dispatchers.Main) {
                    tokens = parsedTokens; approvals = parsedApprovals; audit = parsedAudit
                    loading = false
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    loading = false
                    error = "تعذر جلب MCP: ${hostedErrorAr(e)}"
                }
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("🔌 MCP آمن خاص بنا")
            Text(
                "نقطة MCP على محركك المستضاف تعطي أي وكيل تختاره أدوات ضيقة: " +
                    "قراءة غرف ورسائل وبحث وذاكرة ومهام وملفات، وإنشاء مهمة أو إرسال رسالة " +
                    "بموافقتك داخل التطبيق قبل التنفيذ. التوكن مستقل ويُلغى فورًا، " +
                    "وصلاحياته قراءة فقط افتراضيًا.",
                fontSize = 13.sp
            )
            Gap(6)
            if (error.isNotBlank()) {
                Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }
            SmallButtons(
                "🧭 معالج ربط MCP بضغطة" to { go(Screen.MCPWIZARD) },
                "🩺 تشخيص صحة المحرك" to { go(Screen.DIAGNOSTICS) }
            )
            Gap(6)
            OutlinedButton(
                enabled = !loading, onClick = { refresh() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text(if (loading) "جارٍ الجلب…" else "🔄 تحديث توكنات وموافقات MCP") }
            Gap(8)
            Text("توكن MCP جديد", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Field("اسم التوكن — مثال: وكيل البحث", newName, { newName = it })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = writeScope, onCheckedChange = { writeScope = it })
                HGap(8)
                Text(
                    "صلاحية كتابة (إنشاء مهمة/إرسال رسالة) — تبقى بموافقتك قبل التنفيذ",
                    fontSize = 13.sp, modifier = Modifier.weight(1f)
                )
            }
            Button(
                enabled = newName.isNotBlank() && !loading,
                onClick = {
                    val ready = hostedReady() ?: return@Button
                    loading = true
                    scope.launch(Dispatchers.IO) {
                        try {
                            val j = HostedClient.adminJson(
                                ready.first, "/api/mcp/tokens", ready.second,
                                JSONObject().apply {
                                    put("name", newName.trim())
                                    put("scopes", if (writeScope) "read,write" else "read")
                                }
                            )
                            withContext(Dispatchers.Main) {
                                createdToken = j.optString("token")
                                newName = ""; writeScope = false; loading = false
                                refresh()
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                loading = false; error = "تعذر إنشاء التوكن: ${hostedErrorAr(e)}"
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) { Text("إنشاء توكن MCP") }
            Gap(8)
            OutlinedButton(
                onClick = {
                    val ready = hostedReady() ?: return@OutlinedButton
                    loading = true
                    scope.launch(Dispatchers.IO) {
                        try {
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
                                    put("kind", "task"); put("ref_id", t.id)
                                    put("title", t.title)
                                    put("body", listOf(t.status, t.priority, t.due, t.goal, t.notes)
                                        .filter { it.isNotBlank() }.joinToString(" • ").take(2000))
                                })
                            }
                            data.attachments.forEach { a ->
                                items.put(JSONObject().apply {
                                    put("kind", "file"); put("ref_id", a.id)
                                    put("title", a.fileName)
                                    put("body", listOf(a.kind, a.mime, "${a.sizeBytes} بايت", a.outline)
                                        .filter { it.isNotBlank() }.joinToString(" • ").take(2000))
                                })
                            }
                            HostedClient.adminJson(
                                ready.first, "/api/mcp/sync", ready.second,
                                JSONObject().put("items", items)
                            )
                            withContext(Dispatchers.Main) {
                                loading = false
                                showNotice("زُامنت الذاكرة والمهام وبيانات الملفات الوصفية إلى MCP (${items.length()} بندًا) دون نصوص مرفقات كاملة.")
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                loading = false; error = "تعذر المزامنة: ${hostedErrorAr(e)}"
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("مزامنة الذاكرة والمهام والملفات إلى MCP") }
            Gap(6)
            val endpoint = data.settings.hostedUrl.trim().trimEnd('/') + "/mcp"
            Text("رابط MCP: $endpoint", fontSize = 12.sp)
            SmallButtons(
                "نسخ إعداد الربط" to {
                    copyText(
                        ctx, "إعداد MCP",
                        "{\n  \"mcpServers\": {\n    \"abd-engine\": {\n" +
                            "      \"url\": \"$endpoint\",\n" +
                            "      \"headers\": { \"Authorization\": \"Bearer <MCP_TOKEN>\" }\n" +
                            "    }\n  }\n}"
                    )
                },
                "نسخ مثال فحص" to {
                    copyText(
                        ctx, "فحص MCP",
                        "curl -X POST \"$endpoint\" \\\n" +
                            "  -H \"Authorization: Bearer <MCP_TOKEN>\" \\\n" +
                            "  -H \"Content-Type: application/json\" \\\n" +
                            "  -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}'"
                    )
                }
            )
            Gap(10)
            Text("موافقات MCP المعلقة", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        val pending = approvals.filter { it.status == "pending" }
        if (pending.isEmpty()) {
            item { EmptyHint("لا موافقات MCP معلقة. أي إنشاء مهمة أو إرسال رسالة من وكيل سيظهر هنا قبل التنفيذ.") }
        }
        items(pending, key = { it.id }) { approval ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("🖐 ${approval.tool}", fontWeight = FontWeight.Bold)
                    Text(approval.summary, fontSize = 13.sp)
                    Text(fmtWhen(approval.created), fontSize = 12.sp)
                    SmallButtons(
                        "اعتماد وتنفيذ ✅" to {
                            val ready = hostedReady()
                            if (ready != null) scope.launch(Dispatchers.IO) {
                                try {
                                    HostedClient.adminJson(
                                        ready.first,
                                        "/api/mcp/approvals/${approval.id}/approve",
                                        ready.second, JSONObject()
                                    )
                                    withContext(Dispatchers.Main) {
                                        showNotice("اعتُمد ونُفّذ طلب MCP."); refresh()
                                    }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        error = "تعذر الاعتماد: ${hostedErrorAr(e)}"
                                    }
                                }
                            }
                        },
                        "رفض" to {
                            val ready = hostedReady()
                            if (ready != null) scope.launch(Dispatchers.IO) {
                                try {
                                    HostedClient.adminJson(
                                        ready.first,
                                        "/api/mcp/approvals/${approval.id}/reject",
                                        ready.second, JSONObject()
                                    )
                                    withContext(Dispatchers.Main) { refresh() }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        error = "تعذر الرفض: ${hostedErrorAr(e)}"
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
            Text("توكنات MCP (${tokens.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        if (tokens.isEmpty()) {
            item { EmptyHint("لا توكنات MCP بعد. أنشئ واحدًا بقراءة فقط أولًا.") }
        }
        items(tokens, key = { it.id }) { token ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "${if (token.disabled) "⛔" else "🔑"} ${token.name}",
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "صلاحيات: ${token.scopes} • أُنشئ ${fmtWhen(token.created)}" +
                            if (token.lastUsed > 0) " • آخر استعمال ${fmtWhen(token.lastUsed)}" else "",
                        fontSize = 12.sp
                    )
                    Text(
                        "الآن ${token.minuteUsed}/${token.rateLimit} طلبًا/دقيقة • " +
                            "المجموع ${token.requestsTotal}" +
                            if (token.expired) " • ⌛ منتهي الصلاحية"
                            else if (token.expiresAt > 0) " • ينتهي ${fmtJordan(token.expiresAt)}"
                            else " • بلا انتهاء",
                        fontSize = 12.sp
                    )
                    if (!token.disabled) {
                        OutlinedButton(
                            onClick = {
                                val ready = hostedReady()
                                if (ready != null) scope.launch(Dispatchers.IO) {
                                    try {
                                        HostedClient.adminJson(
                                            ready.first, "/api/mcp/tokens/${token.id}/revoke",
                                            ready.second, JSONObject()
                                        )
                                        withContext(Dispatchers.Main) {
                                            showNotice("أُلغي توكن MCP فورًا."); refresh()
                                        }
                                    } catch (e: Exception) {
                                        withContext(Dispatchers.Main) {
                                            error = "تعذر الإلغاء: ${hostedErrorAr(e)}"
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) { Text("إلغاء فوري") }
                    }
                }
            }
        }
        item {
            Gap(10)
            Text("سجل تدقيق MCP", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (audit.isEmpty()) Text("لا أحداث بعد.", fontSize = 13.sp)
            audit.take(30).forEach { Text("• $it", fontSize = 12.sp) }
        }
    }

    if (createdToken.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { createdToken = "" },
            title = { Text("توكن MCP — يظهر مرة واحدة") },
            text = {
                Column {
                    MaskedSecretText(createdToken)
                    Gap(6)
                    Text(
                        "انسخه الآن إلى وكيلك. لا يُحفظ في التطبيق ولا يظهر ثانية؛ " +
                            "إن ضاع ألغه وأنشئ غيره.",
                        fontSize = 13.sp
                    )
                }
            },
            confirmButton = {
                Button(onClick = { copyText(ctx, "توكن MCP", createdToken) }) {
                    Text("نسخ التوكن")
                }
            },
            dismissButton = {
                TextButton(onClick = { createdToken = "" }) { Text("حفظته، إغلاق") }
            }
        )
    }
}
