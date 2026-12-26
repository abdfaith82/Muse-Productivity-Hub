package com.abd.musehub

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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

// ---------- إدارة البوتات المستضافة: توكن آمن بأسلوب BotFather ----------
// التوكن يظهر مرة واحدة فقط عند الإنشاء/التدوير ولا يُحفظ في التطبيق ولا في النسخ
// الاحتياطي — الاستثناء الوحيد بوتات الجسر المرتبطة أصلًا، توكنها محفوظ مشفرًا
// في الهاتف ليعمل الجسر، وتدويرها يحدّث ذلك المحفوظ حتى لا ينكسر الجسر.

internal val LISTEN_MODES = listOf(
    Triple("mention", "منشن فقط", "يرد فقط عندما يُذكر بـ @username أو بأمر موجه له — الأهدأ والأوفر."),
    Triple("keywords", "كلمات مفتاحية", "يتنبه عندما تظهر كلماتك المحددة في أي رسالة بالغرفة."),
    Triple("summary", "ملخص دوري", "يقرأ بصمت ثم يلخص ما فاته دوريًا بدل الرد على كل رسالة."),
    Triple("auto", "رد تلقائي كامل", "يقرأ كل رسالة ويقرر بنفسه متى يتدخل — الأذكى والأكثر كلامًا."),
    Triple("silent", "استماع صامت", "يجمع السياق بصمت ولا يرد حتى يُنادى، فيرد وهو فاهم كل ما قيل.")
)

internal fun listenModeAr(mode: String): String =
    LISTEN_MODES.firstOrNull { it.first == mode }?.second ?: mode

internal val BOT_AVATARS = listOf("🤖", "🧠", "🔎", "✍️", "🛠️", "📊", "🎯", "🦉", "🐙", "✨")
internal val BOT_COLORS = listOf(
    "#0E7C66", "#2563EB", "#7C3AED", "#DB2777",
    "#EA580C", "#CA8A04", "#0891B2", "#475569"
)

internal fun hostedJsSnippet(base: String, username: String): String {
    val engine = base.trim().trimEnd('/')
    return """
// ربط وكيل/تطبيق عبد بغرف المحرك المستضاف — JavaScript
// 1) الصق توكن البوت مكان PASTE_BOT_TOKEN_HERE (يظهر مرة واحدة عند إنشاء البوت)
// 2) الصق معرّف الغرفة مكان PASTE_ROOM_ID_HERE
// توكن البوت فقط هنا — لا تضع أي توكن إدارة في كود الوكيل.
const ENGINE = "$engine";
const TOKEN = "PASTE_BOT_TOKEN_HERE";
const ROOM_ID = "PASTE_ROOM_ID_HERE";

async function botApi(method, body) {
  const res = await fetch(ENGINE + "/bot" + TOKEN + "/" + method, {
    method: body ? "POST" : "GET",
    headers: { "Content-Type": "application/json" },
    body: body ? JSON.stringify(body) : undefined
  });
  return res.json();
}

// من أنا؟ (فحص التوكن)
console.log(await botApi("getMe"));

// قراءة التحديثات: احفظ آخر update_id + 1 ومرّره offset في المرة التالية
const updates = await botApi("getUpdates?offset=0");
console.log(updates);

// إرسال رسالة إلى الغرفة (اذكر بوتًا آخر بمنشن @username ليشغّله)
await botApi("sendMessage", {
  room_id: ROOM_ID,
  text: "مرحبًا من وكيل عبد 👋 أنا @$username"
});
""".trimIndent()
}

@Composable
internal fun Explain(text: String) {
    Text(
        text,
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 4.dp)
    )
}

