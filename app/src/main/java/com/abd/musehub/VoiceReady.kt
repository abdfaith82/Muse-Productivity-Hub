package com.abd.musehub

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- v3.9: قائد صوتي + تجربة جافة + فحص جاهزية (أفكار من Freefall، بلا Accessibility ولا تحكم بالشاشة) ----------

internal fun normalizeAr(text: String): String = text.lowercase()
    .replace(Regex("[ً-ٰٟ]"), "")
    .replace('إ', 'ا').replace('أ', 'ا').replace('آ', 'ا')
    .replace('ة', 'ه').replace('ى', 'ي').replace('ؤ', 'و').replace('ئ', 'ي')
    .replace(Regex("[^\\p{L}\\p{N}@_ ]"), " ")
    .replace(Regex("\\s+"), " ").trim()

/** أمر مفهوم من كلام عبد — يُعرض في بطاقة خطة جافة قبل أي تنفيذ مؤثر. */
internal data class VoiceCommand(
    val type: String, // mention/broadcast/stop/open_account/open_room/open_templates/run_template/readiness/bots/unknown
    val understood: String,
    val steps: List<String>,
    val task: String = "",
    val botId: String = "",
    val roomId: String = "",
    val accountId: String = "",
    val templateTitle: String = "",
    val impactful: Boolean = true
)

private fun extractTask(raw: String): String {
    val markers = listOf("واطلب منه", "اطلب منه", "واطلب", "اطلب", "وقل له", "قل له", "المهمة", "المهمه", ":")
    for (m in markers) {
        val idx = raw.indexOf(m)
        if (idx >= 0) {
            val rest = raw.substring(idx + m.length).trim().trimStart(':', '،', ' ')
            if (rest.length >= 3) return rest
        }
    }
    return raw.trim()
}

private fun matchBot(data: AppData, norm: String): BotDef? {
    val roleAliases = mapOf(
        "planner" to "مخطط", "coder" to "منفذ", "reviewer" to "مراجع",
        "المخطط" to "مخطط", "المنفذ" to "منفذ", "المراجع" to "مراجع"
    )
    return data.bots.firstOrNull { norm.contains(it.username.lowercase()) }
        ?: data.bots.firstOrNull { it.name.isNotBlank() && norm.contains(normalizeAr(it.name)) }
        ?: roleAliases.entries.firstOrNull { norm.contains(it.key) }
            ?.let { alias -> data.bots.firstOrNull { it.role == alias.value } }
        ?: data.bots.firstOrNull { it.role.isNotBlank() && norm.contains(normalizeAr(it.role)) }
}

private fun matchRoom(data: AppData, norm: String, botId: String = ""): ChatRoomDef? =
    data.chatRooms.firstOrNull { it.name.isNotBlank() && norm.contains(normalizeAr(it.name)) }
        ?: if (botId.isNotBlank()) data.chatRooms.firstOrNull { botId in it.memberBotIds } else null
        ?: data.chatRooms.firstOrNull()

