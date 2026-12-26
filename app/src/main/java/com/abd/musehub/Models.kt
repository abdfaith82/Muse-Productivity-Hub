package com.abd.musehub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

// ---------- النماذج ----------

internal data class Account(
    val id: String,
    val name: String,
    val emailLabel: String = "",
    val role: String = "منفذ",
    val group: String = "عام",
    val colorHex: String = "#0E7C66",
    val notes: String = "",
    val status: String = "جاهز",
    val lastOpened: Long = 0L,
    // بروكسي خاص بالحساب (v3.7): كلمة المرور في SecureStore فقط، لا هنا ولا في النسخ الاحتياطي
    val proxyEnabled: Boolean = false,
    val proxyType: String = "http", // http / socks5
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUser: String = ""
)

/** بروكسي محفوظ في قائمة عبد لاختياره عند تحرير حساب. كلمة المرور مشفرة في SecureStore. */
internal data class ProxyEntry(
    val id: String,
    val type: String = "http",
    val host: String,
    val port: Int,
    val user: String = ""
)

internal data class TaskItem(
    val id: String,
    val title: String,
    val goal: String = "",
    val priority: String = "متوسطة",
    val due: String = "",
    val status: String = "قيد الانتظار",
    val accountId: String = "",
    val dependsOnId: String = "",
    val checklist: List<String> = emptyList(),
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    // v3.23: مصدر الاستخراج من غرفة + تذكير اختياري
    val sourceRoomKey: String = "",
    val sourceRoomName: String = "",
    val sourceMsgId: String = "",
    val sourceKind: String = "", // مهمة/قرار/موعد/سؤال معلق
    val remindAt: Long = 0L
)

internal data class RoomMember(val accountId: String, val role: String)

