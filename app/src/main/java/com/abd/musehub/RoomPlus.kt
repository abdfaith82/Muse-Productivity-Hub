package com.abd.musehub

// v3.16: غرف عالمية — تفاعلات، استطلاعات، معاينة وسائط، إكمال منشن/أوامر،
// لوحة أدوات، ومعالج ربط بضغطة واحدة مع QR وتشخيص عربي.

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val REACTION_EMOJIS = listOf("👍", "❤️", "🔥", "😂", "🤔", "✅", "👀", "⚠️")

/** ساعة الرسالة فقط (v3.17) — التاريخ في فاصل اليوم لا داخل كل فقاعة. */
internal fun fmtTime(ts: Long): String =
    if (ts <= 0L) "" else java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
        .format(java.util.Date(ts))

/** مفتاح اليوم لفواصل التاريخ بين الرسائل (v3.17). */
internal fun fmtDayKey(ts: Long): String =
    if (ts <= 0L) "" else java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        .format(java.util.Date(ts))

/** فاصل تاريخ صغير وسط المحادثة (v3.17). */
@Composable
internal fun DateDivider(ts: Long) {
    val label = if (ts <= 0L) "" else try {
        java.text.SimpleDateFormat("EEEE d MMMM", java.util.Locale("ar"))
            .format(java.util.Date(ts))
    } catch (e: Exception) { fmtDayKey(ts) }
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier.clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f))
                .padding(horizontal = 14.dp, vertical = 4.dp)
        ) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** خلفية محادثة هادئة (v3.20): تدرج ناعم ونقشة نقاط خفيفة من عندنا،
 *  فاتحة وداكنة بحسب السمة، بلا أي أصول أو شعارات خارجية. */
@Composable
internal fun ChatBackground(content: @Composable BoxScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                listOf(scheme.primaryContainer.copy(alpha = 0.45f),
                    scheme.background, scheme.secondaryContainer.copy(alpha = 0.40f))
            )
        )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val step = 56.dp.toPx(); val r = 2.2.dp.toPx()
            var y = step / 2
            var row = 0
            while (y < size.height) {
                var x = if (row % 2 == 0) step / 2 else step
                while (x < size.width) {
                    drawCircle(scheme.primary.copy(alpha = 0.055f), r, Offset(x, y))
                    x += step
                }
                y += step; row++
            }
        }
        content()
    }
}

private val SENDER_COLORS = listOf(
    Color(0xFF0E7C66), Color(0xFF7B4FA6), Color(0xFFB3541E), Color(0xFF1D6FB8),
    Color(0xFFA63D63), Color(0xFF4C7A1F), Color(0xFF8A6D1D), Color(0xFF3D6E8A)
)

/** لون ثابت لكل مرسل من اسمه، لتمييز البوتات في الغرفة. */
internal fun senderColor(seed: String): Color =
    SENDER_COLORS[(seed.hashCode() and Int.MAX_VALUE) % SENDER_COLORS.size]

