package com.abd.musehub

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File

// ---------- المهام ----------

@Composable
internal fun TasksScreen(data: AppData, update: (AppData) -> Unit) {
    val ctxTasks = androidx.compose.ui.platform.LocalContext.current
    var filter by remember { mutableStateOf("الكل") }
    var editing by remember { mutableStateOf<TaskItem?>(null) }
    var showForm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<TaskItem?>(null) }
    val today = todayStr()

    val visible = data.tasks.filter { t ->
        when (filter) {
            "الكل" -> true
            "اليوم" -> t.due == today
            "متأخرة" -> t.due.isNotEmpty() && t.due < today && t.status != "منجزة"
            else -> t.status == filter
        }
    }.sortedWith(compareBy({ it.status == "منجزة" }, { it.due.ifBlank { "9999" } }))

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("المهام والمهمات")
            ChipRow(listOf("الكل", "اليوم", "متأخرة") + TASK_STATUSES, filter) { filter = it }
            Button(
                onClick = { editing = null; showForm = true },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            ) { Text("＋ مهمة جديدة") }
        }
        if (visible.isEmpty()) {
            item { EmptyHint("لا مهام في هذا التصنيف. أنشئ مهمة بهدف واضح وأولوية وموعد وحساب مسؤول، وقسّمها بقائمة تحقق.") }
        }
        items(visible) { t ->
            val account = data.accounts.firstOrNull { it.id == t.accountId }
            val depends = data.tasks.firstOrNull { it.id == t.dependsOnId }
            val doneChecks = t.checklist.count { it.startsWith("1|") }
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(t.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (t.goal.isNotBlank()) Text("الهدف: ${t.goal}", fontSize = 14.sp)
                    Text(
                        "الحالة: ${t.status} • أولوية: ${t.priority}" +
                            (if (t.due.isNotBlank()) " • الموعد: ${t.due}" else "") +
                            (if (account != null) " • المسؤول: ${account.name}" else ""),
                        fontSize = 13.sp
                    )
                    if (depends != null) {
                        Text(
                            "تعتمد على: ${depends.title} (${depends.status})",
                            fontSize = 13.sp,
                            color = if (depends.status == "منجزة") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    }
                    if (t.checklist.isNotEmpty()) {
                        LinearProgressIndicator(
                            progress = doneChecks.toFloat() / t.checklist.size,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                        )
                        t.checklist.forEachIndexed { idx, entry ->
                            val done = entry.startsWith("1|")
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = done,
                                    onCheckedChange = { checked ->
                                        val newList = t.checklist.mapIndexed { i, e ->
                                            if (i == idx) (if (checked) "1|" else "0|") + e.substringAfter("|") else e
                                        }
                                        update(data.copy(tasks = data.tasks.map {
                                            if (it.id == t.id) it.copy(checklist = newList) else it
                                        }))
                                    }
                                )
                                Text(entry.substringAfter("|"), fontSize = 14.sp)
                            }
                        }
                    }
                    if (t.notes.isNotBlank()) Text(t.notes, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                    Gap(8)
                    ChipRow(TASK_STATUSES, t.status) { newStatus ->
                        if (newStatus == "منجزة" && t.status != "منجزة") {
                            val (cascaded, note) = data.completeTaskCascade(t.id)
                            update(cascaded)
                            if (note.isNotBlank()) {
                                Toast.makeText(ctxTasks, note, Toast.LENGTH_LONG).show()
                            }
                        } else {
                            update(data.copy(tasks = data.tasks.map {
                                if (it.id == t.id) it.copy(status = newStatus) else it
                            }))
                        }
                    }
                    SmallButtons(
                        "تعديل" to { editing = t; showForm = true },
                        "حذف" to { deleting = t }
                    )
                }
            }
        }
        item { Gap(24) }
    }

    if (showForm) {
        TaskFormDialog(
            initial = editing,
            data = data,
            onDismiss = { showForm = false },
            onSave = { saved ->
                val list = if (editing == null) data.tasks + saved
                else data.tasks.map { if (it.id == saved.id) saved else it }
                update(data.copy(tasks = list))
                showForm = false
            }
        )
    }
    if (deleting != null) {
        ConfirmDialog(
            title = "حذف المهمة؟",
            text = "ستُحذف «${deleting!!.title}» نهائيًا من جهازك.",
            confirmLabel = "حذف",
            onDismiss = { deleting = null },
            onConfirm = {
                update(data.copy(tasks = data.tasks.filter { it.id != deleting!!.id }))
                deleting = null
            }
        )
    }
}