internal data class Room(
    val id: String,
    val name: String,
    val goal: String = "",
    val members: List<RoomMember> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

internal data class QueueItem(
    val id: String,
    val roomId: String,
    val accountId: String,
    val role: String,
    val prompt: String,
    val status: String = "بانتظار الإرسال",
    val createdAt: Long = System.currentTimeMillis(),
    val messageId: String = ""
)

// ---------- محرك التراسل Relay Engine ----------
internal data class RelayMessage(
    val id: String,
    val taskId: String = "",
    val roomId: String = "",
    val fromAccountId: String = "",
    val fromRole: String = "المنسق",
    val toAccountId: String = "",
    val toRole: String = "",
    val kind: String = "أمر", // أمر/حزمة سياق/نتيجة/مراجعة/سؤال/قرار/تنبيه
    val text: String,
    val status: String = "queued", // queued/copied/opened/sent/waiting/result_received/acked/done/skipped/failed
    val parentId: String = "",
    val resultId: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val copiedAt: Long = 0L,
    val openedAt: Long = 0L,
    val sentAt: Long = 0L,
    val waitingSince: Long = 0L,
    val ackedAt: Long = 0L,
    val doneAt: Long = 0L
)

internal data class BotEntry(
    val id: String,
    val fromBot: Boolean,
    val text: String,
    val createdAt: Long = System.currentTimeMillis()
)

internal val RELAY_KINDS = listOf("أمر", "حزمة سياق", "نتيجة", "مراجعة", "سؤال", "قرار", "تنبيه")
internal fun relayStatusAr(status: String): String = when (status) {
    "queued" -> "في الانتظار"
    "copied" -> "نُسخت"
    "opened" -> "فُتح الحساب"
    "sent" -> "أُرسلت بيدك"
    "waiting" -> "بانتظار نتيجة"
    "result_received" -> "وصلت النتيجة"
    "acked" -> "اعتُمدت"
    "done" -> "منجزة"
    "skipped" -> "تم تخطيها"
    "failed" -> "تعثرت"
    else -> status
}

internal data class PromptTemplate(
    val id: String,
    val title: String,
    val category: String = "عام",
    val body: String,
    val builtin: Boolean = false
)

internal data class ResultItem(
    val id: String,
    val title: String,
    val body: String,
    val taskId: String = "",
    val accountId: String = "",
    val rating: Int = 0,
    val tags: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val messageId: String = ""
)

internal data class Settings(
    val darkMode: Boolean? = null,
    val maxActiveSessions: Int = 3,
    val secureScreen: Boolean = false,
    val pinHash: String = "",
    val stuckHours: Int = 24,
    val autoHandoff: Boolean = true,
    val localAlerts: Boolean = true,
    val engineMaxTurns: Int = 6,
    val engineTokenBudget: Int = 20000,
    val engineCooldownSec: Int = 2,
    val engineRequireApproval: Boolean = false,
    val hostedUrl: String = "",
    val hostedMode: String = "محلي",
    val localApiPort: Int = 8787,
    val localApiLan: Boolean = false,
    // v3.9: تجربة جافة قبل التنفيذ + بوت سريع اختياري لفهم الأوامر الصوتية
    val dryRunEnabled: Boolean = true,
    val voiceFastBotId: String = "",
    // v3.15: وضع أداء يخفف الرسوم والحركات لتصفح أخف
    val performanceMode: Boolean = false,
    // v3.17: عمل في الخلفية + عدم إزعاج + نسخ احتياطي مجدول + ملخص يومي
    val backgroundEnabled: Boolean = false,
    val dndEnabled: Boolean = false,
    val dndStartHour: Int = 23,
    val dndEndHour: Int = 7,
    val autoBackupEnabled: Boolean = true,
    val dailySummaryEnabled: Boolean = true,
    // v3.24: حماية حقن الأوامر + إمكانية وصول + وضع بيانات خفيفة
    val injectionGuardEnabled: Boolean = true,
    val injectionSensitivity: String = "متوسطة", // منخفضة/متوسطة/عالية
    val lowDataMode: Boolean = false,
    val highContrast: Boolean = false,
    val largeTouchTargets: Boolean = true,
    val largeText: Boolean = false,
    // v3.28: محرك الدعم — مرآة Turso من الهاتف؛ التوكن في SecureStore فقط
    val supportEnabled: Boolean = false,
    val tursoUrl: String = ""
)

internal data class AppData(
    val accounts: List<Account> = emptyList(),
    val tasks: List<TaskItem> = emptyList(),
    val rooms: List<Room> = emptyList(),
    val queue: List<QueueItem> = emptyList(),
    val templates: List<PromptTemplate> = emptyList(),
    val results: List<ResultItem> = emptyList(),
    val mergeNote: String = "",
    val settings: Settings = Settings(),
    val messages: List<RelayMessage> = emptyList(),
    val botLog: List<BotEntry> = emptyList(),
    val bots: List<BotDef> = emptyList(),
    val chatRooms: List<ChatRoomDef> = emptyList(),
    val chatMsgs: List<ChatMsg> = emptyList(),
    val botUpdates: List<BotUpdate> = emptyList(),
    val pendingRuns: List<PendingRun> = emptyList(),
    val engineLogs: List<EngineLog> = emptyList(),
    val typingBots: List<String> = emptyList(),
    val nextUpdateId: Long = 1L,
    val nextChatId: Long = 1001L,
    val hostedLinks: List<HostedBotLink> = emptyList(),
    val customReadyTemplates: List<ReadyTemplate> = emptyList(),
    val proxies: List<ProxyEntry> = emptyList(),
    val attachments: List<RoomAttachment> = emptyList(), // v3.11: لا تدخل النسخ الاحتياطي
    val polls: List<RoomPoll> = emptyList(), // v3.16
    val hostedDrafts: List<RoomDraft> = emptyList(), // v3.16: مسودات الغرف المستضافة
    // v3.23: حزمة الذكاء الأولى
    val memoryFacts: List<MemoryFact> = emptyList(),
    val roomSummaries: List<RoomSummary> = emptyList(),
    val scheduledJobs: List<ScheduledJob> = emptyList(),
    val pendingApprovals: List<PendingApproval> = emptyList(),
    // v3.24: جودة البوتات + تفضيلات الغرف المستضافة + حالة صندوق الوارد
    val botQuality: List<BotQualityEvent> = emptyList(),
    val hostedRoomPrefs: List<HostedRoomPref> = emptyList(),
    val inboxStates: List<InboxState> = emptyList(),
    // v3.25: لوحة مهام موحدة + استوديو محتوى Arab AI Lab
    val jobRecords: List<JobRecord> = emptyList(),
    val studioItems: List<StudioItem> = emptyList(),
    val contentDrafts: List<ContentDraft> = emptyList(),
    // v3.27: بيانات خزنة مفاتيح عمال MCP الوصفية فقط؛ السر في SecureStore
    // المشفر ولا يدخل النسخ الاحتياطي أبدًا.
    val mcpVault: List<McpVaultEntry> = emptyList()
)

/** بند خزنة مفتاح عامل MCP (v3.27): وصف فقط، السر في SecureStore. */
internal data class McpVaultEntry(
    val id: String,
    val name: String,
    val scopes: String = "read",
    val rateLimit: Int = 60,
    val expiresAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

/** مرفق غرفة لدراسة الفريق (v3.11): الأصل في filesDir، والنص المستخرج محلي. */
internal data class RoomAttachment(
    val id: String,
    val roomKey: String, // room.id محليًا، أو hosted:<id>، أو pending للمشارك الوارد
    val roomName: String = "",
    val fileName: String,
    val mime: String = "",
    val sizeBytes: Long = 0L,
    val kind: String = "text", // text/pdf/image/video/audio/archive/apk/docx/xlsx/pptx/odt/other
    val extractedText: String = "",
    val outline: String = "",
    val chunkCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val durationMs: Long = 0L, // v3.12: فيديو/صوت
    val width: Int = 0,
    val height: Int = 0,
    val detail: String = "" // وصف محلي: إطارات/شجرة أرشيف/وصف APK
)

/** ربط بوت محلي ببوت مستضاف على Cloudflare. توكن البوت المستضاف في SecureStore فقط، لا هنا. */
internal data class HostedBotLink(
    val localBotId: String,
    val hostedBotId: String,
    val username: String,
    val offset: Long = 0L
)

// ---------- القوالب الجاهزة (v3.5): فرق وبوتات وغرف ورسائل — بلا أسرار أبدًا ----------
internal data class TemplateBot(
    val name: String,
    val username: String,
    val role: String = "منفذ",
    val providerLabel: String = "Gemini",
    val modelHint: String = "",
    val systemPrompt: String = "",
    val privacyMode: Boolean = false,
    val listenMode: String = "mention", // mention/keywords/summary/auto/silent
    val listenKeywords: String = "",
    val icon: String = "🤖",
    val colorHex: String = "#0E7C66"
)

internal data class ReadyTemplate(
    val id: String,
    val title: String,
    val category: String = "فريق", // فريق/بوت/غرفة/رسالة
    val description: String = "",
    val bots: List<TemplateBot> = emptyList(),
    val roomName: String = "",
    val roomMode: String = "منشن فقط",
    val roomTopic: String = "",
    val testMessage: String = "",
    val maxTurns: Int = 6,
    val builtin: Boolean = false
)


// ---------- محرك بوتات عبد: غرف شات وبوتات نماذج ----------
internal data class BotDef(
    val id: String,
    val name: String,
    val username: String,
    val role: String = "منفذ",
    val description: String = "",
    val colorHex: String = "#0E7C66",
    val icon: String = "🤖",
    val kind: String = "api", // muse/api/webhook/local/human
    val accountId: String = "",
    val provider: String = "openai", // openai/gemini/anthropic (openai = متوافق مع OpenAI)
    val baseUrl: String = "https://api.openai.com/v1",
    val model: String = "",
    val systemPrompt: String = "",
    val temperature: Double = 0.7,
    val maxTokens: Int = 4096,
    val webhookUrl: String = "",
    val localReply: String = "",
    val commands: String = "/help - مساعدة\n/status - الحالة",
    val tokenHash: String = "",
    val enabled: Boolean = true,
    val autoReply: Boolean = true,
    val canTrigger: String = "", // usernames مفصولة بفواصل، فارغ = الكل
    val updateOffset: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val msgCount: Int = 0,
    val totalTokens: Long = 0L,
    val totalLatencyMs: Long = 0L,
    val errorCount: Int = 0,
    val lastError: String = "",
    // خيارات BotFather عبد للبوتات المحلية (v3.4)
    val shortDescription: String = "",
    val privacyMode: Boolean = true,
    val allowJoinGroups: Boolean = true,
    val modelTestedAt: Long = 0L, // آخر اختبار نموذج ناجح (v3.10)
    // v3.19: تفاعلات البوت التلقائية على الرسائل
    val reactionsEnabled: Boolean = true,
    val reactionStyle: String = "auto", // auto/minimal/expressive
    // v3.34: إيقاف مؤقت لكل بوت لحاله — مميز عن enabled (المعطّل):
    // الموقوف لا يُنادى ولا يستهلك مفتاحه، وكل إعداداته محفوظة للإرجاع
    // بكبسة واحدة بلا إعادة إدخال. محفوظ في hub-data فيبقى بعد إعادة الفتح.
    val paused: Boolean = false,
    val pausedAt: Long = 0L
)

internal data class ChatRoomDef(
    val id: String,
    val chatId: Long,
    val name: String,
    val topic: String = "",
    val memberBotIds: List<String> = emptyList(),
    val mode: String = "منشن فقط", // منشن فقط/بث ثم دمج/خط إنتاج/مناظرة/مشرف يلخص
    val moderatorBotId: String = "",
    val pinnedMessageId: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    // v3.16: تفضيلات غرفة عالمية
    val pinnedRoom: Boolean = false,
    val muted: Boolean = false,
    val archived: Boolean = false,
    val draft: String = "",
    val lastReadAt: Long = 0L
)

internal data class ChatButton(val label: String, val data: String)

internal data class ChatMsg(
    val id: String,
    val roomId: String,
    val fromBotId: String = "", // فارغ = عبد
    val fromName: String = "عبد",
    val text: String,
    val replyToId: String = "",
    val threadId: String = "",
    val buttons: List<ChatButton> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val runId: String = "",
    val tokens: Int = 0,
    val latencyMs: Long = 0L,
    val error: String = "",
    val attachmentId: String = "", // v3.11
    val attachmentName: String = "",
    // v3.16: تفاعلات "👍:2,❤️:1" وتعديل وحذف ناعم واستطلاع
    val reactions: String = "",
    val reactionActors: String = "", // v3.19 JSON {"👀":["@bot"]}
    val editedAt: Long = 0L,
    val deleted: Boolean = false,
    val pollId: String = ""
)

/** استطلاع رأي داخل غرفة (v3.16): تصويت عبد محلي، والنسب فورية. */
internal data class RoomPoll(
    val id: String,
    val roomKey: String,
    val question: String,
    val options: List<String> = emptyList(),
    val votes: List<Int> = emptyList(), // لكل خيار عدد أصوات
    val myVote: Int = -1,
    val createdAt: Long = System.currentTimeMillis()
)

/** مسودة/حالة غرفة مستضافة محفوظة محليًا (v3.16). */
internal data class RoomDraft(val roomKey: String, val text: String = "")

/** ذاكرة عبد والفريق (v3.23): حقيقة/تفضيل/قرار/قاعدة يوافق عليها عبد بنفسه.
 *  لا حفظ تلقائي من محتوى غير موثوق أبدًا. roomKey فارغ = كل الغرف. */
internal data class MemoryFact(
    val id: String,
    val kind: String = "حقيقة", // حقيقة/تفضيل/قرار/قاعدة
    val text: String,
    val roomKey: String = "",
    val roomName: String = "",
    val expiresAt: Long = 0L, // 0 = بلا انتهاء
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

/** ملخص حي لغرفة (v3.23): ضغط سياق قابل للتحرير، والأصل باقٍ للبحث. */
internal data class RoomSummary(
    val roomKey: String, // room.id محليًا أو hosted:<id>
    val roomName: String = "",
    val goal: String = "",
    val decisions: String = "",
    val openTasks: String = "",
    val lastResults: String = "",
    val msgCountAt: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

/** مهمة/رسالة مجدولة بموافقة (v3.23). */
internal data class ScheduledJob(
    val id: String,
    val title: String,
    val kind: String = "رسالة", // رسالة/سير عمل
    val roomKey: String = "", // room.id أو hosted:<id>
    val roomName: String = "",
    val text: String = "",
    val steps: String = "", // خطوات سير العمل سطرًا سطرًا
    val repeat: String = "مرة", // مرة/يوميًا/أسبوعيًا
    val nextAt: Long = 0L,
    val enabled: Boolean = true,
    val requireApproval: Boolean = true,
    val lastRunAt: Long = 0L,
    val lastResult: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

/** نقطة موافقة قبل إرسال/نشر خارجي (v3.23). */
internal data class PendingApproval(
    val id: String,
    val jobId: String = "",
    val title: String,
    val text: String,
    val roomKey: String = "",
    val roomName: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

/** حدث جودة بوت (v3.24): سجل محلي بلا أسرار ولا نص رد كامل. */
internal data class BotQualityEvent(
    val id: String,
    val botId: String = "",
    val botName: String = "",
    val username: String = "",
    val model: String = "",
    val roomKey: String = "",
    val roomName: String = "",
    val messageId: String = "",
    val kind: String = "reply", // reply/test/rating
    val latencyMs: Long = 0L,
    val tokens: Int = 0,
    val success: Boolean = true,
    val error: String = "",
    val rating: Int = 0, // 1 = 👍، -1 = 👎، 0 = بلا تقييم
    val createdAt: Long = System.currentTimeMillis()
)

/** تفضيلات غرفة مستضافة محلية (v3.24): غير مقروء وكتم وأرشفة وتثبيت. */
internal data class HostedRoomPref(
    val roomId: String,
    val roomName: String = "",
    val muted: Boolean = false,
    val archived: Boolean = false,
    val pinned: Boolean = false,
    val lastReadAt: Long = 0L
)

/** إخفاء/تأجيل بند صندوق وارد موحد (v3.24). */
internal data class InboxState(
    val itemId: String,
    val dismissedAt: Long = 0L,
    val snoozedUntil: Long = 0L
)

/** سجل عمل في لوحة المهام الموحدة (v3.25): تنزيل/توليد استوديو/عمل خارجي.
 *  status: queued/running/done/failed/download_ready/approval/cancelled */
internal data class JobRecord(
    val id: String,
    val title: String,
    val kind: String = "عمل", // تنزيل/استوديو/MCP/يدوي
    val status: String = "queued",
    val detail: String = "",
    val sourceScreen: String = "", // JOBS/STUDIO/MEDIA/HOSTED...
    val sourceId: String = "",
    val roomKey: String = "",
    val retryText: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/** عنصر استوديو محتوى (v3.25): شخصية/صوت/أسلوب/قالب UGC قابل للتحرير. */
internal data class StudioItem(
    val id: String,
    val kind: String = "شخصية", // شخصية/صوت/أسلوب/قالب
    val title: String,
    val body: String = "",
    val botId: String = "",
    val roomKey: String = "",
    val roomName: String = "",
    val builtin: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

/** مسودة محتوى استوديو (v3.25): مراجعة وموافقة عبد قبل أي نشر، بلا نشر تلقائي. */
internal data class ContentDraft(
    val id: String,
    val title: String,
    val topic: String = "",
    val templateId: String = "",
    val personaId: String = "",
    val body: String = "",
    val history: String = "", // نسخ سابقة مفصولة بـ \n---نسخة---\n
    val status: String = "مسودة", // مسودة/معتمدة/مرفوضة
    val botId: String = "",
    val roomKey: String = "",
    val roomName: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

internal data class BotUpdate(
    val updateId: Long,
    val botId: String,
    val roomId: String,
    val messageId: String = "",
    val kind: String = "message", // message/callback_query
    val text: String = "",
    val fromName: String = "",
    val callbackData: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

internal data class PendingRun(
    val id: String,
    val roomId: String,
    val triggerMessageId: String,
    val summary: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

internal data class EngineLog(
    val id: String,
    val text: String,
    val isError: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

internal val BOT_KINDS = listOf("api", "muse", "webhook", "local", "human")
internal fun botKindAr(kind: String): String = when (kind) {
    "api" -> "نموذج API تلقائي"
    "muse" -> "حساب Muse"
    "webhook" -> "وكيل Webhook"
    "local" -> "بوت محلي/قواعد"
    "human" -> "إنسان"
    else -> kind
}
internal val ROOM_MODES = listOf("منشن فقط", "بث ثم دمج", "خط إنتاج", "مناظرة", "مشرف يلخص")
internal val PROVIDER_PRESETS = listOf(
    Triple("OpenAI", "openai", "https://api.openai.com/v1"),
    Triple("Groq", "openai", "https://api.groq.com/openai/v1"),
    Triple("OpenRouter", "openai", "https://openrouter.ai/api/v1"),
    Triple("DeepSeek", "openai", "https://api.deepseek.com/v1"),
    Triple("Qwen", "openai", "https://dashscope.aliyuncs.com/compatible-mode/v1"),
    Triple("xAI Grok", "openai", "https://api.x.ai/v1"),
    Triple("Gemini", "gemini", "https://generativelanguage.googleapis.com/v1beta"),
    Triple("Anthropic Claude", "anthropic", "https://api.anthropic.com/v1"),
    Triple("مخصص متوافق OpenAI", "openai", "")
)

/** اسم نموذج افتراضي لكل مزود حتى لا يولد بوت API باسم نموذج فارغ أبدًا (v3.6).
 *  زر «جلب النماذج المتاحة» يصححه من مفتاح عبد نفسه إن تغيرت أسماء المزود. */
internal val DEFAULT_MODELS = mapOf(
    "Gemini" to "gemini-2.5-flash",
    "Groq" to "llama-3.3-70b-versatile",
    "OpenRouter" to "openrouter/free",
    "OpenAI" to "gpt-4o-mini",
    "DeepSeek" to "deepseek-chat",
    "Qwen" to "qwen-plus",
    "xAI Grok" to "grok-4.3",
    "Anthropic Claude" to "claude-haiku-4-5"
)

/** افتراضيات قديمة لم تعد صالحة — تُستبدل بالافتراضي الحالي عند اختيار المزود (v3.8). */
internal val STALE_DEFAULT_MODELS = setOf(
    "meta-llama/llama-3.3-70b-instruct:free", "grok-3-mini", "claude-3-5-haiku-latest",
    // v3.15: أسماء وهمية لا وجود لها عند المزود (سببت أخطاء 503/404 متكررة)
    "gemini-4-hydrogen", "gemini-4", "gemini-3-pro", "gpt-6", "claude-5"
)

internal fun defaultModelForLabel(label: String): String = DEFAULT_MODELS[label] ?: ""

internal fun defaultModelFor(provider: String, baseUrl: String): String =
    PROVIDER_PRESETS.firstOrNull { it.third.isNotBlank() && it.third == baseUrl.trim().trimEnd('/') }
        ?.let { DEFAULT_MODELS[it.first] }
        ?: when (provider) {
            "gemini" -> DEFAULT_MODELS.getValue("Gemini")
            "anthropic" -> DEFAULT_MODELS.getValue("Anthropic Claude")
            else -> DEFAULT_MODELS.getValue("OpenAI")
        }

internal fun sha256Raw(text: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
}

internal val ROLES = listOf("مخطط", "باحث", "منفذ", "مراجع", "وسائط", "مخصص")
internal val ACCOUNT_STATUSES = listOf("جاهز", "مشغول", "يحتاج تسجيل دخول", "موقوف مؤقتًا")
internal val TASK_STATUSES = listOf("قيد الانتظار", "جارية", "بانتظار نتيجة", "منجزة", "مؤجلة")
internal val PRIORITIES = listOf("عالية", "متوسطة", "منخفضة")
internal val QUEUE_STATUSES = listOf("بانتظار الإرسال", "أُرسل", "تم", "تخطي")
internal val ACCOUNT_COLORS = listOf("#0E7C66", "#1565C0", "#6A1B9A", "#C62828", "#EF6C00", "#2E7D32", "#00838F", "#5D4037")

internal fun newId(): String = System.currentTimeMillis().toString(36) + "-" + (1000..9999).random().toString()

internal fun sha256(text: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(("musehub-pin:" + text).toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
}

internal fun builtinTemplates(): List<PromptTemplate> = listOf(
    PromptTemplate(
        id = "builtin-app",
        title = "تطوير تطبيق أندرويد",
        category = "تطوير",
        body = "أنت مهندس أندرويد خبير. الهدف: {الهدف}\nالسياق: {السياق}\nالمطلوب: خطة تنفيذ عملية خطوة بخطوة، ثم الكود أو التعديلات اللازمة، مع ذكر المخاطر وكيف نتحقق من النجاح على الهاتف.\nالمخرجات: {المخرجات}\nلا تخترع واجهات برمجية غير موجودة؛ إن لم تكن متأكدًا من API فقل ذلك واقترح التحقق منها.",
        builtin = true
    ),
    PromptTemplate(
        id = "builtin-research",
        title = "بحث وتحقق من ادعاء",
        category = "بحث",
        body = "ابحث وتحقق بعمق من: {الهدف}\nالسياق: {السياق}\nافصل بين: ما هو مثبت بمصادر، وما هو ادعاء تسويقي، وما لم يمكن التحقق منه. اذكر المصادر وتواريخها، ولا تعتمد على منشور واحد.\nالمخرجات: {المخرجات}",
        builtin = true
    ),
    PromptTemplate(
        id = "builtin-reel",
        title = "ريل عربي قصير",
        category = "محتوى",
        body = "اكتب سكربت ريل عربي باللهجة الشامية مدته 20-30 ثانية عن: {الهدف}\nالسياق: {السياق}\nالمطلوب: خطاف قوي في أول 3 ثوانٍ، فكرة واحدة فقط، مثال عملي، وخاتمة بسؤال للمتابعين. أضف نص الكابشن المقترح والهاشتاغات.\nالمخرجات: {المخرجات}",
        builtin = true
    ),
    PromptTemplate(
        id = "builtin-review",
        title = "مراجعة نقدية صريحة",
        category = "مراجعة",
        body = "راجع العمل التالي نقديًا وبصراحة، دون مجاملة: {الهدف}\nالسياق: {السياق}\nاذكر: أقوى 3 نقاط، أخطر 3 مشاكل مرتبة بالأثر، وما الذي يجب إصلاحه أولًا قبل أي شيء آخر، مع نسخة محسنة من أضعف جزء.\nالمخرجات: {المخرجات}",
        builtin = true
    ),
    PromptTemplate(
        id = "builtin-fiverr",
        title = "عرض Fiverr احترافي",
        category = "عمل حر",
        body = "اكتب عرض خدمة Fiverr احترافيًا بالإنجليزية عن: {الهدف}\nالسياق: {السياق}\nالمطلوب: عنوان واضح، وصف يركز على فائدة العميل، 3 باقات بأسعار ومدد، أسئلة شائعة، دون وعود مبالغ فيها.\nالمخرجات: {المخرجات}",
        builtin = true
    ),
    PromptTemplate(
        id = "builtin-summary",
        title = "تلخيص تنفيذي واتخاذ قرار",
        category = "إدارة",
        body = "لخص الموضوع التالي تلخيصًا تنفيذيًا: {الهدف}\nالسياق: {السياق}\nالمطلوب: الخلاصة في 3 أسطر، أهم الحقائق، الخيارات المتاحة مع مزايا وعيوب كل خيار، وتوصية واحدة مبررة والخطوة التالية مباشرة.\nالمخرجات: {المخرجات}",
        builtin = true
    )
)

internal fun rolePrompt(role: String, roomName: String, goal: String): String {
    val roleInstruction = when (role) {
        "مخطط" -> "دورك مخطط: حوّل الهدف إلى خطة عملية مرتبة بالخطوات والأولويات، واذكر ما يحتاجه كل دور آخر من مدخلات."
        "باحث" -> "دورك باحث: اجمع الحقائق والمصادر ذات الصلة، وتحقق من الادعاءات، وافصل المثبت عن غير المؤكد."
        "منفذ" -> "دورك منفذ: نفّذ المطلوب مباشرة وأنتج المخرجات النهائية جاهزة للاستخدام، مع شرح موجز لما فعلته."
        "مراجع" -> "دورك مراجع نقدي: افحص النتائج والخطة بحثًا عن الأخطاء والمخاطر والثغرات، واقترح إصلاحات محددة مرتبة بالأثر."
        "وسائط" -> "دورك وسائط: أنتج أو صِف بدقة الصور/الفيديو/الصوت المطلوب، مع نصوص بديلة وكابشنات جاهزة للنشر."
        else -> "دورك مخصص: ساهم بأفضل ما تستطيع لتحقيق الهدف، واذكر حدود ما تستطيع فعله بصراحة."
    }
    return "أنت عضو في غرفة عمل «$roomName» ضمن منظومة إنتاجية.\n$roleInstruction\nالهدف المشترك: $goal\nالتزم بدورك فقط، واختم ردك بسطر «الخلاصة:» ثم أهم نتيجة، وسطر «التالي:» ثم الخطوة المقترحة التالية."
}

internal fun fillTemplate(body: String, goal: String, context: String, outputs: String): String =
    body.replace("{الهدف}", goal.ifBlank { "—" })
        .replace("{السياق}", context.ifBlank { "—" })
        .replace("{المخرجات}", outputs.ifBlank { "—" })

// ---------- الحفظ المحلي JSON ----------

internal object Store {
    private fun file(ctx: Context): File = File(ctx.filesDir, "hub-data.json")

    fun load(ctx: Context): AppData {
        val f = file(ctx)
        if (!f.exists()) {
            val fresh = AppData(templates = builtinTemplates())
            save(ctx, fresh)
            return fresh
        }
        return try {
            val loaded = fromJson(JSONObject(f.readText(Charsets.UTF_8)))
            // ترحيل v3.13: بوت API قائم باسم نموذج فارغ أو افتراضي قديم
            // يُملأ بالافتراضي الصحيح لمزوده ويُحفظ، فلا يرد «اسم النموذج فارغ» أبدًا.
            val migratedBots = loaded.bots.map { bot ->
                if (bot.kind == "api" && (bot.model.isBlank() || bot.model in STALE_DEFAULT_MODELS)) {
                    bot.copy(model = defaultModelFor(bot.provider, bot.baseUrl))
                } else bot
            }
            if (migratedBots != loaded.bots) {
                val migrated = loaded.copy(bots = migratedBots)
                save(ctx, migrated)
                migrated
            } else loaded
        } catch (e: Exception) {
            // v3.20: لا نضيع ملفًا تالفًا بصمت؛ نحفظ نسخة منه قبل أي حفظ جديد
            try {
                val bak = File(ctx.filesDir, "hub-data-corrupt-${System.currentTimeMillis()}.json")
                f.copyTo(bak, overwrite = false)
            } catch (ignored: Exception) { }
            AppData(templates = builtinTemplates())
        }
    }

    fun lastModified(ctx: Context): Long = file(ctx).lastModified()

    // v3.15: الحفظ على خيط خلفي واحد — لا تجميد لواجهة التصفح عند كل تحديث
    private val saveExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var pendingSave: AppData? = null

    fun save(ctx: Context, data: AppData) {
        val appCtx = ctx.applicationContext
        pendingSave = data
        saveExecutor.execute {
            val snapshot = pendingSave ?: return@execute
            pendingSave = null
            try {
                // v3.20: كتابة ذرية حتى لا يفسد الملف إن قُتل التطبيق أثناء الحفظ
                val tmp = File(appCtx.filesDir, "hub-data.json.tmp")
                tmp.writeText(toJson(snapshot).toString(), Charsets.UTF_8)
                if (!tmp.renameTo(file(appCtx))) {
                    file(appCtx).writeText(toJson(snapshot).toString(), Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (e: Exception) {
                // الحفظ المحلي فشل؛ تبقى البيانات في الذاكرة لهذه الجلسة
            }
        }
    }

    fun exportJson(data: AppData): String = toJson(data, includePin = false).toString(2)

    fun importJson(text: String): AppData? = try {
        fromJson(JSONObject(text))
    } catch (e: Exception) {
        null
    }

    private fun toJson(d: AppData, includePin: Boolean = true): JSONObject {
        val o = JSONObject()
        o.put("version", 3)
        o.put("note", "بيانات وصفية فقط — لا كوكيز ولا جلسات ولا كلمات مرور")
        o.put("accounts", JSONArray().apply {
            d.accounts.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id); put("name", a.name); put("emailLabel", a.emailLabel)
                    put("role", a.role); put("group", a.group); put("colorHex", a.colorHex)
                    put("notes", a.notes); put("status", a.status); put("lastOpened", a.lastOpened)
                    if (includePin) {
                        put("proxyEnabled", a.proxyEnabled); put("proxyType", a.proxyType)
                        put("proxyHost", a.proxyHost); put("proxyPort", a.proxyPort)
                        put("proxyUser", a.proxyUser)
                    }
                })
            }
        })
        o.put("tasks", JSONArray().apply {
            d.tasks.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id); put("title", t.title); put("goal", t.goal)
                    put("priority", t.priority); put("due", t.due); put("status", t.status)
                    put("accountId", t.accountId); put("dependsOnId", t.dependsOnId)
                    put("checklist", JSONArray(t.checklist)); put("notes", t.notes)
                    put("createdAt", t.createdAt)
                    put("sourceRoomKey", t.sourceRoomKey); put("sourceRoomName", t.sourceRoomName)
                    put("sourceMsgId", t.sourceMsgId); put("sourceKind", t.sourceKind)
                    put("remindAt", t.remindAt)
                })
            }
        })
        o.put("rooms", JSONArray().apply {
            d.rooms.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("name", r.name); put("goal", r.goal)
                    put("createdAt", r.createdAt)
                    put("members", JSONArray().apply {
                        r.members.forEach { m ->
                            put(JSONObject().apply { put("accountId", m.accountId); put("role", m.role) })
                        }
                    })
                })
            }
        })
        o.put("queue", JSONArray().apply {
            d.queue.forEach { q ->
                put(JSONObject().apply {
                    put("id", q.id); put("roomId", q.roomId); put("accountId", q.accountId)
                    put("role", q.role); put("prompt", q.prompt); put("status", q.status)
                    put("createdAt", q.createdAt); put("messageId", q.messageId)
                })
            }
        })
        o.put("templates", JSONArray().apply {
            d.templates.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id); put("title", t.title); put("category", t.category)
                    put("body", t.body); put("builtin", t.builtin)
                })
            }
        })
        o.put("results", JSONArray().apply {
            d.results.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("title", r.title); put("body", r.body)
                    put("taskId", r.taskId); put("accountId", r.accountId)
                    put("rating", r.rating); put("tags", r.tags); put("createdAt", r.createdAt); put("messageId", r.messageId)
                })
            }
        })
        o.put("messages", JSONArray().apply {
            d.messages.forEach { m ->
                put(JSONObject().apply {
                    put("id", m.id); put("taskId", m.taskId); put("roomId", m.roomId)
                    put("fromAccountId", m.fromAccountId); put("fromRole", m.fromRole)
                    put("toAccountId", m.toAccountId); put("toRole", m.toRole)
                    put("kind", m.kind); put("text", m.text); put("status", m.status)
                    put("parentId", m.parentId); put("resultId", m.resultId)
                    put("createdAt", m.createdAt); put("updatedAt", m.updatedAt)
                    put("copiedAt", m.copiedAt); put("openedAt", m.openedAt)
                    put("sentAt", m.sentAt); put("waitingSince", m.waitingSince)
                    put("ackedAt", m.ackedAt); put("doneAt", m.doneAt)
                })
            }
        })
        o.put("botLog", JSONArray().apply {
            d.botLog.takeLast(200).forEach { b ->
                put(JSONObject().apply {
                    put("id", b.id); put("fromBot", b.fromBot); put("text", b.text)
                    put("createdAt", b.createdAt)
                })
            }
        })
        o.put("bots", JSONArray().apply {
            d.bots.forEach { b ->
                put(JSONObject().apply {
                    put("id", b.id); put("name", b.name); put("username", b.username)
                    put("role", b.role); put("description", b.description); put("colorHex", b.colorHex)
                    put("icon", b.icon); put("kind", b.kind); put("accountId", b.accountId)
                    put("provider", b.provider); put("baseUrl", b.baseUrl); put("model", b.model)
                    put("systemPrompt", b.systemPrompt); put("temperature", b.temperature)
                    put("maxTokens", b.maxTokens); put("webhookUrl", b.webhookUrl)
                    put("localReply", b.localReply); put("commands", b.commands)
                    if (includePin) put("tokenHash", b.tokenHash)
                    put("enabled", b.enabled); put("autoReply", b.autoReply)
                    put("paused", b.paused); put("pausedAt", b.pausedAt)
                    put("reactionsEnabled", b.reactionsEnabled); put("reactionStyle", b.reactionStyle)
                    put("canTrigger", b.canTrigger); put("updateOffset", b.updateOffset)
                    put("createdAt", b.createdAt); put("msgCount", b.msgCount)
                    put("totalTokens", b.totalTokens); put("totalLatencyMs", b.totalLatencyMs)
                    put("errorCount", b.errorCount); put("lastError", b.lastError)
                    put("shortDescription", b.shortDescription)
                    put("privacyMode", b.privacyMode); put("allowJoinGroups", b.allowJoinGroups)
                    put("modelTestedAt", b.modelTestedAt)
                })
            }
        })
        o.put("chatRooms", JSONArray().apply {
            d.chatRooms.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("chatId", r.chatId); put("name", r.name)
                    put("topic", r.topic); put("memberBotIds", JSONArray(r.memberBotIds))
                    put("mode", r.mode); put("moderatorBotId", r.moderatorBotId)
                    put("pinnedMessageId", r.pinnedMessageId); put("createdAt", r.createdAt)
                    put("pinnedRoom", r.pinnedRoom); put("muted", r.muted); put("archived", r.archived)
                    put("draft", r.draft); put("lastReadAt", r.lastReadAt)
                })
            }
        })
        o.put("chatMsgs", JSONArray().apply {
            d.chatMsgs.takeLast(3000).forEach { m ->
                put(JSONObject().apply {
                    put("id", m.id); put("roomId", m.roomId); put("fromBotId", m.fromBotId)
                    put("fromName", m.fromName); put("text", m.text); put("replyToId", m.replyToId)
                    put("threadId", m.threadId); put("createdAt", m.createdAt); put("runId", m.runId)
                    put("tokens", m.tokens); put("latencyMs", m.latencyMs); put("error", m.error)
                    put("attachmentId", m.attachmentId); put("attachmentName", m.attachmentName)
                    put("reactions", m.reactions); put("reactionActors", m.reactionActors); put("editedAt", m.editedAt)
                    put("deleted", m.deleted); put("pollId", m.pollId)
                    put("buttons", JSONArray().apply {
                        m.buttons.forEach { btn -> put(JSONObject().apply { put("label", btn.label); put("data", btn.data) }) }
                    })
                })
            }
        })
        o.put("polls", JSONArray().apply {
            d.polls.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id); put("roomKey", p.roomKey); put("question", p.question)
                    put("options", JSONArray(p.options)); put("votes", JSONArray(p.votes))
                    put("myVote", p.myVote); put("createdAt", p.createdAt)
                })
            }
        })
        o.put("hostedDrafts", JSONArray().apply {
            d.hostedDrafts.forEach { dr ->
                put(JSONObject().apply { put("roomKey", dr.roomKey); put("text", dr.text) })
            }
        })
        o.put("botUpdates", JSONArray().apply {
            d.botUpdates.takeLast(2000).forEach { u ->
                put(JSONObject().apply {
                    put("updateId", u.updateId); put("botId", u.botId); put("roomId", u.roomId)
                    put("messageId", u.messageId); put("kind", u.kind); put("text", u.text)
                    put("fromName", u.fromName); put("callbackData", u.callbackData)
                    put("createdAt", u.createdAt)
                })
            }
        })
        o.put("pendingRuns", JSONArray().apply {
            d.pendingRuns.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("roomId", r.roomId)
                    put("triggerMessageId", r.triggerMessageId); put("summary", r.summary)
                    put("createdAt", r.createdAt)
                })
            }
        })
        o.put("engineLogs", JSONArray().apply {
            d.engineLogs.takeLast(300).forEach { l ->
                put(JSONObject().apply {
                    put("id", l.id); put("text", l.text); put("isError", l.isError)
                    put("createdAt", l.createdAt)
                })
            }
        })
        o.put("hostedLinks", JSONArray().apply {
            d.hostedLinks.forEach { l ->
                put(JSONObject().apply {
                    put("localBotId", l.localBotId); put("hostedBotId", l.hostedBotId)
                    put("username", l.username); put("offset", l.offset)
                })
            }
        })
        o.put("customReadyTemplates", JSONArray().apply {
            d.customReadyTemplates.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id); put("title", t.title); put("category", t.category)
                    put("description", t.description); put("roomName", t.roomName)
                    put("roomMode", t.roomMode); put("roomTopic", t.roomTopic)
                    put("testMessage", t.testMessage); put("maxTurns", t.maxTurns)
                    put("bots", JSONArray().apply {
                        t.bots.forEach { b ->
                            put(JSONObject().apply {
                                put("name", b.name); put("username", b.username)
                                put("role", b.role); put("providerLabel", b.providerLabel)
                                put("modelHint", b.modelHint); put("systemPrompt", b.systemPrompt)
                                put("privacyMode", b.privacyMode); put("listenMode", b.listenMode)
                                put("listenKeywords", b.listenKeywords); put("icon", b.icon)
                                put("colorHex", b.colorHex)
                            })
                        }
                    })
                })
            }
        })
        if (includePin) {
            // المرفقات ونصوصها المستخرجة لا تدخل النسخ الاحتياطي أبدًا (v3.11)
            o.put("attachments", JSONArray().apply {
                d.attachments.forEach { a ->
                    put(JSONObject().apply {
                        put("id", a.id); put("roomKey", a.roomKey); put("roomName", a.roomName)
                        put("fileName", a.fileName); put("mime", a.mime); put("sizeBytes", a.sizeBytes)
                        put("kind", a.kind); put("extractedText", a.extractedText)
                        put("outline", a.outline); put("chunkCount", a.chunkCount)
                        put("createdAt", a.createdAt); put("durationMs", a.durationMs)
                        put("width", a.width); put("height", a.height); put("detail", a.detail)
                    })
                }
            })
            o.put("proxies", JSONArray().apply {
                d.proxies.forEach { e ->
                    put(JSONObject().apply {
                        put("id", e.id); put("type", e.type); put("host", e.host)
                        put("port", e.port); put("user", e.user)
                    })
                }
            })
        }
        o.put("memoryFacts", JSONArray().apply {
            d.memoryFacts.forEach { f ->
                put(JSONObject().apply {
                    put("id", f.id); put("kind", f.kind); put("text", f.text)
                    put("roomKey", f.roomKey); put("roomName", f.roomName)
                    put("expiresAt", f.expiresAt); put("enabled", f.enabled)
                    put("createdAt", f.createdAt)
                })
            }
        })
        o.put("roomSummaries", JSONArray().apply {
            d.roomSummaries.forEach { r ->
                put(JSONObject().apply {
                    put("roomKey", r.roomKey); put("roomName", r.roomName)
                    put("goal", r.goal); put("decisions", r.decisions)
                    put("openTasks", r.openTasks); put("lastResults", r.lastResults)
                    put("msgCountAt", r.msgCountAt); put("updatedAt", r.updatedAt)
                })
            }
        })
        o.put("scheduledJobs", JSONArray().apply {
            d.scheduledJobs.forEach { j ->
                put(JSONObject().apply {
                    put("id", j.id); put("title", j.title); put("kind", j.kind)
                    put("roomKey", j.roomKey); put("roomName", j.roomName)
                    put("text", j.text); put("steps", j.steps); put("repeat", j.repeat)
                    put("nextAt", j.nextAt); put("enabled", j.enabled)
                    put("requireApproval", j.requireApproval)
                    put("lastRunAt", j.lastRunAt); put("lastResult", j.lastResult)
                    put("createdAt", j.createdAt)
                })
            }
        })
        o.put("pendingApprovals", JSONArray().apply {
            d.pendingApprovals.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id); put("jobId", a.jobId); put("title", a.title)
                    put("text", a.text); put("roomKey", a.roomKey)
                    put("roomName", a.roomName); put("createdAt", a.createdAt)
                })
            }
        })
        o.put("botQuality", JSONArray().apply {
            d.botQuality.takeLast(2000).forEach { q ->
                put(JSONObject().apply {
                    put("id", q.id); put("botId", q.botId); put("botName", q.botName)
                    put("username", q.username); put("model", q.model)
                    put("roomKey", q.roomKey); put("roomName", q.roomName)
                    put("messageId", q.messageId); put("kind", q.kind)
                    put("latencyMs", q.latencyMs); put("tokens", q.tokens)
                    put("success", q.success); put("error", q.error.take(300))
                    put("rating", q.rating); put("createdAt", q.createdAt)
                })
            }
        })
        o.put("hostedRoomPrefs", JSONArray().apply {
            d.hostedRoomPrefs.forEach { r ->
                put(JSONObject().apply {
                    put("roomId", r.roomId); put("roomName", r.roomName)
                    put("muted", r.muted); put("archived", r.archived)
                    put("pinned", r.pinned); put("lastReadAt", r.lastReadAt)
                })
            }
        })
        o.put("inboxStates", JSONArray().apply {
            d.inboxStates.takeLast(1000).forEach { i ->
                put(JSONObject().apply {
                    put("itemId", i.itemId); put("dismissedAt", i.dismissedAt)
                    put("snoozedUntil", i.snoozedUntil)
                })
            }
        })
        o.put("jobRecords", JSONArray().apply {
            d.jobRecords.takeLast(500).forEach { j ->
                put(JSONObject().apply {
                    put("id", j.id); put("title", j.title); put("kind", j.kind)
                    put("status", j.status); put("detail", j.detail.take(500))
                    put("sourceScreen", j.sourceScreen); put("sourceId", j.sourceId)
                    put("roomKey", j.roomKey); put("retryText", j.retryText.take(4000))
                    put("createdAt", j.createdAt); put("updatedAt", j.updatedAt)
                })
            }
        })
        o.put("studioItems", JSONArray().apply {
            d.studioItems.forEach { x ->
                put(JSONObject().apply {
                    put("id", x.id); put("kind", x.kind); put("title", x.title)
                    put("body", x.body); put("botId", x.botId)
                    put("roomKey", x.roomKey); put("roomName", x.roomName)
                    put("builtin", x.builtin); put("updatedAt", x.updatedAt)
                })
            }
        })
        o.put("contentDrafts", JSONArray().apply {
            d.contentDrafts.takeLast(200).forEach { x ->
                put(JSONObject().apply {
                    put("id", x.id); put("title", x.title); put("topic", x.topic)
                    put("templateId", x.templateId); put("personaId", x.personaId)
                    put("body", x.body); put("history", x.history.take(30000))
                    put("status", x.status); put("botId", x.botId)
                    put("roomKey", x.roomKey); put("roomName", x.roomName)
                    put("createdAt", x.createdAt); put("updatedAt", x.updatedAt)
                })
            }
        })
        if (includePin) {
            // خزنة MCP: بيانات وصفية محلية فقط، والسر المشفر لا يُصدَّر أبدًا
            o.put("mcpVault", JSONArray().apply {
                d.mcpVault.forEach { v ->
                    put(JSONObject().apply {
                        put("id", v.id); put("name", v.name); put("scopes", v.scopes)
                        put("rateLimit", v.rateLimit); put("expiresAt", v.expiresAt)
                        put("createdAt", v.createdAt)
                    })
                }
            })
        }
        o.put("nextUpdateId", d.nextUpdateId)
        o.put("nextChatId", d.nextChatId)
        o.put("mergeNote", d.mergeNote)
        o.put("settings", JSONObject().apply {
            put("darkMode", d.settings.darkMode?.toString() ?: "system")
            put("maxActiveSessions", d.settings.maxActiveSessions)
            put("secureScreen", d.settings.secureScreen)
            put("stuckHours", d.settings.stuckHours)
            put("autoHandoff", d.settings.autoHandoff)
            put("localAlerts", d.settings.localAlerts)
            put("engineMaxTurns", d.settings.engineMaxTurns)
            put("engineTokenBudget", d.settings.engineTokenBudget)
            put("engineCooldownSec", d.settings.engineCooldownSec)
            put("engineRequireApproval", d.settings.engineRequireApproval)
            put("hostedUrl", d.settings.hostedUrl)
            put("hostedMode", d.settings.hostedMode)
            put("localApiPort", d.settings.localApiPort)
            put("localApiLan", d.settings.localApiLan)
            put("dryRunEnabled", d.settings.dryRunEnabled)
            put("voiceFastBotId", d.settings.voiceFastBotId)
            put("performanceMode", d.settings.performanceMode)
            put("backgroundEnabled", d.settings.backgroundEnabled)
            put("dndEnabled", d.settings.dndEnabled)
            put("dndStartHour", d.settings.dndStartHour)
            put("dndEndHour", d.settings.dndEndHour)
            put("autoBackupEnabled", d.settings.autoBackupEnabled)
            put("dailySummaryEnabled", d.settings.dailySummaryEnabled)
            put("injectionGuardEnabled", d.settings.injectionGuardEnabled)
            put("injectionSensitivity", d.settings.injectionSensitivity)
            put("lowDataMode", d.settings.lowDataMode)
            put("highContrast", d.settings.highContrast)
            put("largeTouchTargets", d.settings.largeTouchTargets)
            put("largeText", d.settings.largeText)
            put("supportEnabled", d.settings.supportEnabled)
            put("tursoUrl", d.settings.tursoUrl)
            if (includePin) put("pinHash", d.settings.pinHash)
        })
        return o
    }

    private fun fromJson(o: JSONObject): AppData {
        fun arr(key: String): JSONArray = o.optJSONArray(key) ?: JSONArray()
        val accounts = mutableListOf<Account>()
        val aa = arr("accounts")
        for (i in 0 until aa.length()) {
            val a = aa.getJSONObject(i)
            accounts += Account(
                id = a.optString("id", newId()), name = a.optString("name"),
                emailLabel = a.optString("emailLabel"), role = a.optString("role", "منفذ"),
                group = a.optString("group", "عام"), colorHex = a.optString("colorHex", "#0E7C66"),
                notes = a.optString("notes"), status = a.optString("status", "جاهز"),
                lastOpened = a.optLong("lastOpened", 0L),
                proxyEnabled = a.optBoolean("proxyEnabled", false),
                proxyType = a.optString("proxyType", "http"),
                proxyHost = a.optString("proxyHost"),
                proxyPort = a.optInt("proxyPort", 0),
                proxyUser = a.optString("proxyUser")
            )
        }
        val tasks = mutableListOf<TaskItem>()
        val ta = arr("tasks")
        for (i in 0 until ta.length()) {
            val t = ta.getJSONObject(i)
            val cl = mutableListOf<String>()
            val cla = t.optJSONArray("checklist") ?: JSONArray()
            for (j in 0 until cla.length()) cl += cla.optString(j)
            tasks += TaskItem(
                id = t.optString("id", newId()), title = t.optString("title"),
                goal = t.optString("goal"), priority = t.optString("priority", "متوسطة"),
                due = t.optString("due"), status = t.optString("status", "قيد الانتظار"),
                accountId = t.optString("accountId"), dependsOnId = t.optString("dependsOnId"),
                checklist = cl, notes = t.optString("notes"), createdAt = t.optLong("createdAt", 0L),
                sourceRoomKey = t.optString("sourceRoomKey"),
                sourceRoomName = t.optString("sourceRoomName"),
                sourceMsgId = t.optString("sourceMsgId"),
                sourceKind = t.optString("sourceKind"),
                remindAt = t.optLong("remindAt", 0L)
            )
        }
        val rooms = mutableListOf<Room>()
        val ra = arr("rooms")
        for (i in 0 until ra.length()) {
            val r = ra.getJSONObject(i)
            val members = mutableListOf<RoomMember>()
            val ma = r.optJSONArray("members") ?: JSONArray()
            for (j in 0 until ma.length()) {
                val m = ma.getJSONObject(j)
                members += RoomMember(m.optString("accountId"), m.optString("role", "منفذ"))
            }
            rooms += Room(
                id = r.optString("id", newId()), name = r.optString("name"),
                goal = r.optString("goal"), members = members, createdAt = r.optLong("createdAt", 0L)
            )
        }
        val queue = mutableListOf<QueueItem>()
        val qa = arr("queue")
        for (i in 0 until qa.length()) {
            val q = qa.getJSONObject(i)
            queue += QueueItem(
                id = q.optString("id", newId()), roomId = q.optString("roomId"),
                accountId = q.optString("accountId"), role = q.optString("role", "منفذ"),
                prompt = q.optString("prompt"), status = q.optString("status", "بانتظار الإرسال"),
                createdAt = q.optLong("createdAt", 0L), messageId = q.optString("messageId")
            )
        }
        val templates = mutableListOf<PromptTemplate>()
        val pa = arr("templates")
        for (i in 0 until pa.length()) {
            val t = pa.getJSONObject(i)
            templates += PromptTemplate(
                id = t.optString("id", newId()), title = t.optString("title"),
                category = t.optString("category", "عام"), body = t.optString("body"),
                builtin = t.optBoolean("builtin", false)
            )
        }
        val results = mutableListOf<ResultItem>()
        val sa = arr("results")
        for (i in 0 until sa.length()) {
            val r = sa.getJSONObject(i)
            results += ResultItem(
                id = r.optString("id", newId()), title = r.optString("title"),
                body = r.optString("body"), taskId = r.optString("taskId"),
                accountId = r.optString("accountId"), rating = r.optInt("rating", 0),
                tags = r.optString("tags"), createdAt = r.optLong("createdAt", 0L), messageId = r.optString("messageId")
            )
        }
        val messages = mutableListOf<RelayMessage>()
        val ma2 = arr("messages")
        for (i in 0 until ma2.length()) {
            val m = ma2.getJSONObject(i)
            messages += RelayMessage(
                id = m.optString("id", newId()), taskId = m.optString("taskId"),
                roomId = m.optString("roomId"), fromAccountId = m.optString("fromAccountId"),
                fromRole = m.optString("fromRole", "المنسق"), toAccountId = m.optString("toAccountId"),
                toRole = m.optString("toRole"), kind = m.optString("kind", "أمر"),
                text = m.optString("text"), status = m.optString("status", "queued"),
                parentId = m.optString("parentId"), resultId = m.optString("resultId"),
                createdAt = m.optLong("createdAt", 0L), updatedAt = m.optLong("updatedAt", 0L),
                copiedAt = m.optLong("copiedAt", 0L), openedAt = m.optLong("openedAt", 0L),
                sentAt = m.optLong("sentAt", 0L), waitingSince = m.optLong("waitingSince", 0L),
                ackedAt = m.optLong("ackedAt", 0L), doneAt = m.optLong("doneAt", 0L)
            )
        }
        val botLog = mutableListOf<BotEntry>()
        val ba = arr("botLog")
        for (i in 0 until ba.length()) {
            val b = ba.getJSONObject(i)
            botLog += BotEntry(
                id = b.optString("id", newId()), fromBot = b.optBoolean("fromBot", true),
                text = b.optString("text"), createdAt = b.optLong("createdAt", 0L)
            )
        }
        val so = o.optJSONObject("settings") ?: JSONObject()
        val darkRaw = so.optString("darkMode", "system")
        val settings = Settings(
            darkMode = when (darkRaw) { "true" -> true; "false" -> false; else -> null },
            maxActiveSessions = so.optInt("maxActiveSessions", 3).coerceIn(1, 10),
            secureScreen = so.optBoolean("secureScreen", false),
            pinHash = so.optString("pinHash", ""),
            stuckHours = so.optInt("stuckHours", 24).coerceIn(1, 720),
            autoHandoff = so.optBoolean("autoHandoff", true),
            localAlerts = so.optBoolean("localAlerts", true),
            engineMaxTurns = so.optInt("engineMaxTurns", 6).coerceIn(1, 50),
            engineTokenBudget = so.optInt("engineTokenBudget", 20000).coerceIn(500, 500000),
            engineCooldownSec = so.optInt("engineCooldownSec", 2).coerceIn(0, 60),
            engineRequireApproval = so.optBoolean("engineRequireApproval", false),
            hostedUrl = so.optString("hostedUrl"),
            hostedMode = so.optString("hostedMode", "محلي"),
            localApiPort = so.optInt("localApiPort", 8787).coerceIn(1024, 65535),
            localApiLan = so.optBoolean("localApiLan", false),
            dryRunEnabled = so.optBoolean("dryRunEnabled", true),
            voiceFastBotId = so.optString("voiceFastBotId"),
            performanceMode = so.optBoolean("performanceMode", false),
            backgroundEnabled = so.optBoolean("backgroundEnabled", false),
            dndEnabled = so.optBoolean("dndEnabled", false),
            dndStartHour = so.optInt("dndStartHour", 23),
            dndEndHour = so.optInt("dndEndHour", 7),
            autoBackupEnabled = so.optBoolean("autoBackupEnabled", true),
            dailySummaryEnabled = so.optBoolean("dailySummaryEnabled", true),
            injectionGuardEnabled = so.optBoolean("injectionGuardEnabled", true),
            injectionSensitivity = so.optString("injectionSensitivity", "متوسطة").ifBlank { "متوسطة" },
            lowDataMode = so.optBoolean("lowDataMode", false),
            highContrast = so.optBoolean("highContrast", false),
            largeTouchTargets = so.optBoolean("largeTouchTargets", true),
            largeText = so.optBoolean("largeText", false),
            supportEnabled = so.optBoolean("supportEnabled", false),
            tursoUrl = so.optString("tursoUrl", "")
        )

        val bots = mutableListOf<BotDef>()
        val bta = arr("bots")
        for (i in 0 until bta.length()) {
            val b = bta.getJSONObject(i)
            bots += BotDef(
                id = b.optString("id", newId()), name = b.optString("name"),
                username = b.optString("username"), role = b.optString("role", "منفذ"),
                description = b.optString("description"), colorHex = b.optString("colorHex", "#0E7C66"),
                icon = b.optString("icon", "🤖"), kind = b.optString("kind", "api"),
                accountId = b.optString("accountId"), provider = b.optString("provider", "openai"),
                baseUrl = b.optString("baseUrl", "https://api.openai.com/v1"),
                model = b.optString("model"), systemPrompt = b.optString("systemPrompt"),
                temperature = b.optDouble("temperature", 0.7), maxTokens = b.optInt("maxTokens", 4096),
                webhookUrl = b.optString("webhookUrl"), localReply = b.optString("localReply"),
                commands = b.optString("commands"), tokenHash = b.optString("tokenHash"),
                enabled = b.optBoolean("enabled", true), autoReply = b.optBoolean("autoReply", true),
                paused = b.optBoolean("paused", false), pausedAt = b.optLong("pausedAt", 0L),
                reactionsEnabled = b.optBoolean("reactionsEnabled", true),
                reactionStyle = b.optString("reactionStyle", "auto").ifBlank { "auto" },
                canTrigger = b.optString("canTrigger"), updateOffset = b.optLong("updateOffset", 0L),
                createdAt = b.optLong("createdAt", 0L), msgCount = b.optInt("msgCount", 0),
                totalTokens = b.optLong("totalTokens", 0L), totalLatencyMs = b.optLong("totalLatencyMs", 0L),
                errorCount = b.optInt("errorCount", 0), lastError = b.optString("lastError"),
                shortDescription = b.optString("shortDescription"),
                privacyMode = b.optBoolean("privacyMode", true),
                allowJoinGroups = b.optBoolean("allowJoinGroups", true),
                modelTestedAt = b.optLong("modelTestedAt", 0L)
            )
        }
        val chatRooms = mutableListOf<ChatRoomDef>()
        val cra = arr("chatRooms")
        for (i in 0 until cra.length()) {
            val r = cra.getJSONObject(i)
            val members = mutableListOf<String>()
            val mma = r.optJSONArray("memberBotIds") ?: JSONArray()
            for (j in 0 until mma.length()) members += mma.optString(j)
            chatRooms += ChatRoomDef(
                id = r.optString("id", newId()), chatId = r.optLong("chatId", 1001L + i),
                name = r.optString("name"), topic = r.optString("topic"),
                memberBotIds = members, mode = r.optString("mode", "منشن فقط"),
                moderatorBotId = r.optString("moderatorBotId"),
                pinnedMessageId = r.optString("pinnedMessageId"), createdAt = r.optLong("createdAt", 0L),
                pinnedRoom = r.optBoolean("pinnedRoom", false), muted = r.optBoolean("muted", false),
                archived = r.optBoolean("archived", false), draft = r.optString("draft"),
                lastReadAt = r.optLong("lastReadAt", 0L)
            )
        }
        val chatMsgs = mutableListOf<ChatMsg>()
        val cma = arr("chatMsgs")
        for (i in 0 until cma.length()) {
            val m = cma.getJSONObject(i)
            val btns = mutableListOf<ChatButton>()
            val bna = m.optJSONArray("buttons") ?: JSONArray()
            for (j in 0 until bna.length()) {
                val btn = bna.getJSONObject(j)
                btns += ChatButton(btn.optString("label"), btn.optString("data"))
            }
            chatMsgs += ChatMsg(
                id = m.optString("id", newId()), roomId = m.optString("roomId"),
                fromBotId = m.optString("fromBotId"), fromName = m.optString("fromName", "عبد"),
                text = m.optString("text"), replyToId = m.optString("replyToId"),
                threadId = m.optString("threadId"), buttons = btns,
                createdAt = m.optLong("createdAt", 0L), runId = m.optString("runId"),
                tokens = m.optInt("tokens", 0), latencyMs = m.optLong("latencyMs", 0L),
                error = m.optString("error"),
                attachmentId = m.optString("attachmentId"),
                attachmentName = m.optString("attachmentName"),
                reactions = m.optString("reactions"), reactionActors = m.optString("reactionActors"),
                editedAt = m.optLong("editedAt", 0L),
                deleted = m.optBoolean("deleted", false), pollId = m.optString("pollId")
            )
        }
        val botUpdates = mutableListOf<BotUpdate>()
        val bua = arr("botUpdates")
        for (i in 0 until bua.length()) {
            val u = bua.getJSONObject(i)
            botUpdates += BotUpdate(
                updateId = u.optLong("updateId", 0L), botId = u.optString("botId"),
                roomId = u.optString("roomId"), messageId = u.optString("messageId"),
                kind = u.optString("kind", "message"), text = u.optString("text"),
                fromName = u.optString("fromName"), callbackData = u.optString("callbackData"),
                createdAt = u.optLong("createdAt", 0L)
            )
        }
        val pendingRuns = mutableListOf<PendingRun>()
        val pra = arr("pendingRuns")
        for (i in 0 until pra.length()) {
            val r = pra.getJSONObject(i)
            pendingRuns += PendingRun(
                id = r.optString("id", newId()), roomId = r.optString("roomId"),
                triggerMessageId = r.optString("triggerMessageId"), summary = r.optString("summary"),
                createdAt = r.optLong("createdAt", 0L)
            )
        }
        val engineLogs = mutableListOf<EngineLog>()
        val ela = arr("engineLogs")
        for (i in 0 until ela.length()) {
            val l = ela.getJSONObject(i)
            engineLogs += EngineLog(
                id = l.optString("id", newId()), text = l.optString("text"),
                isError = l.optBoolean("isError", false), createdAt = l.optLong("createdAt", 0L)
            )
        }
        val hostedLinks = mutableListOf<HostedBotLink>()
        val hla = arr("hostedLinks")
        for (i in 0 until hla.length()) {
            val l = hla.getJSONObject(i)
            hostedLinks += HostedBotLink(
                localBotId = l.optString("localBotId"), hostedBotId = l.optString("hostedBotId"),
                username = l.optString("username"), offset = l.optLong("offset", 0L)
            )
        }
        val customReadyTemplates = mutableListOf<ReadyTemplate>()
        val rta = arr("customReadyTemplates")
        for (i in 0 until rta.length()) {
            val t = rta.getJSONObject(i)
            val tbots = mutableListOf<TemplateBot>()
            val tba = t.optJSONArray("bots") ?: JSONArray()
            for (j in 0 until tba.length()) {
                val b = tba.getJSONObject(j)
                tbots += TemplateBot(
                    name = b.optString("name"), username = b.optString("username"),
                    role = b.optString("role", "منفذ"),
                    providerLabel = b.optString("providerLabel", "Gemini"),
                    modelHint = b.optString("modelHint"),
                    systemPrompt = b.optString("systemPrompt"),
                    privacyMode = b.optBoolean("privacyMode", false),
                    listenMode = b.optString("listenMode", "mention"),
                    listenKeywords = b.optString("listenKeywords"),
                    icon = b.optString("icon", "🤖"), colorHex = b.optString("colorHex", "#0E7C66")
                )
            }
            customReadyTemplates += ReadyTemplate(
                id = t.optString("id", newId()), title = t.optString("title"),
                category = t.optString("category", "فريق"),
                description = t.optString("description"), bots = tbots,
                roomName = t.optString("roomName"), roomMode = t.optString("roomMode", "منشن فقط"),
                roomTopic = t.optString("roomTopic"), testMessage = t.optString("testMessage"),
                maxTurns = t.optInt("maxTurns", 6).coerceIn(1, 50), builtin = false
            )
        }
        val proxies = mutableListOf<ProxyEntry>()
        val pxa = arr("proxies")
        for (i in 0 until pxa.length()) {
            val e = pxa.getJSONObject(i)
            proxies += ProxyEntry(
                id = e.optString("id", newId()), type = e.optString("type", "http"),
                host = e.optString("host"), port = e.optInt("port", 0),
                user = e.optString("user")
            )
        }
        val attachments = mutableListOf<RoomAttachment>()
        val ata = arr("attachments")
        for (i in 0 until ata.length()) {
            val a = ata.getJSONObject(i)
            attachments += RoomAttachment(
                id = a.optString("id", newId()), roomKey = a.optString("roomKey"),
                roomName = a.optString("roomName"), fileName = a.optString("fileName"),
                mime = a.optString("mime"), sizeBytes = a.optLong("sizeBytes", 0L),
                kind = a.optString("kind", "text"),
                extractedText = a.optString("extractedText"), outline = a.optString("outline"),
                chunkCount = a.optInt("chunkCount", 0), createdAt = a.optLong("createdAt", 0L),
                durationMs = a.optLong("durationMs", 0L), width = a.optInt("width", 0),
                height = a.optInt("height", 0), detail = a.optString("detail")
            )
        }
        val polls = mutableListOf<RoomPoll>()
        val pollArr = arr("polls")
        for (i in 0 until pollArr.length()) {
            val p = pollArr.getJSONObject(i)
            val opts = mutableListOf<String>(); val oa = p.optJSONArray("options") ?: JSONArray()
            for (j in 0 until oa.length()) opts += oa.optString(j)
            val vts = mutableListOf<Int>(); val va = p.optJSONArray("votes") ?: JSONArray()
            for (j in 0 until va.length()) vts += va.optInt(j)
            polls += RoomPoll(
                id = p.optString("id", newId()), roomKey = p.optString("roomKey"),
                question = p.optString("question"), options = opts, votes = vts,
                myVote = p.optInt("myVote", -1), createdAt = p.optLong("createdAt", 0L)
            )
        }
        val hostedDrafts = mutableListOf<RoomDraft>()
        val da = arr("hostedDrafts")
        for (i in 0 until da.length()) {
            val dr = da.getJSONObject(i)
            hostedDrafts += RoomDraft(dr.optString("roomKey"), dr.optString("text"))
        }
        val memoryFacts = mutableListOf<MemoryFact>()
        val mfa = arr("memoryFacts")
        for (i in 0 until mfa.length()) {
            val f = mfa.getJSONObject(i)
            memoryFacts += MemoryFact(
                id = f.optString("id", newId()), kind = f.optString("kind", "حقيقة"),
                text = f.optString("text"), roomKey = f.optString("roomKey"),
                roomName = f.optString("roomName"), expiresAt = f.optLong("expiresAt", 0L),
                enabled = f.optBoolean("enabled", true), createdAt = f.optLong("createdAt", 0L)
            )
        }
        val roomSummaries = mutableListOf<RoomSummary>()
        val rsa = arr("roomSummaries")
        for (i in 0 until rsa.length()) {
            val r = rsa.getJSONObject(i)
            roomSummaries += RoomSummary(
                roomKey = r.optString("roomKey"), roomName = r.optString("roomName"),
                goal = r.optString("goal"), decisions = r.optString("decisions"),
                openTasks = r.optString("openTasks"), lastResults = r.optString("lastResults"),
                msgCountAt = r.optInt("msgCountAt", 0), updatedAt = r.optLong("updatedAt", 0L)
            )
        }
        val scheduledJobs = mutableListOf<ScheduledJob>()
        val sja = arr("scheduledJobs")
        for (i in 0 until sja.length()) {
            val j = sja.getJSONObject(i)
            scheduledJobs += ScheduledJob(
                id = j.optString("id", newId()), title = j.optString("title"),
                kind = j.optString("kind", "رسالة"), roomKey = j.optString("roomKey"),
                roomName = j.optString("roomName"), text = j.optString("text"),
                steps = j.optString("steps"), repeat = j.optString("repeat", "مرة"),
                nextAt = j.optLong("nextAt", 0L), enabled = j.optBoolean("enabled", true),
                requireApproval = j.optBoolean("requireApproval", true),
                lastRunAt = j.optLong("lastRunAt", 0L), lastResult = j.optString("lastResult"),
                createdAt = j.optLong("createdAt", 0L)
            )
        }
        val pendingApprovals = mutableListOf<PendingApproval>()
        val paa = arr("pendingApprovals")
        for (i in 0 until paa.length()) {
            val a = paa.getJSONObject(i)
            pendingApprovals += PendingApproval(
                id = a.optString("id", newId()), jobId = a.optString("jobId"),
                title = a.optString("title"), text = a.optString("text"),
                roomKey = a.optString("roomKey"), roomName = a.optString("roomName"),
                createdAt = a.optLong("createdAt", 0L)
            )
        }
        val botQuality = mutableListOf<BotQualityEvent>()
        val bqa = arr("botQuality")
        for (i in 0 until bqa.length()) {
            val q = bqa.getJSONObject(i)
            botQuality += BotQualityEvent(
                id = q.optString("id", newId()), botId = q.optString("botId"),
                botName = q.optString("botName"), username = q.optString("username"),
                model = q.optString("model"), roomKey = q.optString("roomKey"),
                roomName = q.optString("roomName"), messageId = q.optString("messageId"),
                kind = q.optString("kind", "reply"), latencyMs = q.optLong("latencyMs", 0L),
                tokens = q.optInt("tokens", 0), success = q.optBoolean("success", true),
                error = q.optString("error"), rating = q.optInt("rating", 0),
                createdAt = q.optLong("createdAt", 0L)
            )
        }
        val hostedRoomPrefs = mutableListOf<HostedRoomPref>()
        val hrpa = arr("hostedRoomPrefs")
        for (i in 0 until hrpa.length()) {
            val r = hrpa.getJSONObject(i)
            hostedRoomPrefs += HostedRoomPref(
                roomId = r.optString("roomId"), roomName = r.optString("roomName"),
                muted = r.optBoolean("muted", false), archived = r.optBoolean("archived", false),
                pinned = r.optBoolean("pinned", false), lastReadAt = r.optLong("lastReadAt", 0L)
            )
        }
        val inboxStates = mutableListOf<InboxState>()
        val isa = arr("inboxStates")
        for (i in 0 until isa.length()) {
            val x = isa.getJSONObject(i)
            inboxStates += InboxState(
                itemId = x.optString("itemId"), dismissedAt = x.optLong("dismissedAt", 0L),
                snoozedUntil = x.optLong("snoozedUntil", 0L)
            )
        }
        val jobRecords = mutableListOf<JobRecord>()
        val jra = arr("jobRecords")
        for (i in 0 until jra.length()) {
            val j = jra.getJSONObject(i)
            jobRecords += JobRecord(
                id = j.optString("id", newId()), title = j.optString("title"),
                kind = j.optString("kind", "عمل"), status = j.optString("status", "queued"),
                detail = j.optString("detail"), sourceScreen = j.optString("sourceScreen"),
                sourceId = j.optString("sourceId"), roomKey = j.optString("roomKey"),
                retryText = j.optString("retryText"),
                createdAt = j.optLong("createdAt", 0L), updatedAt = j.optLong("updatedAt", 0L)
            )
        }
        val studioItems = mutableListOf<StudioItem>()
        val sia = arr("studioItems")
        for (i in 0 until sia.length()) {
            val x = sia.getJSONObject(i)
            studioItems += StudioItem(
                id = x.optString("id", newId()), kind = x.optString("kind", "شخصية"),
                title = x.optString("title"), body = x.optString("body"),
                botId = x.optString("botId"), roomKey = x.optString("roomKey"),
                roomName = x.optString("roomName"), builtin = x.optBoolean("builtin", false),
                updatedAt = x.optLong("updatedAt", 0L)
            )
        }
        val contentDrafts = mutableListOf<ContentDraft>()
        val cda = arr("contentDrafts")
        for (i in 0 until cda.length()) {
            val x = cda.getJSONObject(i)
            contentDrafts += ContentDraft(
                id = x.optString("id", newId()), title = x.optString("title"),
                topic = x.optString("topic"), templateId = x.optString("templateId"),
                personaId = x.optString("personaId"), body = x.optString("body"),
                history = x.optString("history"), status = x.optString("status", "مسودة"),
                botId = x.optString("botId"), roomKey = x.optString("roomKey"),
                roomName = x.optString("roomName"),
                createdAt = x.optLong("createdAt", 0L), updatedAt = x.optLong("updatedAt", 0L)
            )
        }
        val mcpVault = mutableListOf<McpVaultEntry>()
        val mva = arr("mcpVault")
        for (i in 0 until mva.length()) {
            val v = mva.getJSONObject(i)
            mcpVault += McpVaultEntry(
                id = v.optString("id"), name = v.optString("name"),
                scopes = v.optString("scopes", "read"),
                rateLimit = v.optInt("rateLimit", 60),
                expiresAt = v.optLong("expiresAt", 0L),
                createdAt = v.optLong("createdAt", 0L)
            )
        }
        return AppData(
            mcpVault = mcpVault,
            jobRecords = jobRecords, studioItems = studioItems,
            contentDrafts = contentDrafts,
            botQuality = botQuality, hostedRoomPrefs = hostedRoomPrefs,
            inboxStates = inboxStates,
            memoryFacts = memoryFacts, roomSummaries = roomSummaries,
            scheduledJobs = scheduledJobs, pendingApprovals = pendingApprovals,
            polls = polls, hostedDrafts = hostedDrafts,
            attachments = attachments,
            proxies = proxies,
            customReadyTemplates = customReadyTemplates,
            hostedLinks = hostedLinks,
            accounts = accounts, tasks = tasks, rooms = rooms, queue = queue,
            templates = if (templates.isEmpty()) builtinTemplates() else templates,
            results = results, mergeNote = o.optString("mergeNote"), settings = settings,
            messages = messages, botLog = botLog, bots = bots, chatRooms = chatRooms,
            chatMsgs = chatMsgs, botUpdates = botUpdates, pendingRuns = pendingRuns,
            engineLogs = engineLogs,
            nextUpdateId = o.optLong("nextUpdateId", (botUpdates.maxOfOrNull { it.updateId } ?: 0L) + 1),
            nextChatId = o.optLong("nextChatId", (chatRooms.maxOfOrNull { it.chatId } ?: 1000L) + 1)
        )
    }
}
