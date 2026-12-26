package com.abd.musehub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * جسر تيليجرام ↔ غرف المحرك المستضاف باتجاهين.
 * توكن بوت تيليجرام يُلصق هنا فقط، يُرسل عبر Admin API للخادم ليُحفظ مشفرًا
 * ويضبط Webhook؛ لا يُحفظ في الهاتف ولا يدخل النسخ الاحتياطي ولا المحادثة.
 */
@Composable
internal fun TelegramBridgeScreen(
    data: AppData,
    showNotice: (String) -> Unit,
    goHosted: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val url = data.settings.hostedUrl.trim()
    var tgToken by remember { mutableStateOf("") }
    var chatId by remember { mutableStateOf("") }
    var chatTitle by remember { mutableStateOf("") }
    var rooms by remember { mutableStateOf<List<HostedRoom>>(emptyList()) }
    var selectedRoomId by remember { mutableStateOf("") }
    var state by remember { mutableStateOf(TgBridgeState()) }
    var discovered by remember { mutableStateOf<List<TgSeenChat>>(emptyList()) }
    var discoverNote by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirmUnlink by remember { mutableStateOf<TgLink?>(null) }

    fun adminToken(): String = SecureStore.secret(ctx, "hosted-admin")

    fun work(block: () -> Pair<TgBridgeState?, String>) {
        if (url.isBlank() || adminToken().isBlank()) {
            showNotice("احفظ رابط المحرك المستضاف وتوكن الإدارة من شاشة «المحرك المستضاف» أولًا.")
            return
        }
        busy = true
        scope.launch(Dispatchers.IO) {
            val (newState, message) = try {
                block()
            } catch (e: Exception) {
                null to "خطأ: ${hostedErrorAr(e)}"
            }
            withContext(Dispatchers.Main) {
                busy = false
                if (newState != null) state = newState
                showNotice(message)
            }
        }
    }

    fun refresh() {
        if (url.isBlank() || adminToken().isBlank()) return
        busy = true
        scope.launch(Dispatchers.IO) {
            try {
                val loadedRooms = HostedClient.listRooms(url, adminToken())
                val loadedState = HostedClient.telegramState(url, adminToken())
                withContext(Dispatchers.Main) {
                    rooms = loadedRooms
                    state = loadedState
                    if (selectedRoomId.isBlank()) {
                        selectedRoomId = loadedRooms.firstOrNull {
                            it.name.contains("Muse agents", ignoreCase = true)
                        }?.id ?: loadedRooms.firstOrNull()?.id ?: ""
                    }
                    busy = false
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    busy = false
                    showNotice("تعذر جلب حالة الجسر: ${hostedErrorAr(e)}")
                }
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("جسر تيليجرام ↔ الغرف 🌉")
            Text(
                "مجموعة تيليجرام عندك تصبح بابًا لغرفة المحرك: رسائل المجموعة تصل الغرفة " +
                    "باسم مرسلها، وبوتات النماذج في الغرفة تقرأها وترد بحسب استماعها، " +
                    "وردود الغرفة تعود للمجموعة باسم البوت. تستطيع من تيليجرام مخاطبة " +
                    "بوتات نماذجك وتلقي ردودها دون فتح التطبيق.",
                fontSize = 14.sp
            )
            Gap(6)
            Text(
                "حد صادق: الجسر لا يجعل حسابات Muse على الويب آلية؛ تلك تبقى يدوية من " +
                    "جلساتها. لكن أي عضو في مجموعتك — إنسانًا كان أو بوتًا مرتبطًا بتيليجرام " +
                    "رسميًا من طرفه — تصل رسائله للغرفة كرسائل المجموعة.",
                fontSize = 13.sp
            )
            Gap(10)
            if (url.isBlank() || adminToken().isBlank()) {
                EmptyHint("المحرك المستضاف غير مهيأ بعد: احفظ رابطه وتوكن الإدارة أولًا، ثم عد هنا.")
                Button(onClick = goHosted, modifier = Modifier.fillMaxWidth()) {
                    Text("فتح شاشة المحرك المستضاف")
                }
                Gap(12)
            }
            SectionTitle("الخطوات من هاتفك")
            Text(
                "1) في تيليجرام افتح @BotFather وأرسل /newbot وأنشئ بوتًا وانسخ توكنه.\n" +
                    "2) عند BotFather أرسل /setprivacy واختر بوتك ثم Disable — حتى يقرأ " +
                    "كل رسائل المجموعة لا المنشن فقط.\n" +
                    "3) أضف البوت عضوًا في مجموعتك، واكتب رسالة فيها.\n" +
                    "4) الصق التوكن هنا واضغط «اكتشاف المجموعات»، اختر مجموعتك والغرفة " +
                    "(مثل Muse agents) ثم «ربط». يضبط الخادم Webhook تلقائيًا.\n" +
                    "5) اضغط «اختبار» على الرابط، ثم اكتب في المجموعة واذكر بوت نموذج " +
                    "بمنشن @username لتشاهد الرد يعود لتيليجرام.",
                fontSize = 14.sp
            )
            Gap(8)
            Text(
                "أمان التوكن: يُلصق في هذا التطبيق فقط، ولا يُحفظ في الهاتف ولا يدخل النسخ " +
                    "الاحتياطي؛ يرسله التطبيق لخادمك عبر Admin API فيُحفظ مشفرًا بمفتاح مشتق " +
                    "من ADMIN_TOKEN، ولا يظهر في السجلات. من يملك التوكن يتحكم بالبوت، " +
                    "فعامله ككلمة مرور ولا ترسله في أي محادثة.",
                fontSize = 13.sp
            )
            Gap(12)
            SectionTitle("ربط مجموعة جديدة")
            OutlinedTextField(
                value = tgToken,
                onValueChange = { tgToken = it.trim() },
                label = { Text("توكن بوت تيليجرام من BotFather — هنا فقط") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            )
            SmallButtons(
                "🔎 اكتشاف المجموعات" to {
                    if (tgToken.isBlank()) {
                        showNotice("الصق توكن بوت تيليجرام أولًا.")
                    } else if (url.isBlank() || adminToken().isBlank()) {
                        showNotice("هيئ المحرك المستضاف أولًا.")
                    } else {
                        busy = true
                        scope.launch(Dispatchers.IO) {
                            try {
                                val (username, chats, note) =
                                    HostedClient.telegramDiscover(url, adminToken(), tgToken)
                                withContext(Dispatchers.Main) {
                                    busy = false
                                    discovered = chats
                                    discoverNote = note
                                    showNotice(
                                        if (chats.isEmpty()) {
                                            "البوت @$username سليم، لكن لم تظهر مجموعات بعد. $note"
                                        } else {
                                            "البوت @$username: ظهرت ${chats.size} مجموعة. اختر واحدة أدناه."
                                        }
                                    )
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) {
                                    busy = false
                                    showNotice("فشل الاكتشاف: ${hostedErrorAr(e)}")
                                }
                            }
                        }
                    }
                },
                "🔄 تحديث الحالة" to { refresh() }
            )
            if (discoverNote.isNotBlank() && discovered.isEmpty()) {
                Text(discoverNote, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
            }
            discovered.forEach { chat ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable {
                        chatId = chat.telegramChatId
                        chatTitle = chat.telegramTitle
                    }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "📣 ${chat.telegramTitle.ifBlank { "مجموعة بلا اسم" }}",
                            fontWeight = FontWeight.Bold, fontSize = 15.sp
                        )
                        Text(
                            "رقمها ${chat.telegramChatId} • ${chat.chatType} — اضغط لاختيارها",
                            fontSize = 13.sp
                        )
                    }
                }
            }
            Field("رقم مجموعة تيليجرام (يُملأ بالاكتشاف أو يدويًا)", chatId, { chatId = it.trim() })
            Field("اسم المجموعة (اختياري)", chatTitle, { chatTitle = it })
            Gap(6)
            Text("الغرفة المستضافة المقابلة", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            if (rooms.isEmpty()) {
                EmptyHint("لا غرف مستضافة بعد؛ أنشئ غرفة من تبويب «الغرف» قسم المستضافة، ثم حدّث الحالة.")
            }
            rooms.forEach { room ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable {
                        selectedRoomId = room.id
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (room.id == selectedRoomId) "🔘" else "⚪",
                            fontSize = 16.sp
                        )
                        HGap(8)
                        Text("☁️ ${room.name}", fontSize = 15.sp)
                    }
                }
            }
            Gap(8)
            Button(
                onClick = {
                    when {
                        tgToken.isBlank() -> showNotice("الصق توكن بوت تيليجرام أولًا.")
                        chatId.isBlank() -> showNotice("اختر مجموعة أو أدخل رقمها.")
                        selectedRoomId.isBlank() -> showNotice("اختر الغرفة المستضافة.")
                        else -> work {
                            val st = HostedClient.telegramLink(
                                url, adminToken(), tgToken, chatId, chatTitle, selectedRoomId
                            )
                            tgToken = ""
                            st to "رُبطت المجموعة بالغرفة وضُبط Webhook ✅ جرّب زر «اختبار» على الرابط أدناه."
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text("🌉 ربط المجموعة بالغرفة") }
            if (busy) Text("جارٍ الاتصال…", fontSize = 13.sp)
            Gap(14)
            SectionTitle("بوتات جسر تيليجرام")
            Text(
                "إيقاف بوت الجسر مؤقتاً: الوارد يُحفظ عند المحرك ويُرحَّل عند الإرجاع، " +
                    "والصادر ما بينرسل باسمه. التوكن والروابط محفوظة — الإرجاع كبسة واحدة " +
                    "بلا إعادة إدخال التوكن. هيدا غير مفتاح تعطيل كل رابط لحاله تحت.",
                fontSize = 13.sp
            )
            if (state.bots.isEmpty()) {
                EmptyHint("لا بوتات جسر مربوطة بعد — اربط مجموعة أعلاه وسيظهر بوتها هون.")
            }
        }
        items(state.bots) { tgBot ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        "🌉 ${tgBot.name.ifBlank { tgBot.username }}  @${tgBot.username}",
                        fontWeight = FontWeight.Bold, fontSize = 16.sp
                    )
                    if (tgBot.paused) {
                        BotPausedBadge(tgBot.pausedAt)
                        Text(
                            "موقوف مؤقتاً: الوارد محفوظ held وبيترحّل عند الإرجاع، والصادر واقف.",
                            fontSize = 12.sp
                        )
                    } else {
                        Text("شغال ✅ — يرحّل بين تيليجرام وغرفك.", fontSize = 13.sp)
                    }
                    SmallButtons(
                        (if (tgBot.paused) "▶️ إرجاع" else "⏸️ إيقاف مؤقت") to {
                            work {
                                val (st, drained, msg) =
                                    HostedClient.telegramSetBotPaused(
                                        url, adminToken(), tgBot.id, !tgBot.paused)
                                st to msg.ifBlank {
                                    if (tgBot.paused) "▶️ رجع بوت الجسر @${tgBot.username} يشتغل."
                                    else "⏸️ بوت الجسر @${tgBot.username} موقوف مؤقتاً — الوارد محفوظ."
                                } + if (tgBot.paused && drained > 0)
                                    " رُحّلت $drained رسالة محفوظة." else ""
                            }
                        }
                    )
                }
            }
        }
        item {
            SectionTitle("الروابط الحالية")
            if (state.links.isEmpty()) {
                EmptyHint("لا روابط بعد. أكمل الخطوات أعلاه لربط أول مجموعة.")
            }
        }
        items(state.links) { link ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        "📣 ${link.telegramTitle.ifBlank { link.telegramChatId }} ↔ ☁️ ${link.roomName}",
                        fontWeight = FontWeight.Bold, fontSize = 16.sp
                    )
                    Text(
                        "البوت @${link.botUsername} • المجموعة ${link.telegramChatId}",
                        fontSize = 13.sp
                    )
                    state.bots.firstOrNull { it.id == link.botRef && it.paused }?.let { pb ->
                        BotPausedBadge(pb.pausedAt)
                    }
                    Text(
                        "رُحّلت ${link.relayCount} رسالة" +
                            if (link.lastRelayAt.isNotBlank()) " • آخر ترحيل ${link.lastRelayAt}" else "",
                        fontSize = 13.sp
                    )
                    if (link.lastError.isNotBlank()) {
                        Text(
                            "آخر خطأ: ${link.lastError}",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (link.enabled) "رابط الجسر مفعّل" else "رابط الجسر معطّل ⛔",
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = link.enabled,
                            onCheckedChange = { enabled ->
                                work {
                                    HostedClient.telegramSetEnabled(
                                        url, adminToken(), link.id, enabled
                                    ) to if (enabled) "شُغّل الجسر ✅" else "أُوقف الجسر مؤقتًا."
                                }
                            }
                        )
                    }
                    SmallButtons(
                        "🧪 اختبار" to {
                            work {
                                HostedClient.telegramTest(url, adminToken(), link.id) to
                                    "أُرسل اختبار للمجموعة والغرفة ✅ تحقق منهما."
                            }
                        },
                        "⛓️ فك الربط" to { confirmUnlink = link }
                    )
                }
            }
        }
        item {
            Gap(12)
            SectionTitle("مجموعات رآها البوت")
            Text(
                "مجموعات وصلتها رسائل لبوتك ولم تُربط بعد، أو رُبطت بغرفة أخرى. " +
                    "اختر الغرفة أعلاه ثم اربط أي مجموعة بضغطة دون إعادة إدخال التوكن.",
                fontSize = 13.sp
            )
            if (state.seenChats.isEmpty()) {
                EmptyHint("لا مجموعات مرئية بعد؛ اكتب رسالة في مجموعتك بعد إضافة البوت ثم حدّث الحالة.")
            }
        }
        items(state.seenChats) { chat ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "📣 ${chat.telegramTitle.ifBlank { chat.telegramChatId }}" +
                            if (chat.linked) " — مربوطة" else "",
                        fontWeight = FontWeight.Bold, fontSize = 15.sp
                    )
                    Text(
                        "البوت @${chat.botUsername} • رقمها ${chat.telegramChatId} • ${chat.chatType}",
                        fontSize = 13.sp
                    )
                    if (chat.botRef.isNotBlank()) {
                        SmallButtons(
                            "🌉 ربطها بالغرفة المختارة" to {
                                if (selectedRoomId.isBlank()) {
                                    showNotice("اختر الغرفة المستضافة أولًا من قائمة الغرف أعلاه.")
                                } else {
                                    work {
                                        HostedClient.telegramLinkExisting(
                                            url, adminToken(), chat.botRef,
                                            chat.telegramChatId, chat.telegramTitle,
                                            selectedRoomId
                                        ) to "رُبطت المجموعة بالغرفة المختارة ✅"
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
        item {
            Gap(10)
            Text(
                "حدود الجسر: مجموعة واحدة تقابل غرفة واحدة، وبوت واحد يربط عدة مجموعات " +
                    "بغرف مختلفة. حد الترحيل 30 رسالة/دقيقة لكل رابط، والنصوص حتى 8000 حرف " +
                    "(تيليجرام يقص الصادر عند 4096). الصور والملفات تصل كتنبيه نصي لا كملف. " +
                    "رسائل بوت الجسر نفسه لا تعود للغرفة، فلا حلقات.",
                fontSize = 13.sp
            )
            Gap(24)
        }
    }

    confirmUnlink?.let { link ->
        ConfirmDialog(
            title = "فك ربط الجسر؟",
            text = "ستتوقف رسائل مجموعة «${link.telegramTitle.ifBlank { link.telegramChatId }}» " +
                "عن الوصول لغرفة «${link.roomName}» وبالعكس. إن كان هذا آخر رابط لبوت " +
                "@${link.botUsername} حُذف Webhook وتوكنه المشفر من الخادم.",
            confirmLabel = "فك الربط",
            onConfirm = {
                confirmUnlink = null
                work {
                    HostedClient.telegramUnlink(url, adminToken(), link.id) to "فُك الربط."
                }
            },
            onDismiss = { confirmUnlink = null }
        )
    }
}