/** أفاتار حرفي دائري ملون للغرفة أو المرسل. */
@Composable
internal fun AvatarCircle(name: String, sizeDp: Int = 40) {
    val clean = name.trim().removePrefix("@")
    val letter = clean.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "؟"
    Box(
        modifier = Modifier.size(sizeDp.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(senderColor(clean.ifBlank { name })),
        contentAlignment = Alignment.Center
    ) {
        Text(letter, color = Color.White, fontWeight = FontWeight.Bold,
            fontSize = (sizeDp * 0.42f).sp)
    }
}

/** شكل فقاعة بذيل خفيف جهة المرسل (v3.20). */
internal fun bubbleShape(mine: Boolean) = RoundedCornerShape(
    topStart = 18.dp, topEnd = 18.dp,
    bottomStart = if (mine) 4.dp else 18.dp,
    bottomEnd = if (mine) 18.dp else 4.dp
)


/** v3.19: أسماء المتفاعلين من JSON {"👀":["@bot","عبد"]}. */
internal fun parseReactionActors(raw: String): Map<String, List<String>> {
    if (raw.isBlank()) return emptyMap()
    return try {
        val o = org.json.JSONObject(raw)
        o.keys().asSequence().associateWith { k ->
            val a = o.optJSONArray(k)
            if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
        }.filterValues { it.isNotEmpty() }
    } catch (e: Exception) { emptyMap() }
}

internal fun withReactionActor(raw: String, emoji: String, actor: String, add: Boolean): String {
    val map = parseReactionActors(raw).mapValues { it.value.toMutableList() }.toMutableMap()
    val list = map.getOrPut(emoji) { mutableListOf() }
    if (add && actor !in list) list.add(actor)
    if (!add) list.remove(actor)
    if (list.isEmpty()) map.remove(emoji)
    val o = org.json.JSONObject()
    map.forEach { (e, names) -> o.put(e, org.json.JSONArray(names)) }
    return o.toString()
}

/** إيموجي التفاعل التلقائي بحسب المرحلة وأسلوب البوت (v3.19).
 *  phase: start/done/error. الأسلوب minimal: ✅/⚠️ فقط. */
internal fun autoReactionEmoji(text: String, phase: String, style: String): String? {
    val t = text.lowercase()
    val thanks = listOf("شكرا", "شكرًا", "ممتاز", "رائع", "أحسنت", "احسنت", "جميل", "تمام", "👍", "❤️")
        .any { t.contains(it) }
    val question = t.contains("؟") || t.contains("?") ||
        listOf("كيف", "لماذا", "متى", "أين", "هل ").any { t.contains(it) }
    return when (phase) {
        "error" -> "⚠️"
        "done" -> "✅"
        else -> when {
            style == "minimal" -> null
            thanks -> "❤️"
            question && style == "expressive" -> "🤔"
            question -> "👀"
            else -> "👀"
        }
    }
}

/** يطبق تفاعل بوت على رسالة محلية مرة واحدة لكل إيموجي (حد معدل طبيعي). */
internal fun AppData.withBotReaction(msgId: String, bot: BotDef, emoji: String): AppData {
    if (!bot.reactionsEnabled) return this
    val actor = "@" + bot.username
    var changed = false
    val msgs = chatMsgs.map { m ->
        if (m.id != msgId) m
        else {
            val actors = parseReactionActors(m.reactionActors)
            if (actor in (actors[emoji] ?: emptyList())) m
            else {
                changed = true
                m.copy(
                    reactions = toggleReaction(m.reactions, emoji, true),
                    reactionActors = withReactionActor(m.reactionActors, emoji, actor, true)
                )
            }
        }
    }
    return if (changed) copy(chatMsgs = msgs) else this
}

/** شارة تفاعلات صغيرة ملتصقة بالفقاعة (v3.17): تظهر فقط إن وجد تفاعل،
 *  واختيار تفاعل جديد من قائمة الضغط المطول لا من صف دائم. */
@Composable
internal fun ReactionBadge(
    reactions: String,
    myReactions: Set<String>,
    onToggle: (String) -> Unit,
    reactionActors: String = ""
) {
    val parsed = parseReactions(reactions)
    if (parsed.isEmpty()) return
    var showActors by remember { mutableStateOf(false) }
    val actors = parseReactionActors(reactionActors)
    if (showActors) {
        AlertDialog(
            onDismissRequest = { showActors = false },
            title = { Text("من تفاعل؟") },
            text = {
                Column {
                    parsed.forEach { (emoji, count) ->
                        val names = actors[emoji].orEmpty()
                        Text(
                            "$emoji $count" + if (names.isNotEmpty())
                                " — " + names.joinToString("، ") else "",
                            fontSize = 14.sp
                        )
                    }
                    Text("اضغط مطولًا على الرسالة لتغيير تفاعلك.", fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { showActors = false }) { Text("حسنًا") }
            }
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        parsed.forEach { (emoji, count) ->
            val mine = emoji in myReactions
            Box(
                modifier = Modifier.clip(RoundedCornerShape(11.dp))
                    .background(
                        if (mine) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                    .clickable { showActors = true }
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    "$emoji $count", fontSize = 12.sp,
                    color = if (mine) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** يحوّل "👍:2,❤️:1" إلى قائمة أزواج مرتبة. */
internal fun parseReactions(raw: String): List<Pair<String, Int>> =
    raw.split(',').mapNotNull { part ->
        val i = part.lastIndexOf(':')
        if (i <= 0) null
        else part.substring(0, i) to (part.substring(i + 1).toIntOrNull() ?: 0)
    }.filter { it.second > 0 }

/** يبدّل تفاعل عبد: يزيد إن لم يكن، وينقص إن كان (تتبع محلي بمجموعة مفاتيح). */
internal fun toggleReaction(raw: String, emoji: String, add: Boolean): String {
    val map = parseReactions(raw).toMap().toMutableMap()
    val next = (map[emoji] ?: 0) + if (add) 1 else -1
    if (next <= 0) map.remove(emoji) else map[emoji] = next
    return map.entries.joinToString(",") { "${it.key}:${it.value}" }
}

@Composable
internal fun ReactionRow(
    reactions: String,
    myReactions: Set<String>,
    onToggle: (String) -> Unit
) {
    val parsed = parseReactions(reactions)
    var picking by remember { mutableStateOf(false) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.horizontalScroll(rememberScrollState())
    ) {
        parsed.forEach { (emoji, count) ->
            val mine = emoji in myReactions
            Box(
                modifier = Modifier.clip(RoundedCornerShape(14.dp))
                    .background(
                        if (mine) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                    .clickable { onToggle(emoji) }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) { Text("$emoji $count", fontSize = 13.sp) }
        }
        TextButton(onClick = { picking = !picking }) {
            Text(if (picking) "✖" else "😊＋", fontSize = 13.sp)
        }
        if (picking) {
            REACTION_EMOJIS.forEach { emoji ->
                Text(
                    emoji, fontSize = 18.sp,
                    modifier = Modifier.clickable { onToggle(emoji); picking = false }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/** إكمال منشن @ وأوامر / أثناء الكتابة — شريط اقتراحات فوق حقل الرسالة. */
@Composable
internal fun SuggestBar(
    input: String,
    usernames: List<String>,
    commands: List<Pair<String, String>>,
    onPick: (String) -> Unit
) {
    val lastWord = input.substringAfterLast(' ').substringAfterLast('\n')
    val suggestions: List<Pair<String, String>> = when {
        lastWord.startsWith("@") && lastWord.length >= 1 -> {
            val q = lastWord.drop(1).lowercase()
            usernames.filter { it.lowercase().startsWith(q) }
                .take(6).map { "@$it" to "مناداة @$it" }
        }
        input.trimStart().startsWith("/") && !input.contains(' ') -> {
            val q = input.trim().lowercase()
            commands.filter { it.first.startsWith(q) }.take(6)
        }
        else -> emptyList()
    }
    if (suggestions.isEmpty()) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(vertical = 4.dp)
    ) {
        suggestions.forEach { (value, hint) ->
            Box(
                modifier = Modifier.clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .clickable {
                        val base = if (value.startsWith("@")) {
                            input.dropLast(lastWord.length)
                        } else ""
                        onPick(base + value + " ")
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Column {
                    Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(hint, fontSize = 10.sp)
                }
            }
        }
    }
}

internal val ROOM_COMMANDS = listOf(
    "/all" to "بث لكل البوتات",
    "/poll" to "استطلاع رأي",
    "/pin" to "تثبيت آخر رسالة",
    "/export" to "تصدير المحضر",
    "/status" to "حالة الغرفة",
    "/stop" to "إيقاف فوري",
    "/help" to "أوامر الغرفة"
)

/** بطاقة استطلاع بنسب فورية وتصويت بضغطة. */
@Composable
internal fun PollCard(poll: RoomPoll, onVote: (Int) -> Unit) {
    val total = poll.votes.sum().coerceAtLeast(0)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("📊 ${poll.question}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Gap(6)
            poll.options.forEachIndexed { i, opt ->
                val votes = poll.votes.getOrElse(i) { 0 }
                val pct = if (total > 0) votes * 100 / total else 0
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onVote(i) }
                        .padding(vertical = 4.dp, horizontal = 6.dp)
                ) {
                    Row {
                        Text(
                            (if (poll.myVote == i) "✅ " else "▫️ ") + opt,
                            fontSize = 14.sp, modifier = Modifier.weight(1f)
                        )
                        Text("$votes صوت • $pct٪", fontSize = 12.sp)
                    }
                    LinearProgressIndicator(
                        progress = { if (total > 0) votes.toFloat() / total else 0f },
                        modifier = Modifier.fillMaxWidth().height(6.dp)
                    )
                }
            }
            Text("المجموع: $total صوت — اضغط خيارًا للتصويت أو تغيير صوتك", fontSize = 11.sp)
        }
    }
}

@Composable
internal fun PollCreateDialog(
    onDismiss: () -> Unit,
    onCreate: (String, List<String>) -> Unit
) {
    var question by remember { mutableStateOf("") }
    var optionsText by remember { mutableStateOf("") }
    val options = optionsText.lines().map { it.trim() }.filter { it.isNotBlank() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📊 استطلاع رأي جديد") },
        text = {
            Column {
                Field("سؤال الاستطلاع", question, { question = it }, singleLine = false)
                Gap(6)
                Field("الخيارات — كل خيار في سطر (2 إلى 6)", optionsText,
                    { optionsText = it }, singleLine = false, minLines = 3)
                Text("مثال:\nنعم\nلا\nلاحقًا", fontSize = 11.sp)
            }
        },
        confirmButton = {
            Button(
                enabled = question.isNotBlank() && options.size in 2..6,
                onClick = { onCreate(question.trim(), options) }
            ) { Text("نشر الاستطلاع") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

/** معاينة مرفق داخل الغرفة: صورة، إطار فيديو، أو تشغيل صوت. */
@Composable
internal fun AttachmentPreview(att: RoomAttachment) {
    val ctx = LocalContext.current
    val file = remember(att.id) { AttachmentStore.fileOf(ctx, att) }
    when (att.kind) {
        "image" -> {
            val bmp = remember(att.id) {
                try {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                } catch (e: Exception) { null }
            }
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(), contentDescription = att.fileName,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }
        }
        "video" -> {
            val bmp = remember(att.id) {
                try {
                    val r = MediaMetadataRetriever()
                    r.setDataSource(file.absolutePath)
                    val b = r.getFrameAtTime(500_000)
                    r.release(); b
                } catch (e: Exception) { null }
            }
            Box {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(), contentDescription = att.fileName,
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth().height(220.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }
                Text(
                    "▶️ فيديو ${if (att.durationMs > 0) (att.durationMs / 1000).toString() + " ث" else ""}",
                    fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomStart)
                        .background(Color(0x88000000), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    color = Color.White
                )
            }
        }
        "audio" -> {
            var playing by remember { mutableStateOf(false) }
            val player = remember { MediaPlayer() }
            DisposableEffect(att.id) {
                onDispose { try { player.release() } catch (e: Exception) { } }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = {
                    try {
                        if (playing) {
                            player.pause(); playing = false
                        } else {
                            if (player.currentPosition == 0) {
                                player.reset()
                                player.setDataSource(file.absolutePath)
                                player.prepare()
                                player.setOnCompletionListener { playing = false }
                            }
                            player.start(); playing = true
                        }
                    } catch (e: Exception) { playing = false }
                }) { Text(if (playing) "⏸ إيقاف" else "▶️ تشغيل الصوت") }
                HGap(8)
                Text(
                    if (att.durationMs > 0) "${att.durationMs / 1000} ثانية" else att.fileName,
                    fontSize = 12.sp
                )
            }
        }
    }
}

/** QR حقيقي يُرسم محليًا (ZXing) لرابط الربط. */
@Composable
internal fun QrImage(text: String, sizeDp: Int = 180) {
    val bmp = remember(text) {
        try {
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 512, 512)
            val b = android.graphics.Bitmap.createBitmap(
                512, 512, android.graphics.Bitmap.Config.RGB_565
            )
            for (x in 0 until 512) for (y in 0 until 512) {
                b.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK
                else android.graphics.Color.WHITE)
            }
            b
        } catch (e: Exception) { null }
    }
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(), contentDescription = "QR رابط الربط",
            modifier = Modifier.size(sizeDp.dp).clip(RoundedCornerShape(12.dp))
        )
    }
}

/** تشخيص عربي فوري لفشل الربط مع سبب وزر إصلاح مقترح. */
internal fun diagnoseLinkError(e: Exception): String {
    val m = (e.message ?: "").lowercase()
    return when {
        e is HostedHttpException && e.code == 404 ->
            "الغرفة أو البوت غير موجود على المحرك (404). الإصلاح: حدّث قائمة الغرف، وإن بقي الخطأ أعد الربط من المعالج."
        e is HostedHttpException && (e.code == 401 || e.code == 403) ->
            "التوكن مرفوض. غالبًا لصقت توكنًا محليًا يبدأ بـ abd_ وحده بدل توكن مستضاف بصيغة رقم:سر، أو توكن الإدارة خطأ. الإصلاح: دوّر التوكن من بطاقة البوت المستضاف وانسخ الجديد."
        e is HostedHttpException && e.code == 409 ->
            "اسم @username مستخدم من بوت آخر. الإصلاح: جرّب اسمًا آخر أو أعد المحاولة وسيقترح التطبيق بديلًا."
        "unknownhost" in m || "unable to resolve" in m || "failed to connect" in m ->
            "لا اتصال بالمحرك — شبكة الهاتف أو رابط المحرك. الإصلاح: تحقق من الإنترنت ومن الرابط في «المزيد ← المحرك المستضاف» ثم أعد المحاولة."
        "timeout" in m || "timed out" in m ->
            "انتهت مهلة الاتصال. الإصلاح: أعد المحاولة بعد لحظات، وإن تكرر بدّل الشبكة."
        else -> "تعذر الربط: ${e.message ?: "خطأ غير معروف"}. الإصلاح: أعد المحاولة، وإن تكرر أرسل لقطة الشاشة."
    }
}

/** يخفي التوكن إلا أوله وآخره — لا يُعرض كاملًا أبدًا في المعالج. */
internal fun maskToken(token: String): String =
    if (token.length <= 10) "••••••••"
    else token.take(6) + "••••••••" + token.takeLast(4)

/**
 * معالج ربط بضغطة واحدة (v3.16): يختار بوتًا محليًا، ينشئ نظيره المستضاف
 * أو يعيد ربطه، يضيفه عضوًا في الغرفة المختارة، ويرسل رسالة ترحيب للاختبار.
 * التوكن يُحفظ مشفرًا ولا يظهر إلا مقنّعًا، مع QR ورابط عميق لصفحة الربط.
 */
@Composable
internal fun LinkWizardDialog(
    data: AppData,
    update: (AppData) -> Unit,
    url: String,
    adminToken: () -> String,
    hostedRoom: HostedRoom?,
    showNotice: (String) -> Unit,
    onDismiss: () -> Unit,
    onDone: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val candidates = data.bots.filter { it.enabled && !it.paused && it.kind in listOf("api", "webhook", "local") }
    var selectedId by remember { mutableStateOf(candidates.firstOrNull()?.id ?: "") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var masked by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val connectUrl = url.trim().trimEnd('/') + "/connect"
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("🔗 اربط بوتًا الآن") },
        text = {
            Column {
                Text(
                    "ضغطة واحدة: أنشئ البوت المستضاف، أربطه ببوتك المحلي، أضيفه عضوًا" +
                        (if (hostedRoom != null) " في «${hostedRoom.name}»" else "") +
                        "، وأختبره برسالة ترحيب. مفتاح النموذج يبقى في هاتفك.",
                    fontSize = 13.sp
                )
                Gap(8)
                if (candidates.isEmpty()) {
                    Text("لا بوتات API محلية بعد. أنشئ بوتًا من BotFather عبد أولًا.", fontSize = 13.sp)
                }
                candidates.forEach { bot ->
                    val linked = data.hostedLinks.any { it.localBotId == bot.id }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selectedId == bot.id)
                                    MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .clickable { selectedId = bot.id }
                            .padding(10.dp)
                    ) {
                        Text(
                            "${bot.icon} ${bot.name} @${bot.username}" +
                                if (linked) " • مربوط ✅ (سيُعاد اختباره)" else "",
                            fontSize = 14.sp, modifier = Modifier.weight(1f)
                        )
                        if (selectedId == bot.id) Text("●", fontSize = 14.sp)
                    }
                    Gap(4)
                }
                if (result != null) {
                    Gap(6)
                    Text(result ?: "", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (masked.isNotBlank()) {
                        Text("توكن البوت المستضاف (مقنّع): $masked", fontSize = 12.sp)
                        Text(
                            "لربط برنامج خارجي: افتح صفحة الربط أو امسح QR، والصق التوكن بعد تدويره من بطاقة البوت.",
                            fontSize = 12.sp
                        )
                        Gap(6)
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            QrImage(connectUrl)
                        }
                        Gap(6)
                        SmallButtons(
                            "🔗 نسخ رابط الربط" to { copyText(ctx, "connect", connectUrl) },
                            "📋 نسخ أمر جاهز" to {
                                val bot = candidates.firstOrNull { it.id == selectedId }
                                copyText(
                                    ctx, "command",
                                    "@${bot?.username ?: "bot"} مرحبًا، عرّف بنفسك وبقدراتك في سطرين."
                                )
                            }
                        )
                    }
                }
                if (error != null) {
                    Gap(6)
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(error ?: "", fontSize = 13.sp, modifier = Modifier.padding(10.dp))
                    }
                }
            }
        },
        confirmButton = {
            if (result == null) {
                Button(
                    enabled = !busy && selectedId.isNotBlank(),
                    onClick = {
                        val bot = candidates.firstOrNull { it.id == selectedId } ?: return@Button
                        busy = true; error = null
                        scope.launch(Dispatchers.IO) {
                            try {
                                val existing = data.hostedLinks.firstOrNull { it.localBotId == bot.id }
                                val (hid, huname, htoken) = if (existing != null) {
                                    val saved = SecureStore.secret(ctx, "hostedbot:${bot.id}")
                                    Triple(existing.hostedBotId, existing.username, saved)
                                } else {
                                    HostedClient.createBot(url, adminToken(), bot.name, bot.username, bot.role)
                                }
                                if (htoken.isBlank()) {
                                    throw IllegalStateException(
                                        "لا توكن محفوظ لهذا البوت — دوّر توكنه من بطاقته ثم أعد المعالج."
                                    )
                                }
                                SecureStore.saveSecret(ctx, "hostedbot:${bot.id}", htoken)
                                var joined = false
                                if (hostedRoom != null) {
                                    val members = (hostedRoom.memberBotIds + hid).distinct()
                                    HostedClient.setMembers(url, adminToken(), hostedRoom.id, members)
                                    joined = true
                                    HostedClient.botSend(
                                        url, htoken, hostedRoom.id,
                                        "👋 مرحبًا يا عبد، أنا @${huname} وتم ربطي بنجاح. اذكرني بمنشن وسأرد عليك هنا."
                                    )
                                }
                                withContext(Dispatchers.Main) {
                                    busy = false
                                    if (existing == null) {
                                        update(data.copy(
                                            hostedLinks = data.hostedLinks +
                                                HostedBotLink(bot.id, hid, huname)
                                        ))
                                    }
                                    masked = maskToken(htoken)
                                    result = "✅ رُبط @${huname} بنجاح" +
                                        if (joined) " وأُضيف عضوًا وأُرسلت رسالة ترحيب للاختبار."
                                        else ". افتح غرفة مستضافة وأضفه عضوًا، أو أعد المعالج من داخلها."
                                    onDone()
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) {
                                    busy = false
                                    error = diagnoseLinkError(e)
                                }
                            }
                        }
                    }
                ) { Text(if (busy) "جارٍ الربط…" else "🔗 اربط الآن") }
            } else {
                Button(onClick = onDismiss) { Text("تم") }
            }
        },
        dismissButton = {
            if (result == null) TextButton(onClick = onDismiss, enabled = !busy) { Text("إلغاء") }
        }
    )
}
