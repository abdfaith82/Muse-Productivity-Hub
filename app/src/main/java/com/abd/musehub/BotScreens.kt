package com.abd.musehub

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- BotFather الخاص بنا ----------

@Composable
internal fun BotsScreen(
    data: AppData,
    update: (AppData) -> Unit,
    showNotice: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<BotDef?>(null) }
    var creating by remember { mutableStateOf(false) }
    var changedBot by remember { mutableStateOf<BotDef?>(null) }
    var testingChanged by remember { mutableStateOf(false) }
    var shownToken by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmDelete by remember { mutableStateOf<BotDef?>(null) }

    fun saveBot(bot: BotDef, apiKey: String, webhookSecret: String, isNew: Boolean) {
        val username = bot.username.trim().removePrefix("@").lowercase()
            .replace(Regex("[^a-z0-9_]"), "_")
        if (username.isBlank() || bot.name.isBlank()) {
            showNotice("اسم البوت و@username مطلوبان.")
            return
        }
        if (data.bots.any { it.username == username && it.id != bot.id }) {
            showNotice("@$username مستخدم من بوت آخر. اختر اسمًا فريدًا.")
            return
        }
        var saved = bot.copy(username = username)
        if (isNew || saved.tokenHash.isBlank()) {
            val token = generateBotToken()
            saved = saved.copy(tokenHash = sha256Raw(token))
            shownToken = saved.username to token
        }
        if (apiKey.isNotBlank()) SecureStore.saveSecret(ctx, "botkey:${saved.id}", cleanApiKey(apiKey))
        if (webhookSecret.isNotBlank()) SecureStore.saveSecret(ctx, "webhook:${saved.id}", webhookSecret)
        val old = data.bots.firstOrNull { it.id == saved.id }
        val bots = if (old != null) {
            data.bots.map { if (it.id == saved.id) saved else it }
        } else data.bots + saved
        update(data.copy(bots = bots).logEngine("حُفظ بوت @${saved.username} (${botKindAr(saved.kind)})."))
        editing = null
        creating = false
        // v3.24: تغيير نموذج/دور/تعليمات يستحق اختبارًا ثابتًا فوريًا
        if (old != null && saved.kind == "api" && (
                old.model != saved.model || old.role != saved.role ||
                    old.systemPrompt != saved.systemPrompt || old.provider != saved.provider ||
                    old.baseUrl != saved.baseUrl
                )) {
            changedBot = saved
        }
    }

    changedBot?.let { bot ->
        AlertDialog(
            onDismissRequest = { if (!testingChanged) changedBot = null },
            title = { Text("🧪 تغيّر نموذج أو دور @${bot.username}") },
            text = {
                Text(
                    "شغّل الاختبار الثابت الآن (جاهزية + عربية وتلخيص + مقاومة حقن) " +
                        "لاكتشاف أي تراجع مبكرًا، أو لاحقًا من «المزيد ← جودة وتكلفة البوتات».",
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(
                    enabled = !testingChanged,
                    onClick = {
                        testingChanged = true
                        scope.launch(Dispatchers.IO) {
                            val (current, result) = runFixedBotTest(ctx, bot, data.settings)
                            withContext(Dispatchers.Main) {
                                update(current)
                                testingChanged = false
                                changedBot = null
                                showNotice(result)
                            }
                        }
                    }
                ) { Text(if (testingChanged) "جارٍ الاختبار…" else "تشغيل الاختبار الآن") }
            },
            dismissButton = {
                TextButton(enabled = !testingChanged, onClick = { changedBot = null }) {
                    Text("لاحقًا")
                }
            }
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("محرك بوتات عبد 🤖")
            Text(
                "BotFather عبد 👑 نظامك المستقل: أدخل النماذج كبوتات — Muse أو API أو Webhook أو قواعد محلية — ثم اجمعها في غرف شات لتتواصل. نماذج API وWebhook ترد تلقائيًا؛ حساب Muse يرد بيدك من جلسته المعزولة.",
                fontSize = 14.sp
            )
            Gap(8)
            Button(onClick = { creating = true }, modifier = Modifier.fillMaxWidth()) {
                Text("＋ إنشاء بوت جديد /newbot")
            }
            Gap(6)
            SmallButtons(
                "تحويل حسابات Muse إلى بوتات" to {
                    val existing = data.bots.mapNotNull { it.accountId.ifBlank { null } }.toSet()
                    var bots = data.bots
                    var added = 0
                    data.accounts.filter { it.id !in existing }.forEach { acc ->
                        val base = acc.name.lowercase().replace(Regex("[^a-z0-9]+"), "_")
                            .trim('_').ifBlank { "muse" }
                        var username = base + "_bot"
                        var n = 2
                        while (bots.any { it.username == username }) username = base + "_bot" + (n++)
                        val token = generateBotToken()
                        bots = bots + BotDef(
                            id = newId(), name = acc.name, username = username,
                            role = acc.role, kind = "muse", accountId = acc.id,
                            colorHex = acc.colorHex, icon = "✨",
                            description = "حساب Muse بجلسة معزولة",
                            tokenHash = sha256Raw(token)
                        )
                        added++
                    }
                    update(data.copy(bots = bots))
                    showNotice(
                        if (added == 0) "كل حسابات Muse لها بوتات بالفعل، أو لا توجد حسابات بعد."
                        else "أُنشئ $added بوت Muse. توكناتها الداخلية محفوظة مجزأة؛ أعد توليد توكن أي بوت من بطاقته إن احتجته لبرنامج خارجي."
                    )
                },
                "بوت عبد/إنسان" to {
                    if (data.bots.any { it.kind == "human" }) {
                        showNotice("يوجد بوت إنسان بالفعل.")
                    } else {
                        val token = generateBotToken()
                        update(data.copy(bots = data.bots + BotDef(
                            id = newId(), name = "عبد", username = "abd",
                            role = "قائد", kind = "human", icon = "👤",
                            description = "قائد الفريق", tokenHash = sha256Raw(token)
                        )))
                        shownToken = "abd" to token
                    }
                }
            )
            Gap(8)
            if (data.bots.isEmpty()) {
                EmptyHint("لا بوتات بعد. أنشئ بوت API بمفتاحك، أو حوّل حسابات Muse إلى بوتات، ثم اصنع غرفة شات من تبويب الغرف.")
            }
        }
        items(data.bots) { bot ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ColorDot(bot.colorHex, 22)
                        HGap(8)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${bot.icon} ${bot.name}  @${bot.username}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                "${botKindAr(bot.kind)} • ${bot.role}" +
                                    (if (bot.kind == "api") " • ${bot.model.ifBlank { "بلا نموذج" }}" else "") +
                                    (if (bot.enabled) "" else " • معطّل ⛔"),
                                fontSize = 13.sp
                            )
                        }
                        Switch(
                            checked = bot.enabled,
                            onCheckedChange = { on ->
                                update(data.copy(bots = data.bots.map {
                                    if (it.id == bot.id) it.copy(enabled = on) else it
                                }))
                            }
                        )
                    }
                    if (bot.paused) {
                        BotPausedBadge(if (bot.pausedAt > 0) fmtDate(bot.pausedAt) else "")
                        Text(
                            "موقوف مؤقتاً: ما بينادى ولا بيستهلك مفتاحه بأي غرفة أو خلفية أو مهمة. " +
                                "التوكن والغرف والتعليمات والمفتاح محفوظة — الإرجاع كبسة واحدة.",
                            fontSize = 12.sp
                        )
                    }
                    if (bot.description.isNotBlank()) Text(bot.description, fontSize = 13.sp)
                    val avgLatency = if (bot.msgCount > 0) bot.totalLatencyMs / bot.msgCount else 0L
                    Text(
                        "رسائل: ${bot.msgCount} • tokens: ${bot.totalTokens} • متوسط رد: ${avgLatency}ms • أخطاء: ${bot.errorCount}" +
                            (if (bot.kind == "api") " • مفتاح: ${if (SecureStore.hasSecret(ctx, "botkey:${bot.id}")) "محفوظ مشفرًا ✅" else "غير مدخل ⚠️"}" else ""),
                        fontSize = 12.sp
                    )
                    if (bot.lastError.isNotBlank()) {
                        Text("آخر خطأ: ${bot.lastError}", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                    Gap(4)
                    SmallButtons(
                        (if (bot.paused) "▶️ إرجاع" else "⏸️ إيقاف مؤقت") to {
                            update(data.withLocalBotPaused(bot.id, !bot.paused)
                                .logEngine(
                                    if (bot.paused) "▶️ أُرجع البوت المحلي @${bot.username} من الإيقاف المؤقت."
                                    else "⏸️ أُوقف البوت المحلي @${bot.username} مؤقتاً — إعداداته ومفتاحه محفوظة."
                                ))
                            showNotice(
                                if (bot.paused) "▶️ رجع @${bot.username} يشتغل — بلا إعادة إدخال أي شي."
                                else "⏸️ @${bot.username} موقوف مؤقتاً — ما بينادى ولا بيستهلك مفتاحه، وكل شي محفوظ للإرجاع."
                            )
                        },
                        "✏️ تحرير" to { editing = bot },
                        "🔑 توكن جديد" to {
                            val token = generateBotToken()
                            update(data.copy(bots = data.bots.map {
                                if (it.id == bot.id) it.copy(tokenHash = sha256Raw(token)) else it
                            }))
                            shownToken = bot.username to token
                        },
                        "📋 نسخ التعريف" to {
                            copyText(
                                ctx, "bot definition",
                                "name=${bot.name}\nusername=@${bot.username}\nkind=${bot.kind}\nrole=${bot.role}\nprovider=${bot.provider}\nmodel=${bot.model}\nbaseUrl=${bot.baseUrl}\ncommands:\n${bot.commands}"
                            )
                        },
                        "🗑 حذف" to { confirmDelete = bot }
                    )
                }
            }
        }
    }

    if (creating) {
        BotFormDialog(
            data = data, initial = null,
            onDismiss = { creating = false },
            onSave = { bot, key, secret -> saveBot(bot, key, secret, isNew = true) },
            showNotice = showNotice
        )
    }
    editing?.let { bot ->
        BotFormDialog(
            data = data, initial = bot,
            onDismiss = { editing = null },
            onSave = { b, key, secret -> saveBot(b, key, secret, isNew = false) },
            showNotice = showNotice
        )
    }
    shownToken?.let { (username, token) ->
        AlertDialog(
            onDismissRequest = { shownToken = null },
            title = { Text("توكن @${username} الداخلي") },
            text = {
                Column {
                    Text("يظهر مرة واحدة؛ نحفظ تجزئته فقط. استخدمه في Bot API المحلي أو برنامج خارجي، ولا تشاركه.")
                    Gap(8)
                    MaskedSecretText(token)
                }
            },
            confirmButton = {
                Button(onClick = { copyText(ctx, "bot token", token) }) { Text("نسخ") }
            },
            dismissButton = { TextButton(onClick = { shownToken = null }) { Text("إغلاق") } }
        )
    }
    confirmDelete?.let { bot ->
        ConfirmDialog(
            title = "حذف @${bot.username}؟",
            text = "سيُحذف البوت ومفتاحه المشفر من هذا الهاتف. رسائله القديمة في الغرف تبقى باسمه.",
            confirmLabel = "حذف",
            onConfirm = {
                SecureStore.saveSecret(ctx, "botkey:${bot.id}", "")
                SecureStore.saveSecret(ctx, "webhook:${bot.id}", "")
                update(data.copy(
                    bots = data.bots.filter { it.id != bot.id },
                    chatRooms = data.chatRooms.map {
                        it.copy(memberBotIds = it.memberBotIds.filter { id -> id != bot.id })
                    }
                ))
                confirmDelete = null
            },
            onDismiss = { confirmDelete = null }
        )
    }
}

