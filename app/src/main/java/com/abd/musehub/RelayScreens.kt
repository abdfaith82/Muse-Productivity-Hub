package com.abd.musehub

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun clipboardText(ctx: Context): String {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = cm.primaryClip ?: return ""
    if (clip.itemCount == 0) return ""
    return clip.getItemAt(0).coerceToText(ctx)?.toString() ?: ""
}

// ---------- البوت المنسق ----------

@Composable
internal fun BotScreen(
    data: AppData,
    update: (AppData) -> Unit,
    openAccount: (Account) -> Unit,
    goRelay: () -> Unit
) {
    val ctx = LocalContext.current
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    fun runCommand(cmd: String) {
        if (cmd.isBlank()) return
        val (newData, reply) = data.botCommand(cmd)
        update(newData.botSay(cmd, reply))
        input = ""
    }

    LaunchedEffect(data.botLog.size) {
        if (data.botLog.isNotEmpty()) listState.animateScrollToItem(data.botLog.lastIndex)
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        SectionTitle("البوت المنسق 🤖")
        Text(
            "غرفة تحكم محلية من نظام عبد: أوامر وأزرار سريعة تربط حساباتك بسلسلة تراسل. يعمل دون إنترنت، وأنت تعتمد كل إرسال داخل حساب Muse بنفسك.",
            fontSize = 14.sp
        )
        Gap(6)
        val next = data.nextRelayMessage()
        Button(
            onClick = {
                if (next == null) runCommand("/next")
                else if (next.status == "waiting") goRelay()
                else {
                    copyText(ctx, next.kind, next.text)
                    update(data.setMessageStatus(next.id, "opened"))
                    data.accounts.firstOrNull { it.id == next.toAccountId }?.let { openAccount(it) }
                        ?: goRelay()
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                when {
                    next == null -> "▶ الخطوة التالية"
                    next.status == "waiting" -> "▶ الخطوة التالية: التقط نتيجة ${data.accountName(next.toAccountId)}"
                    else -> "▶ الخطوة التالية: انسخ وافتح ${data.accountName(next.toAccountId)}"
                }
            )
        }
        Gap(6)
        SmallButtons(
            "📊 الحالة" to { runCommand("/status") },
            "▶ التالي" to { runCommand("/next") },
            "🔍 مراجعة" to { runCommand("/review") },
            "🧩 دمج" to { runCommand("/merge") },
            "❓ مساعدة" to { runCommand("/help") },
            "🔗 شاشة التراسل" to { goRelay() }
        )
        Gap(8)
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (data.botLog.isEmpty()) {
                item {
                    EmptyHint("ابدأ بأمر مثل: /newtask ريل جديد | شرح حزمة السياق — أو /broadcast جرّبوا الفكرة وردوا بالخلاصة. اكتب /help لكل الأوامر.")
                }
            }
            items(data.botLog) { entry ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = if (entry.fromBot) Arrangement.Start else Arrangement.End
                ) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (entry.fromBot) MaterialTheme.colorScheme.surfaceVariant
                            else MaterialTheme.colorScheme.primaryContainer
                        ),
                        modifier = Modifier.fillMaxWidth(0.88f)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                if (entry.fromBot) "🤖 البوت المنسق" else "أنت",
                                fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(entry.text, fontSize = 14.sp)
                            Text(fmtDate(entry.createdAt), fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        Gap(8)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.weight(1f)) {
                Field("أمر للبوت: /newtask … أو نص حر", input, { input = it })
            }
            HGap(8)
            Button(onClick = { runCommand(input) }, enabled = input.isNotBlank()) { Text("إرسال") }
        }
    }
}

// ---------- شاشة التراسل والتفاعل ----------

