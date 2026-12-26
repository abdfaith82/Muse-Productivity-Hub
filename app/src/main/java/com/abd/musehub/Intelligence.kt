package com.abd.musehub

// v3.23: حزمة الذكاء الأولى — ذاكرة عبد والفريق، ضغط سياق الغرف،
// استخراج مهام وقرارات ومواعيد وأسئلة معلقة، ومهام ورسائل مجدولة بموافقة.
// قواعد صارمة: لا حفظ ذاكرة تلقائيًا من محتوى غير موثوق (اقتراح + موافقة
// عبد بضغطة فقط)، ولا إرسال/نشر خارجي من مجدول دون نقطة موافقة إن طُلبت،
// والإيقاف الفوري وحدود الأدوار محترمة، والعمل خفيف على البطارية والبيانات.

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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal val MEMORY_KINDS = listOf("حقيقة", "تفضيل", "قرار", "قاعدة")
internal val JOB_REPEATS = listOf("مرة", "يوميًا", "أسبوعيًا")

// ---------- سياق الذاكرة والملخص (يُحقن مختصرًا في بوتات API) ----------

/** ذاكرة سارية لهذه الغرفة: مفعّلة، غير منتهية، عامة أو خاصة بالغرفة. */
internal fun memoryContext(data: AppData, roomKey: String): String {
    val now = System.currentTimeMillis()
    val facts = data.memoryFacts.filter {
        it.enabled && it.text.isNotBlank() &&
            (it.expiresAt == 0L || it.expiresAt > now) &&
            (it.roomKey.isBlank() || it.roomKey == roomKey)
    }
    if (facts.isEmpty()) return ""
    val body = facts.joinToString("\n") { "- [${it.kind}] ${it.text.trim()}" }.take(1500)
    return "\n🧠 ذاكرة وافق عليها عبد بنفسه (التزم بها، ولا تخترع ذاكرة أخرى):\n$body"
}

/** ملخص الغرفة الحي إن وجد، بصيغة مضغوطة للسياق. */
internal fun summaryContext(data: AppData, roomKey: String): String {
    val s = data.roomSummaries.firstOrNull { it.roomKey == roomKey } ?: return ""
    val parts = listOf(
        "الهدف" to s.goal, "القرارات" to s.decisions,
        "المهام المفتوحة" to s.openTasks, "آخر النتائج" to s.lastResults
    ).filter { it.second.isNotBlank() }
    if (parts.isEmpty()) return ""
    return "\n📌 ملخص الغرفة الحي (ضغط سياق بدل التاريخ الطويل، والأصل محفوظ للبحث):\n" +
        parts.joinToString("\n") { "${it.first}: ${it.second.trim()}" }.take(2000)
}

/** بوت سريع للتلخيص والاستخراج: بوت القائد الصوتي إن كان API، وإلا أول بوت API مفعّل. */
internal fun fastBot(data: AppData): BotDef? {
    val chosen = data.bots.firstOrNull { it.id == data.settings.voiceFastBotId }
    if (chosen != null && chosen.kind == "api" && chosen.enabled && !chosen.paused) return chosen
    return data.bots.firstOrNull { it.kind == "api" && it.enabled && !it.paused && it.model.isNotBlank() }
}

/** نداء نموذج سريع بمهمة واحدة. يرمي استثناءً برسالة عربية عند غياب نموذج. */
internal fun callFast(ctx: Context, data: AppData, system: String, material: String): String {
    val bot = fastBot(data) ?: throw IllegalStateException(
        "لا يوجد بوت API مفعّل بنموذج للتلخيص/الاستخراج. أضف بوتًا بمفتاح من BotFather عبد، أو اكتب الملخص يدويًا — لن نخترع نموذجًا."
    )
    return ProviderClient.call(ctx, bot.copy(maxTokens = 2048), system, material).text.trim()
}

/** استخراج أول كائن/مصفوفة JSON من رد نموذج قد يحمل شرحًا حوله. */
internal fun extractJson(text: String): String {
    val start = text.indexOfFirst { it == '{' || it == '[' }
    if (start < 0) return ""
    val end = maxOf(text.lastIndexOf('}'), text.lastIndexOf(']'))
    return if (end > start) text.substring(start, end + 1) else ""
}

internal data class ExtractedItem(
    val kind: String, // مهمة/قرار/موعد/سؤال معلق
    val title: String,
    val due: String = "",
    val sourceMsgId: String = ""
)