/** فهم محلي بقواعد عربية أولًا — دون استهلاك أي مفتاح نموذج. */
internal fun parseVoiceCommand(rawText: String, data: AppData): VoiceCommand {
    val raw = rawText.trim()
    val norm = normalizeAr(raw)
    val maxTurns = data.settings.engineMaxTurns
    if (norm.isBlank()) return VoiceCommand("unknown", "لم أسمع أمرًا بعد", listOf("تكلّم أو اكتب الأمر ثم اضغط «افهم الأمر»."), impactful = false)

    if (listOf("اوقف الكل", "ايقاف فوري", "وقف الكل", "اوقف التشغيل", "stop").any { norm.contains(it) }) {
        return VoiceCommand(
            "stop", "إيقاف فوري لكل تشغيل تلقائي",
            listOf("إيقاف محرك الغرف وجسر النماذج فورًا.", "لا تُحذف أي رسالة أو بيانات."),
            impactful = false
        )
    }
    if (norm.contains("جاهزيه") || norm.contains("فحص") && norm.contains("منظومه")) {
        return VoiceCommand("readiness", "فتح فحص جاهزية المنظومة", listOf("عرض بنود الجاهزية وما ينقصها مع زر إصلاح لكل بند."), impactful = false)
    }

    val templates = builtinReadyTemplates() + data.customReadyTemplates
    val template = templates.firstOrNull { t ->
        val title = normalizeAr(t.title)
        norm.contains(title) || title.split(" ").filter { it.length > 3 }.any { norm.contains(it) && (norm.contains("فريق") || norm.contains("قالب")) }
    }
    if (template != null && listOf("شغل", "تشغيل", "ابدأ", "ابدا", "فريق", "قالب").any { norm.contains(it) }) {
        val firstBot = template.bots.firstOrNull()
            ?.let { tb -> data.bots.firstOrNull { it.username.equals(tb.username, true) } }
        val room = firstBot?.let { matchRoom(data, norm, it.id) }
        return if (firstBot != null && room != null && template.testMessage.isNotBlank()) {
            VoiceCommand(
                "run_template", "تشغيل «${template.title}» في غرفة «${room.name}»",
                listOf(
                    "إرسال رسالة اختبار القالب بمنشن @${firstBot.username}.",
                    "البوتات تتسلسل بالمنشن حتى حد $maxTurns أدوار.",
                    "النموذج: ${firstBot.model.ifBlank { "غير مضبوط ⚠️" }}"
                ),
                task = template.testMessage, botId = firstBot.id, roomId = room.id,
                templateTitle = template.title
            )
        } else {
            VoiceCommand(
                "open_templates", "فتح القوالب الجاهزة لتشغيل «${template.title}»",
                listOf("الفريق غير منشأ بعد أو لا غرفة له — أنشئه من القالب ولصق المفاتيح داخل التطبيق، ثم شغّله."),
                templateTitle = template.title, impactful = false
            )
        }
    }
    if (norm.contains("قوالب")) {
        return VoiceCommand("open_templates", "فتح القوالب الجاهزة", listOf("عرض فرق وبوتات وغرف جاهزة بضغطة."), impactful = false)
    }

    val bot = matchBot(data, norm)
    val wantsMention = listOf("اذكر", "نادي", "اطلب", "قل ل", "اسال", "اسأل").any { norm.contains(it) } || norm.contains("@")
    if (bot != null && wantsMention) {
        val room = matchRoom(data, norm, bot.id)
        val task = extractTask(raw)
        return VoiceCommand(
            "mention", "مناداة @${bot.username} (${bot.name})${room?.let { " في غرفة «${it.name}»" } ?: " في الغرفة المستضافة"}",
            listOf(
                "إرسال رسالة بمنشن @${bot.username} نصها في حقل المهمة القابل للتعديل.",
                if (room != null) "الغرفة المحلية «${room.name}» — النمط: ${room.mode}." else "لا غرفة محلية له — تُرسل لغرفته المستضافة إن كان مرتبطًا.",
                "الردود تتسلسل بالمنشن حتى حد $maxTurns أدوار، وزر الإيقاف الفوري متاح.",
                "النموذج: ${bot.model.ifBlank { "غير مضبوط ⚠️ — اجلب النماذج من تحرير البوت" }}"
            ),
            task = task, botId = bot.id, roomId = room?.id ?: ""
        )
    }

    if (listOf("ابث", "بث", "ارسل للغرفه", "رساله للغرفه", "للغرفه").any { norm.contains(it) }) {
        val room = matchRoom(data, norm)
        if (room != null) {
            val members = room.memberBotIds.mapNotNull { data.botById(it) }
            return VoiceCommand(
                "broadcast", "بث رسالة لغرفة «${room.name}»",
                listOf(
                    "إرسال الرسالة بمنشن كل بوتات الغرفة: ${members.joinToString(" ") { "@" + it.username }}.",
                    "النمط: ${room.mode} — حد الأدوار $maxTurns."
                ),
                task = extractTask(raw), roomId = room.id
            )
        }
    }

    if (norm.contains("افتح") || norm.contains("اعرض")) {
        val account = data.accounts.firstOrNull {
            it.name.isNotBlank() && norm.contains(normalizeAr(it.name))
        }
        if (account != null) {
            return VoiceCommand(
                "open_account", "فتح حساب «${account.name}»",
                listOf("فتح جلسته المعزولة داخل التطبيق.", "تسجيل الدخول والإرسال داخل الحساب بيدك دائمًا."),
                accountId = account.id, impactful = false
            )
        }
        val room = data.chatRooms.firstOrNull { it.name.isNotBlank() && norm.contains(normalizeAr(it.name)) }
        if (room != null) {
            return VoiceCommand(
                "open_room", "فتح غرفة «${room.name}»",
                listOf("عرض محادثة الغرفة دون إرسال شيء."), roomId = room.id, impactful = false
            )
        }
        if (norm.contains("حساب")) {
            return VoiceCommand("open_accounts", "فتح شاشة الحسابات", listOf("عرض حساباتك وجلساتها المعزولة."), impactful = false)
        }
        if (norm.contains("غرف")) {
            return VoiceCommand("open_rooms", "فتح تبويب الغرف", listOf("عرض الغرف المحلية والمستضافة."), impactful = false)
        }
        if (norm.contains("بوت")) {
            return VoiceCommand("bots", "فتح BotFather عبد", listOf("إدارة بوتاتك وتوكناتها بنظامك المستقل."), impactful = false)
        }
    }

    if (bot != null) {
        val room = matchRoom(data, norm, bot.id)
        return VoiceCommand(
            "mention", "مناداة @${bot.username} (${bot.name})${room?.let { " في غرفة «${it.name}»" } ?: ""}",
            listOf(
                "إرسال رسالتك بمنشن @${bot.username} كما هي في حقل المهمة.",
                "الردود تتسلسل حتى حد $maxTurns أدوار.",
                "النموذج: ${bot.model.ifBlank { "غير مضبوط ⚠️" }}"
            ),
            task = raw, botId = bot.id, roomId = room?.id ?: ""
        )
    }

    return VoiceCommand(
        "unknown", "لم أفهم الأمر بقواعد محلية",
        listOf(
            "جرّب صيغة مثل: «اذكر المخطط واطلب خطة منشور» أو «افتح غرفة Muse agents» أو «أوقف الكل».",
            "أو عدّل النص المسموع، أو اسأل النموذج السريع إن اخترته في فحص الجاهزية."
        ),
        task = raw, impactful = false
    )
}