@Composable
internal fun SwitchRow(
    title: String,
    explanation: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Explain(explanation)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
internal fun HostedBotsPanel(
    data: AppData,
    update: (AppData) -> Unit,
    url: String,
    token: () -> String,
    showNotice: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dataState = rememberUpdatedState(data)

    var bots by remember { mutableStateOf<List<HostedBot>>(emptyList()) }
    var rooms by remember { mutableStateOf<List<HostedRoom>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadedOnce by remember { mutableStateOf(false) }

    // نموذج إنشاء/تعديل بوت (BotFather + استماع ذكي)
    var showForm by remember { mutableStateOf(false) }
    var editingBot by remember { mutableStateOf<HostedBot?>(null) }
    var fName by remember { mutableStateOf("") }
    var fUsername by remember { mutableStateOf("") }
    var fRole by remember { mutableStateOf("منفذ") }
    var fDescription by remember { mutableStateOf("") }
    var fShortDescription by remember { mutableStateOf("") }
    var fAvatar by remember { mutableStateOf("🤖") }
    var fColor by remember { mutableStateOf(BOT_COLORS.first()) }
    var fCommands by remember { mutableStateOf<List<HostedBotCommand>>(emptyList()) }
    var fAllowJoin by remember { mutableStateOf(true) }
    var fPrivacy by remember { mutableStateOf(true) }
    var fInline by remember { mutableStateOf(false) }
    var fPermRead by remember { mutableStateOf(true) }
    var fPermSend by remember { mutableStateOf(true) }
    var fPermMentions by remember { mutableStateOf(true) }
    var fListenMode by remember { mutableStateOf("mention") }
    var fKeywords by remember { mutableStateOf("") }
    var fContextSize by remember { mutableStateOf("20") }
    var fIgnoreBots by remember { mutableStateOf(true) }
    var fSenderFilter by remember { mutableStateOf("") }
    var fExpiresDays by remember { mutableStateOf("") }

    // سر يظهر مرة واحدة (توكن إنشاء/تدوير أو سر Webhook) — في الذاكرة فقط
    var secretTitle by remember { mutableStateOf("") }
    var secretValue by remember { mutableStateOf<String?>(null) }
    var secretNote by remember { mutableStateOf("") }

    var confirmRotate by remember { mutableStateOf<HostedBot?>(null) }
    var confirmDelete by remember { mutableStateOf<HostedBot?>(null) }
    var membersFor by remember { mutableStateOf<HostedBot?>(null) }
    var webhookFor by remember { mutableStateOf<HostedBot?>(null) }
    var webhookUrl by remember { mutableStateOf("") }
    var auditLines by remember { mutableStateOf<List<String>?>(null) }

    fun bridgeLink(bot: HostedBot): HostedBotLink? =
        dataState.value.hostedLinks.firstOrNull { it.hostedBotId == bot.id }

    fun refresh() {
        if (url.isBlank()) return
        if (token().isBlank()) {
            loadError = "توكن الإدارة ADMIN_TOKEN غير محفوظ بعد. أدخله أعلاه واضغط «حفظ الرابط والتوكن» ثم حدّث القائمة."
            loadedOnce = true
            return
        }
        loading = true
        scope.launch(Dispatchers.IO) {
            try {
                val botList = HostedClient.listBots(url, token())
                val roomList = try {
                    HostedClient.listRooms(url, token())
                } catch (e: Exception) {
                    emptyList()
                }
                withContext(Dispatchers.Main) {
                    bots = botList
                    rooms = roomList
                    loading = false
                    loadError = null
                    loadedOnce = true
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    loading = false
                    loadedOnce = true
                    loadError = "تعذر جلب البوتات المستضافة: ${hostedErrorAr(e)}"
                }
            }
        }
    }

    fun runAction(block: () -> String, after: () -> Unit = {}) {
        loading = true
        scope.launch(Dispatchers.IO) {
            val result = try {
                block()
            } catch (e: Exception) {
                "خطأ: ${hostedErrorAr(e)}"
            }
            withContext(Dispatchers.Main) {
                loading = false
                showNotice(result)
                after()
                refresh()
            }
        }
    }

    fun showSecretOnce(title: String, value: String, note: String) {
        secretTitle = title
        secretNote = note
        secretValue = value
    }

    fun openCreate() {
        editingBot = null
        fName = ""; fUsername = ""; fRole = "منفذ"
        fDescription = ""; fShortDescription = ""
        fAvatar = "🤖"; fColor = BOT_COLORS.first()
        fCommands = emptyList()
        fAllowJoin = true; fPrivacy = true; fInline = false
        fPermRead = true; fPermSend = true; fPermMentions = true
        fListenMode = "mention"; fKeywords = ""; fContextSize = "20"
        fIgnoreBots = true; fSenderFilter = ""; fExpiresDays = ""
        showForm = true
    }

    fun openEdit(bot: HostedBot) {
        editingBot = bot
        fName = bot.name; fUsername = bot.username; fRole = bot.role.ifBlank { "منفذ" }
        fDescription = bot.description; fShortDescription = bot.shortDescription
        fAvatar = bot.avatar; fColor = bot.color
        fCommands = bot.commands
        fAllowJoin = bot.allowJoinGroups; fPrivacy = bot.privacyMode; fInline = bot.inlineMode
        fPermRead = bot.canRead; fPermSend = bot.canSend; fPermMentions = bot.canMentions
        fListenMode = bot.listenMode
        fKeywords = bot.listenKeywords.joinToString("، ")
        fContextSize = bot.listenContextSize.toString()
        fIgnoreBots = bot.listenIgnoreBots
        fSenderFilter = bot.listenSenderFilter.joinToString("، ")
        fExpiresDays = ""
        showForm = true
    }

    fun saveForm() {
        val name = fName.trim()
        val username = fUsername.trim().removePrefix("@").lowercase()
            .replace(Regex("[^a-z0-9_]"), "_")
        if (name.isBlank() || username.isBlank()) {
            showNotice("اسم البوت و@username مطلوبان (حروف إنجليزية وأرقام و_ فقط).")
            return
        }
        val editing = editingBot
        val days = fExpiresDays.trim().toIntOrNull()
        if (editing == null && fExpiresDays.isNotBlank() && (days == null || days <= 0)) {
            showNotice("مدة الانتهاء يجب أن تكون عدد أيام صحيحًا أكبر من صفر، أو اتركها فارغة لتوكن لا ينتهي.")
            return
        }
        val contextSize = fContextSize.trim().toIntOrNull()
        if (contextSize == null || contextSize < 0 || contextSize > 200) {
            showNotice("عدد رسائل السياق يجب أن يكون بين 0 و200 (20 اختيار جيد غالبًا).")
            return
        }
        if (fListenMode == "keywords" && fKeywords.isBlank()) {
            showNotice("نمط الكلمات المفتاحية يحتاج كلمة واحدة على الأقل في حقل الكلمات.")
            return
        }
        val cfg = HostedBotConfig(
            name = name,
            username = username,
            role = fRole.trim(),
            description = fDescription.trim(),
            shortDescription = fShortDescription.trim(),
            avatar = fAvatar.trim().ifBlank { "🤖" },
            color = fColor,
            commands = fCommands.map {
                HostedBotCommand(
                    it.command.trim().removePrefix("/").lowercase()
                        .replace(Regex("[^a-z0-9_]"), "_"),
                    it.description.trim()
                )
            }.filter { it.command.isNotBlank() },
            allowJoinGroups = fAllowJoin,
            privacyMode = fPrivacy,
            inlineMode = fInline,
            canRead = fPermRead,
            canSend = fPermSend,
            canMentions = fPermMentions,
            listenMode = fListenMode,
            listenKeywords = fKeywords.split(Regex("[,،\\s]+"))
                .map { it.trim() }.filter { it.isNotBlank() },
            listenContextSize = contextSize,
            listenIgnoreBots = fIgnoreBots,
            listenSenderFilter = fSenderFilter.split(Regex("[,،\\s]+"))
                .map { it.trim().removePrefix("@") }.filter { it.isNotBlank() },
            expiresInDays = if (editing == null) days else null
        )
        loading = true
        scope.launch(Dispatchers.IO) {
            try {
                if (editing == null) {
                    val (bot, botToken) = HostedClient.createHostedBot(url, token(), cfg)
                    withContext(Dispatchers.Main) {
                        loading = false
                        showForm = false
                        showSecretOnce(
                            "توكن @${bot.username} 🔑",
                            botToken,
                            "انسخه الآن والصقه في تطبيقك/وكيلك. التطبيق لا يحفظه."
                        )
                        refresh()
                    }
                } else {
                    val saved = HostedClient.updateBot(url, token(), editing.id, cfg)
                    withContext(Dispatchers.Main) {
                        loading = false
                        showForm = false
                        editingBot = null
                        // إن تغيّر username بوت جسر، حدّث الربط المحلي حتى يبقى المنشن يعمل
                        val link = bridgeLink(editing)
                        if (link != null && saved.username.isNotBlank() &&
                            saved.username != link.username
                        ) {
                            val d = dataState.value
                            update(d.copy(hostedLinks = d.hostedLinks.map {
                                if (it.hostedBotId == editing.id) {
                                    it.copy(username = saved.username)
                                } else {
                                    it
                                }
                            }))
                        }
                        showNotice("حُفظت إعدادات @${saved.username.ifBlank { username }} على المحرك ✅")
                        refresh()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    loading = false
                    showNotice(
                        if (editing == null) {
                            "تعذر إنشاء البوت: ${hostedErrorAr(e)}"
                        } else {
                            "تعذر حفظ التعديل: ${hostedErrorAr(e)}"
                        }
                    )
                }
            }
        }
    }

    fun rotateBot(bot: HostedBot) {
        val link = bridgeLink(bot)
        loading = true
        scope.launch(Dispatchers.IO) {
            try {
                val newToken = HostedClient.rotateBotToken(url, token(), bot.id)
                // بوت جسر مرتبط: حدّث التوكن المشفر المحفوظ حتى لا ينكسر الجسر
                if (link != null) SecureStore.saveSecret(ctx, "hostedbot:${link.localBotId}", newToken)
                withContext(Dispatchers.Main) {
                    loading = false
                    showSecretOnce(
                        "التوكن الجديد لـ @${bot.username} 🔑",
                        newToken,
                        if (link != null) {
                            "التوكن القديم أُلغي فورًا. حُدّث التوكن المشفر داخل الهاتف تلقائيًا حتى يستمر جسر النماذج، لكن أي تطبيق خارجي يستخدم القديم توقف الآن."
                        } else {
                            "التوكن القديم أُلغي فورًا — أي تطبيق كان يستخدمه توقف الآن حتى تلصق الجديد فيه."
                        }
                    )
                    refresh()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    loading = false
                    showNotice("تعذر تدوير التوكن: ${hostedErrorAr(e)}")
                }
            }
        }
    }

    fun deleteBot(bot: HostedBot) {
        val link = bridgeLink(bot)
        runAction({
            HostedClient.deleteBot(url, token(), bot.id)
            if (link != null) SecureStore.saveSecret(ctx, "hostedbot:${link.localBotId}", "")
            "حُذف البوت @${bot.username} نهائيًا من المحرك المستضاف."
        }, after = {
            if (link != null) {
                val d = dataState.value
                update(d.copy(hostedLinks = d.hostedLinks.filter { it.hostedBotId != bot.id }))
            }
        })
    }

    fun toggleMembership(bot: HostedBot, room: HostedRoom, join: Boolean) {
        val members = if (join) {
            (room.memberBotIds + bot.id).distinct()
        } else {
            room.memberBotIds.filter { it != bot.id }
        }
        runAction({
            HostedClient.setMembers(url, token(), room.id, members)
            if (join) "أُضيف @${bot.username} عضوًا في «${room.name}» ✅"
            else "أُزيل @${bot.username} من «${room.name}»."
        })
    }

    fun saveWebhook(bot: HostedBot) {
        val target = webhookUrl.trim()
        if (!target.startsWith("https://")) {
            showNotice("رابط Webhook يجب أن يبدأ بـ https://")
            return
        }
        loading = true
        scope.launch(Dispatchers.IO) {
            try {
                val secret = HostedClient.setBotWebhook(url, token(), bot.id, target)
                withContext(Dispatchers.Main) {
                    loading = false
                    webhookFor = null
                    webhookUrl = ""
                    if (secret.isNotBlank()) {
                        showSecretOnce(
                            "سر Webhook لـ @${bot.username} 🔑",
                            secret,
                            "استخدمه للتحقق أن الطلبات الواصلة إلى رابطك من محركك فعلًا. التطبيق لا يحفظه."
                        )
                    } else {
                        showNotice("ضُبط Webhook لـ @${bot.username} ✅")
                    }
                    refresh()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    loading = false
                    showNotice("تعذر ضبط Webhook: ${hostedErrorAr(e)}")
                }
            }
        }
    }

    fun loadAudit() {
        loading = true
        scope.launch(Dispatchers.IO) {
            try {
                val lines = HostedClient.auditLog(url, token())
                withContext(Dispatchers.Main) {
                    loading = false
                    auditLines = lines
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    loading = false
                    showNotice("تعذر جلب سجل التدقيق: ${hostedErrorAr(e)}")
                }
            }
        }
    }

    LaunchedEffect(url) {
        if (url.isBlank()) return@LaunchedEffect
        delay(900)
        refresh()
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SectionTitle("بوتات مستضافة على محرك عبد 🔑")
        Text(
            "من BotFather عبد 👑: أنشئ بوتًا هنا على محركك، انسخ توكنه مرة واحدة، والصقه في تطبيقك أو وكيلك ليرتبط بغرفك آليًا. التوكن لا يُحفظ في التطبيق ولا يظهر مجددًا؛ إن ضاع دوّره. وزر «تعديل» يفتح كل خيارات البوت بعد إنشائه.",
            fontSize = 13.sp
        )
        Gap(4)
        Text(
            "حد صادق: التوكن يربط تطبيقات/وكلاء عبد بالغرف آليًا؛ حسابات Muse/ChatGPT على الويب تبقى يدوية من جلساتها، لا يربطها توكن.",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Gap(8)
        Button(
            onClick = { openCreate() },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth()
        ) { Text("＋ إنشاء بوت مستضاف جديد /newbot") }
        SmallButtons(
            "🔄 تحديث قائمة البوتات" to { refresh() },
            "🔗 نسخ رابط الربط" to {
                copyText(ctx, "رابط ربط البوتات", url.trim().trimEnd('/') + "/connect")
                showNotice("نُسخ رابط الربط — افتحه من أي جهاز لشرح ربط وكيل بتوكن بوت.")
            },
            "📜 سجل التدقيق" to { loadAudit() }
        )
        if (loading) Text("جارٍ الاتصال بالمحرك المستضاف…", fontSize = 13.sp)

        if (loadError != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(loadError ?: "", fontSize = 14.sp)
                    Gap(6)
                    OutlinedButton(onClick = { refresh() }, enabled = !loading) {
                        Text("إعادة المحاولة")
                    }
                }
            }
        } else if (loadedOnce && bots.isEmpty() && !loading) {
            EmptyHint("لا بوتات مستضافة بعد. أنشئ أول بوت من الزر أعلاه، ثم أضفه عضوًا في غرفة.")
        }

        bots.forEach { bot ->
            val link = bridgeLink(bot)
            val localBot = link?.let { data.botById(it.localBotId) }
            val roomNames = rooms.filter { it.id in bot.roomIds || bot.id in it.memberBotIds }
                .map { it.name }
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${if (bot.paused) "⏸️" else if (bot.disabled) "⛔" else bot.avatar} ${bot.name}  @${bot.username}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            modifier = Modifier.weight(1f)
                        )
                        ColorDot(bot.color, 16)
                    }
                    if (bot.paused) {
                        BotPausedBadge(bot.pausedAt)
                        Text(
                            "موقوف مؤقتاً على المحرك: الوارد محفوظ والمؤشر ما بيتقدم، والإرسال " +
                                "بيرجع 423، وتسليم Webhook واقف. التوكن والغرف والعضوية والاستماع " +
                                "محفوظة — الإرجاع كبسة واحدة وبيوصل المحفوظ مرة واحدة.",
                            fontSize = 12.sp
                        )
                    }
                    if (bot.shortDescription.isNotBlank()) {
                        Text(bot.shortDescription, fontSize = 13.sp)
                    }
                    Text(
                        listOf(
                            when {
                                bot.paused -> "⏸️ موقوف مؤقتاً"
                                bot.disabled -> "معطّل ⛔ — توكنه مرفوض حتى تفعّله"
                                else -> "مفعّل ✅"
                            },
                            bot.role.ifBlank { "بلا دور" },
                            if (bot.kind.isNotBlank()) botKindAr(bot.kind) else ""
                        ).filter { it.isNotBlank() }.joinToString(" • "),
                        fontSize = 13.sp
                    )
                    if (bot.description.isNotBlank()) Text(bot.description, fontSize = 13.sp)
                    Text(
                        listOf(
                            if (bot.privacyMode) {
                                "🔒 الخصوصية مفعّلة: يرى المنشن والأوامر والردود عليه فقط"
                            } else {
                                "👀 الخصوصية متوقفة: يقرأ كل رسائل غرفه"
                            },
                            "الاستماع: ${listenModeAr(bot.listenMode)}" +
                                if (bot.listenMode == "keywords" && bot.listenKeywords.isNotEmpty()) {
                                    " (${bot.listenKeywords.joinToString("، ")})"
                                } else {
                                    ""
                                },
                            "سياق ${bot.listenContextSize} رسالة",
                            if (bot.listenIgnoreBots) "يتجاهل البوتات" else ""
                        ).filter { it.isNotBlank() }.joinToString(" • "),
                        fontSize = 13.sp
                    )
                    Text(
                        "الصلاحيات: " + listOf(
                            if (bot.canRead) "قراءة" else "لا قراءة",
                            if (bot.canSend) "إرسال" else "لا إرسال",
                            if (bot.canMentions) "منشن" else "لا منشن"
                        ).joinToString("، ") + " • " + listOf(
                            if (bot.allowJoinGroups) "يقبل الانضمام للغرف" else "لا ينضم لغرف جديدة",
                            if (bot.inlineMode) "Inline مفعّل" else ""
                        ).filter { it.isNotBlank() }.joinToString(" • "),
                        fontSize = 13.sp
                    )
                    if (bot.commands.isNotEmpty()) {
                        Text(
                            "الأوامر: " + bot.commands.joinToString("، ") { "/${it.command}" },
                            fontSize = 13.sp
                        )
                    }
                    Text(
                        "آخر نشاط: " + bot.lastUsedAt.ifBlank { "لم يُستخدم بعد" } +
                            if (bot.expiresAt.isNotBlank()) " • ينتهي التوكن: ${bot.expiresAt}" else " • التوكن لا ينتهي",
                        fontSize = 13.sp
                    )
                    Text(
                        "الغرف العضو فيها: " +
                            if (roomNames.isEmpty()) "لا غرف بعد — أضفه من «عضوية الغرف»"
                            else roomNames.joinToString("، "),
                        fontSize = 13.sp
                    )
                    if (bot.webhookUrl.isNotBlank()) {
                        Text("Webhook: ${bot.webhookUrl}", fontSize = 13.sp)
                    }
                    if (link != null) {
                        Text(
                            "🌉 بوت جسر مرتبط ببوتك المحلي «${localBot?.name ?: link.username}» — توكنه محفوظ مشفرًا في الهاتف ليعمل الجسر.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    SmallButtons(
                        (if (bot.paused) "▶️ إرجاع" else "⏸️ إيقاف مؤقت") to {
                            runAction({
                                val (_, msg) = HostedClient.setBotPaused(
                                    url, token(), bot.id, !bot.paused)
                                msg.ifBlank {
                                    if (bot.paused) "▶️ رجع @${bot.username} يشتغل — المحفوظ بيوصله مرة واحدة."
                                    else "⏸️ @${bot.username} موقوف مؤقتاً — الوارد محفوظ حتى الإرجاع."
                                }
                            })
                        },
                        "✏️ تعديل" to { openEdit(bot) },
                        "🔁 تدوير التوكن" to { confirmRotate = bot },
                        (if (bot.disabled) "✅ تفعيل" else "⛔ تعطيل") to {
                            runAction({
                                HostedClient.setBotDisabled(url, token(), bot.id, !bot.disabled)
                                if (bot.disabled) {
                                    "فُعّل @${bot.username} ✅ توكنه يعمل من جديد."
                                } else {
                                    "عُطّل @${bot.username} — توكنه مرفوض الآن حتى تفعّله." +
                                        if (link != null) " تنبيه: جسر النماذج لهذا البوت توقف أيضًا." else ""
                                }
                            })
                        },
                        "👥 عضوية الغرف" to { membersFor = bot },
                        "🪝 Webhook" to {
                            webhookUrl = bot.webhookUrl
                            webhookFor = bot
                        }
                    )
                    SmallButtons(
                        "🔗 نسخ رابط الربط" to {
                            copyText(ctx, "رابط ربط البوتات", url.trim().trimEnd('/') + "/connect")
                        },
                        "💻 نسخ مقتطف JavaScript" to {
                            copyText(ctx, "مقتطف ربط بوت", hostedJsSnippet(url, bot.username))
                            showNotice("نُسخ المقتطف — الصق توكن البوت ومعرّف الغرفة مكان العلامات فيه. لا توكن إدارة فيه.")
                        },
                        "🗑 حذف نهائي" to { confirmDelete = bot }
                    )
                }
            }
        }
    }

    // نموذج إنشاء/تعديل بوت — خيارات BotFather والاستماع الذكي
    if (showForm) {
        val editing = editingBot
        AlertDialog(
            onDismissRequest = { showForm = false },
            title = {
                Text(
                    if (editing == null) "بوت مستضاف جديد 🤖"
                    else "تعديل @${editing.username} ✏️"
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 560.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    if (editing != null && bridgeLink(editing) != null) {
                        Text(
                            "🌉 هذا بوت جسر مرتبط ببوتك المحلي؛ تعديل إعداداته هنا لا يكسر الجسر ولا يغيّر توكنه.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Gap(6)
                    }
                    Text("الهوية", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Field("اسم البوت (يظهر في الغرف)", fName, { fName = it })
                    Explain("الاسم الذي يراه الجميع بجانب رسائل البوت.")
                    Field("@username (إنجليزي فريد)", fUsername, { fUsername = it })
                    Explain("به يُنادى البوت بالمنشن؛ تغييره بعد الإنشاء قد يرفضه الخادم.")
                    Text("الدور", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    ChipRow(listOf("منفذ", "مخطط", "مراجع", "باحث", "مشرف يلخص"), fRole) { fRole = it }
                    Field("دور مخصص (اختياري)", fRole, { fRole = it })
                    Explain("وصف وظيفته في الفريق، يوجّه أسلوب ردوده.")
                    Field("نبذة قصيرة", fShortDescription, { fShortDescription = it })
                    Explain("سطر واحد يظهر تحت اسمه في قائمة البوتات.")
                    Field("الوصف الكامل (اختياري)", fDescription, { fDescription = it }, singleLine = false)
                    Explain("شرح أطول لقدرات البوت ومتى يُستخدم.")
                    Text("الأيقونة", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    ChipRow(BOT_AVATARS, fAvatar) { fAvatar = it }
                    Field("أيقونة مخصصة (emoji واحد)", fAvatar, { fAvatar = it })
                    Explain("رمز يميّز البوت بنظرة سريعة في الغرفة.")
                    Text("اللون", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Row(modifier = Modifier.padding(vertical = 4.dp)) {
                        BOT_COLORS.forEach { hex ->
                            androidx.compose.foundation.layout.Box(
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(parseColor(hex))
                                    .then(
                                        if (hex == fColor) {
                                            Modifier.border(
                                                3.dp,
                                                MaterialTheme.colorScheme.onSurface,
                                                CircleShape
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clickable { fColor = hex }
                            )
                        }
                    }
                    Explain("لون نقطة البوت بجانب اسمه في البطاقات والغرف.")

                    Gap(8)
                    Text("الأوامر", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Explain("أوامر مثل /summary تظهر لمن يكتب / في الغرفة؛ الأمر إنجليزي بلا مسافات.")
                    fCommands.forEachIndexed { index, cmd ->
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Field("الأمر (مثل summary)", cmd.command, { v ->
                                    fCommands = fCommands.mapIndexed { i, c ->
                                        if (i == index) c.copy(command = v) else c
                                    }
                                })
                                Field("وصف الأمر", cmd.description, { v ->
                                    fCommands = fCommands.mapIndexed { i, c ->
                                        if (i == index) c.copy(description = v) else c
                                    }
                                })
                                TextButton(onClick = {
                                    fCommands = fCommands.filterIndexed { i, _ -> i != index }
                                }) { Text("🗑 حذف هذا الأمر") }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { fCommands = fCommands + HostedBotCommand("", "") },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("＋ إضافة أمر") }

                    Gap(8)
                    Text("خيارات BotFather", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    SwitchRow(
                        "السماح بالانضمام للغرف",
                        "إن أوقفته لا يمكن إضافته إلى غرف جديدة، ويبقى في غرفه الحالية.",
                        fAllowJoin
                    ) { fAllowJoin = it }
                    SwitchRow(
                        "وضع الخصوصية",
                        "مفعّل: يرى المنشن والأوامر والردود عليه فقط. إيقافه يعني أن البوت يقرأ كل رسائل الغرفة.",
                        fPrivacy
                    ) { fPrivacy = it }
                    if (!fPrivacy) {
                        Text(
                            "⚠️ الخصوصية متوقفة: هذا البوت سيقرأ كل رسائل غرفه، لا المنشن فقط.",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    SwitchRow(
                        "الوضع المضمّن Inline",
                        "يسمح باستدعاء البوت داخل أي غرفة بكتابة @username ثم سؤال، دون أن يكون عضوًا.",
                        fInline
                    ) { fInline = it }

                    Gap(8)
                    Text("صلاحيات التوكن", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    SwitchRow(
                        "القراءة (getUpdates)",
                        "يستطيع جلب رسائل غرفه عبر توكنه؛ بدونها لا يرى شيئًا.",
                        fPermRead
                    ) { fPermRead = it }
                    SwitchRow(
                        "الإرسال (sendMessage)",
                        "يستطيع النشر باسمه في غرفه؛ بدونها بوت صامت للقراءة فقط.",
                        fPermSend
                    ) { fPermSend = it }
                    SwitchRow(
                        "المنشن",
                        "يتنبه ويُشغَّل عندما يذكره أحد بـ @username.",
                        fPermMentions
                    ) { fPermMentions = it }

                    Gap(8)
                    Text("الاستماع الذكي 🎧", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Explain("كيف ينتبه البوت لرسائل الغرفة ويقرر الرد. لقراءة كل الرسائل بذكاء: أوقف وضع الخصوصية أعلاه واختر «استماع صامت» أو «رد تلقائي كامل».")
                    LISTEN_MODES.forEach { (value, label, explanation) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (value == fListenMode) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    }
                                )
                                .clickable { fListenMode = value }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(if (value == fListenMode) "●" else "○", fontSize = 16.sp)
                            HGap(8)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Explain(explanation)
                            }
                        }
                        Gap(4)
                    }
                    Field(
                        "الكلمات المفتاحية (افصل بفاصلة)",
                        fKeywords,
                        { fKeywords = it }
                    )
                    Explain("تُستخدم في نمط الكلمات المفتاحية: أي رسالة فيها إحداها تُنبّه البوت.")
                    Text("رسائل السياق الأخيرة", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    ChipRow(listOf("0", "10", "20", "50", "100"), fContextSize) { fContextSize = it }
                    Field("عدد مخصص (0–200)", fContextSize, {
                        fContextSize = it.filter { c -> c.isDigit() }
                    })
                    Explain("كم رسالة سابقة يتذكرها البوت ليفهم النقاش قبل أن يرد؛ أكثر = فهم أعمق وكلفة أكبر.")
                    SwitchRow(
                        "تجاهل رسائل البوتات الأخرى",
                        "يمنع حلقات الرد بين البوتات؛ أوقفه فقط إن أردت حوارًا بينها بلا منشن.",
                        fIgnoreBots
                    ) { fIgnoreBots = it }
                    Field(
                        "فلترة مرسلين (usernames، افصل بفاصلة — فارغ = الكل)",
                        fSenderFilter,
                        { fSenderFilter = it }
                    )
                    Explain("إن كتبت أسماء، لا ينتبه البوت إلا لرسائل هؤلاء المرسلين.")

                    if (editing == null) {
                        Gap(8)
                        Field(
                            "انتهاء التوكن بعد أيام (اختياري — فارغ = لا ينتهي)",
                            fExpiresDays,
                            { fExpiresDays = it.filter { c -> c.isDigit() } }
                        )
                        Explain("توكن مؤقت لوكيل تجريبي؛ بعد المدة يُرفض تلقائيًا.")
                    } else if (editing.expiresAt.isNotBlank()) {
                        Gap(8)
                        Explain("ينتهي توكن هذا البوت في ${editing.expiresAt}؛ التعديل هنا لا يغيّر مدته.")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { saveForm() },
                    enabled = !loading && fName.isNotBlank() && fUsername.isNotBlank()
                ) {
                    Text(
                        if (editing == null) "إنشاء وعرض التوكن مرة واحدة"
                        else "حفظ التعديل على المحرك"
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showForm = false }) { Text("إلغاء") }
            }
        )
    }

    // حوار سر يظهر مرة واحدة
    secretValue?.let { secret ->
        AlertDialog(
            onDismissRequest = { secretValue = null },
            title = { Text(secretTitle) },
            text = {
                Column {
                    Text(
                        "⚠️ لن يظهر مجددًا، عامله ككلمة مرور. لا تشاركه ولا تنشره؛ من يملكه يتصرف باسم هذا البوت في غرفك.",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    Gap(8)
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) { MaskedSecretText(secret) }
                    }
                    if (secretNote.isNotBlank()) {
                        Gap(8)
                        Text(secretNote, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { copyText(ctx, secretTitle, secret) }) { Text("📋 نسخ") }
            },
            dismissButton = {
                TextButton(onClick = { secretValue = null }) { Text("حفظته، إغلاق") }
            }
        )
    }

    confirmRotate?.let { bot ->
        val link = bridgeLink(bot)
        ConfirmDialog(
            title = "تدوير توكن @${bot.username}؟",
            text = "سيُلغى التوكن الحالي فورًا ويتوقف أي تطبيق/وكيل يستخدمه، وسيظهر توكن جديد مرة واحدة فقط." +
                if (link != null) {
                    " هذا بوت جسر مرتبط: سيُحدَّث التوكن المشفر داخل الهاتف تلقائيًا حتى يستمر الجسر."
                } else {
                    ""
                },
            confirmLabel = "تدوير وإلغاء القديم",
            onConfirm = {
                confirmRotate = null
                rotateBot(bot)
            },
            onDismiss = { confirmRotate = null }
        )
    }

    confirmDelete?.let { bot ->
        val link = bridgeLink(bot)
        ConfirmDialog(
            title = "حذف @${bot.username} نهائيًا؟",
            text = "سيُحذف البوت وتوكنه وعضوياته من المحرك المستضاف ولا يمكن التراجع." +
                if (link != null) {
                    " هذا بوت جسر مرتبط ببوتك المحلي — سيتوقف الجسر له وسيُزال الربط من التطبيق."
                } else {
                    ""
                },
            confirmLabel = "حذف نهائي",
            onConfirm = {
                confirmDelete = null
                deleteBot(bot)
            },
            onDismiss = { confirmDelete = null }
        )
    }

    membersFor?.let { bot ->
        AlertDialog(
            onDismissRequest = { membersFor = null },
            title = { Text("غرف @${bot.username} 👥") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    if (rooms.isEmpty()) {
                        Text(
                            "لا غرف مستضافة بعد. أنشئ غرفة من قسم «غرف المستضاف» بالأسفل ثم عد هنا.",
                            fontSize = 14.sp
                        )
                    }
                    rooms.forEach { room ->
                        val isMember = room.id in bot.roomIds || bot.id in room.memberBotIds
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(room.name, modifier = Modifier.weight(1f), fontSize = 15.sp)
                            Switch(
                                checked = isMember,
                                enabled = !loading,
                                onCheckedChange = { join ->
                                    toggleMembership(bot, room, join)
                                    membersFor = null
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { membersFor = null }) { Text("إغلاق") }
            }
        )
    }

    webhookFor?.let { bot ->
        AlertDialog(
            onDismissRequest = { webhookFor = null },
            title = { Text("Webhook لـ @${bot.username} 🪝") },
            text = {
                Column {
                    Text(
                        "اختياري: بدل أن يسأل وكيلك عن التحديثات، يرسل المحرك كل حدث إلى رابطك https. عند الحفظ يظهر سر تحقق مرة واحدة.",
                        fontSize = 13.sp
                    )
                    Field("رابط Webhook https://…", webhookUrl, { webhookUrl = it })
                    if (bot.webhookUrl.isNotBlank()) {
                        Text("الحالي: ${bot.webhookUrl}", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { saveWebhook(bot) },
                    enabled = !loading && webhookUrl.isNotBlank()
                ) { Text("حفظ وعرض السر مرة واحدة") }
            },
            dismissButton = {
                Row {
                    if (bot.webhookUrl.isNotBlank()) {
                        TextButton(
                            enabled = !loading,
                            onClick = {
                                webhookFor = null
                                runAction({
                                    HostedClient.deleteBotWebhook(url, token(), bot.id)
                                    "أُزيل Webhook من @${bot.username}."
                                })
                            }
                        ) { Text("إزالة") }
                    }
                    TextButton(onClick = { webhookFor = null }) { Text("إلغاء") }
                }
            }
        )
    }

    auditLines?.let { lines ->
        AlertDialog(
            onDismissRequest = { auditLines = null },
            title = { Text("سجل تدقيق المحرك 📜") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    if (lines.isEmpty()) {
                        Text("لا أحداث مسجلة بعد.", fontSize = 14.sp)
                    }
                    lines.take(80).forEach { line ->
                        Text("• $line", fontSize = 13.sp, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { auditLines = null }) { Text("إغلاق") }
            }
        )
    }
}