/** استخراج بالنموذج السريع، واحتياطي محلي بقواعد عربية عند غياب نموذج. */
internal fun extractItems(ctx: Context, data: AppData, msgs: List<Triple<String, String, String>>): Pair<List<ExtractedItem>, String> {
    val material = msgs.takeLast(60).joinToString("\n") { "[${it.first}] ${it.second}: ${it.third.take(500)}" }
    if (fastBot(data) != null) {
        val reply = callFast(
            ctx, data,
            "أنت مستخرج دقيق. من محضر الغرفة استخرج فقط ما ورد فعلًا: مهام وقرارات ومواعيد وأسئلة معلقة. " +
                "أعد JSON فقط بصيغة {\"items\":[{\"kind\":\"مهمة|قرار|موعد|سؤال معلق\",\"title\":\"...\",\"due\":\"YYYY-MM-DD أو فارغ\",\"msg\":\"رقم الرسالة بين القوسين\"}]} " +
                "بلا شرح وبلا اختراع. إن لم يوجد شيء أعد {\"items\":[]}.",
            material
        )
        val json = extractJson(reply)
        if (json.isNotBlank()) {
            val arr = try {
                JSONObject(json).optJSONArray("items") ?: JSONArray()
            } catch (e: Exception) { JSONArray() }
            val out = mutableListOf<ExtractedItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").trim()
                if (title.isBlank()) continue
                out += ExtractedItem(
                    kind = o.optString("kind", "مهمة").ifBlank { "مهمة" },
                    title = title.take(200),
                    due = o.optString("due").trim(),
                    sourceMsgId = o.optString("msg").trim()
                )
            }
            return out to "استُخرجت بنموذج ${fastBot(data)?.name} — راجعها قبل القبول."
        }
    }
    // احتياطي محلي صادق: قواعد نصية بسيطة، لا ادعاء فهم
    val out = mutableListOf<ExtractedItem>()
    for ((id, _, text) in msgs.takeLast(60)) {
        for (line in text.lines().map { it.trim() }.filter { it.length in 6..200 }) {
            val kind = when {
                line.startsWith("قرار") || line.contains("قررنا") || line.contains("اتفقنا") -> "قرار"
                line.contains("موعد") || Regex("\\d{4}-\\d{2}-\\d{2}").containsMatchIn(line) -> "موعد"
                line.endsWith("؟") || line.endsWith("?") -> "سؤال معلق"
                line.startsWith("مهمة") || line.contains("يجب ") || line.contains("المطلوب") ||
                    line.startsWith("- [ ]") || line.startsWith("التالي:") -> "مهمة"
                else -> ""
            }
            if (kind.isNotBlank() && out.none { it.title == line }) {
                val due = Regex("\\d{4}-\\d{2}-\\d{2}").find(line)?.value ?: ""
                out += ExtractedItem(kind, line.removePrefix("- [ ]").trim(), due, id)
            }
            if (out.size >= 30) break
        }
        if (out.size >= 30) break
    }
    return out to "لا نموذج سريع متاح، فاستُخرجت بقواعد محلية بسيطة — راجعها جيدًا قبل القبول."
}

/** اقتراح ذاكرة من محادثة: اقتراح فقط، الحفظ بموافقة عبد بضغطة. */
internal fun suggestMemory(ctx: Context, data: AppData, msgs: List<Triple<String, String, String>>): List<Pair<String, String>> {
    if (fastBot(data) == null) throw IllegalStateException(
        "لا يوجد بوت API مفعّل لاقتراح الذاكرة. أضف بوتًا بمفتاح، أو أضف الذاكرة يدويًا من شاشة «ماذا يتذكر عني؟»."
    )
    val material = msgs.takeLast(40).joinToString("\n") { "${it.second}: ${it.third.take(400)}" }
    val reply = callFast(
        ctx, data,
        "اقترح حقائق وتفضيلات وقرارات وقواعد ثابتة عن عبد وفريقه وردت فعلًا في المحضر، تصلح ذاكرة دائمة. " +
            "لا تقترح أسرارًا ولا توكنات ولا كلمات مرور ولا بيانات حساسة، ولا تخترع. " +
            "أعد JSON فقط: {\"items\":[{\"kind\":\"حقيقة|تفضيل|قرار|قاعدة\",\"text\":\"...\"}]} بحد أقصى 8.",
        material
    )
    val json = extractJson(reply)
    if (json.isBlank()) return emptyList()
    val arr = try { JSONObject(json).optJSONArray("items") ?: JSONArray() } catch (e: Exception) { JSONArray() }
    val out = mutableListOf<Pair<String, String>>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val text = o.optString("text").trim()
        if (text.isNotBlank()) out += o.optString("kind", "حقيقة").ifBlank { "حقيقة" } to text.take(300)
    }
    return out
}

/** تحديث ملخص غرفة بالنموذج السريع مع إبقاء تحرير عبد ممكنًا بعدها. */
internal fun summarizeRoom(
    ctx: Context, data: AppData, roomName: String,
    msgs: List<Triple<String, String, String>>, old: RoomSummary?
): RoomSummary {
    val material = buildString {
        if (old != null && (old.goal + old.decisions + old.openTasks + old.lastResults).isNotBlank()) {
            append("الملخص السابق:\nالهدف: ${old.goal}\nالقرارات: ${old.decisions}\n")
            append("المهام المفتوحة: ${old.openTasks}\nآخر النتائج: ${old.lastResults}\n\n")
        }
        append(msgs.takeLast(80).joinToString("\n") { "${it.second}: ${it.third.take(600)}" })
    }
    val reply = callFast(
        ctx, data,
        "لخّص غرفة «$roomName» ضغطًا للسياق دون اختراع. أعد JSON فقط: " +
            "{\"goal\":\"الهدف\",\"decisions\":\"القرارات سطرًا سطرًا\",\"open_tasks\":\"المهام المفتوحة سطرًا سطرًا\",\"last_results\":\"آخر النتائج سطرًا سطرًا\"}",
        material
    )
    val json = extractJson(reply)
    val o = try { JSONObject(json) } catch (e: Exception) { JSONObject() }
    if (o.length() == 0) throw IllegalStateException("رد النموذج لم يكن ملخصًا مفهومًا. جرّب ثانية أو حرّر الملخص يدويًا.")
    return RoomSummary(
        roomKey = old?.roomKey ?: "", roomName = roomName,
        goal = o.optString("goal").trim(), decisions = o.optString("decisions").trim(),
        openTasks = o.optString("open_tasks").trim(), lastResults = o.optString("last_results").trim(),
        msgCountAt = msgs.size, updatedAt = System.currentTimeMillis()
    )
}