/** بطاقة خطة التجربة الجافة: خطوات وبوتات وغرفة وحد أدوار قبل التنفيذ. */
@Composable
internal fun DryRunPlanCard(command: VoiceCommand, data: AppData, task: String, onTaskChange: (String) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("🧪 تجربة جافة — الخطة قبل التنفيذ", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(command.understood, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            command.steps.forEachIndexed { i, step ->
                Text("${i + 1}. $step", fontSize = 13.sp)
            }
            if (command.impactful) {
                Text(
                    "حد الأدوار: ${data.settings.engineMaxTurns} • ميزانية tokens تقريبية: ${data.settings.engineTokenBudget}",
                    fontSize = 12.sp
                )
            }
            if (command.type in listOf("mention", "broadcast", "run_template")) {
                Field("المهمة (قابلة للتعديل قبل التنفيذ)", task, onTaskChange, singleLine = false, minLines = 2)
            }
        }
    }
}

/**
 * قائد صوتي عربي: اضغط وتكلم، يعرض النص المسموع والأمر المفهوم وخطة جافة،
 * ولا ينفذ مؤثرًا إلا بضغطة «تنفيذ» من عبد.
 */
@Composable
internal fun VoiceCommanderButton(
    data: AppData,
    update: (AppData) -> Unit,
    go: (Screen) -> Unit,
    openAccount: (Account) -> Unit,
    openRoom: (String) -> Unit,
    showNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var showDialog by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf("") }
    var command by remember { mutableStateOf<VoiceCommand?>(null) }
    var task by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var micNote by remember { mutableStateOf("") }

    fun applyParse(text: String) {
        val parsed = parseVoiceCommand(text, data)
        command = parsed
        task = parsed.task
    }

    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val texts = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
        val best = texts?.firstOrNull().orEmpty()
        if (best.isNotBlank()) {
            heard = best
            applyParse(best)
            micNote = ""
        } else if (result.resultCode != Activity.RESULT_OK) {
            micNote = "لم يصلني كلام — اكتب الأمر في الحقل أو أعد المحاولة في مكان أهدأ."
        }
    }

    fun launchSpeech() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "تكلّم بالعربية: اذكر المخطط واطلب…")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        try {
            speechLauncher.launch(intent)
        } catch (e: Exception) {
            micNote = "لا خدمة تعرف كلام على هذا الجهاز — اكتب الأمر في الحقل وسيُفهم بنفس الطريقة."
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchSpeech()
        else micNote = "رفضت إذن الميكروفون — اكتب الأمر في الحقل، أو فعّل الإذن من إعدادات الهاتف."
    }

    fun startListening() {
        val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) launchSpeech() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun execute() {
        val cmd = command ?: return
        val finalTask = task.trim()
        showDialog = false
        when (cmd.type) {
            "stop" -> {
                EngineControl.stopAll()
                showNotice("أُوقف كل تشغيل تلقائي فورًا ⛔")
            }
            "readiness" -> go(Screen.READINESS)
            "open_templates" -> go(Screen.READYTEMPLATES)
            "bots" -> go(Screen.BOTFATHER)
            "open_accounts" -> go(Screen.ACCOUNTS)
            "open_rooms" -> go(Screen.CHATROOMS)
            "open_account" -> data.accounts.firstOrNull { it.id == cmd.accountId }
                ?.let { openAccount(it) } ?: showNotice("الحساب غير موجود بعد.")
            "open_room" -> openRoom(cmd.roomId)
            "mention", "broadcast", "run_template" -> {
                val room = data.chatRoomById(cmd.roomId)
                val bot = data.botById(cmd.botId)
                if (room != null) {
                    val mentions = when (cmd.type) {
                        "broadcast" -> room.memberBotIds.mapNotNull { data.botById(it) }
                            .filter { it.kind != "human" }.joinToString(" ") { "@" + it.username }
                        else -> bot?.let { "@" + it.username } ?: ""
                    }
                    val text = listOf(mentions, finalTask).filter { it.isNotBlank() }.joinToString("\n")
                    val cur = Store.load(ctx)
                    val curRoom = cur.chatRoomById(room.id) ?: room
                    val (d2, msg) = cur.postChatMessage(curRoom, null, text)
                    update(d2)
                    if (cur.settings.engineRequireApproval) {
                        val cur2 = Store.load(ctx)
                        update(cur2.copy(pendingRuns = cur2.pendingRuns + PendingRun(
                            id = newId(), roomId = room.id, triggerMessageId = msg.id,
                            summary = text.take(120)
                        )))
                        showNotice("أُرسلت لغرفة «${room.name}» والتشغيل بانتظار اعتمادك من لوحة المحرك.")
                    } else {
                        scope.launch(Dispatchers.IO) { EngineRunner.runRoom(ctx, room.id, msg.id) }
                        showNotice("نُفذ الأمر في غرفة «${room.name}» — شاهد الردود هناك.")
                    }
                    openRoom(room.id)
                } else if (bot != null && data.settings.hostedUrl.isNotBlank() &&
                    SecureStore.hasSecret(ctx, "hosted-admin")
                ) {
                    // بلا غرفة محلية: أرسل لغرفة البوت المستضافة (جسر النماذج يلتقط المنشن)
                    scope.launch(Dispatchers.IO) {
                        try {
                            val admin = SecureStore.secret(ctx, "hosted-admin")
                            val rooms = HostedClient.listRooms(data.settings.hostedUrl, admin)
                            val link = data.hostedLinks.firstOrNull { it.localBotId == bot.id }
                            val target = rooms.firstOrNull { r ->
                                link != null && link.hostedBotId in r.memberBotIds
                            } ?: rooms.firstOrNull { it.name.contains("Muse agents", true) }
                                ?: rooms.firstOrNull()
                            if (target == null) throw IllegalStateException("لا غرفة مستضافة بعد — أنشئها من تبويب الغرف.")
                            HostedClient.send(
                                data.settings.hostedUrl, admin, target.id,
                                "@${bot.username}\n$finalTask"
                            )
                            withContext(Dispatchers.Main) {
                                showNotice("أُرسل الأمر لغرفة «${target.name}» المستضافة بمنشن @${bot.username}.")
                                go(Screen.CHATROOMS)
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                showNotice("تعذر الإرسال المستضاف: ${hostedErrorAr(e)}")
                            }
                        }
                    }
                } else {
                    showNotice("لا غرفة لهذا البوت بعد — أضفه لغرفة من تبويب الغرف ثم أعد الأمر.")
                    go(Screen.CHATROOMS)
                }
            }
            else -> showNotice("عدّل صيغة الأمر أو جرّب مثالًا من البطاقة.")
        }
    }

    Button(
        onClick = { showDialog = true },
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) { Text("🎙 القائد الصوتي — تكلّم بالعربية وأنا أنفذ بعد موافقتك") }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("🎙 القائد الصوتي") },
            text = {
                LazyColumn {
                    item {
                        Text(
                            "اضغط الميكروفون وتكلّم، أو اكتب الأمر. أمثلة: «اذكر المخطط واطلب خطة منشور»، " +
                                "«ابث للغرفة مهمة اليوم»، «افتح غرفة Muse agents»، «أوقف الكل».",
                            fontSize = 13.sp
                        )
                        Gap(6)
                        Button(onClick = { startListening() }, modifier = Modifier.fillMaxWidth()) {
                            Text("🎙 اضغط وتكلّم")
                        }
                        if (micNote.isNotBlank()) Text(micNote, fontSize = 12.sp)
                        Field("النص المسموع (عدّله إن أخطأ التعرف)", heard, { heard = it }, singleLine = false, minLines = 2)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = heard.isNotBlank(),
                                onClick = { applyParse(heard) }
                            ) { Text("افهم الأمر") }
                            val fastBot = data.botById(data.settings.voiceFastBotId)
                            if (fastBot != null && fastBot.kind == "api" && !fastBot.paused) {
                                OutlinedButton(
                                    enabled = heard.isNotBlank() && !busy,
                                    onClick = {
                                        busy = true
                                        scope.launch(Dispatchers.IO) {
                                            try {
                                                val reply = ProviderClient.call(
                                                    ctx, fastBot,
                                                    "أنت مترجم أوامر صوتية عربية لمنظومة بوتات. أعد صياغة كلام المستخدم أمرًا واحدًا واضحًا بصيغة: " +
                                                        "«اذكر <اسم البوت أو دوره> واطلب <المهمة>» أو «افتح غرفة <الاسم>» أو «أوقف الكل». " +
                                                        "أجب بسطر الأمر فقط دون شرح. البوتات: " +
                                                        data.bots.joinToString("، ") { "@${it.username} ${it.name} (${it.role})" } +
                                                        ". الغرف: " + data.chatRooms.joinToString("، ") { it.name },
                                                    heard
                                                )
                                                withContext(Dispatchers.Main) {
                                                    busy = false
                                                    val line = reply.text.lineSequence().firstOrNull { it.isNotBlank() } ?: heard
                                                    heard = line.trim()
                                                    applyParse(heard)
                                                    micNote = "فهمه النموذج السريع ${fastBot.model} — راجع الخطة قبل التنفيذ."
                                                }
                                            } catch (e: Exception) {
                                                withContext(Dispatchers.Main) {
                                                    busy = false
                                                    micNote = "تعذر سؤال النموذج السريع: ${e.message}"
                                                }
                                            }
                                        }
                                    }
                                ) { Text(if (busy) "يسأل…" else "اسأل النموذج السريع") }
                            }
                        }
                        Text(
                            "الخصوصية: التعرف على الكلام قد يستخدم خدمة أندرويد/جوجل بحسب جهازك، ولا تسجيل يُحفظ عندنا " +
                                "ولا يُرسل لخادمنا. الفهم بقواعد محلية أولًا دون مفتاح؛ النموذج السريع اختياري ويستهلك من مفتاحه.",
                            fontSize = 11.sp
                        )
                    }
                    val cmd = command
                    if (cmd != null) {
                        item {
                            DryRunPlanCard(cmd, data, task) { task = it }
                        }
                    }
                }
            },
            confirmButton = {
                val cmd = command
                Button(
                    enabled = cmd != null && cmd.type != "unknown" && !busy,
                    onClick = { execute() }
                ) { Text(if (cmd?.impactful == true) "تنفيذ" else "حسنًا، نفّذ") }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) { Text("إلغاء") }
            }
        )
    }
}