@Composable
private fun BotFormDialog(
    data: AppData,
    initial: BotDef?,
    onDismiss: () -> Unit,
    onSave: (BotDef, String, String) -> Unit,
    showNotice: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var role by remember { mutableStateOf(initial?.role ?: "منفذ") }
    var kind by remember { mutableStateOf(initial?.kind ?: "api") }
    var description by remember { mutableStateOf(initial?.description ?: "") }
    var icon by remember { mutableStateOf(initial?.icon ?: "🤖") }
    var accountId by remember { mutableStateOf(initial?.accountId ?: "") }
    var provider by remember { mutableStateOf(initial?.provider ?: "openai") }
    var baseUrl by remember { mutableStateOf(initial?.baseUrl ?: "https://api.openai.com/v1") }
    var model by remember { mutableStateOf(initial?.model?.takeIf { it.isNotBlank() && it !in STALE_DEFAULT_MODELS } ?: if (initial?.kind == "api") defaultModelFor(initial.provider, initial.baseUrl) else "") }
    var systemPrompt by remember { mutableStateOf(initial?.systemPrompt ?: "") }
    var temperature by remember { mutableStateOf((initial?.temperature ?: 0.7).toString()) }
    var maxTokens by remember { mutableStateOf((initial?.maxTokens?.takeIf { it >= 2048 } ?: 4096).toString()) }
    var webhookUrl by remember { mutableStateOf(initial?.webhookUrl ?: "") }
    var localReply by remember { mutableStateOf(initial?.localReply ?: "") }
    var commands by remember { mutableStateOf(initial?.commands ?: "/help - مساعدة\n/status - الحالة") }
    var canTrigger by remember { mutableStateOf(initial?.canTrigger ?: "") }
    var autoReply by remember { mutableStateOf(initial?.autoReply ?: true) }
    var reactionsEnabled by remember { mutableStateOf(initial?.reactionsEnabled ?: true) }
    var reactionStyle by remember { mutableStateOf(initial?.reactionStyle ?: "auto") }
    var apiKey by remember { mutableStateOf("") }
    var webhookSecret by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var modelTestedAt by remember { mutableStateOf(initial?.modelTestedAt ?: 0L) }

    fun buildBot(): BotDef = (initial ?: BotDef(id = newId(), name = "", username = "")).copy(
        name = name.trim(), username = username.trim(), role = role,
        description = description.trim(), icon = icon.ifBlank { "🤖" }, kind = kind,
        accountId = if (kind == "muse") accountId else "",
        provider = provider, baseUrl = baseUrl.trim(), model = model.trim(),
        systemPrompt = systemPrompt.trim(),
        temperature = temperature.toDoubleOrNull()?.coerceIn(0.0, 2.0) ?: 0.7,
        maxTokens = maxTokens.toIntOrNull()?.coerceIn(512, 32000) ?: 4096,
        webhookUrl = webhookUrl.trim(), localReply = localReply,
        commands = commands, canTrigger = canTrigger.trim(), autoReply = autoReply,
        reactionsEnabled = reactionsEnabled, reactionStyle = reactionStyle,
        modelTestedAt = modelTestedAt
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "إنشاء بوت /newbot" else "تحرير @${initial.username}") },
        text = {
            LazyColumn {
                item {
                    Field("اسم البوت", name, { name = it })
                    Field("@username فريد (إنجليزي)", username, { username = it })
                    Text("النوع", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    ChipRow(BOT_KINDS.map { botKindAr(it) }, botKindAr(kind)) { label ->
                        kind = BOT_KINDS.first { botKindAr(it) == label }
                    }
                    Text("الدور", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    ChipRow(ROLES + "قائد", role) { role = it }
                    Field("أيقونة (إيموجي)", icon, { icon = it })
                    Field("وصف", description, { description = it }, singleLine = false, minLines = 2)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("يرد تلقائيًا في الغرف", modifier = Modifier.weight(1f), fontSize = 14.sp)
                        Switch(checked = autoReply, onCheckedChange = { autoReply = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("يتفاعل على الرسائل 👀✅❤️", modifier = Modifier.weight(1f), fontSize = 14.sp)
                        Switch(checked = reactionsEnabled, onCheckedChange = { reactionsEnabled = it })
                    }
                    if (reactionsEnabled) {
                        Text("أسلوب التفاعل", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        ChipRow(
                            listOf("تلقائي", "مختصر ✅ فقط", "معبّر 🤔❤️"),
                            when (reactionStyle) {
                                "minimal" -> "مختصر ✅ فقط"
                                "expressive" -> "معبّر 🤔❤️"
                                else -> "تلقائي"
                            }
                        ) { label ->
                            reactionStyle = when (label) {
                                "مختصر ✅ فقط" -> "minimal"
                                "معبّر 🤔❤️" -> "expressive"
                                else -> "auto"
                            }
                        }
                    }
                    Field("يستطيع مناداته فقط (usernames بفواصل، فارغ=الكل)", canTrigger, { canTrigger = it })
                    when (kind) {
                        "muse" -> {
                            Text("حساب Muse المرتبط", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            if (data.accounts.isEmpty()) {
                                Text("لا حسابات Muse بعد؛ أضف حسابًا من تبويب الحسابات أولًا.", fontSize = 13.sp)
                            }
                            data.accounts.forEach { acc ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable { accountId = acc.id }.padding(vertical = 4.dp)
                                ) {
                                    Text(if (accountId == acc.id) "🔘" else "⚪")
                                    HGap(6)
                                    Text("${acc.name} (${acc.role})", fontSize = 14.sp)
                                }
                            }
                            Text(
                                "بوت Muse عضو في الغرف، لكن إرساله داخل جلسته والتقاط رده بيدك — لا أتمتة خفية داخل muse.ai.",
                                fontSize = 12.sp
                            )
                        }
                        "api" -> {
                            Text("مزود API رسمي", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            ChipRow(PROVIDER_PRESETS.map { it.first }, PROVIDER_PRESETS.firstOrNull {
                                it.second == provider && it.third == baseUrl
                            }?.first ?: "مخصص متوافق OpenAI") { label ->
                                val preset = PROVIDER_PRESETS.first { it.first == label }
                                provider = preset.second
                                if (preset.third.isNotBlank()) baseUrl = preset.third
                                if (model.isBlank() || model in DEFAULT_MODELS.values || model in STALE_DEFAULT_MODELS) {
                                    model = defaultModelForLabel(label).ifBlank { model }
                                }
                            }
                            Field("قاعدة URL", baseUrl, { baseUrl = it })
                            Field("اسم النموذج كما عند المزود", model, { model = it })
                            if (model.isBlank()) {
                                Text(
                                    "⚠️ اسم النموذج فارغ — لهذا تعذر رد هذا البوت. اضغط «جلب النماذج المتاحة» (يستخدم مفتاحك المحفوظ إن كان حقل المفتاح فارغًا) واختر نموذجًا، أو اكتبه يدويًا.",
                                    fontSize = 13.sp
                                )
                            }
                            Field(
                                if (initial != null && SecureStore.hasSecret(ctx, "botkey:${initial.id}"))
                                    "مفتاح API (اتركه فارغًا للإبقاء على المحفوظ)" else "مفتاح API — داخل التطبيق فقط",
                                apiKey, { apiKey = it }
                            )
                            if (initial?.paused == true) {
                                Text(
                                    "⏸️ هالبوت موقوف مؤقتاً — جلب النماذج واختبار النموذج واقفين حتى ترجعه من بطاقته، حتى ما يُستهلك مفتاحه. التحرير والحفظ شغالين عادي.",
                                    fontSize = 13.sp, fontWeight = FontWeight.Bold
                                )
                            } else FetchModelsButton(
                                provider = provider, baseUrl = baseUrl,
                                apiKey = {
                                    apiKey.ifBlank {
                                        if (initial != null) SecureStore.secret(ctx, "botkey:${initial.id}") else ""
                                    }
                                },
                                currentModel = model, showNotice = showNotice,
                                onPick = { model = it; modelTestedAt = 0L }
                            )
                            Field("تعليمات الدور System Prompt", systemPrompt, { systemPrompt = it }, singleLine = false, minLines = 3)
                            Row {
                                Box(modifier = Modifier.weight(1f)) { Field("حرارة 0-2", temperature, { temperature = it }) }
                                HGap(8)
                                Box(modifier = Modifier.weight(1f)) { Field("حد tokens للرد", maxTokens, { maxTokens = it }) }
                            }
                            OutlinedButton(
                                enabled = !testing && initial?.paused != true,
                                onClick = {
                                    val bot = buildBot()
                                    testing = true
                                    scope.launch(Dispatchers.IO) {
                                        val result = try {
                                            val reply = ProviderClient.call(
                                                ctx, bot,
                                                "أنت بوت اختبار. رد بكلمة واحدة: جاهز",
                                                "اختبار اتصال",
                                                keyOverride = apiKey
                                            )
                                            modelTestedAt = System.currentTimeMillis()
                                            "النموذج يعمل ✅ رده: ${reply.text.take(120)} (${reply.latencyMs}ms) — احفظ البوت الآن."
                                        } catch (e: Exception) {
                                            "فشل اختبار النموذج: ${e.message}"
                                        }
                                        withContext(Dispatchers.Main) {
                                            testing = false
                                            showNotice(result)
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (testing) "جارٍ اختبار النموذج…" else "🧪 اختبار النموذج قبل الحفظ") }
                        }
                        "webhook" -> {
                            Field("رابط Webhook يبدأ https://", webhookUrl, { webhookUrl = it })
                            Field("سر Webhook اختياري (يُحفظ مشفرًا)", webhookSecret, { webhookSecret = it })
                            Text(
                                "سنرسل update JSON فيه bot وroom وmessage وtranscript، وننتظر {\"text\":\"الرد\"}. السر يصلك في ترويسة X-Abd-Bot-Secret.",
                                fontSize = 12.sp
                            )
                        }
                        "local" -> {
                            Field(
                                "رد القوالب (متغيرات {text} {room} {from})",
                                localReply, { localReply = it }, singleLine = false, minLines = 3
                            )
                            Text("يدعم أيضًا /help و/status دون إنترنت.", fontSize = 12.sp)
                        }
                        else -> Text("بوت إنسان: عضو يمثل شخصًا في الغرفة، لا يرد تلقائيًا.", fontSize = 13.sp)
                    }
                    Field("أوامر البوت (سطر لكل أمر)", commands, { commands = it }, singleLine = false, minLines = 2)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (kind == "api" && model.isBlank()) {
                    showNotice("اسم النموذج فارغ، ولن يرد البوت بدونه. اضغط «جلب النماذج المتاحة لهذا المفتاح» واختر نموذجًا، أو اكتب اسمه كما عند المزود، ثم احفظ.")
                } else {
                    onSave(buildBot(), apiKey, webhookSecret)
                }
            }) { Text("حفظ البوت") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

// ---------- غرف الشات ----------

@Composable
internal fun ChatRoomsScreen(
    data: AppData,
    update: (AppData) -> Unit,
    openAccount: (Account) -> Unit,
    showNotice: (String) -> Unit,
    goHosted: () -> Unit = {},
    go: (Screen) -> Unit = {},
    initialRoomId: String? = null,
    consumeInitialRoom: () -> Unit = {},
    initialHostedRoomId: String? = null,
    consumeInitialHostedRoom: () -> Unit = {},
    initialSearch: String = "",
    consumeInitialSearch: () -> Unit = {},
    initialMsgId: String = "",
    consumeInitialMsg: () -> Unit = {},
    onConversationOpenChange: (Boolean) -> Unit = {}
) {
    var selectedRoomId by remember { mutableStateOf<String?>(initialRoomId) }
    var pendingSearch by remember { mutableStateOf(initialSearch) }
    LaunchedEffect(initialRoomId, initialSearch) {
        if (initialRoomId != null) {
            selectedRoomId = initialRoomId
            pendingSearch = initialSearch
            consumeInitialRoom(); consumeInitialSearch()
        }
    }
    LaunchedEffect(initialHostedRoomId, initialSearch) {
        if (initialHostedRoomId != null) {
            pendingSearch = initialSearch
            consumeInitialSearch()
        }
    }
    var creating by remember { mutableStateOf(false) }
    var templateName by remember { mutableStateOf("") }
    var showArchived by remember { mutableStateOf(false) }
    var showLinkWizard by remember { mutableStateOf(false) }
    // v3.17: الغرفة المستضافة المفتوحة تُعرض شاشة محادثة مستقلة كاملة
    var hostedRoomId by remember { mutableStateOf<String?>(initialHostedRoomId) }
    LaunchedEffect(initialHostedRoomId) {
        if (initialHostedRoomId != null) {
            hostedRoomId = initialHostedRoomId
            consumeInitialHostedRoom()
        }
    }
    val room = data.chatRoomById(selectedRoomId ?: "")
    // v3.29: إخبار الأب أن محادثة مفتوحة ليخفي شريطي التطبيق (كتيليجرام)
    // v3.35: وتسجيل المحادثة المفتوحة حتى لا يصلها إشعار وهي أمام عبد،
    // وفتحها يلغي إشعارها ويحدّث المجمّع
    val roomsCtx = LocalContext.current
    LaunchedEffect(room?.id, hostedRoomId) {
        onConversationOpenChange(room != null || hostedRoomId != null)
        when {
            room != null -> {
                OpenConversation.set(NotifKind.LOCAL, room.id)
                clearConversationNotif(roomsCtx, NotifKind.LOCAL, room.id)
            }
            hostedRoomId != null -> {
                OpenConversation.set(NotifKind.HOSTED, hostedRoomId)
                clearConversationNotif(roomsCtx, NotifKind.HOSTED, hostedRoomId!!)
            }
            else -> OpenConversation.set(null, null)
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { onConversationOpenChange(false) }
    }
    BackHandler(enabled = room != null) { selectedRoomId = null }
    val hostedCtx = LocalContext.current
    if (hostedRoomId != null && data.settings.hostedUrl.isNotBlank() &&
        SecureStore.hasSecret(hostedCtx, "hosted-admin")) {
        Column(modifier = Modifier.fillMaxSize()) {
            HostedRoomsPanel(
                data = data, update = update,
                url = data.settings.hostedUrl,
                token = { SecureStore.secret(hostedCtx, "hosted-admin") },
                showNotice = showNotice,
                autoLoad = true,
                selectedRoomId = hostedRoomId,
                onSelectedRoomIdChange = { hostedRoomId = it },
                conversationOnly = true,
                initialSearch = pendingSearch,
                initialMsgId = initialMsgId,
                consumeInitialMsg = consumeInitialMsg,
                onRoomMissing = { name ->
                    // v3.35: غرفة الإشعار محذوفة — قائمة + تنبيه صادق
                    hostedRoomId = null
                    showNotice(missingRoomNotice(name))
                }
            )
        }
        return
    }
    if (room != null) {
        ChatRoomDetail(
            data = data, room = room, update = update,
            openAccount = openAccount, showNotice = showNotice,
            go = go,
            initialSearch = pendingSearch,
            initialMsgId = initialMsgId,
            consumeInitialMsg = consumeInitialMsg,
            onBack = { selectedRoomId = null; pendingSearch = "" }
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("غرف الشات 💬")
            Text(
                "غرف خاصة بنا: النماذج أعضاء كبوتات وتتواصل بالمنشن والأدوار. اختر نمط التفاعل لكل غرفة، والمحرك يحميك من الحلقات بحد أدوار وميزانية وزر إيقاف.",
                fontSize = 14.sp
            )
            Gap(8)
            VoiceCommanderButton(
                data = data, update = update, go = go,
                openAccount = openAccount,
                openRoom = { id -> selectedRoomId = id },
                showNotice = showNotice
            )
            Button(onClick = { creating = true }, modifier = Modifier.fillMaxWidth()) {
                Text("＋ إنشاء غرفة شات")
            }
            Gap(6)
            // v3.16: ربط بضغطة واحدة من قائمة الغرف
            val ctxW = LocalContext.current
            if (data.settings.hostedUrl.isNotBlank() && SecureStore.hasSecret(ctxW, "hosted-admin")) {
                OutlinedButton(
                    onClick = { showLinkWizard = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("🔗 اربط بوتًا الآن — معالج بضغطة واحدة") }
                Gap(6)
            }
            Gap(6)
            Text("قوالب غرف جاهزة (تختار البوتات عند الإنشاء):", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            SmallButtons(
                "🛠 فريق تطوير" to { templateName = "فريق تطوير"; creating = true },
                "🔎 بحث ومراجعة" to { templateName = "بحث ومراجعة"; creating = true },
                "🎬 صناعة محتوى" to { templateName = "صناعة محتوى"; creating = true },
                "⚔️ مناظرة نماذج" to { templateName = "مناظرة نماذج"; creating = true }
            )
            Gap(8)
            if (data.chatRooms.isEmpty()) {
                EmptyHint("لا غرف محلية بعد. أنشئ بوتين على الأقل من تبويب البوتات، ثم اصنع أول غرفة واذكر بوتًا بمنشن @username.")
            }
            Gap(6)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f)) {
                    SectionTitle(if (showArchived) "الغرف المؤرشفة 🗄" else "الغرف المحلية 📱")
                }
                TextButton(onClick = { showArchived = !showArchived }) {
                    Text(if (showArchived) "النشطة" else "المؤرشفة (${data.chatRooms.count { it.archived }})")
                }
            }
        }
        items(
            data.chatRooms.filter { it.archived == showArchived }
                .sortedWith(compareByDescending<ChatRoomDef> { it.pinnedRoom }
                    .thenByDescending { r0 ->
                        data.chatMsgs.lastOrNull { it.roomId == r0.id }?.createdAt ?: r0.createdAt
                    }),
            key = { it.id }
        ) { r ->
            val last = data.chatMsgs.lastOrNull { it.roomId == r.id }
            val typing = data.typingBots.any {
                it.split('|').getOrNull(1) == r.id &&
                    (it.substringAfterLast('|').toLongOrNull() ?: 0L) > System.currentTimeMillis()
            }
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
                    .clickable { selectedRoomId = r.id }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    val unread = data.chatMsgs.count {
                        it.roomId == r.id && it.fromBotId.isNotBlank() && it.createdAt > r.lastReadAt
                    }
                    Text(
                        (if (r.pinnedRoom) "📌 " else "💬 ") + r.name + "  •  محلية" +
                            (if (r.muted) "  🔇" else "") +
                            (if (unread > 0) "  •  $unread غير مقروءة 🔴" else "") +
                            (if (r.draft.isNotBlank()) "  •  ✏️ مسودة" else ""),
                        fontWeight = FontWeight.Bold, fontSize = 17.sp
                    )
                    Text(
                        "${r.mode} • ${r.memberBotIds.size} بوت • chat_id=${r.chatId}" +
                            if (typing) " • يكتب الآن…" else "",
                        fontSize = 13.sp
                    )
                    if (r.topic.isNotBlank()) Text(r.topic, fontSize = 13.sp)
                    Text(
                        r.memberBotIds.mapNotNull { data.botById(it) }
                            .joinToString(" ") { "@${it.username}" },
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
                    )
                    if (last != null) {
                        Text(
                            "${last.fromName}: ${last.text.take(110)}",
                            fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    // v3.16: تثبيت/كتم/أرشفة غرفة
                    SmallButtons(
                        (if (r.pinnedRoom) "📌 إلغاء التثبيت" else "📌 تثبيت") to {
                            update(data.copy(chatRooms = data.chatRooms.map {
                                if (it.id == r.id) it.copy(pinnedRoom = !it.pinnedRoom) else it
                            }))
                        },
                        (if (r.muted) "🔔 إلغاء الكتم" else "🔇 كتم") to {
                            update(data.copy(chatRooms = data.chatRooms.map {
                                if (it.id == r.id) it.copy(muted = !it.muted) else it
                            }))
                        },
                        (if (r.archived) "📤 إخراج من الأرشيف" else "🗄 أرشفة") to {
                            update(data.copy(chatRooms = data.chatRooms.map {
                                if (it.id == r.id) it.copy(archived = !it.archived) else it
                            }))
                        }
                    )
                }
            }
        }
    // الغرف المستضافة مدمجة في نفس التبويب
    item {
        val ctx2 = LocalContext.current
        Gap(14)
        SectionTitle("الغرف المستضافة ☁️")
        if (data.settings.hostedUrl.isBlank() || !SecureStore.hasSecret(ctx2, "hosted-admin")) {
            EmptyHint("المحرك المستضاف غير مضبوط بعد. اضبط رابطه وتوكنه مرة واحدة، وستظهر غرفه هنا تلقائيًا بجانب المحلية.")
            Button(onClick = goHosted, modifier = Modifier.fillMaxWidth()) {
                Text("ضبط المحرك المستضاف")
            }
        } else {
            HostedRoomsPanel(
                data = data, update = update,
                url = data.settings.hostedUrl,
                token = { SecureStore.secret(ctx2, "hosted-admin") },
                showNotice = showNotice,
                autoLoad = true,
                selectedRoomId = hostedRoomId,
                onSelectedRoomIdChange = { hostedRoomId = it }
            )
        }
        Gap(24)
    }
    }
    if (showLinkWizard) {
        val ctxW2 = LocalContext.current
        LinkWizardDialog(
            data = data, update = update,
            url = data.settings.hostedUrl,
            adminToken = { SecureStore.secret(ctxW2, "hosted-admin") },
            hostedRoom = null,
            showNotice = showNotice,
            onDismiss = { showLinkWizard = false },
            onDone = { }
        )
    }
    if (creating) {
        ChatRoomFormDialog(
            data = data, initial = null, presetName = templateName,
            onDismiss = { creating = false; templateName = "" },
            onSave = { saved ->
                val isNew = data.chatRooms.none { it.id == saved.id }
                val finalRoom = if (isNew) saved.copy(chatId = data.nextChatId) else saved
                update(data.copy(
                    chatRooms = if (isNew) data.chatRooms + finalRoom
                    else data.chatRooms.map { if (it.id == saved.id) finalRoom else it },
                    nextChatId = if (isNew) data.nextChatId + 1 else data.nextChatId
                ))
                creating = false
                templateName = ""
                selectedRoomId = finalRoom.id
            }
        )
    }
}

@Composable
private fun ChatRoomFormDialog(
    data: AppData,
    initial: ChatRoomDef?,
    presetName: String = "",
    onDismiss: () -> Unit,
    onSave: (ChatRoomDef) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: presetName) }
    var topic by remember { mutableStateOf(initial?.topic ?: "") }
    var mode by remember {
        mutableStateOf(
            initial?.mode ?: when (presetName) {
                "مناظرة نماذج" -> "مناظرة"
                "فريق تطوير" -> "خط إنتاج"
                "بحث ومراجعة" -> "مشرف يلخص"
                "صناعة محتوى" -> "بث ثم دمج"
                else -> "منشن فقط"
            }
        )
    }
    var members by remember { mutableStateOf(initial?.memberBotIds?.toSet() ?: emptySet()) }
    var moderator by remember { mutableStateOf(initial?.moderatorBotId ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "إنشاء غرفة شات" else "تحرير الغرفة") },
        text = {
            LazyColumn {
                item {
                    Field("اسم الغرفة", name, { name = it })
                    Field("موضوع الغرفة", topic, { topic = it }, singleLine = false, minLines = 2)
                    Text("نمط التفاعل", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    ChipRow(ROOM_MODES, mode) { mode = it }
                    Text(
                        when (mode) {
                            "منشن فقط" -> "يرد فقط من تذكره @username، وردوده قد تنادي غيره."
                            "بث ثم دمج" -> "كل النماذج التلقائية ترد على رسالتك، ثم يدمج المشرف."
                            "خط إنتاج" -> "النماذج ترد بالترتيب، كل واحد يرى ما قبله."
                            "مناظرة" -> "النماذج تتناوب الرد حتى حد الأدوار."
                            else -> "النماذج ترد، ثم المشرف يلخص ويقرر الخطوة التالية."
                        },
                        fontSize = 12.sp
                    )
                    Gap(6)
                    Text("الأعضاء من البوتات", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    if (data.bots.isEmpty()) Text("لا بوتات بعد — أنشئها من تبويب البوتات.", fontSize = 13.sp)
                }
                items(data.bots) { bot ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${bot.icon} ${bot.name} @${bot.username}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("${botKindAr(bot.kind)} • ${bot.role}", fontSize = 12.sp)
                        }
                        Switch(
                            checked = bot.id in members,
                            onCheckedChange = { on ->
                                members = if (on) members + bot.id else members - bot.id
                            }
                        )
                    }
                }
                item {
                    Gap(6)
                    Text("المشرف/الدامج (اختياري)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    ChipRow(
                        listOf("تلقائي") + data.bots.filter { it.id in members }.map { "@${it.username}" },
                        data.botById(moderator)?.let { "@${it.username}" } ?: "تلقائي"
                    ) { label ->
                        moderator = data.bots.firstOrNull { "@${it.username}" == label }?.id ?: ""
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && members.isNotEmpty(),
                onClick = {
                    onSave(
                        (initial ?: ChatRoomDef(id = newId(), chatId = 0L, name = "")).copy(
                            name = name.trim(), topic = topic.trim(),
                            memberBotIds = data.bots.filter { it.id in members }.map { it.id },
                            mode = mode, moderatorBotId = moderator
                        )
                    )
                }
            ) { Text("حفظ الغرفة") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRoomDetail(
    data: AppData,
    room: ChatRoomDef,
    update: (AppData) -> Unit,
    openAccount: (Account) -> Unit,
    showNotice: (String) -> Unit,
    go: (Screen) -> Unit = {},
    initialSearch: String = "",
    initialMsgId: String = "",
    consumeInitialMsg: () -> Unit = {},
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // v3.16: مسودة محفوظة لكل غرفة تُستعاد عند العودة
    var input by remember(room.id) { mutableStateOf(room.draft) }
    var search by remember(room.id, initialSearch) { mutableStateOf(initialSearch) }
    var searchFilter by remember { mutableStateOf("الكل") }
    var showTools by remember { mutableStateOf(false) }
    var showIntel by remember { mutableStateOf(false) }
    var showPollCreate by remember { mutableStateOf(false) }
    var editingMsg by remember { mutableStateOf<ChatMsg?>(null) }
    var prevInputBeforeEdit by remember { mutableStateOf("") }
    var visibleCount by remember(room.id) { mutableStateOf(100) }
    var myReactions by remember(room.id) { mutableStateOf<Set<String>>(emptySet()) }
    var editing by remember { mutableStateOf(false) }
    var replyTo by remember { mutableStateOf<ChatMsg?>(null) }
    var captureFor by remember { mutableStateOf<BotDef?>(null) }
    var captureText by remember { mutableStateOf("") }
    var pendingDryText by remember { mutableStateOf<String?>(null) }
    var pendingDryAtts by remember { mutableStateOf<List<RoomAttachment>>(emptyList()) }
    var pendingAtts by remember { mutableStateOf<List<RoomAttachment>>(emptyList()) }
    var attTask by remember { mutableStateOf("") }
    var showAttList by remember { mutableStateOf(false) }
    var showSearch by remember(room.id, initialSearch) { mutableStateOf(initialSearch.isNotBlank()) }
    var showRoomMenu by remember { mutableStateOf(false) }
    var actionMsg by remember { mutableStateOf<ChatMsg?>(null) }
    var translatedText by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val allMsgs = data.chatMsgs.filter { it.roomId == room.id }
    val msgs = allMsgs
        .filter { search.isBlank() || it.text.contains(search, true) || it.fromName.contains(search, true) }
        .filter {
            when (searchFilter) {
                "ملفات" -> it.attachmentName.isNotBlank()
                "روابط" -> it.text.contains("http://") || it.text.contains("https://")
                "استطلاعات" -> it.pollId.isNotBlank()
                else -> true
            }
        }
    val typingNames = data.typingBots
        .filter {
            it.split('|').getOrNull(1) == room.id &&
                (it.substringAfterLast('|').toLongOrNull() ?: 0L) > System.currentTimeMillis()
        }
        .mapNotNull { data.botById(it.substringBefore('|'))?.username }
    val pinned = data.chatMsgs.firstOrNull { it.id == room.pinnedMessageId }

    // v3.35: فتح من إشعار يمرّر لرسالته، وإلا لأول غير مقروء، وإلا لآخر رسالة.
    // lastReadAt يُلتقط قبل تعليم الغرفة مقروءة أدناه.
    val openLastReadAt = remember(room.id) { room.lastReadAt }
    var initialScrollDone by remember(room.id) { mutableStateOf(false) }
    LaunchedEffect(msgs.size) {
        if (msgs.isEmpty()) return@LaunchedEffect
        if (!initialScrollDone) {
            initialScrollDone = true
            val msgPos = msgs.indexOfFirst { it.id == initialMsgId }
            val effVisible = if (msgPos >= 0) maxOf(visibleCount, msgs.size - msgPos)
                else visibleCount
            if (effVisible > visibleCount) visibleCount = effVisible
            val shown = msgs.takeLast(effVisible)
            val firstUnread = shown.indexOfFirst {
                it.fromBotId.isNotBlank() && it.createdAt > openLastReadAt
            }
            val target = scrollTargetIndex(
                shown.map { it.id }, initialMsgId, firstUnread,
                headerOffset = if (msgs.size > effVisible) 1 else 0
            )
            if (target >= 0) listState.scrollToItem(target)
            if (initialMsgId.isNotBlank()) consumeInitialMsg()
        } else {
            listState.animateScrollToItem(msgs.lastIndex)
        }
    }
    // v3.16: فتح الغرفة يصفّر غير المقروء، والمسودة تُحفظ أثناء الكتابة
    LaunchedEffect(room.id) {
        val now = System.currentTimeMillis()
        if (room.lastReadAt < now) {
            update(data.copy(chatRooms = data.chatRooms.map {
                if (it.id == room.id) it.copy(lastReadAt = now) else it
            }))
        }
    }
    LaunchedEffect(input) {
        // v3.29: أثناء تعديل رسالة لا يُحفظ نصها كمسودة
        if (editingMsg != null) return@LaunchedEffect
        delay(600)
        val cur = Store.load(ctx)
        val curRoom = cur.chatRoomById(room.id)
        if (curRoom != null && curRoom.draft != input) {
            update(cur.copy(chatRooms = cur.chatRooms.map {
                if (it.id == room.id) it.copy(draft = input) else it
            }))
        }
    }

    fun runEngine(triggerId: String, summary: String) {
        if (data.settings.engineRequireApproval) {
            val cur = Store.load(ctx)
            update(cur.copy(pendingRuns = cur.pendingRuns + PendingRun(
                id = newId(), roomId = room.id, triggerMessageId = triggerId, summary = summary
            )))
            showNotice("التشغيل التلقائي بانتظار اعتمادك من لوحة المحرك (وضع الاعتماد مفعّل).")
        } else {
            scope.launch(Dispatchers.IO) { EngineRunner.runRoom(ctx, room.id, triggerId) }
        }
    }

    fun sendAsAbd(text: String, bypassDryRun: Boolean = false, attachments: List<RoomAttachment> = emptyList()) {
        val clean0 = text.trim()
        val triggersBots = clean0.startsWith("/all ") ||
            data.mentionedBots(room, clean0).any { it.kind in listOf("api", "webhook", "local") } ||
            (room.mode != "منشن فقط" && !clean0.startsWith("/"))
        if (!bypassDryRun && data.settings.dryRunEnabled && triggersBots && clean0.isNotBlank()) {
            pendingDryText = clean0
            pendingDryAtts = attachments
            return
        }
        val clean = text.trim()
        if (clean.isBlank()) return
        when {
            clean == "/poll" -> {
                showPollCreate = true
                input = ""
                return
            }
            clean == "/stop" -> {
                EngineControl.stopAll()
                showNotice("أُوقف كل تشغيل تلقائي فورًا.")
                input = ""
                return
            }
            clean == "/help" -> {
                showNotice("أوامر الغرفة: /all نص، /poll استطلاع، /status، /pin تثبيت، /export محضر، /stop إيقاف فوري. أو اذكر بوتًا @username.")
                input = ""
                return
            }
            clean == "/status" -> {
                showNotice(
                    "غرفة «${room.name}»: ${msgs.size} رسالة، النمط ${room.mode}، " +
                        "الأعضاء ${room.memberBotIds.mapNotNull { data.botById(it) }.joinToString(" ") { "@" + it.username }}"
                )
                input = ""
                return
            }
            clean == "/pin" -> {
                val last = msgs.lastOrNull()
                if (last != null) {
                    update(data.copy(chatRooms = data.chatRooms.map {
                        if (it.id == room.id) it.copy(pinnedMessageId = last.id) else it
                    }))
                    showNotice("ثُبتت آخر رسالة في الغرفة.")
                }
                input = ""
                return
            }
            clean == "/export" -> {
                val roomAtts = data.attachments.filter { it.roomKey == room.id }
                val md = buildString {
                    append("# محضر غرفة ${room.name}\n\nالموضوع: ${room.topic}\nالنمط: ${room.mode}\n\n")
                    if (roomAtts.isNotEmpty()) {
                        append("## ملفات الدراسة\n\n")
                        roomAtts.forEach { a ->
                            append("- 📎 «${a.fileName}» (${attachKindAr(a.kind)}، ${fmtSize(a.sizeBytes)})\n")
                            if (a.outline.isNotBlank()) append(a.outline).append("\n")
                        }
                        append("\n## المحادثة\n\n")
                    }
                    msgs.forEach {
                        append("**${it.fromName}** (${fmtDate(it.createdAt)}):\n${it.text}")
                        if (it.attachmentName.isNotBlank()) append("\n📎 مرفق: «${it.attachmentName}»")
                        append("\n\n")
                    }
                }
                shareText(ctx, "محضر غرفة ${room.name}", md)
                input = ""
                return
            }
        }
        val expanded = if (clean.startsWith("/all ")) {
            val mentions = room.memberBotIds.mapNotNull { data.botById(it) }
                .filter { it.kind != "human" }.joinToString(" ") { "@${it.username}" }
            mentions + "\n" + clean.removePrefix("/all ").trim()
        } else clean
        var base = data
        if (attachments.isNotEmpty()) {
            val saved = attachments.map { it.copy(roomKey = room.id, roomName = room.name) }
            base = base.copy(attachments =
                (base.attachments.filter { old -> saved.none { it.id == old.id } } + saved).takeLast(200))
        }
        val (d2, msg) = base.postChatMessage(
            room, null, expanded, replyToId = replyTo?.id ?: "",
            attachmentId = attachments.joinToString(",") { it.id },
            attachmentName = attachments.joinToString("، ") { it.fileName }
        )
        update(d2)
        input = ""
        replyTo = null
        runEngine(msg.id, expanded.take(120))
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // v3.29: ترويسة غرفة واحدة مدمجة كتيليجرام (لا شريط تطبيق فوقها)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            IconActionButton("→", onClick = onBack)
            HGap(8)
            AvatarCircle(room.name, 42)
            HGap(8)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    room.name, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1
                )
                Text(
                    "${room.mode} • " + room.memberBotIds.mapNotNull { data.botById(it) }
                        .joinToString(" ") { "@${it.username}" },
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1
                )
            }
            IconActionButton("⋮", onClick = { showRoomMenu = true })
        }
        if (pinned != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Text(
                    "📌 ${pinned.fromName}: ${pinned.text.take(180)}",
                    fontSize = 13.sp, modifier = Modifier.padding(10.dp)
                )
            }
        }
        if (typingNames.isNotEmpty()) {
            Text("✍️ ${typingNames.joinToString("، ") { "@$it" }} يكتب الآن…", fontSize = 13.sp)
        }
        // بوتات Muse المنتظرة ردًا يدويًا
        val museBots = room.memberBotIds.mapNotNull { data.botById(it) }.filter { it.kind == "muse" && it.enabled }
        museBots.forEach { muse ->
            val lastMention = msgs.lastOrNull {
                it.fromBotId != muse.id && it.fromBotId != "system" &&
                    it.text.lowercase().contains("@" + muse.username.lowercase())
            }
            val repliedAfter = lastMention != null && msgs.any {
                it.fromBotId == muse.id && it.createdAt > lastMention.createdAt
            }
            if (lastMention != null && !repliedAfter) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("📩 @${muse.username} بانتظار ردك من جلسة Muse", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        SmallButtons(
                            "نسخ حزمة السياق" to {
                                copyText(
                                    ctx, "context packet",
                                    "أنت @${muse.username} (${muse.role}) في غرفة «${room.name}».\n" +
                                        "الموضوع: ${room.topic}\n\nمحضر الغرفة:\n" +
                                        roomTranscript(data, room) +
                                        "\n\nرد على آخر رسالة موجهة إليك، واذكر @username من يحتاج المتابعة بعدك."
                                )
                            },
                            "فتح جلسة Muse" to {
                                data.accounts.firstOrNull { it.id == muse.accountId }
                                    ?.let { openAccount(it) }
                                    ?: showNotice("هذا البوت غير مرتبط بحساب Muse موجود.")
                            },
                            "التقاط الرد" to {
                                captureFor = muse
                                captureText = clipboardText(ctx)
                            }
                        )
                    }
                }
            }
        }
        if (showSearch) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f)) {
                    Field("🔍 بحث في الغرفة", search, { search = it })
                }
                HGap(6)
                IconActionButton("✖", onClick = { showSearch = false; search = ""; searchFilter = "الكل" })
            }
            SmallButtons(
                *listOf("الكل", "ملفات", "روابط", "استطلاعات").map { f ->
                    (if (searchFilter == f) "✅ $f" else f) to { searchFilter = f }
                }.toTypedArray()
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        ChatBackground {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()
            .padding(horizontal = 4.dp)) {
            if (msgs.isEmpty()) {
                item {
                    EmptyHint("ابدأ برسالة واذكر بوتًا مثل @username، أو /all لينادي الجميع. في أنماط البث وخط الإنتاج والمناظرة ترد النماذج التلقائية على رسالتك مباشرة.")
                }
            }
            if (msgs.size > visibleCount) {
                item {
                    OutlinedButton(
                        onClick = { visibleCount += 100 },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("⬆️ عرض رسائل أقدم (${msgs.size - visibleCount} متبقية)") }
                }
            }
            itemsIndexed(msgs.takeLast(visibleCount), key = { _, it -> it.id }) { idx, msg ->
                val shownLocal = msgs.takeLast(visibleCount)
                if (idx == 0 || fmtDayKey(shownLocal[idx - 1].createdAt) != fmtDayKey(msg.createdAt)) {
                    DateDivider(msg.createdAt)
                }
                val bot = data.botById(msg.fromBotId)
                val mine = msg.fromBotId.isBlank()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = if (mine) Arrangement.Start else Arrangement.End,
                    verticalAlignment = Alignment.Bottom
                ) {
                    if (!mine) { AvatarCircle(bot?.username ?: msg.fromName, 30); HGap(5) }
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = when {
                                mine -> MaterialTheme.colorScheme.primaryContainer
                                msg.fromBotId == "system" -> MaterialTheme.colorScheme.surfaceVariant
                                else -> MaterialTheme.colorScheme.secondaryContainer
                            }
                        ),
                        shape = bubbleShape(mine),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        modifier = Modifier.widthIn(max = 340.dp).wrapContentWidth()
                            .combinedClickable(onClick = {}, onLongClick = { actionMsg = msg })
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (!mine) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (bot != null) {
                                        ColorDot(bot.colorHex, 12)
                                        HGap(5)
                                    }
                                    Text(
                                        if (bot != null) "${bot.icon} ${bot.name} @${bot.username}"
                                        else msg.fromName,
                                        fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                        color = senderColor(bot?.username ?: msg.fromName)
                                    )
                                }
                            }
                            if (msg.replyToId.isNotBlank()) {
                                val parent = data.chatMsgs.firstOrNull { it.id == msg.replyToId }
                                if (parent != null) {
                                    Text(
                                        "↩ رد على ${parent.fromName}: ${parent.text.take(80)}",
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            if (msg.deleted) {
                                Text("🗑 حُذفت هذه الرسالة", fontSize = 13.sp)
                            } else {
                                MessageTextWithMedia(msg.text)
                            }
                            if (msg.pollId.isNotBlank()) {
                                data.polls.firstOrNull { it.id == msg.pollId }?.let { poll ->
                                    PollCard(poll) { choice ->
                                        val votes = poll.votes.toMutableList()
                                        while (votes.size < poll.options.size) votes += 0
                                        if (poll.myVote in votes.indices) {
                                            votes[poll.myVote] = (votes[poll.myVote] - 1).coerceAtLeast(0)
                                        }
                                        if (choice in votes.indices) votes[choice] += 1
                                        update(data.copy(polls = data.polls.map {
                                            if (it.id == poll.id) it.copy(votes = votes, myVote = choice) else it
                                        }))
                                    }
                                }
                            }
                            // v3.16: معاينة وسائط المرفق داخل الفقاعة
                            msg.attachmentId.split(',').map { it.trim() }
                                .mapNotNull { id -> data.attachments.firstOrNull { it.id == id } }
                                .forEach { att -> AttachmentPreview(att) }
                            if (msg.buttons.isNotEmpty()) {
                                Gap(4)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    msg.buttons.forEach { btn ->
                                        OutlinedButton(onClick = {
                                            val author = data.botById(msg.fromBotId)
                                            var d2 = data
                                            if (author != null) {
                                                d2 = d2.postCallbackUpdate(room, author.id, msg, btn.data, "عبد")
                                            }
                                            val mention = if (author != null) "@${author.username} " else ""
                                            val (d3, posted) = d2.postChatMessage(
                                                room, null,
                                                "${mention}🔘 ضغطت زر «${btn.label}» (callback: ${btn.data})",
                                                replyToId = msg.id
                                            )
                                            update(d3)
                                            if (room.mode == "منشن فقط") runEngine(posted.id, "callback ${btn.data}")
                                        }) { Text(btn.label, fontSize = 12.sp) }
                                    }
                                }
                            }
                            if (msg.attachmentName.isNotBlank()) {
                                Text("📎 مرفق: «${msg.attachmentName}»", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                SmallButtons(
                                    "🔁 إعادة دراسة" to {
                                        val atts = msg.attachmentId.split(',')
                                            .mapNotNull { id -> data.attachments.firstOrNull { it.id == id.trim() } }
                                        if (atts.isEmpty()) {
                                            showNotice("هذا المرفق حُذف من الهاتف، أرفقه من جديد لدراسته.")
                                        } else {
                                            pendingAtts = atts
                                            val first = room.memberBotIds.mapNotNull { data.botById(it) }
                                                .firstOrNull { it.kind == "api" }
                                            attTask = (if (first != null) "@${first.username} " else "") +
                                                "ادرس الملف المرفق من جديد وركّز على ما تغيّر أو ما فات الفريق."
                                        }
                                    },
                                    "🗑 حذف المرفق" to {
                                        val ids = msg.attachmentId.split(',').map { it.trim() }.toSet()
                                        data.attachments.filter { it.id in ids }
                                            .forEach { AttachmentStore.delete(ctx, it) }
                                        update(data.copy(
                                            attachments = data.attachments.filter { it.id !in ids },
                                            chatMsgs = data.chatMsgs.map {
                                                if (it.id == msg.id) it.copy(
                                                    attachmentId = "", attachmentName = "",
                                                    text = it.text + "\n[حُذف المرفق من الهاتف]"
                                                ) else it
                                            }
                                        ))
                                        showNotice("حُذف المرفق من الهاتف والمحادثة.")
                                    }
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ReactionBadge(
                                    reactions = msg.reactions,
                                    reactionActors = msg.reactionActors,
                                    myReactions = myReactions.filter { it.startsWith(msg.id + "|") }
                                        .map { it.substringAfter('|') }.toSet(),
                                    onToggle = { emoji ->
                                        val key = msg.id + "|" + emoji
                                        val add = key !in myReactions
                                        myReactions = if (add) myReactions + key else myReactions - key
                                        update(data.copy(chatMsgs = data.chatMsgs.map {
                                            if (it.id == msg.id) it.copy(
                                                reactions = toggleReaction(it.reactions, emoji, add),
                                                reactionActors = withReactionActor(it.reactionActors, emoji, "عبد", add)
                                            ) else it
                                        }))
                                    }
                                )
                                Text(
                                    fmtTime(msg.createdAt) +
                                        (if (msg.editedAt > 0) " • معدّلة" else "") +
                                        (if (msg.tokens > 0) " • ${msg.tokens} tokens" else ""),
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "⋯", fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.clickable { actionMsg = msg }
                                        .padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        // v3.29: زر النزول عائم فوق الرسائل لا يأكل مساحة منها
        if (listState.canScrollForward) {
            Box(modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)) {
                IconActionButton("⬇", onClick = {
                    scope.launch {
                        if (msgs.isNotEmpty()) listState.animateScrollToItem(msgs.lastIndex)
                    }
                })
            }
        }
        }
        actionMsg?.let { msg ->
            val mineMsg = msg.fromBotId.isBlank()
            ActionsSheetDialog(
                title = "رسالة ${msg.fromName}",
                actions = buildList {
                    REACTION_EMOJIS.forEach { emoji ->
                        add(Triple(emoji, "تفاعل $emoji") {
                            val key = msg.id + "|" + emoji
                            val add = key !in myReactions
                            myReactions = if (add) myReactions + key else myReactions - key
                            update(data.copy(chatMsgs = data.chatMsgs.map {
                                if (it.id == msg.id) it.copy(
                                    reactions = toggleReaction(it.reactions, emoji, add),
                                                reactionActors = withReactionActor(it.reactionActors, emoji, "عبد", add)
                                ) else it
                            }))
                        })
                    }
                    add(Triple("↩️", "رد") { replyTo = msg })
                    // v3.29: التعديل في أول القائمة لرسائل عبد نفسه، داخل مربع الكتابة
                    if (mineMsg && !msg.deleted) {
                        add(Triple("✏️", "تعديل") {
                            prevInputBeforeEdit = input
                            editingMsg = msg
                            replyTo = null
                            input = msg.text
                        })
                        add(Triple("🗑", "حذف") {
                            update(data.copy(chatMsgs = data.chatMsgs.map {
                                if (it.id == msg.id) it.copy(deleted = true, text = "") else it
                            }))
                        })
                    }
                    if (msg.fromBotId.isNotBlank() && msg.fromBotId != "system" && !msg.deleted) {
                        add(Triple("👍", "تقييم الرد: جيد 👍") {
                            val bot = data.botById(msg.fromBotId)
                            update(data.rateBotMessage(
                                bot, bot?.username ?: msg.fromName, room.id, room.name, msg.id, 1
                            ))
                            showNotice("سُجل تقييمك 👍 في لوحة جودة البوتات.")
                        })
                        add(Triple("👎", "تقييم الرد: ضعيف 👎") {
                            val bot = data.botById(msg.fromBotId)
                            update(data.rateBotMessage(
                                bot, bot?.username ?: msg.fromName, room.id, room.name, msg.id, -1
                            ))
                            showNotice("سُجل تقييمك 👎 في لوحة جودة البوتات.")
                        })
                    }
                    add(Triple("📌", "تثبيت") {
                        update(data.copy(chatRooms = data.chatRooms.map {
                            if (it.id == room.id) it.copy(pinnedMessageId = msg.id) else it
                        }))
                    })
                    add(Triple("📋", "نسخ") { copyText(ctx, "message", msg.text) })
                    add(Triple("🌐", "ترجمة") {
                        val bot = data.bots.firstOrNull { it.kind == "api" && it.enabled && !it.paused }
                        if (bot == null) {
                            showNotice("للترجمة تحتاج بوت API واحدًا على الأقل بمفتاحه.")
                        } else {
                            translatedText = "جارٍ الترجمة…"
                            scope.launch(Dispatchers.IO) {
                                val out = try {
                                    ProviderClient.call(
                                        ctx, bot,
                                        "أنت مترجم دقيق. ترجم النص التالي إلى العربية إن لم يكن عربيًا، وإلى الإنجليزية إن كان عربيًا. أعد الترجمة فقط دون شرح." +
                                            injectionSecurityRule(data.settings),
                                        wrapUntrusted("رسالة للترجمة", msg.text.take(4000), data.settings)
                                    ).text
                                } catch (e: Exception) { "تعذرت الترجمة: ${e.message}" }
                                withContext(Dispatchers.Main) { translatedText = out }
                            }
                        }
                    })
                    add(Triple("📤", "مشاركة") { shareText(ctx, "رسالة غرفة ${room.name}", msg.text) })
                },
                onDismiss = { actionMsg = null }
            )
        }
        translatedText?.let { txt ->
            AlertDialog(
                onDismissRequest = { translatedText = null },
                title = { Text("🌐 الترجمة") },
                text = { Text(txt) },
                confirmButton = {
                    TextButton(onClick = { copyText(ctx, "translation", txt) }) { Text("نسخ") }
                },
                dismissButton = {
                    TextButton(onClick = { translatedText = null }) { Text("إغلاق") }
                }
            )
        }
        if (editingMsg != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    "✏️ تعديل رسالة: ${editingMsg?.text?.take(60)}",
                    fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1
                )
                TextButton(onClick = {
                    editingMsg = null
                    input = prevInputBeforeEdit
                }) { Text("إلغاء") }
            }
        }
        if (replyTo != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "↩ ترد على ${replyTo?.fromName}: ${replyTo?.text?.take(60)}",
                    fontSize = 12.sp, modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { replyTo = null }) { Text("إلغاء") }
            }
        }
        // v3.16: إكمال منشن وأوامر أثناء الكتابة
        SuggestBar(
            input = input,
            usernames = room.memberBotIds.mapNotNull { data.botById(it)?.username },
            commands = ROOM_COMMANDS,
            onPick = { input = it }
        )
        // v3.29: شريط كتابة واحد مدمج كتيليجرام: أدوات، إرفاق، حقل، ميكروفون، إرسال
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.fillMaxWidth().imePadding()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 6.dp, vertical = 6.dp)
        ) {
            IconActionButton("🧰", onClick = { showTools = true }, sizeDp = 38)
            AttachFilesButton(compact = true) { uris ->
                scope.launch(Dispatchers.IO) {
                    val imported = mutableListOf<RoomAttachment>()
                    var error = ""
                    for (uri in uris) {
                        try {
                            imported += AttachmentStore.importUri(ctx, uri, room.id, room.name)
                        } catch (e: Exception) {
                            error = e.message ?: "تعذر إرفاق ملف."
                        }
                    }
                    withContext(Dispatchers.Main) {
                        if (imported.isNotEmpty()) {
                            pendingAtts = imported
                            val first = room.memberBotIds.mapNotNull { data.botById(it) }
                                .firstOrNull { it.kind == "api" }
                            attTask = input.ifBlank {
                                (if (first != null) "@${first.username} " else "") +
                                    "ادرس الملفات المرفقة يا فريق: لخّص وخطط، ثم نفّذ وراجع."
                            }
                        }
                        if (error.isNotBlank()) showNotice(error)
                    }
                }
            }
            ComposerField(
                input, { input = it },
                modifier = Modifier.weight(1f),
                placeholder = if (editingMsg != null) "عدّل رسالتك…" else "رسالة… اذكر @username"
            )
            HGap(4)
            RecordAudioButton(
                compact = true,
                onRecorded = { file ->
                    scope.launch(Dispatchers.IO) {
                        try {
                            val att = AttachmentStore.importLocalFile(
                                ctx, file, "تسجيل-صوتي.m4a", "audio/mp4", room.id, room.name)
                            withContext(Dispatchers.Main) {
                                pendingAtts = listOf(att)
                                val first = room.memberBotIds.mapNotNull { data.botById(it) }
                                    .firstOrNull { it.kind == "api" }
                                attTask = input.ifBlank {
                                    (if (first != null) "@${first.username} " else "") +
                                        "استمع لهذا التسجيل وفرّغه وادرسه يا فريق."
                                }
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                showNotice(e.message ?: "تعذر إرفاق التسجيل.")
                            }
                        }
                    }
                },
                onError = { showNotice(it) }
            )
            HGap(4)
            Box(
                modifier = Modifier.size(46.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(
                        if (input.isNotBlank()) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                    .clickable(enabled = input.isNotBlank()) {
                        val target = editingMsg
                        if (target != null) {
                            // v3.29: حفظ التعديل في مكان الرسالة مع علامة «معدّلة»
                            update(data.copy(chatMsgs = data.chatMsgs.map {
                                if (it.id == target.id) it.copy(
                                    text = input.trim(),
                                    editedAt = System.currentTimeMillis()
                                ) else it
                            }))
                            editingMsg = null
                            input = prevInputBeforeEdit
                        } else sendAsAbd(input)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(if (editingMsg != null) "✓" else "➤", fontSize = 19.sp,
                    color = if (input.isNotBlank()) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (showRoomMenu) {
        val attCount = data.attachments.count { it.roomKey == room.id || it.roomKey == "pending" }
        ActionsSheetDialog(
            title = "💬 ${room.name}",
            actions = listOf(
                Triple(
                    "📌",
                    if (room.pinnedRoom) "إلغاء تثبيت الغرفة" else "تثبيت الغرفة في القائمة الجانبية"
                ) {
                    update(data.copy(chatRooms = data.chatRooms.map {
                        if (it.id == room.id) it.copy(pinnedRoom = !it.pinnedRoom) else it
                    }))
                    showNotice(
                        if (room.pinnedRoom) "أُلغي تثبيت الغرفة."
                        else "ثُبتت الغرفة 📌 ستجدها في القائمة الجانبية لفتحها مباشرة."
                    )
                },
                Triple("📎", "ملفات الغرفة ($attCount)") { showAttList = true },
                Triple("📣", "بث للجميع /all") { input = "/all " },
                Triple("🔍", "بحث في الغرفة") { showSearch = true },
                Triple("📤", "تصدير المحضر") { sendAsAbd("/export") },
                Triple("✏️", "تحرير الغرفة") { editing = true },
                Triple("ℹ️", "موضوع الغرفة") {
                    showNotice(room.topic.ifBlank { "لا موضوع مكتوب لهذه الغرفة." })
                },
                Triple("❓", "أوامر الغرفة") { sendAsAbd("/help") },
                Triple("⏹", "إيقاف فوري لكل تشغيل") {
                    EngineControl.stopAll()
                    showNotice("أُوقف كل تشغيل تلقائي فورًا.")
                }
            ),
            onDismiss = { showRoomMenu = false }
        )
    }

    if (editing) {
        ChatRoomFormDialog(
            data = data, initial = room,
            onDismiss = { editing = false },
            onSave = { saved ->
                update(data.copy(chatRooms = data.chatRooms.map {
                    if (it.id == saved.id) saved else it
                }))
                editing = false
            }
        )
    }
    pendingDryText?.let { dryText ->
        var editedDry by remember(dryText) { mutableStateOf(dryText) }
        val mentioned = data.mentionedBots(room, editedDry)
        AlertDialog(
            onDismissRequest = { pendingDryText = null },
            title = { Text("🧪 تجربة جافة قبل التشغيل") },
            text = {
                Column {
                    DryRunPlanCard(
                        command = VoiceCommand(
                            type = "mention",
                            understood = "تشغيل سلسلة بوتات في غرفة «${room.name}»",
                            steps = listOf(
                                "إرسال رسالتك كما هي في حقل المهمة.",
                                "البوتات المناداة: " + if (mentioned.isEmpty()) "كل بوتات الغرفة بحسب النمط (${room.mode})"
                                else mentioned.joinToString("، ") { "@${it.username} (${it.model.ifBlank { "بلا نموذج ⚠️" }})" },
                                "الردود تتسلسل بالمنشن حتى حد الأدوار، وزر الإيقاف الفوري في الغرفة."
                            ),
                            task = editedDry, roomId = room.id
                        ),
                        data = data, task = editedDry, onTaskChange = { editedDry = it }
                    )
                    Text("أطفئ التجربة الجافة من فحص الجاهزية أو الإعدادات إن أردت تنفيذًا مباشرًا.", fontSize = 11.sp)
                }
            },
            confirmButton = {
                Button(
                    enabled = editedDry.isNotBlank(),
                    onClick = {
                        val atts = pendingDryAtts
                        pendingDryText = null
                        pendingDryAtts = emptyList()
                        sendAsAbd(editedDry, bypassDryRun = true, attachments = atts)
                    }
                ) { Text("تنفيذ") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDryText = null; pendingDryAtts = emptyList() }) { Text("إلغاء") }
            }
        )
    }
    if (pendingAtts.isNotEmpty()) {
        val atts = pendingAtts
        val mentioned = data.mentionedBots(room, attTask)
        val targets = if (mentioned.isNotEmpty()) mentioned
            else room.memberBotIds.mapNotNull { data.botById(it) }.filter { it.kind == "api" }
        AttachmentPreviewDialog(
            atts = atts,
            providerNames = targets.map { "${it.name} (${it.provider}/${it.model.ifBlank { "بلا نموذج" }})" },
            task = attTask,
            onTaskChange = { attTask = it },
            onConfirm = {
                pendingAtts = emptyList()
                input = ""
                sendAsAbd(attTask, attachments = atts)
            },
            onCancel = { pendingAtts = emptyList() },
            settings = data.settings
        )
    }
    if (showAttList) {
        RoomAttachmentsDialog(
            roomName = room.name,
            attachments = data.attachments.filter { it.roomKey == room.id || it.roomKey == "pending" }
                .sortedByDescending { it.createdAt },
            onRestudy = { att ->
                showAttList = false
                pendingAtts = listOf(att)
                val first = room.memberBotIds.mapNotNull { data.botById(it) }
                    .firstOrNull { it.kind == "api" }
                attTask = (if (first != null) "@${first.username} " else "") +
                    "ادرس الملف المرفق يا فريق: لخّصه وخطط، ثم نفّذ وراجع."
            },
            onDelete = { att ->
                AttachmentStore.delete(ctx, att)
                update(data.copy(attachments = data.attachments.filter { it.id != att.id }))
                showNotice("حُذف «${att.fileName}» من الهاتف.")
            },
            onExport = {
                showAttList = false
                sendAsAbd("/export")
            },
            onDismiss = { showAttList = false }
        )
    }
    // v3.16: لوحة أدوات الغرفة — كل الأدوات الضرورية دون تغطية الرسائل
    if (showTools) {
        val attCount = data.attachments.count { it.roomKey == room.id || it.roomKey == "pending" }
        ActionsSheetDialog(
            title = "🧰 أدوات غرفة ${room.name}",
            actions = listOf(
                Triple("🧠", "ذكاء الغرفة — ملخص واستخراج وذاكرة") { showIntel = true },
                Triple("📎", "ملفات الغرفة ($attCount) — إرفاق ودراسة") { showAttList = true },
                Triple("📊", "استطلاع رأي") { showPollCreate = true },
                Triple("📣", "بث للجميع /all") { input = "/all " },
                Triple("🔍", "بحث وفلاتر") { showSearch = true },
                Triple("🧩", "قوالب جاهزة وفريق") { go(Screen.READYTEMPLATES) },
                Triple("🎙", "قائد صوتي") { go(Screen.DASHBOARD) },
                Triple("✅", "فحص جاهزية المنظومة") { go(Screen.READINESS) },
                Triple("📤", "تصدير المحضر") { sendAsAbd("/export") },
                Triple("✏️", "تحرير الغرفة") { editing = true },
                Triple("⏹", "إيقاف فوري لكل تشغيل") {
                    EngineControl.stopAll()
                    showNotice("أُوقف كل تشغيل تلقائي فورًا.")
                }
            ),
            onDismiss = { showTools = false }
        )
    }
    if (showIntel) {
        RoomIntelDialog(
            data = data, update = update, roomKey = room.id, roomName = room.name,
            msgs = allMsgs.filter { !it.deleted }.map { Triple(it.id, it.fromName, it.text) },
            showNotice = showNotice, onDismiss = { showIntel = false }
        )
    }
    if (showPollCreate) {
        PollCreateDialog(
            onDismiss = { showPollCreate = false },
            onCreate = { question, options ->
                val poll = RoomPoll(
                    id = newId(), roomKey = room.id, question = question,
                    options = options, votes = List(options.size) { 0 }
                )
                val (d2, _) = data.copy(polls = data.polls + poll).postChatMessage(
                    room, null, "📊 استطلاع: $question", pollId = poll.id
                )
                update(d2)
                showPollCreate = false
            }
        )
    }
    captureFor?.let { muse ->
        AlertDialog(
            onDismissRequest = { captureFor = null },
            title = { Text("التقاط رد @${muse.username}") },
            text = {
                Column {
                    Text("الصق رد Muse هنا ليُنشر في الغرفة باسم البوت وتكمل السلسلة.", fontSize = 13.sp)
                    Field("نص الرد", captureText, { captureText = it }, singleLine = false, minLines = 4)
                    OutlinedButton(onClick = { captureText = clipboardText(ctx) }) {
                        Text("لصق من الحافظة")
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = captureText.isNotBlank(),
                    onClick = {
                        val (d2, posted) = data.postChatMessage(room, muse, captureText.trim())
                        update(d2)
                        captureFor = null
                        captureText = ""
                        runEngine(posted.id, "رد Muse @${muse.username}")
                    }
                ) { Text("نشر في الغرفة") }
            },
            dismissButton = { TextButton(onClick = { captureFor = null }) { Text("إلغاء") } }
        )
    }
}

// ---------- لوحة المحرك والمطور ----------

@Composable
internal fun EngineScreen(
    data: AppData,
    update: (AppData) -> Unit,
    showNotice: (String) -> Unit,
    goHosted: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var portText by remember { mutableStateOf(data.settings.localApiPort.toString()) }
    val todayStart = System.currentTimeMillis() - 24 * 3600 * 1000L
    val msgsToday = data.chatMsgs.count { it.createdAt >= todayStart }
    val errors = data.bots.sumOf { it.errorCount }
    val tokens = data.bots.sumOf { it.totalTokens }
    val avgLatency = data.bots.filter { it.msgCount > 0 }
        .map { it.totalLatencyMs / it.msgCount }.average().toLong()

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("لوحة محرك البوتات ⚙️")
            Text(
                "محرك عبد المستقل: بوتات وغرف شات وBot API محلي ملكك. نماذج API وWebhook تتفاعل تلقائيًا؛ Muse بيدك من جلسته.",
                fontSize = 14.sp
            )
            Gap(8)
            Row(modifier = Modifier.fillMaxWidth()) {
                StatCard("بوتات نشطة", "${data.bots.count { it.enabled }}/${data.bots.size}", Modifier.weight(1f))
                StatCard("غرف", data.chatRooms.size.toString(), Modifier.weight(1f))
                StatCard("رسائل اليوم", msgsToday.toString(), Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                StatCard("tokens كلية", tokens.toString(), Modifier.weight(1f))
                StatCard("متوسط رد ms", avgLatency.toString(), Modifier.weight(1f))
                StatCard("أخطاء", errors.toString(), Modifier.weight(1f))
            }
            Gap(8)
            Button(
                onClick = {
                    EngineControl.stopAll()
                    update(data.copy(typingBots = emptyList())
                        .logEngine("ضغط عبد زر إيقاف الكل."))
                    showNotice("أُوقف كل تشغيل تلقائي فورًا.")
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("⏹ إيقاف الكل فورًا (Kill Switch)") }
            Gap(10)
            SectionTitle("حماية الحلقات والميزانية")
            Text("حد الأدوار لكل تشغيل: ${data.settings.engineMaxTurns}", fontSize = 14.sp)
            ChipRow(listOf("3", "6", "10", "20"), data.settings.engineMaxTurns.toString()) {
                update(data.copy(settings = data.settings.copy(engineMaxTurns = it.toInt())))
            }
            Text("ميزانية tokens تقريبية لكل تشغيل: ${data.settings.engineTokenBudget}", fontSize = 14.sp)
            ChipRow(listOf("5000", "20000", "50000", "100000"), data.settings.engineTokenBudget.toString()) {
                update(data.copy(settings = data.settings.copy(engineTokenBudget = it.toInt())))
            }
            Text("تهدئة بين الردود: ${data.settings.engineCooldownSec} ثانية", fontSize = 14.sp)
            ChipRow(listOf("0", "2", "5", "10"), data.settings.engineCooldownSec.toString()) {
                update(data.copy(settings = data.settings.copy(engineCooldownSec = it.toInt())))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("اعتماد عبد قبل كل تشغيل تلقائي", modifier = Modifier.weight(1f), fontSize = 14.sp)
                Switch(
                    checked = data.settings.engineRequireApproval,
                    onCheckedChange = {
                        update(data.copy(settings = data.settings.copy(engineRequireApproval = it)))
                    }
                )
            }
            if (data.pendingRuns.isNotEmpty()) {
                Gap(6)
                Text("تشغيلات بانتظار اعتمادك", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                data.pendingRuns.forEach { pending ->
                    val room = data.chatRoomById(pending.roomId)
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("غرفة «${room?.name ?: "?"}»: ${pending.summary}", fontSize = 13.sp)
                            SmallButtons(
                                "✅ اعتماد وتشغيل" to {
                                    update(data.copy(pendingRuns = data.pendingRuns.filter { it.id != pending.id }))
                                    scope.launch(Dispatchers.IO) {
                                        EngineRunner.runRoom(ctx, pending.roomId, pending.triggerMessageId)
                                    }
                                },
                                "رفض" to {
                                    update(data.copy(pendingRuns = data.pendingRuns.filter { it.id != pending.id }))
                                }
                            )
                        }
                    }
                }
            }
            Gap(10)
            SectionTitle("Bot API المحلي للمطور")
            Text(
                "خادم Bot API داخل هاتفك ملك عبد: أي برنامج أو وكيل يدخل كبوت بتوكنه الداخلي من BotFather عبد. الربط localhost افتراضيًا؛ LAN يفتحه لأجهزة شبكتك فلا تفعّله إلا بثقة.",
                fontSize = 13.sp
            )
            Text(
                "الحالة: ${if (LocalApiState.running) "يعمل على ${LocalApiState.address} ✅" else "متوقف"}" +
                    if (LocalApiState.lastError.isNotBlank()) "\n${LocalApiState.lastError}" else "",
                fontSize = 13.sp, fontWeight = FontWeight.Bold
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f)) {
                    Field("المنفذ", portText, { portText = it.filter { c -> c.isDigit() } })
                }
                HGap(8)
                Column {
                    Text("LAN", fontSize = 12.sp)
                    Switch(
                        checked = data.settings.localApiLan,
                        onCheckedChange = {
                            update(data.copy(settings = data.settings.copy(localApiLan = it)))
                            if (it) showNotice("تحذير: LAN يعني أن أجهزة شبكتك تستطيع محاولة الاتصال. التوكن ما زال مطلوبًا، لكن أوقفه عند الانتهاء.")
                        }
                    )
                }
            }
            SmallButtons(
                "▶ تشغيل الخادم المحلي" to {
                    val port = portText.toIntOrNull()?.coerceIn(1024, 65535) ?: 8787
                    update(data.copy(settings = data.settings.copy(localApiPort = port)))
                    BotApiService.start(ctx)
                    showNotice("بدأ خادم Bot API المحلي على المنفذ $port. جرّب أمثلة curl بالأسفل من Termux.")
                },
                "⏹ إيقاف الخادم" to {
                    BotApiService.stop(ctx)
                    showNotice("أُوقف خادم Bot API المحلي.")
                },
                "☁️ المحرك المستضاف" to { goHosted() }
            )
            Gap(6)
            val exampleBot = data.bots.firstOrNull()
            val exampleRoom = data.chatRooms.firstOrNull()
            val curl = """
# من Termux على نفس الهاتف (استبدل TOKEN بتوكن بوتك الداخلي):
curl http://127.0.0.1:${data.settings.localApiPort}/botTOKEN/getMe
curl "http://127.0.0.1:${data.settings.localApiPort}/botTOKEN/getUpdates?offset=0"
curl -X POST http://127.0.0.1:${data.settings.localApiPort}/botTOKEN/sendMessage \
  -H 'Content-Type: application/json' \
  -d '{"chat_id":${exampleRoom?.chatId ?: 1001},"text":"مرحبًا من وكيل خارجي @${exampleBot?.username ?: "bot"}"}'
curl -X POST http://127.0.0.1:${data.settings.localApiPort}/botTOKEN/sendPhoto \
  -H 'Content-Type: application/json' \
  -d '{"chat_id":${exampleRoom?.chatId ?: 1001},"photo":"https://example.com/pic.webp","caption":"صورة من البوت"}'
# sendVideo/sendAudio/sendVoice/sendDocument بنفس النمط؛ الرفع وfile_id في المحرك المستضاف.
# تأكيد الاستلام: مرر offset = آخر update_id + 1 في getUpdates التالية.
            """.trimIndent()
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(curl, fontSize = 12.sp)
                    Gap(6)
                    OutlinedButton(onClick = { copyText(ctx, "curl examples", curl) }) {
                        Text("نسخ أمثلة curl/Termux")
                    }
                }
            }
            Gap(10)
            SectionTitle("سجل المحرك")
            if (data.engineLogs.isEmpty()) EmptyHint("لا أحداث بعد. أنشئ بوتات وغرفة وجرّب منشن.")
        }
        items(data.engineLogs.reversed().take(60)) { log ->
            Text(
                "${if (log.isError) "⚠️" else "•"} ${fmtDate(log.createdAt)} — ${log.text}",
                fontSize = 12.sp,
                color = if (log.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
    }
}

// ---------- المحرك المستضاف Cloudflare ----------

// ---------- لوحة الغرف المستضافة (تُستخدم في تبويب الغرف وشاشة المحرك المستضاف) ----------

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HostedRoomsPanel(
    data: AppData,
    update: (AppData) -> Unit,
    url: String,
    token: () -> String,
    showNotice: (String) -> Unit,
    autoLoad: Boolean = true,
    selectedRoomId: String? = null,
    onSelectedRoomIdChange: (String?) -> Unit = {},
    conversationOnly: Boolean = false,
    initialSearch: String = "",
    initialMsgId: String = "",
    consumeInitialMsg: () -> Unit = {},
    onRoomMissing: (String) -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rooms by remember { mutableStateOf<List<HostedRoom>>(emptyList()) }
    // v3.17: اختيار الغرفة مرفوع للأب حتى تُعرض المحادثة شاشة مستقلة كاملة
    var selectedCache by remember { mutableStateOf<HostedRoom?>(null) }
    val selectedRoom: HostedRoom? = rooms.firstOrNull { it.id == selectedRoomId }
        ?: selectedCache?.takeIf { it.id == selectedRoomId }
    fun selectRoom(room: HostedRoom?) {
        selectedCache = room
        onSelectedRoomIdChange(room?.id)
        // v3.24: فتح الغرفة يعلّمها مقروءة ويحفظ اسمها محليًا
        if (room != null) {
            val cur = Store.load(ctx)
            val pref = cur.hostedPref(room.id)
            update(cur.withHostedPref(pref.copy(
                roomName = room.name, lastReadAt = System.currentTimeMillis()
            )))
        }
    }
    var bridgeOn by remember { mutableStateOf(true) }
    val dataState = androidx.compose.runtime.rememberUpdatedState(data)
    var roomName by remember { mutableStateOf("") }
    // v3.16: رسائل مستضافة غنية بدل أسطر نصية
    // v3.20: ابدأ من النسخة المحلية فورًا حتى لا تظهر الغرفة فارغة عند العودة
    val initialCache = remember(selectedRoomId) {
        if (selectedRoomId.isNullOrBlank()) CachedHostedRoom()
        else HostedCache.load(ctx, selectedRoomId)
    }
    var messages by remember(selectedRoomId) { mutableStateOf(initialCache.messages) }
    var messagesTotal by remember(selectedRoomId) {
        mutableStateOf(maxOf(initialCache.total, initialCache.messages.size))
    }
    var messagesHasMore by remember(selectedRoomId) { mutableStateOf(false) }
    var messagesLoading by remember(selectedRoomId) { mutableStateOf(false) }
    var messagesLoaded by remember(selectedRoomId) { mutableStateOf(false) }
    var messagesError by remember(selectedRoomId) { mutableStateOf<String?>(null) }
    var pinnedId by remember(selectedRoomId) { mutableStateOf(initialCache.pinnedId) }
    var hostedSearch by remember(selectedRoomId, initialSearch) { mutableStateOf(initialSearch) }
    var hostedFilter by remember { mutableStateOf("الكل") }
    var showHostedSearch by remember(selectedRoomId, initialSearch) {
        mutableStateOf(initialSearch.isNotBlank())
    }
    var showHostedArchived by remember { mutableStateOf(false) }
    var showHostedTools by remember { mutableStateOf(false) }
    var showHostedIntel by remember { mutableStateOf(false) }
    var showHostedWizard by remember { mutableStateOf(false) }
    var showHostedPoll by remember { mutableStateOf(false) }
    var hostedReplyTo by remember { mutableStateOf<HostedMsg?>(null) }
    var hostedEditing by remember { mutableStateOf<HostedMsg?>(null) }
    var hostedPrevInput by remember { mutableStateOf("") }
    var hostedVisible by remember { mutableStateOf(100) }
    var hostedMyReactions by remember { mutableStateOf<Set<String>>(emptySet()) }
    // v3.19: فقاعات إرسال صامتة (نص، فشل؟) بدل حوار تنبيه
    var pendingSend by remember { mutableStateOf<List<Pair<String, Boolean>>>(emptyList()) }
    // v3.22: حالة الاتصال الحي بالغرفة المستضافة (مؤشر صادق في الرأس)
    var liveState by remember(selectedRoomId) { mutableStateOf(LiveState.CONNECTING) }
    var input by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadedOnce by remember { mutableStateOf(false) }
    var pendingHostedAtts by remember { mutableStateOf<List<RoomAttachment>>(emptyList()) }
    var hostedAttTask by remember { mutableStateOf("") }
    var showHostedAttList by remember { mutableStateOf(false) }
    var showHostedMenu by remember { mutableStateOf(false) }
    var hostedActionMsg by remember { mutableStateOf<HostedMsg?>(null) }
    var hostedTranslatedText by remember { mutableStateOf<String?>(null) }
    val hostedListState = rememberLazyListState()

    BackHandler(enabled = selectedRoom != null) {
        // v3.20: لا نمسح الرسائل عند الرجوع؛ الكاش المحلي يبقيها للعودة
        selectRoom(null)
    }

    // v3.35: الغرفة المستضافة المفتوحة لا يصلها إشعار وهي أمام عبد،
    // وفتحها يلغي إشعارها. (قائمة الغرف المدمجة selectedRoomId فيها فارغ.)
    LaunchedEffect(selectedRoomId) {
        val rid = selectedRoomId
        if (!rid.isNullOrBlank()) {
            OpenConversation.set(NotifKind.HOSTED, rid)
            clearConversationNotif(ctx, NotifKind.HOSTED, rid)
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            if (OpenConversation.kind == NotifKind.HOSTED.name &&
                OpenConversation.id == selectedRoomId
            ) OpenConversation.set(null, null)
        }
    }
    // v3.35: غرفة إشعار ثبت غيابها بعد جلب ناجح للقائمة = محذوفة؛
    // لا نحكم عند فشل الجلب أو الإيقاف حتى لا نطرد عبد من غرفة حية.
    LaunchedEffect(loadedOnce, rooms, selectedRoomId, loadError) {
        val rid = selectedRoomId
        if (conversationOnly && loadedOnce && loadError == null &&
            !rid.isNullOrBlank() && rooms.none { it.id == rid }
        ) {
            onRoomMissing(dataState.value.hostedPref(rid).roomName)
        }
    }

    fun refreshRooms() {
        if (url.isBlank()) return
        // v3.32: المنظومة موقوفة — ما في جلب من المحرك؛ الكاش المحلي يبقى
        if (EnginePauseStore.hubPaused) {
            loading = false
            loadError = "⏸️ المحرك موقوف مؤقتاً عن المنظومة — المحلي شغال، " +
                "والغرف المستضافة تُسحب عند الاستئناف من الشريط أعلى التطبيق."
            return
        }
        loading = true
        scope.launch(Dispatchers.IO) {
            try {
                val list = HostedClient.listRooms(url, token())
                // v3.24: أسماء الغرف في التفضيلات المحلية دون مسح كتم/أرشفة/قراءة
                val cur = Store.load(ctx)
                val named = list.fold(cur) { acc, room ->
                    val pref = acc.hostedPref(room.id)
                    if (pref.roomName == room.name) acc
                    else acc.withHostedPref(pref.copy(roomName = room.name))
                }
                if (named != cur) Store.save(ctx, named)
                withContext(Dispatchers.Main) {
                    rooms = list; loading = false; loadError = null; loadedOnce = true
                    if (named != cur) update(named)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    loading = false; loadedOnce = true
                    loadError = if (isQuotaError(e)) QUOTA_MSG_AR
                        else "تعذر جلب الغرف المستضافة: ${e.message}"
                }
            }
        }
    }

    fun mergeHosted(incoming: List<HostedMsg>): List<HostedMsg> =
        (messages + incoming).associateBy { it.id }.values
            .sortedWith(compareBy<HostedMsg> { it.created }.thenBy { it.id })

    // v3.22: رسالة عبد المعلقة تُؤكد عند وصول نسختها من الخادم (حيًا أو بالجلب)
    fun confirmPending(incoming: List<HostedMsg>) {
        if (pendingSend.isEmpty()) return
        var rest = pendingSend
        for (m in incoming) {
            if (m.fromBotId.isBlank() && m.fromName == "عبد") {
                val i = rest.indexOfFirst { it.first == m.text && !it.second }
                if (i >= 0) rest = rest.filterIndexed { idx, _ -> idx != i }
            }
        }
        if (rest !== pendingSend) pendingSend = rest
    }

    fun refreshMessages() {
        val room = selectedRoom ?: return
        if (messagesLoading) return
        // v3.32: موقوف — أعرض المحلي المحفوظ بلا فحص محرك
        if (EnginePauseStore.hubPaused) {
            messagesLoading = false
            messagesError = "⏸️ المحرك موقوف مؤقتاً عن المنظومة — أعرض النسخة " +
                "المحلية المحفوظة، والمحفوظ على المحرك يوصل عند الاستئناف."
            return
        }
        messagesLoading = true
        scope.launch(Dispatchers.IO) {
            try {
                val page = HostedClient.messagesPage(url, token(), room.id, limit = 100)
                // v3.26: التثبيت يُجلب أول مرة فقط لا مع كل تحديث
                val pin = if (messagesLoaded) pinnedId else try {
                    HostedClient.pinnedMessage(url, token(), room.id)
                } catch (e: Exception) { pinnedId }
                withContext(Dispatchers.Main) {
                    // نتيجة فارغة من الخادم لا تمسح كاشًا غير فارغ (حماية من رد مقطوع/عابر)
                    if (page.messages.isNotEmpty() || messages.isEmpty()) {
                        messages = mergeHosted(page.messages)
                        confirmPending(page.messages)
                    }
                    messagesTotal = maxOf(page.total, messages.size)
                    messagesHasMore = page.hasMore || page.total > messages.size
                    pinnedId = pin; messagesLoaded = true; messagesError = null
                    messagesLoading = false
                    HostedCache.save(ctx, room.id, messages, messagesTotal, pinnedId)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    messagesLoading = false; messagesLoaded = true
                    messagesError = "تعذر تحديث الرسائل: " + diagnoseLinkError(e) +
                        if (messages.isNotEmpty()) " — أعرض النسخة المحلية المحفوظة." else ""
                }
            }
        }
    }

    // v3.22: حدث حي من المحرك يحدّث الرسائل والكاش والعدّاد دون زر تحديث
    fun applyLiveEvent(ev: LiveEvent) {
        val room = selectedRoom ?: return
        when (ev) {
            is LiveEvent.NewMessage -> {
                if (messages.none { it.id == ev.msg.id }) {
                    messages = mergeHosted(listOf(ev.msg))
                    messagesTotal = maxOf(messagesTotal + 1, messages.size)
                }
                confirmPending(listOf(ev.msg))
            }
            is LiveEvent.React -> messages = messages.map {
                if (it.id == ev.messageId) it.copy(
                    reactions = ev.reactions, reactionActors = ev.actors
                ) else it
            }
            is LiveEvent.Edit -> messages = messages.map {
                if (it.id == ev.messageId) it.copy(text = ev.text, edited = ev.edited) else it
            }
            is LiveEvent.Delete -> messages = messages.map {
                if (it.id == ev.messageId) it.copy(deleted = true, text = "") else it
            }
            is LiveEvent.Pin -> pinnedId = ev.pinnedId
        }
        messagesLoaded = true; messagesError = null
        HostedCache.save(ctx, room.id, messages, messagesTotal, pinnedId)
    }

    fun loadOlderHosted() {
        val room = selectedRoom ?: return
        val oldest = messages.firstOrNull() ?: return
        if (messagesLoading) return
        messagesLoading = true
        scope.launch(Dispatchers.IO) {
            try {
                val page = HostedClient.messagesPage(
                    url, token(), room.id, limit = 100,
                    before = oldest.created, beforeId = oldest.id
                )
                withContext(Dispatchers.Main) {
                    messages = mergeHosted(page.messages)
                    messagesTotal = maxOf(page.total, messages.size)
                    messagesHasMore = page.hasMore
                    messagesLoading = false; messagesError = null
                    HostedCache.save(ctx, room.id, messages, messagesTotal, pinnedId)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    messagesLoading = false
                    messagesError = "تعذر جلب الرسائل الأقدم: " + diagnoseLinkError(e)
                }
            }
        }
    }

    fun runAsync(block: () -> String, after: () -> Unit = {}) {
        loading = true
        scope.launch(Dispatchers.IO) {
            val result = try { block() } catch (e: Exception) { "خطأ: ${e.message}" }
            withContext(Dispatchers.Main) {
                loading = false
                if (result.isNotBlank()) showNotice(result)
                after()
            }
        }
    }


    fun sendHostedSilent(text: String, replyId: String) {
        val room = selectedRoom ?: return
        pendingSend = pendingSend + (text to false)
        scope.launch(Dispatchers.IO) {
            val ok = try {
                HostedClient.sendReply(url, token(), room.id, text, replyId); true
            } catch (e: Exception) { false }
            withContext(Dispatchers.Main) {
                if (!ok) {
                    pendingSend = pendingSend.map {
                        if (it.first == text && !it.second) text to true else it
                    }
                }
                // عند النجاح تبقى الفقاعة حتى يؤكدها صدى الخادم حيًا أو بالجلب الفوري
                if (ok) refreshMessages()
            }
        }
    }

    // v3.17: الجسر يعيش في BridgeEngine خارج الواجهة ليستمر في الخلفية
    LaunchedEffect(bridgeOn) {
        if (bridgeOn) BridgeEngine.start(ctx)
    }

    LaunchedEffect(url) { if (autoLoad) refreshRooms() }
    // v3.20 إصلاح جذري: في الشاشة المستقلة تصل قائمة الغرف بعد أول تركيب،
    // فكان طلب الرسائل يبدأ وselectedRoom فارغ ثم لا يُعاد أبدًا فتظهر 0 رسالة.
    LaunchedEffect(selectedRoom?.id) {
        if (selectedRoom != null) refreshMessages()
    }
    // v3.22: اتصال حي WebSocket أثناء فتح الغرفة فقط، إعادة اتصال بتراجع
    // تدريجي، واستطلاع احتياطي قصير عند تعذره — الرسائل تصل وحدها بلا زر.
    // v3.32: الإيقاف يقطع الاتصال الحي والاستطلاع فورًا، والاستئناف يعيدهما
    LaunchedEffect(selectedRoom?.id, url, EnginePauseStore.hubPaused) {
        val room = selectedRoom ?: return@LaunchedEffect
        if (url.isBlank()) return@LaunchedEffect
        if (EnginePauseStore.hubPaused) {
            liveState = LiveState.PAUSED
            return@LaunchedEffect
        }
        var backoffMs = if (dataState.value.settings.lowDataMode) 15000L else 5000L
        while (true) {
            val conn = LiveRoomConnection(url, token(), room.id,
                onEvent = { ev -> scope.launch(Dispatchers.Main) { applyLiveEvent(ev) } },
                onState = { st -> scope.launch(Dispatchers.Main) { liveState = st } })
            conn.connect()
            // انتظر حتى ينقطع الاتصال أو تُغادر الغرفة (إلغاء التأثير يغلقه)
            try {
                while (true) {
                    delay(if (dataState.value.settings.lowDataMode) 10000 else 4000)
                    if (liveState == LiveState.LIVE) {
                        backoffMs = if (dataState.value.settings.lowDataMode) 15000L else 5000L
                    } else if ((messagesError ?: "").contains("حصة قراءة الصفوف")) {
                        // v3.26: حصة مستنفدة — لا استطلاع عدواني، انتظر دقيقة
                        delay(60000)
                    } else {
                        // لا اتصال حي: استطلاع احتياطي متراجع حتى يعود
                        refreshMessages()
                        delay(backoffMs)
                        backoffMs = minOf(backoffMs * 2,
                            if (dataState.value.settings.lowDataMode) 180000L else 120000L)
                        break
                    }
                }
            } finally {
                conn.close()
            }
        }
    }
    // v3.22: جلب فوري عند عودة التطبيق للمقدمة والغرفة مفتوحة
    val lifecycleOwner = androidx.compose.runtime.remember(ctx) {
        ctx as? androidx.activity.ComponentActivity
    }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, selectedRoom?.id) {
        val activity = lifecycleOwner
        if (activity == null || selectedRoom == null) {
            onDispose { }
        } else {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refreshMessages()
            }
            activity.lifecycle.addObserver(observer)
            onDispose { activity.lifecycle.removeObserver(observer) }
        }
    }
    // v3.35: فتح من إشعار يمرّر لرسالته متى وصلت (كاشًا أو جلبًا)،
    // وإلا لأول غير مقروء، وإلا لآخر رسالة؛ وبعدها الرسائل الجديدة لآخرها.
    val openHostedLastReadAt = remember(selectedRoomId) {
        selectedRoomId?.let { dataState.value.hostedPref(it).lastReadAt } ?: 0L
    }
    var hostedInitialScrollDone by remember(selectedRoomId) { mutableStateOf(false) }
    LaunchedEffect(messages.size, messagesLoaded) {
        if (messages.isEmpty()) return@LaunchedEffect
        if (!hostedInitialScrollDone) {
            val found = initialMsgId.isBlank() || messages.any { it.id == initialMsgId }
            if (!found && !messagesLoaded) return@LaunchedEffect // ننتظر الجلب
            hostedInitialScrollDone = true
            val firstUnread = messages.indexOfFirst {
                it.fromBotId.isNotBlank() && !it.deleted && it.created > openHostedLastReadAt
            }
            val headerOffset = (if (messagesHasMore && hostedSearch.isBlank()) 1 else 0) +
                (if (messagesError != null) 1 else 0)
            val target = scrollTargetIndex(
                messages.map { it.id }, initialMsgId, firstUnread, headerOffset
            )
            if (target >= 0) hostedListState.scrollToItem(target)
            if (initialMsgId.isNotBlank()) consumeInitialMsg()
        } else {
            hostedListState.animateScrollToItem(messages.lastIndex)
        }
    }
    // v3.16: مسودة كل غرفة مستضافة محفوظة محليًا
    LaunchedEffect(selectedRoom?.id) {
        val rid = selectedRoom?.id
        input = if (rid == null) "" else
            dataState.value.hostedDrafts.firstOrNull { it.roomKey == rid }?.text ?: ""
        hostedVisible = 100
        hostedReplyTo = null
    }
    LaunchedEffect(input, selectedRoom?.id) {
        val rid = selectedRoom?.id ?: return@LaunchedEffect
        // v3.29: أثناء تعديل رسالة لا يُحفظ نصها كمسودة
        if (hostedEditing != null) return@LaunchedEffect
        delay(600)
        val cur = dataState.value
        val existing = cur.hostedDrafts.firstOrNull { it.roomKey == rid }?.text ?: ""
        if (existing != input) {
            update(cur.copy(hostedDrafts =
                cur.hostedDrafts.filter { it.roomKey != rid } +
                    if (input.isBlank()) emptyList() else listOf(RoomDraft(rid, input))
            ))
        }
    }

    Column(modifier = if (conversationOnly) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
        if (!conversationOnly) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.weight(1f)) {
                Field("اسم غرفة مستضافة جديدة", roomName, { roomName = it })
            }
            HGap(8)
            Button(
                enabled = roomName.isNotBlank() && !loading,
                onClick = {
                    runAsync({
                        val created = HostedClient.createRoom(url, token(), roomName.trim(), "")
                        selectRoom(created)
                        "أُنشئت غرفة «${created.name}» على المستضاف ✅"
                    }, after = { roomName = ""; refreshRooms(); refreshMessages() })
                }
            ) { Text("إنشاء") }
        }
        SmallButtons("🔄 تحديث الغرف المستضافة" to { refreshRooms() })
        if (loading) Text("جارٍ جلب الغرف المستضافة…", fontSize = 13.sp)
        if (loadError != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(loadError ?: "", fontSize = 14.sp)
                    if (!(loadError ?: "").contains("حصة قراءة الصفوف")) {
                        Text("غرفك المحلية تعمل كالمعتاد؛ تحقق من الرابط والتوكن في «المزيد ← المحرك المستضاف» ثم أعد المحاولة.", fontSize = 13.sp)
                    }
                    Gap(6)
                    OutlinedButton(onClick = { refreshRooms() }) { Text("إعادة المحاولة") }
                }
            }
        } else if (loadedOnce && rooms.isEmpty() && !loading) {
            EmptyHint("لا غرف مستضافة بعد. أنشئ أول غرفة من الحقل أعلاه.")
        }
        // v3.24: غير مقروء وكتم وأرشفة وتثبيت للغرف المستضافة أيضًا
        val archivedCount = rooms.count { data.hostedPref(it.id).archived }
        if (archivedCount > 0) {
            TextButton(onClick = { showHostedArchived = !showHostedArchived }) {
                Text(if (showHostedArchived) "النشطة" else "المؤرشفة ($archivedCount)")
            }
        }
        rooms.filter { data.hostedPref(it.id).archived == showHostedArchived }
            .sortedByDescending { data.hostedPref(it.id).pinned }
            .forEach { room ->
            val pref = data.hostedPref(room.id)
            val unread = hostedUnread(ctx, data, room.id)
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .clickable {
                        selectRoom(room)
                        refreshMessages()
                    },
                colors = CardDefaults.cardColors(
                    containerColor = if (selectedRoom?.id == room.id)
                        MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        (if (pref.pinned) "📌 " else "☁️ ") + room.name +
                            (if (pref.muted) "  🔇" else "") +
                            (if (unread > 0) "  •  $unread غير مقروءة 🔴" else ""),
                        fontWeight = FontWeight.Bold, fontSize = 16.sp
                    )
                    Text("مستضافة على Cloudflare • اضغط لفتح المحادثة", fontSize = 13.sp)
                    SmallButtons(
                        (if (pref.pinned) "📌 إلغاء التثبيت" else "📌 تثبيت") to {
                            update(data.withHostedPref(pref.copy(
                                roomName = room.name, pinned = !pref.pinned)))
                        },
                        (if (pref.muted) "🔔 إلغاء الكتم" else "🔇 كتم") to {
                            update(data.withHostedPref(pref.copy(
                                roomName = room.name, muted = !pref.muted)))
                        },
                        (if (pref.archived) "📤 إخراج من الأرشيف" else "🗄 أرشفة") to {
                            update(data.withHostedPref(pref.copy(
                                roomName = room.name, archived = !pref.archived)))
                        },
                        "✅ قرأتها" to {
                            update(data.withHostedPref(pref.copy(
                                roomName = room.name,
                                lastReadAt = System.currentTimeMillis())))
                        }
                    )
                }
            }
        }
        }
        selectedRoom?.let { room ->
            // v3.29: ترويسة غرفة واحدة مدمجة كتيليجرام
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                IconActionButton("→", onClick = { selectRoom(null) }) // v3.20: الرسائل تبقى في الكاش
                HGap(8)
                AvatarCircle(room.name, 42)
                HGap(8)
                Column(modifier = Modifier.weight(1f)) {
                    Text(room.name, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
                    Text(
                        "غرفة مستضافة • ${room.memberBotIds.size} بوت عضو • ${maxOf(messagesTotal, messages.size)} رسالة" +
                            when (liveState) {
                                LiveState.LIVE -> " • 🟢 متصل مباشرة"
                                LiveState.CONNECTING -> " • 🟡 جارٍ الاتصال…"
                                LiveState.POLLING -> " • ⚪ تحديث دوري"
                                LiveState.PAUSED -> " • ⏸️ المحرك موقوف مؤقتاً"
                            } +
                            if (BridgeEngine.busy != null) " • 🤖 $BridgeEngine.busy يكتب الآن…" else "",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary, maxLines = 1
                    )
                }
                IconActionButton("⋮", onClick = { showHostedMenu = true })
            }
            if (showHostedMenu) {
                val attCount = data.attachments.count {
                    it.roomKey == "hosted:" + room.id || it.roomKey == "pending"
                }
                ActionsSheetDialog(
                    title = "☁️ ${room.name}",
                    actions = listOf(
                        Triple(
                            "📌",
                            if (data.hostedPref(room.id).pinned) "إلغاء تثبيت الغرفة"
                            else "تثبيت الغرفة في القائمة الجانبية"
                        ) {
                            val pref = data.hostedPref(room.id)
                            update(data.withHostedPref(pref.copy(
                                roomName = room.name, pinned = !pref.pinned)))
                            showNotice(
                                if (pref.pinned) "أُلغي تثبيت الغرفة."
                                else "ثُبتت الغرفة 📌 ستجدها في القائمة الجانبية لفتحها مباشرة."
                            )
                        },
                        Triple("🧠", "ذكاء الغرفة — ملخص واستخراج وذاكرة") { showHostedIntel = true },
                    Triple("🔗", "اربط بوتًا الآن — معالج بضغطة") { showHostedWizard = true },
                        Triple("🧰", "لوحة أدوات الغرفة") { showHostedTools = true },
                        Triple("📎", "ملفات الغرفة ($attCount)") { showHostedAttList = true },
                        Triple("🔍", "بحث وفلاتر") { showHostedSearch = true },
                        Triple("📊", "استطلاع رأي") { showHostedPoll = true },
                        Triple("🔄", "تحديث الرسائل") { refreshMessages() },
                        Triple("📤", "تصدير محضر الدراسة") { showHostedAttList = true },
                        Triple("⏹", "إيقاف فوري لكل تشغيل") {
                            EngineControl.stopAll()
                            showNotice("أُوقف كل تشغيل تلقائي فورًا.")
                        }
                    ),
                    onDismiss = { showHostedMenu = false }
                )
            }
            val pinnedMsg = messages.firstOrNull { it.id == pinnedId }
            if (pinnedMsg != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    ),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Text(
                        "📌 ${pinnedMsg.fromName}: ${pinnedMsg.text.take(180)}",
                        fontSize = 13.sp, modifier = Modifier.padding(10.dp)
                    )
                }
            }
            if (showHostedSearch) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        Field("🔍 بحث في الغرفة", hostedSearch, { hostedSearch = it })
                    }
                    HGap(6)
                    IconActionButton("✖", onClick = {
                        showHostedSearch = false; hostedSearch = ""; hostedFilter = "الكل"
                    })
                }
                SmallButtons(
                    *listOf("الكل", "ملفات", "روابط", "استطلاعات").map { f ->
                        (if (hostedFilter == f) "✅ $f" else f) to { hostedFilter = f }
                    }.toTypedArray()
                )
            }
            val shownMsgs = messages
                .filter {
                    hostedSearch.isBlank() || it.text.contains(hostedSearch, true) ||
                        it.fromName.contains(hostedSearch, true)
                }
                .filter {
                    when (hostedFilter) {
                        "ملفات" -> it.text.contains("[مرفق #")
                        "روابط" -> it.text.contains("http://") || it.text.contains("https://")
                        "استطلاعات" -> it.text.contains("📊 استطلاع")
                        else -> true
                    }
                }
            if (messagesError != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(messagesError ?: "", fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { refreshMessages() }) { Text("إعادة المحاولة") }
                    }
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            ChatBackground {
            LazyColumn(state = hostedListState, modifier = Modifier.fillMaxSize()
                .padding(horizontal = 4.dp)) {
            if (shownMsgs.isEmpty()) {
                item {
                    EmptyHint(
                        when {
                            messagesLoading || !messagesLoaded -> "جارٍ جلب رسائل الغرفة…"
                            messagesError != null -> "تعذر جلب الرسائل. اضغط إعادة المحاولة أعلاه."
                            else -> "لا رسائل بعد في هذه الغرفة المستضافة."
                        }
                    )
                }
            }
            if (messagesHasMore && hostedSearch.isBlank()) {
                item {
                    OutlinedButton(
                        onClick = { loadOlderHosted() },
                        enabled = !messagesLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (messagesLoading) "جارٍ جلب الأقدم…"
                            else "⬆️ جلب رسائل أقدم (${maxOf(messagesTotal - messages.size, 0)} متبقية)"
                        )
                    }
                }
            }
            itemsIndexed(shownMsgs, key = { _, it -> it.id }) { idx, msg ->
                val shownHosted = shownMsgs
                if (idx == 0 || fmtDayKey(shownHosted[idx - 1].created) != fmtDayKey(msg.created)) {
                    DateDivider(msg.created)
                }
                val mine = msg.fromBotId.isBlank()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = if (mine) Arrangement.Start else Arrangement.End,
                    verticalAlignment = Alignment.Bottom
                ) {
                    if (!mine) {
                        AvatarCircle(msg.fromUsername.ifBlank { msg.fromName }, 30); HGap(5)
                    }
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (mine) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.secondaryContainer
                        ),
                        shape = bubbleShape(mine),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        modifier = Modifier.widthIn(max = 340.dp).wrapContentWidth()
                            .combinedClickable(onClick = {}, onLongClick = { hostedActionMsg = msg })
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (!mine) {
                                Text(
                                    msg.fromName +
                                        if (msg.fromUsername.isNotBlank()) " @${msg.fromUsername}" else "",
                                    fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                    color = senderColor(msg.fromUsername.ifBlank { msg.fromName })
                                )
                            }
                            if (msg.replyTo.isNotBlank()) {
                                val parent = messages.firstOrNull { it.id == msg.replyTo }
                                if (parent != null) {
                                    Text(
                                        "↩ رد على ${parent.fromName}: ${parent.text.take(80)}",
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            if (msg.deleted) Text("🗑 حُذفت هذه الرسالة", fontSize = 13.sp)
                            else MessageTextWithMedia(msg.text)
                            // معاينة مرفقات الدراسة المرفقة بهذه الرسالة
                            Regex("\\[مرفق #([^\\] ]+)").findAll(msg.text)
                                .map { it.groupValues[1] }
                                .mapNotNull { id -> data.attachments.firstOrNull { it.id == id } }
                                .forEach { att -> AttachmentPreview(att) }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ReactionBadge(
                                    reactions = msg.reactions,
                                    reactionActors = msg.reactionActors,
                                    myReactions = hostedMyReactions
                                        .filter { it.startsWith(msg.id + "|") }
                                        .map { it.substringAfter('|') }.toSet(),
                                    onToggle = { emoji ->
                                        val key = msg.id + "|" + emoji
                                        val add = key !in hostedMyReactions
                                        hostedMyReactions =
                                            if (add) hostedMyReactions + key else hostedMyReactions - key
                                        messages = messages.map {
                                            if (it.id == msg.id) it.copy(
                                                reactions = toggleReaction(it.reactions, emoji, add),
                                                reactionActors = withReactionActor(it.reactionActors, emoji, "عبد", add)
                                            ) else it
                                        }
                                        scope.launch(Dispatchers.IO) {
                                            try {
                                                HostedClient.reactMessage(
                                                    url, token(), room.id, msg.id, emoji, !add
                                                )
                                            } catch (e: Exception) {
                                                withContext(Dispatchers.Main) {
                                                    showNotice(diagnoseLinkError(e))
                                                    refreshMessages()
                                                }
                                            }
                                        }
                                    }
                                )
                                Text(
                                    fmtTime(msg.created) + if (msg.edited > 0) " • معدّلة" else "",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "⋯", fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.clickable { hostedActionMsg = msg }
                                        .padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
            items(pendingSend) { (pendingText, failed) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.Start
                ) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        ),
                        shape = bubbleShape(true),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        modifier = Modifier.widthIn(max = 340.dp).wrapContentWidth()
                            .clickable(enabled = failed) {
                                pendingSend = pendingSend - (pendingText to true)
                                sendHostedSilent(pendingText, "")
                            }
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Text(pendingText, fontSize = 14.sp)
                            Text(
                                if (failed) "⚠️ فشل الإرسال — اضغط لإعادة المحاولة"
                                else "🕐 جارٍ الإرسال…",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            }
            }
            // v3.29: زر النزول عائم فوق الرسائل لا يأكل مساحة منها
            if (hostedListState.canScrollForward) {
                Box(modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)) {
                    IconActionButton("⬇", onClick = {
                        scope.launch {
                            if (messages.isNotEmpty()) hostedListState.animateScrollToItem(messages.lastIndex)
                        }
                    })
                }
            }
            }
            Gap(6)
            if (hostedEditing != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        "✏️ تعديل رسالة: ${hostedEditing?.text?.take(60)}",
                        fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1
                    )
                    TextButton(onClick = {
                        hostedEditing = null
                        input = hostedPrevInput
                    }) { Text("إلغاء") }
                }
            }
            if (hostedReplyTo != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "↩ ترد على ${hostedReplyTo?.fromName}: ${hostedReplyTo?.text?.take(60)}",
                        fontSize = 12.sp, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { hostedReplyTo = null }) { Text("إلغاء") }
                }
            }
            SuggestBar(
                input = input,
                usernames = data.hostedLinks.map { it.username },
                commands = ROOM_COMMANDS,
                onPick = { input = it }
            )
            // v3.29: شريط كتابة واحد مدمج كتيليجرام
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.fillMaxWidth().imePadding()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 6.dp, vertical = 6.dp)
            ) {
                IconActionButton("🧰", onClick = { showHostedTools = true }, sizeDp = 38)
                AttachFilesButton(compact = true) { uris ->
                    scope.launch(Dispatchers.IO) {
                        val imported = mutableListOf<RoomAttachment>()
                        var error = ""
                        for (uri in uris) {
                            try {
                                imported += AttachmentStore.importUri(
                                    ctx, uri, "hosted:" + room.id, room.name)
                            } catch (e: Exception) {
                                error = e.message ?: "تعذر إرفاق ملف."
                            }
                        }
                        withContext(Dispatchers.Main) {
                            if (imported.isNotEmpty()) {
                                pendingHostedAtts = imported
                                val first = data.hostedLinks.firstOrNull()
                                hostedAttTask = input.ifBlank {
                                    (if (first != null) "@${first.username} " else "") +
                                        "ادرس الملفات المرفقة يا فريق: لخّص وخطط، ثم نفّذ وراجع."
                                }
                            }
                            if (error.isNotBlank()) showNotice(error)
                        }
                    }
                }
                ComposerField(
                    input, { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = if (hostedEditing != null) "عدّل رسالتك…"
                    else "رسالة… اذكر @username"
                )
                HGap(4)
                RecordAudioButton(
                    compact = true,
                    onRecorded = { file ->
                        scope.launch(Dispatchers.IO) {
                            try {
                                val att = AttachmentStore.importLocalFile(
                                    ctx, file, "تسجيل-صوتي.m4a", "audio/mp4",
                                    "hosted:" + room.id, room.name)
                                withContext(Dispatchers.Main) {
                                    pendingHostedAtts = listOf(att)
                                    val first = data.hostedLinks.firstOrNull()
                                    hostedAttTask = input.ifBlank {
                                        (if (first != null) "@${first.username} " else "") +
                                            "استمع لهذا التسجيل وفرّغه وادرسه يا فريق."
                                    }
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) {
                                    showNotice(e.message ?: "تعذر إرفاق التسجيل.")
                                }
                            }
                        }
                    },
                    onError = { showNotice(it) }
                )
                HGap(4)
                Button(
                    shape = androidx.compose.foundation.shape.CircleShape,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    modifier = Modifier.size(46.dp),
                    enabled = input.isNotBlank() && !loading,
                    onClick = {
                        val raw = input.trim()
                        val editTarget = hostedEditing
                        if (editTarget != null) {
                            // v3.29: حفظ التعديل على الخادم وتحديث الفقاعة فورًا
                            val newText = raw
                            hostedEditing = null
                            input = hostedPrevInput
                            messages = messages.map {
                                if (it.id == editTarget.id) it.copy(
                                    text = newText,
                                    edited = System.currentTimeMillis()
                                ) else it
                            }
                            HostedCache.save(ctx, room.id, messages, messagesTotal, pinnedId)
                            scope.launch(Dispatchers.IO) {
                                try {
                                    HostedClient.editMessage(url, token(), room.id, editTarget.id, newText)
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        showNotice("تعذر حفظ التعديل: " + diagnoseLinkError(e))
                                        refreshMessages()
                                    }
                                }
                            }
                        } else if (raw == "/poll") {
                            input = ""; showHostedPoll = true
                        } else if (raw == "/stop") {
                            input = ""; EngineControl.stopAll(); bridgeOn = false
                            showNotice("أُوقف الجسر وكل تشغيل فورًا.")
                        } else {
                            val text = if (raw.startsWith("/all ")) {
                                data.hostedLinks.joinToString(" ") { "@${it.username}" } +
                                    "\n" + raw.removePrefix("/all ").trim()
                            } else raw
                            val replyId = hostedReplyTo?.id ?: ""
                            input = ""; hostedReplyTo = null
                            sendHostedSilent(text, replyId)
                        }
                    }
                ) { Text(if (hostedEditing != null) "✓" else "➤", fontSize = 19.sp) }
            }
        }
        // v3.16: لوحة أدوات ومعالج ربط واستطلاع وتعديل للغرفة المستضافة
        if (showHostedTools) {
            val room = selectedRoom
            val attCount = if (room == null) 0 else data.attachments.count {
                it.roomKey == "hosted:" + room.id || it.roomKey == "pending"
            }
            ActionsSheetDialog(
                title = "🧰 أدوات الغرفة المستضافة",
                actions = listOf(
                    Triple("🔗", "اربط بوتًا الآن — معالج بضغطة") { showHostedWizard = true },
                    Triple("📎", "ملفات الغرفة ($attCount) — إرفاق ودراسة") { showHostedAttList = true },
                    Triple("📊", "استطلاع رأي") { showHostedPoll = true },
                    Triple("📣", "بث للجميع /all") { input = "/all " },
                    Triple("🔍", "بحث وفلاتر") { showHostedSearch = true },
                    Triple("🔄", "تحديث الرسائل") { refreshMessages() },
                    Triple("📤", "تصدير محضر الدراسة") { showHostedAttList = true },
                    Triple("⏹", "إيقاف فوري للجسر والمحرك") {
                        EngineControl.stopAll(); bridgeOn = false; BridgeEngine.busy = null
                        showNotice("أُوقف الجسر وكل تشغيل فورًا.")
                    }
                ),
                onDismiss = { showHostedTools = false }
            )
        }
        if (showHostedIntel) {
            val room = selectedRoom
            if (room != null) {
                RoomIntelDialog(
                    data = data, update = update, roomKey = "hosted:" + room.id,
                    roomName = room.name,
                    msgs = messages.filter { !it.deleted }
                        .map { Triple(it.id, it.fromName, it.text) },
                    showNotice = showNotice, onDismiss = { showHostedIntel = false }
                )
            } else showHostedIntel = false
        }
        if (showHostedWizard) {
            LinkWizardDialog(
                data = data, update = update, url = url, adminToken = token,
                hostedRoom = selectedRoom, showNotice = showNotice,
                onDismiss = { showHostedWizard = false },
                onDone = { refreshRooms(); refreshMessages() }
            )
        }
        if (showHostedPoll) {
            PollCreateDialog(
                onDismiss = { showHostedPoll = false },
                onCreate = { question, options ->
                    val room = selectedRoom
                    showHostedPoll = false
                    if (room == null) {
                        showNotice("افتح غرفة مستضافة أولًا ثم أنشئ الاستطلاع.")
                    } else {
                        val text = "📊 استطلاع: $question\n" +
                            options.mapIndexed { i, o -> "${i + 1}. $o" }.joinToString("\n") +
                            "\nصوّت بالتفاعل على هذه الرسالة أو اكتب رقم خيارك."
                        runAsync(
                            {
                                HostedClient.send(url, token(), room.id, text)
                                ""
                            },
                            after = { refreshMessages() }
                        )
                    }
                }
            )
        }
        if (pendingHostedAtts.isNotEmpty()) {
            val atts = pendingHostedAtts
            val room = selectedRoom
            AttachmentPreviewDialog(
                atts = atts,
                providerNames = data.hostedLinks.mapNotNull { link ->
                    data.botById(link.localBotId)?.let { "${it.name} (${it.provider}/${it.model.ifBlank { "بلا نموذج" }})" }
                },
                task = hostedAttTask,
                onTaskChange = { hostedAttTask = it },
                onConfirm = {
                    pendingHostedAtts = emptyList()
                    if (room == null) {
                        showNotice("افتح الغرفة المستضافة أولًا ثم أرفق الملف.")
                    } else {
                        val saved = atts.map { it.copy(roomKey = "hosted:" + room.id, roomName = room.name) }
                        val d = dataState.value
                        update(d.copy(attachments =
                            (d.attachments.filter { old -> saved.none { it.id == old.id } } + saved)
                                .takeLast(200)))
                        // للخادم يذهب الطلب وعلامات المرفقات وفهارسها وبداية نصوصها فقط
                        // (حد رسالة الخادم 8000 حرف)؛ الحزمة الكاملة والوسائط تصل البوتات
                        // من هاتف عبد عبر الجسر، ولا تغادر الهاتف إلا لمزود النموذج.
                        val markers = saved.joinToString("") {
                            "\n[مرفق #${it.id} «${it.fileName}»]"
                        }
                        val outlinePart = saved.filter { it.outline.isNotBlank() }
                            .joinToString("\n") {
                                wrapUntrusted("فهرس ملف " + it.fileName, it.outline.take(700),
                                    dataState.value.settings)
                            }
                            .let { if (it.isBlank()) "" else "\n" + it.take(2200) }
                        val budget = (7600 - hostedAttTask.length - markers.length - outlinePart.length)
                            .coerceAtLeast(0)
                        val bodyPart = if (budget > 200) {
                            val per = budget / saved.size.coerceAtLeast(1)
                            saved.filter {
                                it.kind !in listOf("image", "video", "audio") &&
                                    it.extractedText.isNotBlank()
                            }.joinToString("\n") {
                                "\n" + wrapUntrusted(
                                    "محتوى ملف " + it.fileName,
                                    it.extractedText.take((per - 220).coerceAtLeast(100)),
                                    dataState.value.settings
                                )
                            }
                        } else ""
                        val text = (hostedAttTask.trim() + markers + outlinePart + bodyPart).take(7900)
                        input = ""
                        runAsync(
                            { HostedClient.send(url, token(), room.id, text) },
                            after = { refreshMessages() }
                        )
                    }
                },
                onCancel = { pendingHostedAtts = emptyList() },
                settings = data.settings
            )
        }
        if (showHostedAttList) {
            val room = selectedRoom
            RoomAttachmentsDialog(
                roomName = room?.name ?: "المستضافة",
                attachments = data.attachments.filter {
                    it.roomKey == "pending" || (room != null && it.roomKey == "hosted:" + room.id)
                }.sortedByDescending { it.createdAt },
                onRestudy = { att ->
                    showHostedAttList = false
                    pendingHostedAtts = listOf(att)
                    val first = data.hostedLinks.firstOrNull()
                    hostedAttTask = (if (first != null) "@${first.username} " else "") +
                        "ادرس الملف المرفق من جديد يا فريق وركّز على ما فاتكم."
                },
                onDelete = { att ->
                    AttachmentStore.delete(ctx, att)
                    update(data.copy(attachments = data.attachments.filter { it.id != att.id }))
                    showNotice("حُذف «${att.fileName}» من الهاتف.")
                },
                onExport = {
                    showHostedAttList = false
                    val atts = data.attachments.filter {
                        room != null && it.roomKey == "hosted:" + room.id
                    }
                    val md = buildString {
                        append("# محضر دراسة غرفة ${room?.name ?: ""} المستضافة\n\n")
                        if (atts.isNotEmpty()) {
                            append("## ملفات الدراسة\n\n")
                            atts.forEach { a ->
                                append("- 📎 «${a.fileName}» (${attachKindAr(a.kind)}، ${fmtSize(a.sizeBytes)})\n")
                                if (a.outline.isNotBlank()) append(a.outline).append("\n")
                            }
                            append("\n")
                        }
                        append("## المحادثة\n\n")
                        messages.forEach { append("**${it.fromName}**: ${it.text}").append("\n\n") }
                    }
                    shareText(ctx, "محضر دراسة ${room?.name ?: ""}", md)
                },
                onDismiss = { showHostedAttList = false }
            )
        }

        hostedActionMsg?.let { msg ->
            val room = selectedRoom
            val mineMsg = msg.fromBotId.isBlank()
            ActionsSheetDialog(
                title = "رسالة ${msg.fromName}",
                actions = buildList {
                    REACTION_EMOJIS.forEach { emoji ->
                        add(Triple(emoji, "تفاعل $emoji") {
                            if (room != null) {
                                val key = msg.id + "|" + emoji
                                val add = key !in hostedMyReactions
                                hostedMyReactions =
                                    if (add) hostedMyReactions + key else hostedMyReactions - key
                                messages = messages.map {
                                    if (it.id == msg.id) it.copy(
                                        reactions = toggleReaction(it.reactions, emoji, add),
                                                reactionActors = withReactionActor(it.reactionActors, emoji, "عبد", add)
                                    ) else it
                                }
                                scope.launch(Dispatchers.IO) {
                                    try {
                                        HostedClient.reactMessage(url, token(), room.id, msg.id, emoji, !add)
                                    } catch (e: Exception) {
                                        withContext(Dispatchers.Main) {
                                            showNotice(diagnoseLinkError(e)); refreshMessages()
                                        }
                                    }
                                }
                            }
                        })
                    }
                    add(Triple("↩️", "رد") { hostedReplyTo = msg })
                    // v3.29: التعديل في أول القائمة لرسائل عبد نفسه، داخل مربع الكتابة
                    if (mineMsg && !msg.deleted) {
                        add(Triple("✏️", "تعديل") {
                            hostedPrevInput = input
                            hostedEditing = msg
                            hostedReplyTo = null
                            input = msg.text
                        })
                        add(Triple("🗑", "حذف") {
                            if (room != null) runAsync({
                                HostedClient.deleteMessage(url, token(), room.id, msg.id)
                                "حُذفت الرسالة 🗑"
                            }, after = { refreshMessages() })
                        })
                    }
                    if (msg.fromBotId.isNotBlank() && !msg.deleted) {
                        add(Triple("👍", "تقييم الرد: جيد 👍") {
                            val bot = data.bots.firstOrNull {
                                it.username == msg.fromUsername || it.name == msg.fromName
                            }
                            update(data.rateBotMessage(
                                bot, msg.fromUsername.ifBlank { msg.fromName },
                                "hosted:" + (room?.id ?: ""), room?.name ?: "غرفة مستضافة",
                                msg.id, 1
                            ))
                            showNotice("سُجل تقييمك 👍 في لوحة جودة البوتات.")
                        })
                        add(Triple("👎", "تقييم الرد: ضعيف 👎") {
                            val bot = data.bots.firstOrNull {
                                it.username == msg.fromUsername || it.name == msg.fromName
                            }
                            update(data.rateBotMessage(
                                bot, msg.fromUsername.ifBlank { msg.fromName },
                                "hosted:" + (room?.id ?: ""), room?.name ?: "غرفة مستضافة",
                                msg.id, -1
                            ))
                            showNotice("سُجل تقييمك 👎 في لوحة جودة البوتات.")
                        })
                    }
                    add(Triple("📌", "تثبيت") {
                        if (room != null) runAsync({
                            HostedClient.pinMessage(url, token(), room.id, msg.id)
                            "ثُبتت الرسالة 📌"
                        }, after = { refreshMessages() })
                    })
                    add(Triple("📋", "نسخ") { copyText(ctx, "message", msg.text) })
                    add(Triple("🌐", "ترجمة") {
                        val bot = data.bots.firstOrNull { it.kind == "api" && it.enabled && !it.paused }
                        if (bot == null) {
                            showNotice("للترجمة تحتاج بوت API واحدًا على الأقل بمفتاحه.")
                        } else {
                            hostedTranslatedText = "جارٍ الترجمة…"
                            scope.launch(Dispatchers.IO) {
                                val out = try {
                                    ProviderClient.call(
                                        ctx, bot,
                                        "أنت مترجم دقيق. ترجم النص التالي إلى العربية إن لم يكن عربيًا، وإلى الإنجليزية إن كان عربيًا. أعد الترجمة فقط دون شرح." +
                                            injectionSecurityRule(data.settings),
                                        wrapUntrusted("رسالة للترجمة", msg.text.take(4000), data.settings)
                                    ).text
                                } catch (e: Exception) { "تعذرت الترجمة: ${e.message}" }
                                withContext(Dispatchers.Main) { hostedTranslatedText = out }
                            }
                        }
                    })
                    add(Triple("📤", "مشاركة") {
                        shareText(ctx, "رسالة ${room?.name ?: "مستضافة"}", msg.text)
                    })
                },
                onDismiss = { hostedActionMsg = null }
            )
        }
        hostedTranslatedText?.let { txt ->
            AlertDialog(
                onDismissRequest = { hostedTranslatedText = null },
                title = { Text("🌐 الترجمة") },
                text = { Text(txt) },
                confirmButton = {
                    TextButton(onClick = { copyText(ctx, "translation", txt) }) { Text("نسخ") }
                },
                dismissButton = {
                    TextButton(onClick = { hostedTranslatedText = null }) { Text("إغلاق") }
                }
            )
        }
        if (!conversationOnly) {
        Gap(14)
        SectionTitle("جسر النماذج 🤖☁️")
        Text(
            "اربط بوت API محليًا ببوت مستضاف: عند منشنه في غرفة مستضافة أثناء فتح التطبيق يرد نموذجك تلقائيًا باسم البوت. مفتاح النموذج يبقى في هاتفك فقط ولا يُرسل للخادم أبدًا، وحماية الحلقات بحد الأدوار من إعدادات المحرك.",
            fontSize = 13.sp
        )
        val autoBots = data.bots.filter { it.enabled && it.kind in listOf("api", "webhook", "local") }
        if (autoBots.isEmpty()) {
            EmptyHint("لا بوتات API محلية بعد. أنشئ بوتًا من تبويب «البوتات» بمفتاح نموذجك، ثم اربطه هنا.")
        }
        autoBots.forEach { bot ->
            val link = data.hostedLinks.firstOrNull { it.localBotId == bot.id }
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("${bot.icon} ${bot.name}  @${bot.username}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (bot.paused) BotPausedBadge(
                        if (bot.pausedAt > 0) fmtDate(bot.pausedAt) else "")
                    Text(
                        when {
                            bot.paused -> "⏸️ موقوف مؤقتاً على هاتفك — الجسر ما بيناديه ولا بيستهلك مفتاحه، والوارد المستضاف محفوظ حتى الإرجاع."
                            link == null -> "غير مرتبط بعد"
                            bot.id in BridgeEngine.brokenLinks -> "⚠️ ربطه المستضاف @${link.username} لم يعد موجودًا على المحرك"
                            else -> "مرتبط ببوت مستضاف @${link.username} ✅"
                        },
                        fontSize = 13.sp
                    )
                    SmallButtons(
                        (if (bot.paused) "▶️ إرجاع" else "⏸️ إيقاف مؤقت") to {
                            update(data.withLocalBotPaused(bot.id, !bot.paused))
                            showNotice(
                                if (bot.paused) "▶️ رجع @${bot.username} يشتغل عبر الجسر."
                                else "⏸️ @${bot.username} موقوف مؤقتاً — الجسر ما بيناديه، وكل شي محفوظ."
                            )
                        }
                    )
                    if (link != null && bot.id in BridgeEngine.brokenLinks) {
                        OutlinedButton(
                            enabled = !loading,
                            onClick = {
                                loading = true
                                scope.launch(Dispatchers.IO) {
                                    try {
                                        val existing = HostedClient.listBots(url, token())
                                        val taken = existing.map { it.username.lowercase() }.toSet()
                                        var uname = bot.username
                                        var created: Pair<HostedBot, String>? = null
                                        var lastErr: Exception? = null
                                        for (attempt in 0..2) {
                                            try {
                                                created = HostedClient.createHostedBot(
                                                    url, token(),
                                                    HostedBotConfig(
                                                        name = bot.name, username = uname, role = bot.role,
                                                        description = bot.description, avatar = bot.icon,
                                                        color = bot.colorHex, privacyMode = bot.privacyMode
                                                    )
                                                )
                                                break
                                            } catch (e: Exception) {
                                                lastErr = e
                                                if (e is HostedHttpException && e.code == 409) {
                                                    uname = suggestUsername(uname, taken + uname.lowercase())
                                                } else throw e
                                            }
                                        }
                                        val (hb, htoken) = created ?: throw (lastErr ?: IllegalStateException("تعذر إعادة إنشاء البوت المستضاف"))
                                        // تحقق أن البوت وُجد فعلًا قبل إعلان النجاح
                                        val verified = HostedClient.listBots(url, token()).any { it.id == hb.id }
                                        if (!verified) throw IllegalStateException("أُنشئ البوت لكن لم يظهر في قائمة المحرك؛ أعد المحاولة.")
                                        SecureStore.saveSecret(ctx, "hostedbot:${bot.id}", htoken)
                                        // انقل عضويته: كل غرفة كان فيها القديم يدخلها الجديد
                                        val roomsNow = HostedClient.listRooms(url, token())
                                        var moved = 0
                                        for (r in roomsNow) {
                                            if (link.hostedBotId in r.memberBotIds || r.id == selectedRoom?.id) {
                                                HostedClient.setMembers(
                                                    url, token(), r.id,
                                                    (r.memberBotIds - link.hostedBotId + hb.id).distinct()
                                                )
                                                moved++
                                            }
                                        }
                                        withContext(Dispatchers.Main) {
                                            loading = false
                                            BridgeEngine.brokenLinks = BridgeEngine.brokenLinks - bot.id
                                            val d = dataState.value
                                            update(d.copy(hostedLinks = d.hostedLinks.map {
                                                if (it.localBotId == bot.id) HostedBotLink(bot.id, hb.id, hb.username) else it
                                            }))
                                            showNotice("أُصلح ربط «${bot.name}» ✅ بوت مستضاف جديد @${hb.username} عضو في $moved غرفة. اذكره بمنشن في الغرفة ليرد.")
                                            refreshRooms()
                                        }
                                    } catch (e: Exception) {
                                        withContext(Dispatchers.Main) {
                                            loading = false
                                            showNotice("تعذر إصلاح الربط: ${hostedErrorAr(e)} تحقق من رابط المحرك وتوكنه ثم أعد الضغط.")
                                        }
                                    }
                                }
                            }
                        ) { Text("🔧 إصلاح الربط") }
                    }
                    if (link == null) {
                        OutlinedButton(
                            enabled = !loading,
                            onClick = {
                                loading = true
                                scope.launch(Dispatchers.IO) {
                                    try {
                                        val (hid, huname, htoken) = HostedClient.createBot(
                                            url, token(), bot.name, bot.username, bot.role
                                        )
                                        if (htoken.isBlank()) throw IllegalStateException("الخادم لم يعد توكن البوت")
                                        SecureStore.saveSecret(ctx, "hostedbot:${bot.id}", htoken)
                                        withContext(Dispatchers.Main) {
                                            loading = false
                                            val d = dataState.value
                                            update(d.copy(hostedLinks = d.hostedLinks +
                                                HostedBotLink(bot.id, hid, huname)))
                                            showNotice("رُبط «${bot.name}» ببوت مستضاف @${huname} ✅ أضفه عضوًا في الغرفة أدناه.")
                                        }
                                    } catch (e: Exception) {
                                        withContext(Dispatchers.Main) {
                                            loading = false
                                            showNotice("تعذر ربط البوت: ${e.message}")
                                        }
                                    }
                                }
                            }
                        ) { Text("إنشاء وربط بوت مستضاف") }
                    }
                }
            }
        }
        if (data.hostedLinks.isNotEmpty()) {
            val room = selectedRoom
            if (room != null) {
                Button(
                    enabled = !loading,
                    onClick = {
                        runAsync({
                            val members = (room.memberBotIds + data.hostedLinks.map { it.hostedBotId }).distinct()
                            HostedClient.setMembers(url, token(), room.id, members)
                            "أُضيفت البوتات المرتبطة أعضاء في «${room.name}» ✅ اذكر بوتًا بمنشن @username ليرد، وردّه بمنشن غيره يشغّل التالي."
                        }, after = { refreshRooms() })
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("إضافة البوتات المرتبطة أعضاء في «${room.name}»") }
            } else {
                Text("افتح غرفة مستضافة أعلاه لإضافة البوتات المرتبطة أعضاء فيها.", fontSize = 13.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("الجسر يعمل أثناء فتح التطبيق", modifier = Modifier.weight(1f), fontSize = 14.sp)
                Switch(checked = bridgeOn, onCheckedChange = { bridgeOn = it })
            }
            if (BridgeEngine.busy != null) Text("🤖 ${BridgeEngine.busy} يفكر الآن…", fontSize = 13.sp)
            OutlinedButton(
                onClick = { EngineControl.stopAll(); bridgeOn = false; BridgeEngine.busy = null },
                modifier = Modifier.fillMaxWidth()
            ) { Text("⛔ إيقاف فوري للجسر والمحرك") }
        }
        }
    }
}