internal fun fmtWhen(ts: Long): String =
    if (ts <= 0L) "—" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ts))

/** غدًا 9 صباحًا لتذكير افتراضي. */
internal fun tomorrowNine(): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, 1)
    set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

internal fun nextAfter(job: ScheduledJob, from: Long): Long = when (job.repeat) {
    "يوميًا" -> from + 24L * 60 * 60 * 1000
    "أسبوعيًا" -> from + 7L * 24 * 60 * 60 * 1000
    else -> 0L
}

// ---------- المجدول: تنفيذ بموافقة، إيقاف فوري، حدود أدوار ----------

/** إرسال نص مجدول/معتمد إلى غرفته. يعمل على خيط خلفي. */
internal fun deliverScheduled(ctx: Context, roomKey: String, text: String): String {
    val data = Store.load(ctx)
    return if (roomKey.startsWith("hosted:")) {
        val url = data.settings.hostedUrl
        val admin = SecureStore.secret(ctx, "hosted-admin")
        if (url.isBlank() || admin.isBlank()) throw IllegalStateException("المحرك المستضاف غير مهيأ")
        HostedClient.send(url, admin, roomKey.removePrefix("hosted:"), text)
        "أُرسلت إلى الغرفة المستضافة"
    } else {
        val room = data.chatRoomById(roomKey)
            ?: throw IllegalStateException("الغرفة المحلية غير موجودة")
        val (d2, msg) = data.postChatMessage(room, null, text)
        Store.save(ctx, d2)
        // تشغيل الفريق إن نادى النص بوتات، بحدود الأدوار المعتادة
        if (d2.mentionedBots(room, text).isNotEmpty() || room.mode != "منشن فقط") {
            EngineRunner.runRoom(ctx, room.id, msg.id)
        }
        "أُرسلت إلى غرفة ${room.name}"
    }
}

internal object Scheduler {
    @Volatile private var ticking = false

    /** دورة مجدول خفيفة: تُستدعى من حلقة الخلفية ومن التطبيق المفتوح.
     *  لا شبكة إلا عند استحقاق فعلي، والإيقاف الفوري يوقف التنفيذ التلقائي. */
    fun tick(ctx: Context) {
        if (ticking) return
        ticking = true
        try {
            val now = System.currentTimeMillis()
            var data = Store.load(ctx)
            var changed = false
            // تذكيرات مهام مستحقة
            val dueReminders = data.tasks.filter {
                it.remindAt in 1..now && it.status != "منجزة"
            }
            if (dueReminders.isNotEmpty()) {
                dueReminders.forEach {
                    notifyUser(ctx, "⏰ تذكير: ${it.title}",
                        listOf(it.sourceKind, it.sourceRoomName, it.due)
                            .filter { s -> s.isNotBlank() }.joinToString(" • "),
                        dest = NotifDest.screen("TASKS"))
                }
                val ids = dueReminders.map { it.id }.toSet()
                data = data.copy(tasks = data.tasks.map {
                    if (it.id in ids) it.copy(remindAt = 0L) else it
                })
                changed = true
            }
            val generation = EngineControl.generation
            val dueJobs = data.scheduledJobs.filter {
                it.enabled && it.nextAt in 1..now
            }
            for (job in dueJobs) {
                if (EngineControl.generation != generation) break // إيقاف فوري
                val text = buildString {
                    if (job.kind == "سير عمل" && job.steps.isNotBlank()) {
                        append("🔁 سير عمل مجدول «${job.title}» — نفّذوا بالترتيب:\n")
                        append(job.steps.trim())
                        if (job.text.isNotBlank()) append("\n\n${job.text.trim()}")
                        append("\n\nلا نشر ولا إرسال خارجي دون موافقة عبد.")
                    } else append(job.text.trim())
                }
                val next = nextAfter(job, now)
                if (job.requireApproval) {
                    // نقطة موافقة: لا إرسال قبل ضغطة عبد
                    data = data.copy(
                        pendingApprovals = data.pendingApprovals + PendingApproval(
                            id = newId(), jobId = job.id, title = job.title,
                            text = text, roomKey = job.roomKey, roomName = job.roomName
                        ),
                        scheduledJobs = data.scheduledJobs.map {
                            if (it.id == job.id) it.copy(
                                nextAt = next, enabled = next > 0L || it.repeat != "مرة",
                                lastRunAt = now, lastResult = "بانتظار موافقتك ⏳"
                            ) else it
                        }
                    )
                    changed = true
                    notifyUser(ctx, "⏳ موافقة مطلوبة: ${job.title}",
                        "المجدول جاهز للإرسال إلى ${job.roomName}. افتح «الجدولة والموافقات» للاعتماد أو الرفض.",
                        dest = NotifDest.screen("SCHEDULE"))
                } else {
                    val result = try {
                        if (text.isBlank()) "نص فارغ — لم يُرسل شيء"
                        else deliverScheduled(ctx, job.roomKey, text)
                    } catch (e: Exception) {
                        "تعذر: ${e.message ?: "خطأ"}"
                    }
                    data = Store.load(ctx).let { fresh ->
                        fresh.copy(scheduledJobs = fresh.scheduledJobs.map {
                            if (it.id == job.id) it.copy(
                                nextAt = next, enabled = next > 0L,
                                lastRunAt = now, lastResult = result
                            ) else it
                        })
                    }
                    changed = true
                    notifyUser(ctx, "🕐 مجدول: ${job.title}", result,
                        dest = NotifDest.fromRoomKey(job.roomKey, job.roomName, "SCHEDULE"))
                }
            }
            if (changed) Store.save(ctx, data)
        } catch (e: Exception) {
            // دورة فاشلة لا تقتل شيئًا؛ التالية بعد مهلة
        } finally {
            ticking = false
        }
    }
}