// ---------- فحص الجاهزية ----------

internal data class ReadinessItem(
    val title: String,
    val state: String, // ok/warn/bad
    val detail: String,
    val fixLabel: String = "",
    val fixScreen: Screen? = null
)

internal fun networkAvailable(ctx: Context): Boolean = try {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val caps = cm.getNetworkCapabilities(cm.activeNetwork)
    caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
} catch (e: Exception) {
    false
}

internal fun speechRecognizerAvailable(ctx: Context): Boolean = try {
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    ctx.packageManager.queryIntentActivities(intent, 0).isNotEmpty()
} catch (e: Exception) {
    false
}

@Composable
internal fun ReadinessScreen(
    data: AppData,
    update: (AppData) -> Unit,
    go: (Screen) -> Unit,
    showNotice: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var hostedReport by remember { mutableStateOf<List<ReadinessItem>>(emptyList()) }
    var checking by remember { mutableStateOf(false) }
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micGranted = granted
        showNotice(if (granted) "إذن الميكروفون جاهز 🎙" else "رفضت إذن الميكروفون — القائد الصوتي يعمل بالكتابة أيضًا.")
    }

    fun checkHosted() {
        val url = data.settings.hostedUrl
        if (url.isBlank() || !SecureStore.hasSecret(ctx, "hosted-admin")) {
            hostedReport = listOf(
                ReadinessItem(
                    "المحرك المستضاف", "warn",
                    "غير مضبوط: لا رابط أو لا توكن إدارة محفوظ. الغرف المحلية تعمل بدونه.",
                    "ضبط المحرك", Screen.HOSTED
                )
            )
            return
        }
        checking = true
        scope.launch(Dispatchers.IO) {
            val items = mutableListOf<ReadinessItem>()
            try {
                val admin = SecureStore.secret(ctx, "hosted-admin")
                val health = HostedClient.health(url)
                items += ReadinessItem("المحرك المستضاف", "ok", health)
                val rooms = HostedClient.listRooms(url, admin)
                val museRoom = rooms.firstOrNull { it.name.contains("Muse agents", true) }
                items += if (museRoom != null) {
                    ReadinessItem(
                        "غرفة Muse agents المستضافة", "ok",
                        "موجودة وبها ${museRoom.memberBotIds.size} بوت عضو."
                    )
                } else {
                    ReadinessItem(
                        "غرفة Muse agents المستضافة", "warn",
                        "غير موجودة بعد (${rooms.size} غرفة مستضافة). أنشئها من تبويب الغرف.",
                        "فتح الغرف", Screen.CHATROOMS
                    )
                }
                val hostedBots = HostedClient.listBots(url, admin)
                val linked = data.hostedLinks.count { link -> hostedBots.any { it.id == link.hostedBotId } }
                items += when {
                    data.hostedLinks.isEmpty() -> ReadinessItem(
                        "جسر النماذج", "warn",
                        "لا بوتات مرتبطة مستضافًا بعد. اربط بوتات فريقك من لوحة جسر النماذج.",
                        "فتح المحرك المستضاف", Screen.HOSTED
                    )
                    linked == data.hostedLinks.size -> ReadinessItem(
                        "جسر النماذج", "ok",
                        "$linked من ${data.hostedLinks.size} ربط حي على المحرك، وعضوياتها محفوظة."
                    )
                    else -> ReadinessItem(
                        "جسر النماذج", "bad",
                        "$linked من ${data.hostedLinks.size} ربط حي فقط — اضغط «🔧 إصلاح الربط» بجانب البوت الميت في جسر النماذج.",
                        "إصلاح الربط", Screen.HOSTED
                    )
                }
                val membersMissing = if (museRoom != null) {
                    data.hostedLinks.count { it.hostedBotId !in museRoom.memberBotIds }
                } else 0
                if (museRoom != null && membersMissing > 0) {
                    items += ReadinessItem(
                        "عضوية البوتات في Muse agents", "warn",
                        "$membersMissing بوت مرتبط ليس عضوًا في الغرفة بعد — أضف البوتات المرتبطة أعضاء من لوحة الجسر.",
                        "فتح الغرف", Screen.CHATROOMS
                    )
                }
            } catch (e: Exception) {
                items += ReadinessItem(
                    "المحرك المستضاف", "bad",
                    "تعذر الفحص: ${hostedErrorAr(e)}",
                    "ضبط المحرك", Screen.HOSTED
                )
            }
            withContext(Dispatchers.Main) {
                hostedReport = items
                checking = false
            }
        }
    }

    LaunchedEffect(Unit) { checkHosted() }

    val apiBots = data.bots.filter { it.kind == "api" }
    val botsMissingKey = apiBots.filter { !SecureStore.hasSecret(ctx, "botkey:${it.id}") }
    // مفاتيح فيها مسافات/أسطر تكسر ترويسة Bearer (v3.14) — تُنظف بضغطة، دون عرضها
    val botsDirtyKey = apiBots.filter { bot ->
        val raw = SecureStore.secret(ctx, "botkey:${bot.id}")
        raw.isNotBlank() && raw != cleanApiKey(raw)
    }
    val botsMissingModel = apiBots.filter { it.model.isBlank() }
    val botsUntested = apiBots.filter { it.model.isNotBlank() && it.modelTestedAt == 0L }
    val localItems = listOf(
        ReadinessItem(
            "الحسابات والجلسات",
            if (data.accounts.isEmpty()) "warn" else "ok",
            if (data.accounts.isEmpty()) "لا حسابات بعد — أضف حسابًا وسجّل الدخول بنفسك داخل جلسته المعزولة."
            else "${data.accounts.size} حساب بجلسات معزولة، آخر فتح: ${fmtDate(data.accounts.maxOf { it.lastOpened })}.",
            if (data.accounts.isEmpty()) "إضافة حساب" else "",
            if (data.accounts.isEmpty()) Screen.ACCOUNTS else null
        ),
        ReadinessItem(
            "مفاتيح النماذج",
            when {
                apiBots.isEmpty() -> "warn"
                botsMissingKey.isEmpty() && botsDirtyKey.isEmpty() -> "ok"
                else -> "bad"
            },
            when {
                apiBots.isEmpty() -> "لا بوتات نموذج API بعد — أنشئ فريقك من القوالب الجاهزة."
                botsDirtyKey.isNotEmpty() -> "مفتاح فيه مسافات أو أسطر زائدة عند: ${botsDirtyKey.joinToString("، ") { "@" + it.username }} — هذا يكسر الاتصال بالمزود. اضغط «تنظيف المفاتيح» فيُصلح فورًا دون عرض أي مفتاح."
                botsMissingKey.isEmpty() -> "كل بوتات API (${apiBots.size}) مفاتيحها محفوظة مشفرة ونظيفة الشكل في الهاتف."
                else -> "بلا مفتاح محفوظ: ${botsMissingKey.joinToString("، ") { "@" + it.username }} — الصق المفتاح داخل تحرير البوت فقط."
            },
            if (apiBots.isEmpty()) "القوالب الجاهزة" else if (botsMissingKey.isNotEmpty()) "تحرير البوتات" else "",
            if (apiBots.isEmpty()) Screen.READYTEMPLATES else if (botsMissingKey.isNotEmpty()) Screen.BOTS else null
        ),
        ReadinessItem(
            "أسماء النماذج",
            when {
                apiBots.isEmpty() -> "warn"
                botsMissingModel.isEmpty() -> "ok"
                else -> "bad"
            },
            when {
                apiBots.isEmpty() -> "لا بوتات API بعد."
                botsMissingModel.isEmpty() -> "كل بوت له نموذج مضبوط: ${apiBots.joinToString("، ") { "@${it.username}=${it.model}" }}."
                else -> "اسم نموذج فارغ عند: ${botsMissingModel.joinToString("، ") { "@" + it.username }} — اضغط «إصلاح الآن» فيُملأ بالافتراضي الصحيح لمزوده فورًا."
            },
            if (botsMissingModel.isNotEmpty()) "تحرير البوتات" else "",
            if (botsMissingModel.isNotEmpty()) Screen.BOTS else null
        ),
        ReadinessItem(
            "اختبار النماذج",
            when {
                apiBots.isEmpty() -> "warn"
                botsUntested.isEmpty() -> "ok"
                else -> "warn"
            },
            when {
                apiBots.isEmpty() -> "لا بوتات API بعد."
                botsUntested.isEmpty() -> "كل بوتات API اختُبر نموذجها بنجاح قبل الحفظ."
                else -> "لم يُختبر نموذجها بعد: ${botsUntested.joinToString("، ") { "@" + it.username }} — افتح تحرير البوت واضغط «🧪 اختبار النموذج قبل الحفظ» حتى لا يفاجئك رد فارغ في الغرفة."
            },
            if (botsUntested.isNotEmpty()) "تحرير البوتات" else "",
            if (botsUntested.isNotEmpty()) Screen.BOTS else null
        ),
        ReadinessItem(
            "الغرف المحلية",
            if (data.chatRooms.isEmpty()) "warn" else "ok",
            if (data.chatRooms.isEmpty()) "لا غرف محلية بعد."
            else "${data.chatRooms.size} غرفة، أعضاؤها ${data.chatRooms.sumOf { it.memberBotIds.size }} عضوية بوت.",
            if (data.chatRooms.isEmpty()) "فتح الغرف" else "",
            if (data.chatRooms.isEmpty()) Screen.CHATROOMS else null
        ),
        ReadinessItem(
            "الميكروفون والقائد الصوتي",
            if (micGranted && speechRecognizerAvailable(ctx)) "ok" else "warn",
            buildString {
                append(if (micGranted) "إذن الميكروفون ممنوح" else "إذن الميكروفون غير ممنوح بعد")
                append(" • ")
                append(
                    if (speechRecognizerAvailable(ctx)) "خدمة تعرف كلام موجودة على الجهاز"
                    else "لا خدمة تعرف كلام — القائد يعمل بالكتابة"
                )
                append(". التعرف قد يستخدم خدمة أندرويد/جوجل، ولا تسجيل يُحفظ عندنا.")
            }
        ),
        ReadinessItem(
            "الشبكة",
            if (networkAvailable(ctx)) "ok" else "bad",
            if (networkAvailable(ctx)) "متصل بالإنترنت — النماذج والمحرك المستضاف قابلان للوصول."
            else "لا اتصال حاليًا — البوتات المحلية والقواعد تعمل، ونماذج API والمستضاف تنتظر الشبكة."
        )
    )

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("✅ جاهزية المنظومة")
            Text(
                "فحص فعلي لما تحتاجه المنظومة، دون عرض أي سر — فقط وجوده وصحته بقدر الفحص. " +
                    "كل بند ناقص له زر إصلاح يأخذك لمكانه.",
                fontSize = 13.sp
            )
            Gap(6)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("🧪 التجربة الجافة قبل التنفيذ", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "بطاقة خطة قبل أي سلسلة بوتات أو أمر صوتي مؤثر، ولا تنفيذ إلا بموافقتك.",
                        fontSize = 12.sp
                    )
                }
                Switch(
                    checked = data.settings.dryRunEnabled,
                    onCheckedChange = { on ->
                        update(data.copy(settings = data.settings.copy(dryRunEnabled = on)))
                    }
                )
            }
            Gap(6)
            Text("النموذج السريع لفهم الأوامر الصوتية", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(
                "الفهم بقواعد محلية أولًا دون استهلاك مفتاح. اختر بوتًا سريعًا من بوتاتك ليُسأل فقط " +
                    "عندما تعجز القواعد — يستهلك من مفتاحه عندها فقط.",
                fontSize = 12.sp
            )
            val fastOptions = listOf("قواعد محلية فقط") + apiBots.map { "@${it.username} (${it.model.ifBlank { "بلا نموذج" }})" }
            val fastSelected = apiBots.firstOrNull { it.id == data.settings.voiceFastBotId }
                ?.let { "@${it.username} (${it.model.ifBlank { "بلا نموذج" }})" } ?: "قواعد محلية فقط"
            ChipRow(fastOptions, fastSelected) { picked ->
                val bot = apiBots.firstOrNull { picked.startsWith("@${it.username} ") }
                update(data.copy(settings = data.settings.copy(voiceFastBotId = bot?.id ?: "")))
            }
            Gap(8)
            OutlinedButton(
                enabled = !checking,
                onClick = { checkHosted() },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (checking) "جارٍ فحص المحرك المستضاف…" else "🔄 إعادة فحص المحرك المستضاف والجسر") }
            Gap(8)
        }
        items(localItems + hostedReport) { item ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                colors = CardDefaults.cardColors(
                    containerColor = when (item.state) {
                        "ok" -> MaterialTheme.colorScheme.primaryContainer
                        "bad" -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        "${when (item.state) { "ok" -> "✅"; "bad" -> "❌"; else -> "⚠️" }} ${item.title}",
                        fontWeight = FontWeight.Bold, fontSize = 15.sp
                    )
                    Text(item.detail, fontSize = 13.sp)
                    if (item.title.startsWith("الميكروفون") && !micGranted) {
                        OutlinedButton(onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }) {
                            Text("منح إذن الميكروفون")
                        }
                    }
                    if (item.title == "مفاتيح النماذج" && botsDirtyKey.isNotEmpty()) {
                        OutlinedButton(onClick = {
                            botsDirtyKey.forEach { bot ->
                                SecureStore.saveSecret(ctx, "botkey:${bot.id}",
                                    cleanApiKey(SecureStore.secret(ctx, "botkey:${bot.id}")))
                            }
                            showNotice("نُظفت المفاتيح من المسافات والأسطر الزائدة ✅ جرّب مناداة البوت من جديد.")
                        }) { Text("🧹 تنظيف المفاتيح الآن") }
                    }
                    if (item.title == "أسماء النماذج" && botsMissingModel.isNotEmpty()) {
                        // إصلاح بضغطة (v3.13): ملء الافتراضي الصحيح لكل بوت فارغ النموذج
                        OutlinedButton(onClick = {
                            update(data.copy(bots = data.bots.map { bot ->
                                if (bot.kind == "api" && bot.model.isBlank()) {
                                    bot.copy(model = defaultModelFor(bot.provider, bot.baseUrl))
                                } else bot
                            }))
                            showNotice("أُصلحت أسماء النماذج الفارغة بالافتراضي الصحيح لكل مزود ✅")
                        }) { Text("🔧 إصلاح الآن") }
                    } else if (item.fixScreen != null && item.fixLabel.isNotBlank()) {
                        OutlinedButton(onClick = { go(item.fixScreen) }) { Text("🔧 ${item.fixLabel}") }
                    }
                }
            }
        }
        item { Gap(24) }
    }
}