@Composable
private fun TaskFormDialog(
    initial: TaskItem?,
    data: AppData,
    onDismiss: () -> Unit,
    onSave: (TaskItem) -> Unit
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var goal by remember { mutableStateOf(initial?.goal ?: "") }
    var priority by remember { mutableStateOf(initial?.priority ?: "متوسطة") }
    var due by remember { mutableStateOf(initial?.due ?: todayStr()) }
    var status by remember { mutableStateOf(initial?.status ?: "قيد الانتظار") }
    var accountId by remember { mutableStateOf(initial?.accountId ?: "") }
    var dependsOnId by remember { mutableStateOf(initial?.dependsOnId ?: "") }
    var checklistText by remember {
        mutableStateOf(initial?.checklist?.joinToString("\n") { it.substringAfter("|") } ?: "")
    }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "مهمة جديدة" else "تعديل مهمة") },
        text = {
            LazyColumn {
                item {
                    Field("العنوان *", title, { title = it })
                    Field("الهدف", goal, { goal = it }, singleLine = false, minLines = 2)
                    Text("الأولوية", fontWeight = FontWeight.Bold)
                    ChipRow(PRIORITIES, priority) { priority = it }
                    Field("الموعد (yyyy-MM-dd)", due, { due = it })
                    Text("الحالة", fontWeight = FontWeight.Bold)
                    ChipRow(TASK_STATUSES, status) { status = it }
                    Text("الحساب المسؤول", fontWeight = FontWeight.Bold)
                    if (data.accounts.isEmpty()) {
                        Text("لا حسابات بعد — يمكنك إسنادها لاحقًا.", fontSize = 13.sp)
                    } else {
                        ChipRow(
                            listOf("بلا حساب") + data.accounts.map { it.name },
                            data.accounts.firstOrNull { it.id == accountId }?.name ?: "بلا حساب"
                        ) { picked ->
                            accountId = data.accounts.firstOrNull { it.name == picked }?.id ?: ""
                        }
                    }
                    Text("مهمة سابقة يجب إنجازها أولًا", fontWeight = FontWeight.Bold)
                    val others = data.tasks.filter { it.id != initial?.id }
                    if (others.isEmpty()) {
                        Text("لا مهام أخرى للاعتماد عليها.", fontSize = 13.sp)
                    } else {
                        ChipRow(
                            listOf("لا شيء") + others.map { it.title },
                            others.firstOrNull { it.id == dependsOnId }?.title ?: "لا شيء"
                        ) { picked ->
                            dependsOnId = others.firstOrNull { it.title == picked }?.id ?: ""
                        }
                    }
                    Field("قائمة تحقق (سطر لكل بند)", checklistText, { checklistText = it }, singleLine = false, minLines = 3)
                    Field("ملاحظات", notes, { notes = it }, singleLine = false, minLines = 2)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank(),
                onClick = {
                    val oldChecks = initial?.checklist ?: emptyList()
                    val newChecks = checklistText.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
                        val wasDone = oldChecks.any { it == "1|$line" }
                        (if (wasDone) "1|" else "0|") + line
                    }
                    onSave(
                        (initial ?: TaskItem(id = newId(), title = title.trim())).copy(
                            title = title.trim(), goal = goal.trim(), priority = priority,
                            due = due.trim(), status = status, accountId = accountId,
                            dependsOnId = dependsOnId, checklist = newChecks, notes = notes.trim()
                        )
                    )
                }
            ) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

// ---------- غرف العمل وقائمة الإرسال ----------

@Composable
internal fun RoomsScreen(data: AppData, update: (AppData) -> Unit, openAccount: (Account) -> Unit) {
    val ctx = LocalContext.current
    var showForm by remember { mutableStateOf(false) }
    var deletingRoom by remember { mutableStateOf<Room?>(null) }
    var expandedRoomId by remember { mutableStateOf<String?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("غرف العمل")
            Text(
                "هدف واحد، وأمر مخصص لكل دور. الإرسال يدوي دائمًا: انسخ الأمر، افتح الحساب، الصقه وأرسله بنفسك، ثم علّم الخطوة.",
                fontSize = 14.sp
            )
            Gap(8)
            Button(
                onClick = { showForm = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text("＋ غرفة عمل جديدة") }
            Gap(8)
        }
        if (data.rooms.isEmpty()) {
            item {
                EmptyHint(
                    if (data.accounts.isEmpty())
                        "أضف حسابات أولًا من تبويب «الحسابات»، ثم أنشئ غرفة تجمعها بأدوار: مخطط، باحث، منفذ، مراجع، وسائط."
                    else
                        "لا غرف بعد. أنشئ غرفة، اختر أعضاءها وأدوارهم، واكتب هدفًا واحدًا، وسيولّد التطبيق أمرًا لكل عضو وقائمة إرسال متسلسلة تستأنف من حيث توقفت."
                )
            }
        }
        items(data.rooms) { room ->
            val roomQueue = data.queue.filter { it.roomId == room.id }
            val doneCount = roomQueue.count { it.status == "تم" || it.status == "تخطي" }
            val expanded = expandedRoomId == room.id
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(room.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (room.goal.isNotBlank()) Text("الهدف: ${room.goal}", fontSize = 14.sp)
                    Text(
                        "الأعضاء: " + room.members.mapNotNull { m ->
                            data.accounts.firstOrNull { it.id == m.accountId }?.let { "${it.name} (${m.role})" }
                        }.joinToString("، "),
                        fontSize = 13.sp
                    )
                    if (roomQueue.isNotEmpty()) {
                        LinearProgressIndicator(
                            progress = doneCount.toFloat() / roomQueue.size,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                        )
                        Text("تقدم الإرسال: $doneCount من ${roomQueue.size}", fontSize = 13.sp)
                    }
                    Gap(8)
                    SmallButtons(
                        (if (expanded) "إخفاء القائمة" else "قائمة الإرسال") to {
                            expandedRoomId = if (expanded) null else room.id
                        },
                        "توليد قائمة جديدة" to {
                            val freshPairs = room.members.mapNotNull { m ->
                                val acc = data.accounts.firstOrNull { it.id == m.accountId }
                                if (acc == null) null else {
                                    val prompt = rolePrompt(m.role, room.name, room.goal)
                                    val msg = RelayMessage(
                                        id = newId(), roomId = room.id, toAccountId = acc.id,
                                        toRole = m.role, kind = "أمر", text = prompt, status = "queued"
                                    )
                                    QueueItem(
                                        id = newId(), roomId = room.id, accountId = acc.id,
                                        role = m.role, prompt = prompt, messageId = msg.id
                                    ) to msg
                                }
                            }
                            val fresh = freshPairs.map { it.first }
                            update(data.copy(
                                queue = data.queue.filter { it.roomId != room.id } + fresh,
                                messages = data.messages + freshPairs.map { it.second }
                            ))
                            expandedRoomId = room.id
                            Toast.makeText(ctx, "وُلّدت ${fresh.size} أوامر مخصصة بالأدوار", Toast.LENGTH_SHORT).show()
                        },
                        "حذف الغرفة" to { deletingRoom = room }
                    )

                    if (expanded) {
                        if (roomQueue.isEmpty()) {
                            EmptyHint("لا قائمة إرسال بعد — اضغط «توليد قائمة جديدة».")
                        }
                        val nextPendingId = roomQueue.firstOrNull { it.status == "بانتظار الإرسال" }?.id
                        roomQueue.forEach { q ->
                            val acc = data.accounts.firstOrNull { it.id == q.accountId }
                            val isNext = q.id == nextPendingId
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isNext) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (acc != null) { ColorDot(acc.colorHex); HGap() }
                                        Text(
                                            "${acc?.name ?: "حساب محذوف"} — ${q.role}" + if (isNext) "  ← التالي" else "",
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text("الحالة: ${q.status}", fontSize = 13.sp)
                                    Text(q.prompt, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
                                    SmallButtons(
                                        "نسخ الأمر" to { copyText(ctx, "أمر ${q.role}", q.prompt) },
                                        "فتح الحساب" to { if (acc != null) openAccount(acc) },
                                        "علّم مُرسل" to {
                                            update(
                                                if (q.messageId.isNotBlank()) data.setMessageStatus(q.messageId, "waiting")
                                                else data.copy(queue = data.queue.map {
                                                    if (it.id == q.id) it.copy(status = "أُرسل") else it
                                                })
                                            )
                                        },
                                        "تم" to {
                                            update(
                                                if (q.messageId.isNotBlank()) data.setMessageStatus(q.messageId, "done")
                                                else data.copy(queue = data.queue.map {
                                                    if (it.id == q.id) it.copy(status = "تم") else it
                                                })
                                            )
                                        },
                                        "تخطي" to {
                                            update(
                                                if (q.messageId.isNotBlank()) data.setMessageStatus(q.messageId, "skipped")
                                                else data.copy(queue = data.queue.map {
                                                    if (it.id == q.id) it.copy(status = "تخطي") else it
                                                })
                                            )
                                        },
                                        "إعادة" to {
                                            update(
                                                if (q.messageId.isNotBlank()) data.setMessageStatus(q.messageId, "queued")
                                                else data.copy(queue = data.queue.map {
                                                    if (it.id == q.id) it.copy(status = "بانتظار الإرسال") else it
                                                })
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item { Gap(24) }
    }

    if (showForm) {
        RoomFormDialog(
            data = data,
            onDismiss = { showForm = false },
            onSave = { room ->
                val freshPairs = room.members.mapNotNull { m ->
                    val acc = data.accounts.firstOrNull { it.id == m.accountId }
                    if (acc == null) null else {
                        val prompt = rolePrompt(m.role, room.name, room.goal)
                        val msg = RelayMessage(
                            id = newId(), roomId = room.id, toAccountId = acc.id,
                            toRole = m.role, kind = "أمر", text = prompt, status = "queued"
                        )
                        QueueItem(
                            id = newId(), roomId = room.id, accountId = acc.id,
                            role = m.role, prompt = prompt, messageId = msg.id
                        ) to msg
                    }
                }
                update(data.copy(
                    rooms = data.rooms + room,
                    queue = data.queue + freshPairs.map { it.first },
                    messages = data.messages + freshPairs.map { it.second }
                ))
                expandedRoomId = room.id
                showForm = false
            }
        )
    }
    if (deletingRoom != null) {
        ConfirmDialog(
            title = "حذف غرفة ${deletingRoom!!.name}؟",
            text = "ستُحذف الغرفة وقائمة إرسالها. حساباتك ومهامك ونتائجك لا تتأثر.",
            confirmLabel = "حذف",
            onDismiss = { deletingRoom = null },
            onConfirm = {
                update(data.copy(
                    rooms = data.rooms.filter { it.id != deletingRoom!!.id },
                    queue = data.queue.filter { it.roomId != deletingRoom!!.id }
                ))
                deletingRoom = null
            }
        )
    }
}

@Composable
private fun RoomFormDialog(data: AppData, onDismiss: () -> Unit, onSave: (Room) -> Unit) {
    var name by remember { mutableStateOf("") }
    var goal by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("غرفة عمل جديدة") },
        text = {
            LazyColumn {
                item {
                    Field("اسم الغرفة *", name, { name = it })
                    Field("الهدف الواحد المشترك *", goal, { goal = it }, singleLine = false, minLines = 3)
                    Text("الأعضاء وأدوارهم", fontWeight = FontWeight.Bold)
                    if (data.accounts.isEmpty()) {
                        Text("لا حسابات بعد — أضف حسابات أولًا.", fontSize = 14.sp)
                    }
                }
                items(data.accounts) { acc ->
                    val isSelected = selected.containsKey(acc.id)
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { checked ->
                                        selected = if (checked) selected + (acc.id to acc.role)
                                        else selected - acc.id
                                    }
                                )
                                ColorDot(acc.colorHex); HGap()
                                Text(acc.name, fontWeight = FontWeight.Bold)
                            }
                            if (isSelected) {
                                ChipRow(ROLES, selected[acc.id] ?: acc.role) { role ->
                                    selected = selected + (acc.id to role)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && goal.isNotBlank() && selected.isNotEmpty(),
                onClick = {
                    onSave(
                        Room(
                            id = newId(), name = name.trim(), goal = goal.trim(),
                            members = selected.entries.map { RoomMember(it.key, it.value) }
                        )
                    )
                }
            ) { Text("إنشاء وتوليد الأوامر") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

// ---------- قوالب الأوامر ----------

@Composable
internal fun TemplatesScreen(data: AppData, update: (AppData) -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<PromptTemplate?>(null) }
    var showForm by remember { mutableStateOf(false) }
    var using by remember { mutableStateOf<PromptTemplate?>(null) }
    var deleting by remember { mutableStateOf<PromptTemplate?>(null) }

    val visible = data.templates.filter {
        query.isBlank() || it.title.contains(query, true) || it.category.contains(query, true) || it.body.contains(query, true)
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("مكتبة قوالب الأوامر")
            Text("متغيرات متاحة داخل أي قالب: {الهدف} و{السياق} و{المخرجات} — تُملأ عند الاستخدام.", fontSize = 14.sp)
            Field("بحث في القوالب", query, { query = it })
            Button(
                onClick = { editing = null; showForm = true },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            ) { Text("＋ قالب جديد") }
        }
        if (visible.isEmpty()) {
            item { EmptyHint("لا قوالب مطابقة. جرّب كلمة أخرى أو أنشئ قالبك الخاص.") }
        }
        items(visible) { t ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(t.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(t.category + if (t.builtin) " • قالب جاهز" else "", fontSize = 13.sp)
                    Text(t.body, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
                    SmallButtons(
                        "استخدام وملء" to { using = t },
                        "نسخ كما هو" to { copyText(ctx, t.title, t.body) },
                        "تعديل" to { editing = t; showForm = true },
                        "حذف" to { deleting = t }
                    )
                }
            }
        }
        item { Gap(24) }
    }

    if (showForm) {
        TemplateFormDialog(
            initial = editing,
            onDismiss = { showForm = false },
            onSave = { saved ->
                val list = if (editing == null) data.templates + saved
                else data.templates.map { if (it.id == saved.id) saved else it }
                update(data.copy(templates = list))
                showForm = false
            }
        )
    }
    if (using != null) {
        UseTemplateDialog(template = using!!, onDismiss = { using = null })
    }
    if (deleting != null) {
        ConfirmDialog(
            title = "حذف القالب؟",
            text = "سيُحذف «${deleting!!.title}» من مكتبتك.",
            confirmLabel = "حذف",
            onDismiss = { deleting = null },
            onConfirm = {
                update(data.copy(templates = data.templates.filter { it.id != deleting!!.id }))
                deleting = null
            }
        )
    }
}

@Composable
private fun TemplateFormDialog(
    initial: PromptTemplate?,
    onDismiss: () -> Unit,
    onSave: (PromptTemplate) -> Unit
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: "عام") }
    var body by remember { mutableStateOf(initial?.body ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "قالب جديد" else "تعديل قالب") },
        text = {
            LazyColumn {
                item {
                    Field("العنوان *", title, { title = it })
                    Field("التصنيف", category, { category = it })
                    Field("نص القالب * — استخدم {الهدف} {السياق} {المخرجات}", body, { body = it }, singleLine = false, minLines = 6)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank() && body.isNotBlank(),
                onClick = {
                    onSave(
                        (initial ?: PromptTemplate(id = newId(), title = title.trim(), body = body.trim())).copy(
                            title = title.trim(), category = category.trim().ifBlank { "عام" },
                            body = body.trim(), builtin = false
                        )
                    )
                }
            ) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
private fun UseTemplateDialog(template: PromptTemplate, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var goal by remember { mutableStateOf("") }
    var contextText by remember { mutableStateOf("") }
    var outputs by remember { mutableStateOf("") }
    val filled = fillTemplate(template.body, goal, contextText, outputs)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(template.title) },
        text = {
            LazyColumn {
                item {
                    Field("الهدف", goal, { goal = it }, singleLine = false, minLines = 2)
                    Field("السياق", contextText, { contextText = it }, singleLine = false, minLines = 2)
                    Field("المخرجات المطلوبة", outputs, { outputs = it }, singleLine = false, minLines = 2)
                    Text("النص النهائي:", fontWeight = FontWeight.Bold)
                    Text(filled, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
                }
            }
        },
        confirmButton = {
            Button(onClick = { copyText(ctx, template.title, filled); onDismiss() }) {
                Text("نسخ النص النهائي")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

// ---------- صندوق النتائج ----------

@Composable
internal fun ResultsScreen(data: AppData, update: (AppData) -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var showForm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ResultItem?>(null) }
    var compareIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var mergeNote by remember(data.mergeNote) { mutableStateOf(data.mergeNote) }

    val visible = data.results.filter {
        query.isBlank() || it.title.contains(query, true) || it.body.contains(query, true) || it.tags.contains(query, true)
    }.sortedByDescending { it.createdAt }

    fun markdownAll(): String {
        val sb = StringBuilder("# نتائج منظومة الإنتاجية\n\n")
        data.results.sortedByDescending { it.createdAt }.forEach { r ->
            val acc = data.accounts.firstOrNull { it.id == r.accountId }
            val task = data.tasks.firstOrNull { it.id == r.taskId }
            sb.append("## ${r.title}\n")
            sb.append("- التاريخ: ${fmtDate(r.createdAt)}\n")
            if (acc != null) sb.append("- الحساب: ${acc.name} (${acc.role})\n")
            if (task != null) sb.append("- المهمة: ${task.title}\n")
            if (r.rating > 0) sb.append("- التقييم: ${r.rating}/5\n")
            if (r.tags.isNotBlank()) sb.append("- وسوم: ${r.tags}\n")
            sb.append("\n${r.body}\n\n---\n\n")
        }
        if (data.mergeNote.isNotBlank()) sb.append("## ملاحظة الدمج\n\n${data.mergeNote}\n")
        return sb.toString()
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("صندوق النتائج")
            Field("بحث في النتائج والوسوم", query, { query = it })
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = { showForm = true }, modifier = Modifier.weight(1f)) { Text("＋ لصق نتيجة") }
                OutlinedButton(
                    onClick = {
                        if (data.results.isEmpty()) {
                            Toast.makeText(ctx, "لا نتائج لتصديرها بعد", Toast.LENGTH_SHORT).show()
                        } else {
                            shareText(ctx, "نتائج منظومة الإنتاجية.md", markdownAll())
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("مشاركة Markdown") }
            }
            Text("اختر نتيجتين للمقارنة:", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        if (visible.isEmpty()) {
            item { EmptyHint("لا نتائج بعد. بعد أن يرد أي حساب، انسخ رده والصقه هنا مرتبًا بمهمة وحساب، وقيّمه بالنجوم.") }
        }
        items(visible) { r ->
            val acc = data.accounts.firstOrNull { it.id == r.accountId }
            val task = data.tasks.firstOrNull { it.id == r.taskId }
            val inCompare = r.id in compareIds
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (inCompare) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface
                )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = inCompare,
                            onCheckedChange = { checked ->
                                compareIds = if (checked) {
                                    if (compareIds.size >= 2) compareIds.drop(1) + r.id else compareIds + r.id
                                } else compareIds - r.id
                            }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(r.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text(
                                listOfNotNull(
                                    acc?.let { "${it.name} (${it.role})" },
                                    task?.title,
                                    fmtDate(r.createdAt)
                                ).joinToString(" • "),
                                fontSize = 13.sp
                            )
                        }
                    }
                    if (r.tags.isNotBlank()) Text("وسوم: ${r.tags}", fontSize = 13.sp)
                    Text(r.body, fontSize = 14.sp, modifier = Modifier.padding(vertical = 6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("التقييم: ", fontSize = 14.sp)
                        (1..5).forEach { star ->
                            Text(
                                if (star <= r.rating) "★" else "☆",
                                fontSize = 24.sp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable {
                                    update(data.copy(results = data.results.map {
                                        if (it.id == r.id) it.copy(rating = star) else it
                                    }))
                                }.padding(horizontal = 2.dp)
                            )
                        }
                    }
                    SmallButtons(
                        "نسخ" to { copyText(ctx, r.title, r.body) },
                        "مشاركة" to { shareText(ctx, r.title, r.body) },
                        "حذف" to { deleting = r }
                    )
                }
            }
        }

        if (compareIds.size == 2) {
            item {
                SectionTitle("المقارنة")
                val pair = compareIds.mapNotNull { id -> data.results.firstOrNull { it.id == id } }
                pair.forEachIndexed { index, r ->
                    val acc = data.accounts.firstOrNull { it.id == r.accountId }
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                "${if (index == 0) "الأولى" else "الثانية"}: ${r.title}" +
                                    (acc?.let { " — ${it.name}" } ?: "") +
                                    if (r.rating > 0) " • ${r.rating}/5" else "",
                                fontWeight = FontWeight.Bold
                            )
                            Text(r.body, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
                Field("ملاحظة الدمج: ما الأفضل من كل نتيجة؟", mergeNote, { mergeNote = it }, singleLine = false, minLines = 3)
                Button(
                    onClick = {
                        update(data.copy(mergeNote = mergeNote.trim()))
                        Toast.makeText(ctx, "حُفظت ملاحظة الدمج", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("حفظ ملاحظة الدمج") }
            }
        }
        item { Gap(24) }
    }

    if (showForm) {
        ResultFormDialog(
            data = data,
            onDismiss = { showForm = false },
            onSave = { saved ->
                val (newData, note) = data.captureResult(saved)
                update(newData)
                showForm = false
                Toast.makeText(ctx, note, Toast.LENGTH_LONG).show()
            }
        )
    }
    if (deleting != null) {
        ConfirmDialog(
            title = "حذف النتيجة؟",
            text = "ستُحذف «${deleting!!.title}» من صندوق النتائج.",
            confirmLabel = "حذف",
            onDismiss = { deleting = null },
            onConfirm = {
                compareIds = compareIds - deleting!!.id
                update(data.copy(results = data.results.filter { it.id != deleting!!.id }))
                deleting = null
            }
        )
    }
}

@Composable
private fun ResultFormDialog(data: AppData, onDismiss: () -> Unit, onSave: (ResultItem) -> Unit) {
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf("") }
    var taskId by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("نتيجة جديدة") },
        text = {
            LazyColumn {
                item {
                    Field("العنوان *", title, { title = it })
                    Field("نص النتيجة * — الصق رد الحساب هنا", body, { body = it }, singleLine = false, minLines = 6)
                    Field("وسوم (مفصولة بفواصل)", tags, { tags = it })
                    Text("الحساب المصدر", fontWeight = FontWeight.Bold)
                    if (data.accounts.isEmpty()) Text("لا حسابات بعد.", fontSize = 13.sp)
                    else ChipRow(
                        listOf("بلا حساب") + data.accounts.map { it.name },
                        data.accounts.firstOrNull { it.id == accountId }?.name ?: "بلا حساب"
                    ) { picked -> accountId = data.accounts.firstOrNull { it.name == picked }?.id ?: "" }
                    Text("المهمة المرتبطة", fontWeight = FontWeight.Bold)
                    if (data.tasks.isEmpty()) Text("لا مهام بعد.", fontSize = 13.sp)
                    else ChipRow(
                        listOf("بلا مهمة") + data.tasks.map { it.title },
                        data.tasks.firstOrNull { it.id == taskId }?.title ?: "بلا مهمة"
                    ) { picked -> taskId = data.tasks.firstOrNull { it.title == picked }?.id ?: "" }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank() && body.isNotBlank(),
                onClick = {
                    onSave(
                        ResultItem(
                            id = newId(), title = title.trim(), body = body.trim(),
                            tags = tags.trim(), accountId = accountId, taskId = taskId
                        )
                    )
                }
            ) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

// ---------- الوسائط والتنزيلات ----------

@Composable
internal fun MediaScreen() {
    val ctx = LocalContext.current
    var refreshTick by remember { mutableStateOf(0) }
    val dir = remember { ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) }
    val files = remember(refreshTick) {
        dir?.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
    }
    var deleting by remember { mutableStateOf<File?>(null) }

    fun mimeOf(file: File): String = when (file.extension.lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "pdf" -> "application/pdf"
        "txt", "md" -> "text/plain"
        "json" -> "application/json"
        "zip" -> "application/zip"
        else -> "*/*"
    }

    fun uriOf(file: File): Uri =
        FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("الوسائط والتنزيلات")
            Text(
                "الملفات التي تنزّلها من داخل حساباتك تُحفظ في مجلد تنزيلات التطبيق وتظهر هنا.",
                fontSize = 14.sp
            )
            Button(
                onClick = { refreshTick++ },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            ) { Text("تحديث القائمة") }
        }
        if (files.isEmpty()) {
            item { EmptyHint("لا ملفات بعد. افتح حسابًا ونزّل صورة أو ملفًا من Muse وسيظهر هنا للفتح والمشاركة.") }
        }
        items(files) { file ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(file.name, fontWeight = FontWeight.Bold)
                    Text(
                        "${file.length() / 1024} كيلوبايت • ${fmtDate(file.lastModified())}",
                        fontSize = 13.sp
                    )
                    Gap(6)
                    SmallButtons(
                        "فتح" to {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uriOf(file), mimeOf(file))
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(intent)
                            } catch (e: Exception) {
                                Toast.makeText(ctx, "لا تطبيق لفتح هذا النوع: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        },
                        "مشاركة" to {
                            try {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = mimeOf(file)
                                    putExtra(Intent.EXTRA_STREAM, uriOf(file))
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(intent, file.name))
                            } catch (e: Exception) {
                                Toast.makeText(ctx, "تعذرت المشاركة: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        },
                        "حذف" to { deleting = file }
                    )
                }
            }
        }
        item { Gap(24) }
    }

    if (deleting != null) {
        ConfirmDialog(
            title = "حذف الملف؟",
            text = "سيُحذف «${deleting!!.name}» من مجلد تنزيلات التطبيق.",
            confirmLabel = "حذف",
            onDismiss = { deleting = null },
            onConfirm = {
                deleting!!.delete()
                deleting = null
                refreshTick++
            }
        )
    }
}

// ---------- الإعدادات والأمان ----------

@Composable
internal fun SettingsScreen(data: AppData, update: (AppData) -> Unit, replaceAll: (AppData) -> Unit) {
    val ctx = LocalContext.current
    var newPin by remember { mutableStateOf("") }
    var confirmImport by remember { mutableStateOf<AppData?>(null) }
    val supported = remember { multiProfileSupported() }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(Store.exportJson(data).toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(ctx, "حُفظت النسخة الاحتياطية (بيانات وصفية فقط)", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(ctx, "تعذر الحفظ: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
                val parsed = Store.importJson(text)
                if (parsed == null) {
                    Toast.makeText(ctx, "ملف غير صالح — لم يتغير شيء", Toast.LENGTH_LONG).show()
                } else {
                    confirmImport = parsed
                }
            } catch (e: Exception) {
                Toast.makeText(ctx, "تعذرت القراءة: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("الإعدادات والأمان")

            Text("المظهر", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            ChipRow(
                listOf("حسب النظام", "فاتح", "داكن"),
                when (data.settings.darkMode) { null -> "حسب النظام"; false -> "فاتح"; true -> "داكن" }
            ) { picked ->
                update(data.copy(settings = data.settings.copy(
                    darkMode = when (picked) { "فاتح" -> false; "داكن" -> true; else -> null }
                )))
            }

            Gap(10)
            Text("حد الجلسات النشطة: ${data.settings.maxActiveSessions}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("عدد الحسابات التي يمكن إبقاؤها «نشطة» في الجلسة الواحدة. WebView واحد فقط حي في كل مرة لتوفير الذاكرة.", fontSize = 13.sp)
            ChipRow((1..6).map { it.toString() }, data.settings.maxActiveSessions.toString()) { picked ->
                update(data.copy(settings = data.settings.copy(maxActiveSessions = picked.toInt())))
            }

            Gap(10)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("منع لقطة الشاشة", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("يمنع تصوير شاشة التطبيق وتسجيلها (FLAG_SECURE).", fontSize = 13.sp)
                }
                Switch(
                    checked = data.settings.secureScreen,
                    onCheckedChange = { on ->
                        update(data.copy(settings = data.settings.copy(secureScreen = on)))
                    }
                )
            }

            Gap(10)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("🧪 التجربة الجافة قبل التنفيذ", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("بطاقة خطة قبل أي سلسلة بوتات أو أمر صوتي مؤثر، ولا تنفيذ إلا بموافقتك.", fontSize = 13.sp)
                }
                Switch(
                    checked = data.settings.dryRunEnabled,
                    onCheckedChange = { on ->
                        update(data.copy(settings = data.settings.copy(dryRunEnabled = on)))
                    }
                )
            }

            Gap(10)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("⚡ وضع الأداء", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("تصفح أخف: يوقف سحب القائمة الجانبية فوق الصفحات ويخفف الحركات والفحص الخلفي. جرّبه إن كانت الحركة ثقيلة.", fontSize = 13.sp)
                }
                Switch(
                    checked = data.settings.performanceMode,
                    onCheckedChange = { on ->
                        update(data.copy(settings = data.settings.copy(performanceMode = on)))
                    }
                )
            }

            Gap(14)
            Text("🌙 العمل في الخلفية", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "خدمة أمامية بإشعار ثابت تبقي جسر النماذج وردود بوتات API وإشعارات الغرف عاملة عند إغلاق الشاشة أو تصغير التطبيق. الحد الصادق: أندرويد قد يوقفها عند قتل التطبيق قسرًا أو توفير بطارية صارم، وحسابات Muse على الويب تبقى بيدك دائمًا.",
                fontSize = 13.sp
            )
            val notifLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("تشغيل في الخلفية", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(if (data.settings.backgroundEnabled) "يعمل الآن — الإشعار الثابت ظاهر" else "متوقف", fontSize = 13.sp)
                }
                Switch(
                    checked = data.settings.backgroundEnabled,
                    onCheckedChange = { on ->
                        update(data.copy(settings = data.settings.copy(backgroundEnabled = on)))
                        if (on) {
                            if (android.os.Build.VERSION.SDK_INT >= 33) {
                                notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                            HubBackgroundService.start(ctx)
                        } else {
                            HubBackgroundService.stop(ctx)
                        }
                    }
                )
            }
            OutlinedButton(
                onClick = {
                    try {
                        val pm = ctx.getSystemService(android.content.Context.POWER_SERVICE)
                            as android.os.PowerManager
                        if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
                            ctx.startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:" + ctx.packageName)
                                )
                            )
                        } else {
                            Toast.makeText(ctx, "التطبيق مستثنى من توفير البطارية أصلًا ✅", Toast.LENGTH_LONG).show()
                        }
                    } catch (e: Exception) {
                        Toast.makeText(ctx, "افتح إعدادات الهاتف ← البطارية ← استثنِ منظومة الإنتاجية يدويًا", Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("🔋 استثناء من توفير البطارية (حتى لا يقتل النظام الخدمة)") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("🔕 عدم الإزعاج ليلًا", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("من ${data.settings.dndStartHour}:00 إلى ${data.settings.dndEndHour}:00 — لا إشعارات رسائل، والجسر يعمل بصمت.", fontSize = 13.sp)
                }
                Switch(
                    checked = data.settings.dndEnabled,
                    onCheckedChange = { on ->
                        update(data.copy(settings = data.settings.copy(dndEnabled = on)))
                    }
                )
            }
            if (data.settings.dndEnabled) {
                Text("يبدأ:", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                ChipRow(listOf("21", "22", "23", "0"), data.settings.dndStartHour.toString()) { picked ->
                    update(data.copy(settings = data.settings.copy(dndStartHour = picked.toInt())))
                }
                Text("ينتهي:", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                ChipRow(listOf("5", "6", "7", "8"), data.settings.dndEndHour.toString()) { picked ->
                    update(data.copy(settings = data.settings.copy(dndEndHour = picked.toInt())))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("💾 نسخ احتياطي مجدول يوميًا", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("نسخة JSON يومية داخل الهاتف (آخر 7 نسخ)، دون جلسات أو أسرار.", fontSize = 13.sp)
                }
                Switch(
                    checked = data.settings.autoBackupEnabled,
                    onCheckedChange = { on ->
                        update(data.copy(settings = data.settings.copy(autoBackupEnabled = on)))
                    }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("🌅 ملخص يومي", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("إشعار صباحي برسائل اليوم والمهام وغير المقروء، وبطاقة في اللوحة.", fontSize = 13.sp)
                }
                Switch(
                    checked = data.settings.dailySummaryEnabled,
                    onCheckedChange = { on ->
                        update(data.copy(settings = data.settings.copy(dailySummaryEnabled = on)))
                    }
                )
            }

            Gap(14)
            Text("قفل PIN", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                if (data.settings.pinHash.isEmpty())
                    "لا قفل حاليًا. عيّن رمزًا من 4-8 أرقام؛ يُحفظ مجزأً (SHA-256) على جهازك فقط ولا يدخل النسخ الاحتياطية."
                else
                    "القفل مفعّل. يمكنك تغيير الرمز أو إزالته.",
                fontSize = 13.sp
            )
            Field("رمز PIN جديد", newPin, { newPin = it.filter { c -> c.isDigit() }.take(8) })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = newPin.length in 4..8,
                    onClick = {
                        update(data.copy(settings = data.settings.copy(pinHash = sha256(newPin))))
                        newPin = ""
                        Toast.makeText(ctx, "عُيّن رمز PIN — سيُطلب عند فتح التطبيق", Toast.LENGTH_LONG).show()
                    }
                ) { Text("تعيين القفل") }
                if (data.settings.pinHash.isNotEmpty()) {
                    OutlinedButton(onClick = {
                        update(data.copy(settings = data.settings.copy(pinHash = "")))
                        Toast.makeText(ctx, "أُزيل القفل", Toast.LENGTH_SHORT).show()
                    }) { Text("إزالة القفل") }
                }
            }

            Gap(14)
            SmartSettingsCard(data = data, update = update)
            EncryptedBackupCard(data = data, replaceAll = replaceAll)
            Gap(14)
            Text("النسخ الاحتياطي", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "تصدير/استيراد JSON للبيانات الوصفية فقط: حسابات كتسميات، مهام، غرف، رسائل تراسل، قوالب، نتائج. لا كوكيز ولا جلسات ولا كلمات مرور ولا PIN ولا توكن تيليجرام.",
                fontSize = 13.sp
            )
            Row(
                modifier = Modifier.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { exportLauncher.launch("muse-productivity-hub-backup.json") },
                    modifier = Modifier.weight(1f)
                ) { Text("تصدير نسخة") }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.weight(1f)
                ) { Text("استيراد نسخة") }
            }

            Gap(14)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("حدود صادقة — اقرأها", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Gap(6)
                    Text(
                        "• هذا التطبيق ليس منتجًا رسميًا من Meta، ولا يوفر حسابات Muse؛ حساباتك أنت وتسجل دخولك بنفسك.\n" +
                            "• عزل الجلسات: " + (if (supported)
                            "جهازك يدعم MULTI_PROFILE، فلكل حساب كوكيز وتخزين مستقلان داخل التطبيق."
                        else
                            "جهازك لا يدعم MULTI_PROFILE حاليًا، فالحسابات تتشارك جلسة WebView واحدة — حدّث Android System WebView.") + "\n" +
                            "• لا حقن JavaScript داخل muse.ai، لا إرسال تلقائي، لا Auto-OTP، لا جمع كلمات مرور أو أكواد.\n" +
                            "• الإرسال يدوي دائمًا: نسخ الأمر وفتح الحساب والإرسال بيدك، احترامًا لحدود الخدمة وحماية لحساباتك.\n" +
                            "• محرك التراسل والبوت المنسق ينقلان وينسقان ويولّدان حزم سياق؛ الحسابات لا تتكلم وحدها وأنت تعتمد كل إرسال.\n" +
                            "• جسر تيليجرام اختياري لبوتك الرسمي؛ توكنه مشفر على جهازك ولا يدخل النسخ الاحتياطية.\n" +
                            "• بياناتك محلية على هاتفك فقط؛ النسخة الاحتياطية لا تحتوي جلسات دخول.\n" +
                            "• إن نسيت PIN فلا استرجاع له من داخل التطبيق؛ احفظه في مكان آمن.",
                        fontSize = 14.sp
                    )
                }
            }
            Gap(24)
        }
    }

    if (confirmImport != null) {
        val incoming = confirmImport!!
        ConfirmDialog(
            title = "استبدال البيانات الحالية؟",
            text = "النسخة المستوردة فيها ${incoming.accounts.size} حسابات و${incoming.tasks.size} مهام و${incoming.rooms.size} غرف و${incoming.results.size} نتائج. ستستبدل بياناتك الحالية، وتبقى جلسات تسجيل الدخول على الجهاز كما هي وقفل PIN الحالي كما هو.",
            confirmLabel = "استبدال",
            onDismiss = { confirmImport = null },
            onConfirm = {
                replaceAll(incoming.copy(
                    settings = incoming.settings.copy(pinHash = data.settings.pinHash)
                ))
                confirmImport = null
                Toast.makeText(ctx, "استُوردت النسخة بنجاح", Toast.LENGTH_LONG).show()
            }
        )
    }
}