// ---------- شاشة «🧠 ماذا يتذكر عني؟» ----------

@Composable
internal fun MemoryScreen(data: AppData, update: (AppData) -> Unit, showNotice: (String) -> Unit) {
    var editing by remember { mutableStateOf<MemoryFact?>(null) }
    var creating by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("🧠 ماذا يتذكر عني؟")
            Text(
                "حقائق وتفضيلات وقرارات وقواعد وافقتَ عليها بنفسك. تُحقن مختصرة في سياق بوتات API " +
                    "بحسب الغرفة. لا حفظ تلقائي من أي محادثة أو محتوى غير موثوق — الاقتراح من الغرفة " +
                    "لا يُحفظ إلا بضغطتك «احفظ».",
                fontSize = 14.sp
            )
            Gap(8)
            Button(onClick = { creating = true }, modifier = Modifier.fillMaxWidth()) {
                Text("➕ إضافة ذاكرة")
            }
            Gap(8)
        }
        if (data.memoryFacts.isEmpty()) {
            item { EmptyHint("لا ذاكرة بعد. أضف أول حقيقة أو تفضيل، أو اطلب اقتراحًا من أدوات أي غرفة 🧰.") }
        }
        items(data.memoryFacts.sortedByDescending { it.createdAt }) { fact ->
            val expired = fact.expiresAt in 1..now
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${when (fact.kind) { "تفضيل" -> "💛"; "قرار" -> "📌"; "قاعدة" -> "📏"; else -> "🧠" }} ${fact.kind}",
                            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = fact.enabled && !expired,
                            onCheckedChange = { on ->
                                update(data.copy(memoryFacts = data.memoryFacts.map {
                                    if (it.id == fact.id) it.copy(enabled = on) else it
                                }))
                            }
                        )
                    }
                    Text(fact.text, fontSize = 15.sp)
                    Text(
                        listOf(
                            if (fact.roomKey.isBlank()) "كل الغرف" else "غرفة: ${fact.roomName}",
                            if (fact.expiresAt > 0L) "تنتهي: ${fmtWhen(fact.expiresAt)}" else "بلا انتهاء",
                            if (expired) "منتهية — لا تُحقن" else ""
                        ).filter { it.isNotBlank() }.joinToString(" • "),
                        fontSize = 13.sp
                    )
                    SmallButtons(
                        "✏️ تحرير" to { editing = fact },
                        "🗑 حذف" to {
                            update(data.copy(memoryFacts = data.memoryFacts.filter { it.id != fact.id }))
                            showNotice("حُذفت الذاكرة.")
                        }
                    )
                }
            }
        }
    }
    if (creating || editing != null) {
        MemoryEditDialog(
            initial = editing,
            rooms = data.chatRooms.map { it.id to it.name },
            onDismiss = { creating = false; editing = null },
            onSave = { fact ->
                val list = if (editing == null) data.memoryFacts + fact
                else data.memoryFacts.map { if (it.id == fact.id) fact else it }
                update(data.copy(memoryFacts = list))
                creating = false; editing = null
                showNotice("حُفظت الذاكرة 🧠 وستصل بوتات API مختصرة.")
            }
        )
    }
}