@Composable
internal fun HostedScreen(
    data: AppData,
    update: (AppData) -> Unit,
    showNotice: (String) -> Unit,
    onConversationOpenChange: (Boolean) -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(data.settings.hostedUrl) }
    var adminToken by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var hostedRoomId by remember { mutableStateOf<String?>(null) }
    // v3.29: محادثة مستضافة من شاشة المحرك أيضًا بلا أشرطة تطبيق
    LaunchedEffect(hostedRoomId) { onConversationOpenChange(hostedRoomId != null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { onConversationOpenChange(false) }
    }

    fun token(): String = adminToken.ifBlank { SecureStore.secret(ctx, "hosted-admin") }
    fun runAsync(block: () -> String, after: () -> Unit = {}) {
        if (url.isBlank()) {
            showNotice("أدخل رابط المحرك المستضاف أولًا، مثل https://abd-bot-engine.حسابك.workers.dev")
            return
        }
        busy = true
        scope.launch(Dispatchers.IO) {
            val result = try {
                block()
            } catch (e: Exception) {
                "خطأ: ${e.message}"
            }
            withContext(Dispatchers.Main) {
                busy = false
                if (result.isNotBlank()) showNotice(result)
                after()
            }
        }
    }
    if (hostedRoomId != null && url.isNotBlank()) {
        Column(modifier = Modifier.fillMaxSize()) {
            HostedRoomsPanel(
                data = data, update = update, url = url, token = { token() },
                showNotice = showNotice, autoLoad = true,
                selectedRoomId = hostedRoomId,
                onSelectedRoomIdChange = { hostedRoomId = it },
                conversationOnly = true
            )
        }
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("المحرك المستضاف ☁️")
            Text(
                "نفس محرك البوتات لكن على Cloudflare Workers + Durable Objects: غرفة لكل Durable Object مع WebSocket، لا ينام، وحدوده المجانية واسعة (100 ألف طلب/يوم تقريبًا). حد CPU المجاني 10ms لكل استدعاء؛ عند كثافة معالجة قد تحتاج ترقية 5 دولارات. البدائل: Render ينام بعد 15 دقيقة، وSupabase يوقف المشروع بعد أسبوع خمول.",
                fontSize = 13.sp
            )
            Gap(6)
            Text(
                "النشر يحتاج حساب Cloudflare خاصًا بك وموافقتك على التسجيل — لا ننشئ حسابًا ولا نطلب توكن في المحادثة. كود الخادم جاهز في مجلد server/ بالمستودع مع تعليمات عربية خطوة بخطوة؛ بعد النشر الصق الرابط هنا.",
                fontSize = 13.sp
            )
            Gap(8)
            Text("وضع العمل", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            ChipRow(listOf("محلي", "مستضاف"), data.settings.hostedMode) { mode ->
                update(data.copy(settings = data.settings.copy(hostedMode = mode)))
            }
            Field("رابط المحرك المستضاف https://…workers.dev", url, { url = it })
            Field(
                if (SecureStore.hasSecret(ctx, "hosted-admin"))
                    "توكن الإدارة (اتركه فارغًا للإبقاء على المحفوظ المشفر)"
                else "توكن الإدارة ADMIN_TOKEN — داخل التطبيق فقط",
                adminToken, { adminToken = it }
            )
            SmallButtons(
                "💾 حفظ الرابط والتوكن" to {
                    if (adminToken.isNotBlank()) SecureStore.saveSecret(ctx, "hosted-admin", adminToken)
                    update(data.copy(settings = data.settings.copy(hostedUrl = url.trim())))
                    showNotice("حُفظ الرابط، والتوكن مشفرًا داخل الهاتف فقط.")
                },
                "🩺 اختبار /health" to { runAsync({ HostedClient.health(url) }) }
            )
            if (busy) Text("جارٍ الاتصال…", fontSize = 13.sp)
            Gap(10)
            // v3.24: عدّاد استهلاك محسوب داخل محرك عبد (لا عدّاد Cloudflare الرسمي)
            if (url.isNotBlank()) {
                EngineUsageCard(url = url.trim(), token = { token() })
                Gap(10)
                // v3.32: لوحة إيقاف محرك عبد حدّ العدّاد، بنفس توكن الإدارة
                EnginePauseCard(
                    data = data, update = update,
                    url = url.trim(), token = { token() },
                    showNotice = showNotice
                )
                Gap(10)
            }
            if (url.isBlank()) {
                SectionTitle("بوتات مستضافة بتوكن آمن 🔑")
                EmptyHint("احفظ رابط المحرك وتوكن الإدارة أعلاه أولًا، ثم أنشئ بوتات بتوكن يظهر مرة واحدة بأسلوب BotFather.")
            } else {
                HostedBotsPanel(data = data, update = update, url = url, token = { token() }, showNotice = showNotice)
            }
            Gap(14)
            SectionTitle("غرف المستضاف ☁️")
            Text("تظهر هذه الغرف نفسها مدمجة في تبويب «الغرف» بجانب المحلية.", fontSize = 13.sp)
            if (url.isBlank()) {
                EmptyHint("احفظ رابط المحرك والتوكن أعلاه أولًا، ثم ستُجلب الغرف هنا وفي تبويب الغرف.")
            } else {
                HostedRoomsPanel(
                    data = data, update = update, url = url, token = { token() },
                    showNotice = showNotice, autoLoad = true,
                    selectedRoomId = hostedRoomId,
                    onSelectedRoomIdChange = { hostedRoomId = it }
                )
            }
            Gap(24)
        }
    }

}