@Composable
internal fun RelayScreen(
    data: AppData,
    update: (AppData) -> Unit,
    openAccount: (Account) -> Unit,
    showNotice: (String) -> Unit,
    pendingShare: String,
    consumeShare: () -> Unit
) {
    val ctx = LocalContext.current
    var filter by remember { mutableStateOf("الكل") }
    var captureFor by remember { mutableStateOf<RelayMessage?>(null) }
    var showCapture by remember { mutableStateOf(false) }
    var packetToSave by remember { mutableStateOf<String?>(null) }

    val savePacketLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        val text = packetToSave
        packetToSave = null
        if (uri != null && text != null) {
            try {
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(ctx, "حُفظت حزمة السياق ملفًا — أرفقها في Muse إن أردت", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(ctx, "تعذر الحفظ: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    LaunchedEffect(pendingShare) {
        if (pendingShare.isNotBlank()) showCapture = true
    }

    val waiting = data.messages.filter { it.status == "waiting" }
    val queued = data.messages.filter { it.status in listOf("queued", "copied", "opened") }
    val stuck = data.stuckMessages()
    val next = data.nextRelayMessage()

    val visible = data.messages.filter { m ->
        when (filter) {
            "الكل" -> true
            "بانتظار اعتمادي" -> m.status in listOf("queued", "copied", "opened")
            "بانتظار نتيجة" -> m.status == "waiting"
            "متعثرة" -> stuck.any { it.id == m.id }
            "منجزة" -> m.status in listOf("done", "result_received", "acked")
            else -> data.accountName(m.toAccountId) == filter || data.accountName(m.fromAccountId) == filter
        }
    }.sortedByDescending { it.updatedAt }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("التراسل والتفاعل بين الحسابات")
            Text(
                "ناقل رسائل محلي: كل رسالة مغلف بمن/إلى/نوع/حالة وسلسلة ردود. الحسابات لا تتكلم وحدها — المحرك ينقل وينسق ويولّد حزم السياق، وأنت تعتمد كل إرسال داخل الحساب.",
                fontSize = 14.sp
            )
            Gap(8)
            Row(modifier = Modifier.fillMaxWidth()) {
                StatCard("بانتظار اعتمادي", queued.size.toString(), Modifier.weight(1f))
                StatCard("بانتظار نتيجة", waiting.size.toString(), Modifier.weight(1f))
                StatCard("متعثرة", stuck.size.toString(), Modifier.weight(1f))
                StatCard("كل الرسائل", data.messages.size.toString(), Modifier.weight(1f))
            }
            if (waiting.isNotEmpty()) {
                Text("من ينتظر من:", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                waiting.forEach { m ->
                    Text(
                        "• الفريق ينتظر ${data.accountName(m.toAccountId)} (${m.toRole}) منذ ${fmtDate(m.waitingSince.takeIf { it > 0 } ?: m.createdAt)}" +
                            if (data.taskTitle(m.taskId).isNotBlank()) " — مهمة: ${data.taskTitle(m.taskId)}" else "",
                        fontSize = 14.sp
                    )
                }
            }
            if (data.accounts.isNotEmpty()) {
                Text("زمن الاستجابة اليدوي التقريبي:", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                data.accounts.forEach { acc ->
                    val h = data.responseHours(acc.id)
                    Text(
                        "• ${acc.name}: " + if (h == null) "لا عينات مكتملة بعد"
                        else "نحو ${"%.1f".format(h)} ساعة في المتوسط",
                        fontSize = 14.sp
                    )
                }
            }
            Gap(8)
            Button(
                onClick = {
                    when {
                        next == null -> showNotice("لا خطوة معلقة. أنشئ مهمة أو غرفة أو ابثّ من البوت المنسق.")
                        next.status == "waiting" -> { captureFor = next; showCapture = true }
                        else -> {
                            copyText(ctx, next.kind, next.text)
                            update(data.setMessageStatus(next.id, "opened"))
                            val acc = data.accounts.firstOrNull { it.id == next.toAccountId }
                            if (acc != null) openAccount(acc)
                            else showNotice("الحساب المستهدف محذوف — عدّل الرسالة أو تخطّها.")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    when {
                        next == null -> "▶ الخطوة التالية"
                        next.status == "waiting" -> "▶ الخطوة التالية: التقط نتيجة ${data.accountName(next.toAccountId)}"
                        else -> "▶ الخطوة التالية: انسخ ${next.kind} وافتح ${data.accountName(next.toAccountId)}"
                    }
                )
            }
            Gap(6)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { captureFor = null; showCapture = true },
                    modifier = Modifier.weight(1f)
                ) { Text("📥 التقاط نتيجة") }
                OutlinedButton(
                    onClick = {
                        val clip = clipboardText(ctx)
                        if (clip.isBlank()) {
                            Toast.makeText(ctx, "الحافظة فارغة — انسخ رد الحساب أولًا", Toast.LENGTH_LONG).show()
                        } else {
                            captureFor = waiting.firstOrNull()
                            showCapture = true
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("📋 من الحافظة") }
            }
            Gap(6)
            ChipRow(
                listOf("الكل", "بانتظار اعتمادي", "بانتظار نتيجة", "متعثرة", "منجزة") + data.accounts.map { it.name },
                filter
            ) { filter = it }
        }

        if (visible.isEmpty()) {
            item {
                EmptyHint("لا رسائل تراسل في هذا التصنيف. ابدأ من البوت المنسق: /broadcast أو /assign، أو ولّد قائمة إرسال من غرفة عمل، وستظهر هنا كمحادثة فريق.")
            }
        }
        items(visible) { m ->
            val toAcc = data.accounts.firstOrNull { it.id == m.toAccountId }
            val isStuck = stuck.any { it.id == m.id }
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        isStuck -> MaterialTheme.colorScheme.errorContainer
                        next?.id == m.id -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.surface
                    }
                )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (toAcc != null) { ColorDot(toAcc.colorHex); HGap() }
                        Text(
                            "${data.accountName(m.fromAccountId)} (${m.fromRole}) ← ${data.accountName(m.toAccountId)} (${m.toRole})",
                            fontWeight = FontWeight.Bold, fontSize = 15.sp
                        )
                    }
                    Text(
                        "${m.kind} • ${relayStatusAr(m.status)}" +
                            (if (data.taskTitle(m.taskId).isNotBlank()) " • مهمة: ${data.taskTitle(m.taskId)}" else "") +
                            (if (m.parentId.isNotBlank()) " • رد في سلسلة" else "") +
                            (if (isStuck) " • ⚠ متعثرة" else ""),
                        fontSize = 13.sp
                    )
                    Text(
                        "أُنشئت ${fmtDate(m.createdAt)} • آخر تحديث ${fmtDate(m.updatedAt)}",
                        fontSize = 12.sp
                    )
                    Text(m.text, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                    SmallButtons(
                        "نسخ" to {
                            copyText(ctx, m.kind, m.text)
                            if (m.status == "queued") update(data.setMessageStatus(m.id, "copied"))
                        },
                        "نسخ وفتح الحساب" to {
                            copyText(ctx, m.kind, m.text)
                            update(data.setMessageStatus(m.id, "opened"))
                            if (toAcc != null) openAccount(toAcc)
                            else showNotice("الحساب المستهدف محذوف.")
                        },
                        "أرسلتها — بانتظار نتيجة" to {
                            update(data.setMessageStatus(m.id, "waiting"))
                            Toast.makeText(ctx, "أصبحت بانتظار نتيجة من ${data.accountName(m.toAccountId)}", Toast.LENGTH_SHORT).show()
                        },
                        "التقاط النتيجة" to { captureFor = m; showCapture = true },
                        "اعتماد" to { update(data.setMessageStatus(m.id, "acked")) },
                        "إنجاز" to { update(data.setMessageStatus(m.id, "done")) },
                        "تخطي" to { update(data.setMessageStatus(m.id, "skipped")) },
                        "مشاركة الحزمة" to { shareText(ctx, m.kind, m.text) },
                        "حفظ ملف .md" to {
                            packetToSave = m.text
                            savePacketLauncher.launch("context-packet-${m.id.take(8)}.md")
                        }
                    )
                }
            }
        }
        item { Gap(24) }
    }

    if (showCapture) {
        CaptureResultDialog(
            data = data,
            presetMessage = captureFor,
            presetText = pendingShare,
            onDismiss = {
                showCapture = false
                captureFor = null
                if (pendingShare.isNotBlank()) consumeShare()
            },
            onSave = { result ->
                val (newData, note) = data.captureResult(result)
                update(newData)
                showCapture = false
                captureFor = null
                if (pendingShare.isNotBlank()) consumeShare()
                showNotice(note)
                if (newData.settings.localAlerts) {
                    notifyLocal(ctx, 1001, "نتيجة جديدة في المنظومة", note.lines().firstOrNull() ?: "",
                        dest = NotifDest.screen("RELAY"))
                }
                // تنبيه تيليجرام إن كان الجسر مهيأً
                val token = SecureStore.token(ctx)
                val chat = SecureStore.chatId(ctx)
                if (token.isNotBlank() && chat != 0L) {
                    Thread {
                        try {
                            TelegramApi.sendMessage(token, chat, "📥 نتيجة جديدة: ${result.title}\n$note\n\n${newData.nextText()}")
                        } catch (e: Exception) { /* التنبيه اختياري */ }
                    }.start()
                }
            }
        )
    }
}

@Composable
internal fun CaptureResultDialog(
    data: AppData,
    presetMessage: RelayMessage?,
    presetText: String,
    onDismiss: () -> Unit,
    onSave: (ResultItem) -> Unit
) {
    val ctx = LocalContext.current
    var title by remember {
        mutableStateOf(
            presetMessage?.let { "نتيجة ${data.accountName(it.toAccountId)} — ${it.kind}" } ?: ""
        )
    }
    var body by remember { mutableStateOf(presetText) }
    var tags by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf(presetMessage?.toAccountId ?: "") }
    var taskId by remember { mutableStateOf(presetMessage?.taskId ?: "") }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("التقاط نتيجة") },
        text = {
            LazyColumn {
                item {
                    Text(
                        "الصق رد الحساب هنا. سيربطه المحرك برسالة الانتظار المناسبة ويولّد حزمة سياق للخطوة التالية إن كان التسليم التلقائي مفعّلًا.",
                        fontSize = 13.sp
                    )
                    Field("العنوان *", title, { title = it })
                    Field("نص النتيجة *", body, { body = it }, singleLine = false, minLines = 6)
                    OutlinedButton(
                        onClick = {
                            val clip = clipboardText(ctx)
                            if (clip.isBlank()) Toast.makeText(ctx, "الحافظة فارغة", Toast.LENGTH_SHORT).show()
                            else body = clip
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("📋 لصق من الحافظة") }
                    Field("وسوم", tags, { tags = it })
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
            ) { Text("حفظ وتسليم تالٍ") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

// ---------- إعداد جسر تيليجرام ----------

@Composable
internal fun TelegramScreen(data: AppData, update: (AppData) -> Unit, showNotice: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tokenInput by remember { mutableStateOf("") }
    var hasToken by remember { mutableStateOf(SecureStore.hasToken(ctx)) }
    var chatId by remember { mutableStateOf(SecureStore.chatId(ctx)) }
    var serviceOn by remember { mutableStateOf(SecureStore.serviceWanted(ctx)) }
    var busy by remember { mutableStateOf(false) }
    var statusLine by remember { mutableStateOf("") }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) Toast.makeText(ctx, "دون إذن إشعارات قد لا تظهر تنبيهات الخدمة", Toast.LENGTH_LONG).show()
    }

    fun runAsync(label: String, block: () -> String) {
        if (busy) return
        busy = true
        statusLine = "$label…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try { block() } catch (e: Exception) { "خطأ: ${e.message}" }
            }
            busy = false
            statusLine = result
            hasToken = SecureStore.hasToken(ctx)
            chatId = SecureStore.chatId(ctx)
        }
    }

    // Polling أثناء فتح التطبيق إن لم تكن الخدمة تعمل
    LaunchedEffect(hasToken, serviceOn) {
        while (hasToken && !serviceOn) {
            delay(4000)
            withContext(Dispatchers.IO) {
                try {
                    val token = SecureStore.token(ctx)
                    if (token.isNotBlank()) {
                        val updates = TelegramApi.getUpdates(token, SecureStore.offset(ctx), 0)
                        if (updates.isNotEmpty()) processTelegramUpdates(ctx, updates)
                    }
                } catch (e: Exception) { /* صامت أثناء الاستطلاع */ }
            }
        }
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("جسر تيليجرام الرسمي")
            Text(
                "بوتك أنت عبر Bot API الرسمي يصبح غرفة تحكم متنقلة: ترسل له أوامر من تيليجرام فيحوّلها التطبيق إلى مهام ورسائل تراسل، ويرسل لك تنبيهات وملخصات بأزرار (التالي/اعتماد/تخطي/الحالة). البوت لا يجعل حسابات Muse تتكلم وحدها ولا يرسل داخلها — أنت نقطة الاعتماد دائمًا.",
                fontSize = 14.sp
            )
            Gap(10)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("إنشاء بوتك من الهاتف (مرة واحدة)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Gap(6)
                    Text(
                        "1) افتح تيليجرام وابحث عن @BotFather الرسمي.\n" +
                            "2) أرسل /newbot واختر اسمًا ثم اسم مستخدم ينتهي بـ bot.\n" +
                            "3) سيرسل لك BotFather توكنًا — انسخه.\n" +
                            "4) الصق التوكن في الحقل أسفله داخل هذا التطبيق فقط. لا ترسله لأي شخص ولا في أي محادثة.\n" +
                            "5) افتح بوتك الجديد في تيليجرام واضغط Start أو أرسل /start.\n" +
                            "6) عد هنا واضغط «اكتشاف المحادثة» ثم «اختبار الاتصال».",
                        fontSize = 14.sp
                    )
                }
            }
            Gap(12)
            Text(
                if (hasToken) "التوكن محفوظ مشفرًا على جهازك (AndroidKeyStore) ولا يظهر في النسخ الاحتياطية."
                else "لا توكن محفوظ بعد.",
                fontSize = 14.sp,
                color = if (hasToken) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            androidx.compose.material3.OutlinedTextField(
                value = tokenInput,
                onValueChange = { tokenInput = it.trim() },
                label = { Text("توكن البوت من BotFather") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = tokenInput.isNotBlank() && !busy,
                    onClick = {
                        SecureStore.saveToken(ctx, tokenInput)
                        tokenInput = ""
                        hasToken = true
                        statusLine = "حُفظ التوكن مشفرًا. الآن أرسل /start لبوتك ثم اضغط اكتشاف المحادثة."
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("حفظ التوكن مشفرًا") }
                if (hasToken) {
                    OutlinedButton(
                        onClick = {
                            TelegramService.stop(ctx)
                            serviceOn = false
                            SecureStore.clearToken(ctx)
                            hasToken = false
                            chatId = 0L
                            statusLine = "حُذف التوكن والمحادثة من الجهاز."
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("حذف التوكن") }
                }
            }
            Gap(8)
            Text("المحادثة المكتشفة: " + if (chatId != 0L) chatId.toString() else "لم تُكتشف بعد", fontSize = 14.sp)
            Row(
                modifier = Modifier.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    enabled = hasToken && !busy,
                    onClick = {
                        runAsync("اكتشاف المحادثة") {
                            val token = SecureStore.token(ctx)
                            val updates = TelegramApi.getUpdates(token, 0, 0)
                            val found = updates.lastOrNull { it.chatId != 0L }
                                ?: return@runAsync "لا تحديثات بعد. افتح بوتك في تيليجرام وأرسل /start ثم أعد الاكتشاف."
                            SecureStore.saveChatId(ctx, found.chatId)
                            if (updates.isNotEmpty()) {
                                SecureStore.saveOffset(ctx, updates.maxOf { it.updateId } + 1)
                            }
                            "اكتُشفت محادثتك: ${found.chatId}. جرّب الآن إرسال /status لبوتك."
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("اكتشاف المحادثة") }
                OutlinedButton(
                    enabled = hasToken && !busy,
                    onClick = {
                        runAsync("اختبار الاتصال") {
                            val token = SecureStore.token(ctx)
                            val me = TelegramApi.getMe(token)
                            val chat = SecureStore.chatId(ctx)
                            if (chat != 0L) {
                                TelegramApi.sendMessage(
                                    token, chat,
                                    "✅ جسر منظومة الإنتاجية متصل.\n${data.statusText()}\n\nأرسل /help أو اضغط الأزرار أسفله."
                                )
                                "الاتصال يعمل: $me — أُرسلت رسالة اختبار إلى تيليجرام."
                            } else {
                                "التوكن صالح: $me — لكن اكتشف المحادثة أولًا لإرسال التنبيهات."
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("اختبار الاتصال") }
            }
            if (statusLine.isNotBlank()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                ) {
                    Text(statusLine, modifier = Modifier.padding(12.dp), fontSize = 14.sp)
                }
            }

            Gap(12)
            Text("استقبال الأوامر", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "أثناء فتح التطبيق يستطلع الجسر تيليجرام كل بضع ثوانٍ تلقائيًا. للعمل في الخلفية فعّل الخدمة الأمامية: إشعار ثابت وزر إيقاف واضح، وتستهلك بطارية إضافية لأنها تبقي اتصالًا دوريًا.",
                fontSize = 14.sp
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("خدمة الخلفية (Foreground Service)", fontWeight = FontWeight.Bold)
                    Text(if (serviceOn) "تعمل الآن" else "متوقفة", fontSize = 13.sp)
                }
                Switch(
                    checked = serviceOn,
                    onCheckedChange = { on ->
                        if (on) {
                            if (!hasToken) {
                                showNotice("احفظ توكن البوت أولًا ثم فعّل الخدمة.")
                            } else {
                                if (Build.VERSION.SDK_INT >= 33) {
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                TelegramService.start(ctx)
                                serviceOn = true
                                statusLine = "بدأت خدمة الخلفية. أرسل /status لبوتك من تيليجرام للتجربة."
                            }
                        } else {
                            TelegramService.stop(ctx)
                            serviceOn = false
                            statusLine = "أُوقفت خدمة الخلفية. الاستطلاع داخل التطبيق يبقى يعمل أثناء فتحه."
                        }
                    }
                )
            }

            Gap(12)
            Text("قواعد الأتمتة المحلية", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("تسليم تلقائي بحزمة سياق", fontWeight = FontWeight.Bold)
                    Text("نتيجة منفذ ← مراجع، مراجعة ← مخطط للدمج، وهكذا.", fontSize = 13.sp)
                }
                Switch(
                    checked = data.settings.autoHandoff,
                    onCheckedChange = { on -> update(data.copy(settings = data.settings.copy(autoHandoff = on))) }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("تنبيهات محلية", fontWeight = FontWeight.Bold)
                    Text("عند وصول نتيجة أو تعثر أو استحقاق مهمة.", fontSize = 13.sp)
                }
                Switch(
                    checked = data.settings.localAlerts,
                    onCheckedChange = { on ->
                        update(data.copy(settings = data.settings.copy(localAlerts = on)))
                        if (on && Build.VERSION.SDK_INT >= 33) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                )
            }
            Text("اعتبار الرسالة متعثرة بعد (ساعات): ${data.settings.stuckHours}", fontWeight = FontWeight.Bold)
            ChipRow(listOf("1", "4", "12", "24", "48", "72"), data.settings.stuckHours.toString()) { picked ->
                update(data.copy(settings = data.settings.copy(stuckHours = picked.toInt())))
            }
            Gap(8)
            OutlinedButton(
                onClick = {
                    val stuck = data.stuckMessages()
                    val overdue = data.tasks.filter { it.due.isNotEmpty() && it.due < todayStr() && it.status != "منجزة" }
                    val msg = buildString {
                        appendLine("فحص التعثر والاستحقاق:")
                        appendLine("• رسائل متعثرة: ${stuck.size}")
                        stuck.forEach { appendLine("  - ${it.kind} إلى ${data.accountName(it.toAccountId)} منذ ${fmtDate(it.createdAt)}") }
                        appendLine("• مهام متأخرة: ${overdue.size}")
                        overdue.forEach { appendLine("  - ${it.title} (موعدها ${it.due})") }
                    }.trim()
                    if (data.settings.localAlerts && (stuck.isNotEmpty() || overdue.isNotEmpty())) {
                        notifyLocal(ctx, 1002, "تعثر في المنظومة", msg, dest = NotifDest.inbox())
                    }
                    showNotice(msg)
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("فحص التعثر والمهام المستحقة الآن") }

            Gap(14)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("حدود صادقة", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Gap(6)
                    Text(
                        "• التوكن سرّك: من يملكه يتحكم ببوتك. لا تشاركه أبدًا؛ إن تسرّب ألغه من BotFather بـ /revoke.\n" +
                            "• الجسر ينفّذ أوامر محادثتك المكتشفة فقط ويتجاهل غيرها.\n" +
                            "• أوامر تيليجرام تنشئ مهام ورسائل تراسل داخل التطبيق؛ الإرسال داخل حسابات Muse يبقى بيدك.\n" +
                            "• تحديثات تيليجرام غير المستلمة تُحفظ 24 ساعة كحد أقصى عند تيليجرام.\n" +
                            "• خدمة الخلفية قد يوقفها نظام الهاتف لتوفير البطارية؛ الاستطلاع داخل التطبيق هو الأساس المضمون.",
                        fontSize = 14.sp
                    )
                }
            }
            Gap(24)
        }
    }
}