@Composable
private fun MemoryEditDialog(
    initial: MemoryFact?,
    rooms: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onSave: (MemoryFact) -> Unit
) {
    var kind by remember { mutableStateOf(initial?.kind ?: "حقيقة") }
    var text by remember { mutableStateOf(initial?.text ?: "") }
    var roomKey by remember { mutableStateOf(initial?.roomKey ?: "") }
    var expiry by remember {
        mutableStateOf(
            when {
                initial == null || initial.expiresAt == 0L -> "بلا انتهاء"
                else -> "٣٠ يومًا"
            }
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "🧠 ذاكرة جديدة" else "✏️ تحرير الذاكرة") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                ChipRow(MEMORY_KINDS, kind) { kind = it }
                Field("نص الذاكرة", text, { text = it }, singleLine = false, minLines = 3)
                Text("النطاق:", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                ChipRow(listOf("كل الغرف") + rooms.map { it.second },
                    if (roomKey.isBlank()) "كل الغرف"
                    else rooms.firstOrNull { it.first == roomKey }?.second ?: "كل الغرف") { sel ->
                    roomKey = rooms.firstOrNull { it.second == sel }?.first ?: ""
                }
                Text("الانتهاء:", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                ChipRow(listOf("بلا انتهاء", "٧ أيام", "٣٠ يومًا", "٩٠ يومًا"), expiry) { expiry = it }
                Text("لا تكتب أسرارًا أو توكنات هنا — الذاكرة تصل نماذج API.", fontSize = 13.sp)
            }
        },
        confirmButton = {
            Button(
                enabled = text.isNotBlank(),
                onClick = {
                    val days = when (expiry) { "٧ أيام" -> 7L; "٣٠ يومًا" -> 30L; "٩٠ يومًا" -> 90L; else -> 0L }
                    onSave(
                        (initial ?: MemoryFact(id = newId(), text = "")).copy(
                            kind = kind, text = text.trim(), roomKey = roomKey,
                            roomName = rooms.firstOrNull { it.first == roomKey }?.second ?: "",
                            expiresAt = if (days == 0L) 0L
                            else System.currentTimeMillis() + days * 24 * 60 * 60 * 1000,
                            enabled = true
                        )
                    )
                }
            ) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

// ---------- شاشة الجدولة والموافقات ----------

internal data class WorkflowTemplate(
    val title: String, val kind: String, val text: String,
    val steps: String, val repeat: String, val requireApproval: Boolean
)

internal val WORKFLOW_TEMPLATES = listOf(
    WorkflowTemplate(
        "ملخص صباحي للفريق", "رسالة",
        "@all صباح الخير يا فريق: لخّصوا مهام اليوم المفتوحة وأهم خطوة تالية باختصار.",
        "", "يوميًا", false
    ),
    WorkflowTemplate(
        "مراجعة أسبوعية", "سير عمل", "",
        "1) المخطط: ما أُنجز هذا الأسبوع وما تعثر؟\n2) المراجع: أخطر 3 مشاكل مرتبة بالأثر.\n3) المنفذ: خطة الأسبوع القادم بخطوات.\n4) الخلاصة لعبد في رسالة واحدة.",
        "أسبوعيًا", true
    ),
    WorkflowTemplate(
        "خط محتوى Arab AI Lab", "سير عمل", "",
        "1) فكرة ريل/منشور واحد بفائدة عملية.\n2) نص جاهز باللهجة الشامية وكابشن.\n3) مراجعة دقة وادعاءات.\n4) عرض النتيجة على عبد — لا نشر دون موافقته.",
        "يوميًا", true
    ),
    WorkflowTemplate(
        "فحص جاهزية وبوتات", "رسالة",
        "@all افحصوا حالتكم: النموذج والمفتاح وآخر خطأ، وردّوا بسطر واحد لكل بوت.",
        "", "أسبوعيًا", false
    )
)

@Composable
internal fun ScheduleScreen(data: AppData, update: (AppData) -> Unit, showNotice: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<ScheduledJob?>(null) }
    var creating by remember { mutableStateOf<ScheduledJob?>(null) }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("🕐 الجدولة والموافقات")
            Text(
                "رسائل ومهام فريق مجدولة مرة أو يوميًا أو أسبوعيًا. ما يطلب موافقة لا يُرسل قبل ضغطتك، " +
                    "والإيقاف الفوري يوقف التنفيذ التلقائي. التنفيذ يعمل والتطبيق مفتوح أو خدمة الخلفية مفعّلة.",
                fontSize = 14.sp
            )
            Gap(8)
            if (data.pendingApprovals.isNotEmpty()) {
                Text("⏳ بانتظار موافقتك (${data.pendingApprovals.size})",
                    fontWeight = FontWeight.Bold, fontSize = 17.sp)
            }
        }
        items(data.pendingApprovals.sortedByDescending { it.createdAt }) { approval ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("⏳ ${approval.title} ← ${approval.roomName}", fontWeight = FontWeight.Bold)
                    Text(approval.text.take(600), fontSize = 14.sp)
                    SmallButtons(
                        "✅ اعتماد وإرسال" to {
                            scope.launch(Dispatchers.IO) {
                                val result = try {
                                    deliverScheduled(ctx, approval.roomKey, approval.text)
                                } catch (e: Exception) { "تعذر: ${e.message}" }
                                withContext(Dispatchers.Main) {
                                    val fresh = Store.load(ctx)
                                    update(fresh.copy(pendingApprovals =
                                        fresh.pendingApprovals.filter { it.id != approval.id }))
                                    showNotice(result)
                                }
                            }
                        },
                        "🚫 رفض" to {
                            update(data.copy(pendingApprovals =
                                data.pendingApprovals.filter { it.id != approval.id }))
                            showNotice("رُفض ولن يُرسل.")
                        }
                    )
                }
            }
        }
        item {
            Gap(6)
            Text("🧩 قوالب سير عمل جاهزة", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("اضغط قالبًا ثم اختر الغرفة والوقت.", fontSize = 13.sp)
        }
        items(WORKFLOW_TEMPLATES) { tpl ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable {
                    creating = ScheduledJob(
                        id = newId(), title = tpl.title, kind = tpl.kind,
                        text = tpl.text, steps = tpl.steps, repeat = tpl.repeat,
                        nextAt = tomorrowNine(), requireApproval = tpl.requireApproval
                    )
                }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("${if (tpl.kind == "سير عمل") "🔁" else "✉️"} ${tpl.title} • ${tpl.repeat}" +
                        if (tpl.requireApproval) " • بموافقة" else "", fontWeight = FontWeight.Bold)
                    Text((tpl.steps.ifBlank { tpl.text }).take(220), fontSize = 13.sp)
                }
            }
        }
        item {
            Gap(6)
            Button(
                onClick = {
                    creating = ScheduledJob(
                        id = newId(), title = "", nextAt = tomorrowNine()
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("➕ جدولة رسالة أو مهمة فريق") }
            Gap(8)
            Text("📋 مجدولاتي (${data.scheduledJobs.size})", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
        if (data.scheduledJobs.isEmpty()) {
            item { EmptyHint("لا مجدولات بعد. ابدأ من قالب جاهز أو أنشئ واحدًا.") }
        }
        items(data.scheduledJobs.sortedBy { it.nextAt }) { job ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${if (job.kind == "سير عمل") "🔁" else "✉️"} ${job.title}",
                            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = job.enabled,
                            onCheckedChange = { on ->
                                update(data.copy(scheduledJobs = data.scheduledJobs.map {
                                    if (it.id == job.id) it.copy(
                                        enabled = on,
                                        nextAt = if (on && it.nextAt <= System.currentTimeMillis())
                                            tomorrowNine() else it.nextAt
                                    ) else it
                                }))
                            }
                        )
                    }
                    Text(
                        "الغرفة: ${job.roomName} • ${job.repeat} • التالي: ${fmtWhen(job.nextAt)}" +
                            if (job.requireApproval) " • بموافقة ⏳" else " • تلقائي",
                        fontSize = 13.sp
                    )
                    if (job.lastResult.isNotBlank()) {
                        Text("آخر تنفيذ ${fmtWhen(job.lastRunAt)}: ${job.lastResult}", fontSize = 13.sp)
                    }
                    SmallButtons(
                        "✏️ تحرير" to { editing = job },
                        "▶️ نفّذ الآن" to {
                            scope.launch(Dispatchers.IO) {
                                val text = if (job.kind == "سير عمل" && job.steps.isNotBlank())
                                    "🔁 سير عمل «${job.title}» — نفّذوا بالترتيب:\n${job.steps.trim()}" +
                                        if (job.text.isNotBlank()) "\n\n${job.text.trim()}" else ""
                                else job.text.trim()
                                val result = try {
                                    deliverScheduled(ctx, job.roomKey, text)
                                } catch (e: Exception) { "تعذر: ${e.message}" }
                                withContext(Dispatchers.Main) { showNotice(result) }
                            }
                        },
                        "🗑 حذف" to {
                            update(data.copy(scheduledJobs =
                                data.scheduledJobs.filter { it.id != job.id }))
                            showNotice("حُذف المجدول.")
                        }
                    )
                }
            }
        }
    }
    val formJob = creating ?: editing
    if (formJob != null) {
        JobEditDialog(
            initial = formJob,
            rooms = data.chatRooms.map { it.id to it.name },
            onDismiss = { creating = null; editing = null },
            onSave = { job ->
                val list = if (editing == null) data.scheduledJobs + job
                else data.scheduledJobs.map { if (it.id == job.id) job else it }
                update(data.copy(scheduledJobs = list))
                creating = null; editing = null
                showNotice("حُفظ المجدول 🕐 التالي: ${fmtWhen(job.nextAt)}")
            }
        )
    }
}

@Composable
private fun JobEditDialog(
    initial: ScheduledJob,
    rooms: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onSave: (ScheduledJob) -> Unit
) {
    var title by remember { mutableStateOf(initial.title) }
    var kind by remember { mutableStateOf(initial.kind) }
    var roomKey by remember { mutableStateOf(initial.roomKey.ifBlank { rooms.firstOrNull()?.first ?: "" }) }
    var text by remember { mutableStateOf(initial.text) }
    var steps by remember { mutableStateOf(initial.steps) }
    var repeat by remember { mutableStateOf(initial.repeat) }
    var hour by remember {
        mutableStateOf(
            Calendar.getInstance().apply { timeInMillis = initial.nextAt }
                .get(Calendar.HOUR_OF_DAY).toString()
        )
    }
    var requireApproval by remember { mutableStateOf(initial.requireApproval) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🕐 مجدول") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Field("العنوان", title, { title = it })
                ChipRow(listOf("رسالة", "سير عمل"), kind) { kind = it }
                Text("الغرفة المحلية:", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                if (rooms.isEmpty()) {
                    Text("لا غرف محلية بعد — أنشئ غرفة أولًا. (الغرف المستضافة تُجدول من قالب بعد ربطها لاحقًا.)",
                        fontSize = 13.sp)
                } else {
                    ChipRow(rooms.map { it.second },
                        rooms.firstOrNull { it.first == roomKey }?.second ?: rooms.first().second) { sel ->
                        roomKey = rooms.firstOrNull { it.second == sel }?.first ?: roomKey
                    }
                }
                if (kind == "سير عمل") {
                    Field("خطوات سير العمل (سطر لكل خطوة)", steps, { steps = it },
                        singleLine = false, minLines = 4)
                }
                Field("نص الرسالة (منشن @بوت لتشغيل الفريق)", text, { text = it },
                    singleLine = false, minLines = 3)
                Text("التكرار:", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                ChipRow(JOB_REPEATS, repeat) { repeat = it }
                Field("ساعة التنفيذ (0-23)", hour, { hour = it.filter { c -> c.isDigit() }.take(2) })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("موافقة عبد قبل الإرسال ⏳", modifier = Modifier.weight(1f), fontSize = 14.sp)
                    Switch(checked = requireApproval, onCheckedChange = { requireApproval = it })
                }
                Text("أول تنفيذ: غدًا في الساعة المختارة، ثم بحسب التكرار.", fontSize = 13.sp)
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank() && roomKey.isNotBlank() &&
                    (text.isNotBlank() || steps.isNotBlank()),
                onClick = {
                    val h = hour.toIntOrNull()?.coerceIn(0, 23) ?: 9
                    val next = Calendar.getInstance().apply {
                        add(Calendar.DAY_OF_YEAR, 1)
                        set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                    onSave(
                        initial.copy(
                            title = title.trim(), kind = kind, roomKey = roomKey,
                            roomName = rooms.firstOrNull { it.first == roomKey }?.second ?: "",
                            text = text.trim(), steps = steps.trim(), repeat = repeat,
                            nextAt = next, enabled = true, requireApproval = requireApproval
                        )
                    )
                }
            ) { Text("حفظ الجدولة") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

// ---------- حوار ذكاء الغرفة: ملخص + استخراج + اقتراح ذاكرة ----------

/** msgs: (معرف الرسالة، المرسل، النص). يعمل للغرف المحلية والمستضافة. */
@Composable
internal fun RoomIntelDialog(
    data: AppData,
    update: (AppData) -> Unit,
    roomKey: String,
    roomName: String,
    msgs: List<Triple<String, String, String>>,
    showNotice: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val existing = data.roomSummaries.firstOrNull { it.roomKey == roomKey }
    var goal by remember(roomKey) { mutableStateOf(existing?.goal ?: "") }
    var decisions by remember(roomKey) { mutableStateOf(existing?.decisions ?: "") }
    var openTasks by remember(roomKey) { mutableStateOf(existing?.openTasks ?: "") }
    var lastResults by remember(roomKey) { mutableStateOf(existing?.lastResults ?: "") }
    var busy by remember { mutableStateOf("") }
    var extracted by remember { mutableStateOf<List<ExtractedItem>>(emptyList()) }
    var extractNote by remember { mutableStateOf("") }
    var remind by remember { mutableStateOf(true) }
    var suggestions by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    val hasModel = fastBot(data) != null
    val longRoom = msgs.size >= 40

    fun saveSummary() {
        val summary = RoomSummary(
            roomKey = roomKey, roomName = roomName, goal = goal.trim(),
            decisions = decisions.trim(), openTasks = openTasks.trim(),
            lastResults = lastResults.trim(), msgCountAt = msgs.size,
            updatedAt = System.currentTimeMillis()
        )
        update(data.copy(roomSummaries =
            data.roomSummaries.filter { it.roomKey != roomKey } + summary))
        showNotice("حُفظ ملخص الغرفة 📌 وسيُرسل للبوتات بدل التاريخ الطويل.")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🧠 ذكاء غرفة $roomName") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (!hasModel) {
                    Text(
                        "⚠️ لا بوت API مفعّل بنموذج: التلخيص والاقتراح التلقائي متوقفان بصراحة، " +
                            "ويمكنك كتابة الملخص يدويًا، والاستخراج يعمل بقواعد محلية بسيطة.",
                        fontSize = 13.sp
                    )
                    Gap(6)
                }
                if (longRoom && existing == null) {
                    Text("📌 المحادثة طويلة (${msgs.size} رسالة) — حدّث الملخص لضغط السياق وتوفير التوكنات.",
                        fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Gap(6)
                }
                Text("📌 ملخص حي قابل للتحرير", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Field("الهدف", goal, { goal = it }, singleLine = false, minLines = 2)
                Field("القرارات", decisions, { decisions = it }, singleLine = false, minLines = 2)
                Field("المهام المفتوحة", openTasks, { openTasks = it }, singleLine = false, minLines = 2)
                Field("آخر النتائج", lastResults, { lastResults = it }, singleLine = false, minLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { saveSummary() }, modifier = Modifier.weight(1f)) {
                        Text("💾 حفظ الملخص")
                    }
                    OutlinedButton(
                        enabled = busy.isBlank() && hasModel,
                        onClick = {
                            busy = "جارٍ التلخيص بنموذجك السريع…"
                            scope.launch(Dispatchers.IO) {
                                try {
                                    val s = summarizeRoom(ctx, data, roomName, msgs,
                                        existing?.copy(roomKey = roomKey)
                                            ?: RoomSummary(roomKey = roomKey, roomName = roomName))
                                    withContext(Dispatchers.Main) {
                                        goal = s.goal; decisions = s.decisions
                                        openTasks = s.openTasks; lastResults = s.lastResults
                                        busy = ""
                                        showNotice("حُدّث الملخص — راجعه ثم اضغط حفظ.")
                                    }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        busy = ""; showNotice(e.message ?: "تعذر التلخيص")
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("🤖 حدّث بالنموذج") }
                }
                Gap(12)
                Text("✅ استخراج مهام وقرارات ومواعيد وأسئلة", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("تذكير غدًا ٩ صباحًا عند القبول ⏰", modifier = Modifier.weight(1f), fontSize = 13.sp)
                    Switch(checked = remind, onCheckedChange = { remind = it })
                }
                OutlinedButton(
                    enabled = busy.isBlank(),
                    onClick = {
                        busy = "جارٍ الاستخراج…"
                        scope.launch(Dispatchers.IO) {
                            try {
                                val (items, note) = extractItems(ctx, data, msgs)
                                withContext(Dispatchers.Main) {
                                    extracted = items; extractNote = note; busy = ""
                                    if (items.isEmpty()) showNotice("لا مهام أو قرارات واضحة في المحادثة.")
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) {
                                    busy = ""; showNotice(e.message ?: "تعذر الاستخراج")
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("🔎 استخرج من هذه الغرفة") }
                if (extractNote.isNotBlank()) Text(extractNote, fontSize = 13.sp)
                extracted.forEach { item ->
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("${item.kind}: ${item.title}", fontSize = 14.sp)
                            if (item.due.isNotBlank()) Text("الموعد: ${item.due}", fontSize = 13.sp)
                            SmallButtons(
                                "✅ قبول لمهامي" to {
                                    val task = TaskItem(
                                        id = newId(), title = item.title,
                                        goal = "من غرفة $roomName",
                                        due = item.due, status = "قيد الانتظار",
                                        notes = "استُخرج من المحادثة وراجعه عبد.",
                                        sourceRoomKey = roomKey, sourceRoomName = roomName,
                                        sourceMsgId = item.sourceMsgId, sourceKind = item.kind,
                                        remindAt = if (remind) tomorrowNine() else 0L
                                    )
                                    update(data.copy(tasks = data.tasks + task))
                                    extracted = extracted - item
                                    showNotice("أُضيف إلى مهامك ✅")
                                },
                                "🚫 رفض" to { extracted = extracted - item }
                            )
                        }
                    }
                }
                Gap(12)
                Text("🧠 اقتراح ذاكرة من المحادثة", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("اقتراح فقط — لا يُحفظ شيء دون ضغطتك «احفظ».", fontSize = 13.sp)
                OutlinedButton(
                    enabled = busy.isBlank() && hasModel,
                    onClick = {
                        busy = "جارٍ اقتراح الذاكرة…"
                        scope.launch(Dispatchers.IO) {
                            try {
                                val list = suggestMemory(ctx, data, msgs)
                                withContext(Dispatchers.Main) {
                                    suggestions = list; busy = ""
                                    if (list.isEmpty()) showNotice("لا ذاكرة ثابتة واضحة لاقتراحها.")
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) {
                                    busy = ""; showNotice(e.message ?: "تعذر الاقتراح")
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("💡 اقترح ذاكرة") }
                suggestions.forEach { (kind, text) ->
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("[$kind] $text", fontSize = 14.sp)
                            SmallButtons(
                                "🧠 احفظ بموافقتي" to {
                                    update(data.copy(memoryFacts = data.memoryFacts + MemoryFact(
                                        id = newId(), kind = kind, text = text,
                                        roomKey = roomKey, roomName = roomName
                                    )))
                                    suggestions = suggestions - (kind to text)
                                    showNotice("حُفظت الذاكرة بموافقتك 🧠")
                                },
                                "🚫 تجاهل" to { suggestions = suggestions - (kind to text) }
                            )
                        }
                    }
                }
                if (busy.isNotBlank()) {
                    Gap(8)
                    Text(busy, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("تم") } }
    )
}
