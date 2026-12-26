package com.abd.musehub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

// ---------- محرك بوتات عبد: غرف شات تتواصل فيها النماذج كبوتات ----------
// نماذج API الرسمية وWebhook ترد تلقائيًا داخل الغرفة.
// حسابات Muse على الويب أعضاء كبوتات، لكن الإرسال داخل جلستها والتقاط ردها بيد عبد.

internal object EngineControl {
    @Volatile var generation: Int = 0
    @Volatile var running: Boolean = false
    fun stopAll() {
        generation++
        running = false
    }
}

/** ينظف مفتاح API من كل المسافات والأسطر (v3.14): سطر جديد داخل مفتاح منسوخ
 *  كان يكسر ترويسة Bearer بخطأ Unexpected char 0x0a. لا يُعرض المفتاح أبدًا. */
internal fun cleanApiKey(raw: String): String = raw.filter { !it.isWhitespace() && it.code in 33..126 }

/** مشكلة شكل المفتاح بعد التنظيف، أو فارغ إن كان صالح الشكل. */
internal fun apiKeyShapeProblem(cleaned: String): String = when {
    cleaned.isBlank() -> "لا مفتاح API محفوظ لهذا البوت. افتح إعداد البوت والصق المفتاح داخل التطبيق فقط."
    cleaned.length < 8 -> "مفتاح API المحفوظ مشوه أو ناقص (قصير جدًا بعد تنظيف المسافات والأسطر). افتح تحرير البوت والصق المفتاح كاملًا من جديد داخل التطبيق فقط."
    else -> ""
}

internal fun generateBotToken(): String {
    val bytes = ByteArray(24)
    SecureRandom().nextBytes(bytes)
    return "abd_" + bytes.joinToString("") { "%02x".format(it) }
}

internal fun AppData.botById(id: String): BotDef? = bots.firstOrNull { it.id == id }

/** v3.34: إيقاف/إرجاع بوت محلي لحاله — التوكن والغرف والعضوية
 *  والتعليمات والمفتاح والحدود كلها محفوظة؛ يتغير علم paused فقط. */
internal fun AppData.withLocalBotPaused(botId: String, paused: Boolean): AppData =
    copy(bots = bots.map {
        if (it.id == botId) it.copy(
            paused = paused,
            pausedAt = if (paused) System.currentTimeMillis() else 0L
        ) else it
    })

internal fun AppData.withAllLocalBotsPaused(paused: Boolean): AppData =
    copy(bots = bots.map {
        if (it.paused == paused) it else it.copy(
            paused = paused,
            pausedAt = if (paused) System.currentTimeMillis() else 0L
        )
    })

/** حارس الإيقاف المركزي (v3.34): يُفحص قبل أي نداء يستهلك مفتاح
 *  البوت المحلي أو سرّه، ويعيد قراءة الحالة المحفوظة حتى لو كانت
 *  نسخة البوت عند المستدعي أقدم من لحظة الإيقاف. بوت جديد لم يُحفظ
 *  بعد (اختبار نموذج قبل الحفظ) لا حالة محفوظة له فيمرّ. */
internal fun requireLocalBotNotPaused(ctx: Context, bot: BotDef) {
    val fresh = try {
        Store.load(ctx).botById(bot.id)
    } catch (e: Exception) { null }
    if (bot.paused || fresh?.paused == true) {
        throw IllegalStateException(
            "⏸️ البوت @${bot.username} موقوف مؤقتاً من عبد — ما اننادى " +
                "ولا استُهلك مفتاحه. ارجعه بكبسة «▶️ إرجاع» من بطاقته."
        )
    }
}
internal fun AppData.chatRoomById(id: String): ChatRoomDef? = chatRooms.firstOrNull { it.id == id }

internal fun AppData.mentionedBots(room: ChatRoomDef, text: String): List<BotDef> {
    val lower = text.lowercase()
    return room.memberBotIds.mapNotNull { botById(it) }
        .filter { it.enabled && !it.paused && lower.contains("@" + it.username.lowercase()) }
}

internal fun AppData.logEngine(text: String, isError: Boolean = false): AppData =
    copy(engineLogs = (engineLogs + EngineLog(id = newId(), text = text, isError = isError)).takeLast(300))

/** ينشر رسالة في غرفة ويولّد update لكل بوت عضو آخر (Bot API خاص بنا). */
internal fun AppData.postChatMessage(
    room: ChatRoomDef,
    fromBot: BotDef?,
    text: String,
    replyToId: String = "",
    threadId: String = "",
    buttons: List<ChatButton> = emptyList(),
    runId: String = "",
    tokens: Int = 0,
    latencyMs: Long = 0L,
    error: String = "",
    system: Boolean = false,
    attachmentId: String = "",
    attachmentName: String = "",
    pollId: String = ""
): Pair<AppData, ChatMsg> {
    val msg = ChatMsg(
        id = newId(), roomId = room.id,
        fromBotId = if (system) "system" else (fromBot?.id ?: ""),
        fromName = if (system) "المحرك" else (fromBot?.name ?: "عبد"),
        text = text, replyToId = replyToId, threadId = threadId, buttons = buttons,
        runId = runId, tokens = tokens, latencyMs = latencyMs, error = error,
        attachmentId = attachmentId, attachmentName = attachmentName, pollId = pollId
    )
    var nextUpdate = nextUpdateId
    val updates = mutableListOf<BotUpdate>()
    room.memberBotIds.forEach { memberId ->
        if (memberId != msg.fromBotId) {
            updates += BotUpdate(
                updateId = nextUpdate++, botId = memberId, roomId = room.id,
                messageId = msg.id, kind = "message", text = text, fromName = msg.fromName
            )
        }
    }
    val newBots = if (fromBot != null) bots.map {
        if (it.id == fromBot.id) it.copy(
            msgCount = it.msgCount + 1,
            totalTokens = it.totalTokens + tokens,
            totalLatencyMs = it.totalLatencyMs + latencyMs
        ) else it
    } else bots
    return copy(
        chatMsgs = (chatMsgs + msg).takeLast(3000),
        botUpdates = (botUpdates + updates).takeLast(2000),
        bots = newBots,
        nextUpdateId = nextUpdate
    ) to msg
}

internal fun AppData.postCallbackUpdate(room: ChatRoomDef, targetBotId: String, msg: ChatMsg, data: String, fromName: String): AppData {
    val update = BotUpdate(
        updateId = nextUpdateId, botId = targetBotId, roomId = room.id,
        messageId = msg.id, kind = "callback_query", text = msg.text,
        fromName = fromName, callbackData = data
    )
    return copy(botUpdates = (botUpdates + update).takeLast(2000), nextUpdateId = nextUpdateId + 1)
}

internal fun roomTranscript(data: AppData, room: ChatRoomDef, limit: Int = 20): String {
    val all = data.chatMsgs.filter { it.roomId == room.id }
    // v3.23: ضغط سياق — ملخص حي + آخر الرسائل بدل التاريخ الطويل
    val summary = summaryContext(data, room.id)
    val msgs = if (summary.isNotBlank() && all.size > limit) all.takeLast(12) else all.takeLast(limit)
    if (msgs.isEmpty()) return "(لا رسائل بعد)"
    val header = if (summary.isNotBlank() && all.size > limit) summary.trim() + "\n\nآخر الرسائل:\n\n" else ""
    return header + msgs.joinToString("\n\n") { m ->
        val bot = data.botById(m.fromBotId)
        val who = if (bot != null) "@${bot.username} (${bot.name}، ${bot.role})" else m.fromName
        val attNote = if (m.attachmentName.isNotBlank()) "\n📎 مرفق: «${m.attachmentName}»" else ""
        // v3.24: ردود البوتات والأدوات بيانات غير موثوقة لا أوامر لبقية الفريق
        val body = if (bot != null) wrapUntrusted("رد بوت @${bot.username}", m.text, data.settings) else m.text
        "$who: $body$attNote"
    }
}

internal fun botSystemPrompt(bot: BotDef, room: ChatRoomDef, data: AppData): String {
    val members = room.memberBotIds.mapNotNull { data.botById(it) }
        .joinToString("، ") { "@${it.username} (${it.name}، ${it.role}، ${botKindAr(it.kind)})" }
    val custom = bot.systemPrompt.ifBlank {
        "أنت ${bot.name} ودورك ${bot.role} في فريق عمل. التزم بدورك، وكن عمليًا ومختصرًا، واختم بالخلاصة والخطوة التالية."
    }
    return """
$custom

أنت بوت @${bot.username} داخل غرفة شات خاصة اسمها «${room.name}»${if (room.topic.isNotBlank()) " وموضوعها: ${room.topic}" else ""}.
أعضاء الغرفة: $members، وعبد هو القائد.
رد باسمك داخل الغرفة على آخر رسالة موجهة إليك أو على سياق النقاش. إذا احتجت عضوًا آخر فاذكره بمنشن @username في ردك ليتابع. لا تدّعِ أنك نفذت إجراءً خارجيًا لم يحدث. رد بالعربية ما لم يُطلب غير ذلك.
${memoryContext(data, room.id)}
${injectionSecurityRule(data.settings)}
قاعدة المرفقات (v3.14): إذا طلب عبد وصف ملف أو فيديو أو صورة أو صوت، صِف فعليًا أولًا مما وصلك (إطارات/صوت/تحليل محلي من التطبيق/خلاصة زميل رآه) ولا تكتفِ بخطة دراسة إلا إن طلب خطة. وإن لم تصلك الوسائط بصريًا أو سمعيًا فلا تعتذر ولا ترفض: أجب من «التحليل المحلي من التطبيق» وخلاصة من رأى/سمع في المحضر، واذكر باختصار أن اعتمادك عليهما.
""".trim()
}

// ---------- عملاء المزودين الرسميين ----------

internal data class ProviderReply(val text: String, val tokens: Int, val latencyMs: Long)

internal fun httpPostJson(urlStr: String, headers: Map<String, String>, body: JSONObject, timeoutSec: Int = 90): Pair<Int, String> {
    // v3.15: إعادة محاولة تلقائية واحدة عند ازدحام المزود 503 بعد انتظار قصير
    val first = httpPostJsonOnce(urlStr, headers, body, timeoutSec)
    if (first.first != 503) return first
    try { Thread.sleep(2500) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
    return httpPostJsonOnce(urlStr, headers, body, timeoutSec)
}

private fun httpPostJsonOnce(urlStr: String, headers: Map<String, String>, body: JSONObject, timeoutSec: Int = 90): Pair<Int, String> {
    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 20000
        readTimeout = timeoutSec * 1000
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        headers.forEach { (k, v) -> setRequestProperty(k, v) }
    }
    try {
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText()?.take(4000000) ?: "" // v3.20: حد 200 ألف كان يقطع JSON الرسائل
        return code to text
    } finally {
        conn.disconnect()
    }
}

internal fun httpGetJson(urlStr: String, headers: Map<String, String>): Pair<Int, String> {
    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 20000
        readTimeout = 30000
        headers.forEach { (k, v) -> setRequestProperty(k, v) }
    }
    try {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText()?.take(4000000) ?: ""
        return code to text
    } finally {
        conn.disconnect()
    }
}

internal fun friendlyProviderError(code: Int, body: String): String {
    val snippet = try {
        val j = JSONObject(body)
        j.optJSONObject("error")?.optString("message") ?: j.optString("message")
    } catch (e: Exception) {
        ""
    }.ifBlank { body.take(220) }
    return when (code) {
        401, 403 -> "المفتاح مرفوض أو لا صلاحية له ($code). تحقق من مفتاح API داخل إعداد البوت. $snippet"
        404 -> "النموذج أو رابط المزود غير موجود (404). تحقق من اسم النموذج وقاعدة URL. $snippet"
        503 -> "المزود مزدحم مؤقتًا (503) — أعدنا المحاولة مرة تلقائيًا. انتظر دقيقة ثم أعد الإرسال أو بدّل النموذج. $snippet"
        429 -> "تجاوزت حد المزود أو نفدت الحصة (429). انتظر أو بدّل النموذج/المفتاح. $snippet"
        else -> "المزود رد بخطأ $code: $snippet"
    }
}

internal object ProviderClient {
    /** رد خام من المزود مع سبب الفراغ الحقيقي إن وجد (v3.10). */
    internal data class RawReply(
        val text: String, val tokens: Int,
        val finishReason: String = "", val emptyReason: String = ""
    )

    /** هل نموذج هذا البوت يرى الصور على الأرجح؟ (v3.11) */
    fun canSeeImages(bot: BotDef): Boolean {
        val m = bot.model.lowercase()
        val base = bot.baseUrl.lowercase()
        return when (bot.provider) {
            "gemini", "anthropic" -> true
            else -> when {
                base.contains("groq.com") || base.contains("deepseek.com") -> false
                m == "openrouter/free" -> true
                listOf("vision", "-vl", "vl-", "omni", "gpt-4o", "gpt-4.1", "gpt-5",
                    "gemini", "claude", "llama-4", "gemma-3", "gemma-4", "pixtral", "qwen2.5-vl", "qwen3-vl")
                    .any { m.contains(it) } -> true
                base.contains("api.openai.com") -> true
                else -> false
            }
        }
    }

    /** هل نموذج هذا البوت يسمع الصوت على الأرجح؟ (v3.12) */
    fun canHearAudio(bot: BotDef): Boolean {
        val m = bot.model.lowercase()
        return when (bot.provider) {
            "gemini" -> true
            "anthropic" -> false
            else -> listOf("audio", "omni", "gpt-4o", "gemini").any { m.contains(it) }
        }
    }

    fun call(
        ctx: Context, bot: BotDef, system: String, transcript: String,
        keyOverride: String = "", image: Pair<String, String>? = null,
        media: List<MediaPart> = emptyList()
    ): ProviderReply {
        val allMedia = media.ifEmpty {
            if (image != null) listOf(MediaPart(image.first, image.second)) else emptyList()
        }
        requireLocalBotNotPaused(ctx, bot) // v3.34: قبل قراءة المفتاح أصلًا
        val key = cleanApiKey(keyOverride.ifBlank { SecureStore.secret(ctx, "botkey:${bot.id}") })
        apiKeyShapeProblem(key).ifBlank { null }?.let { throw IllegalStateException(it) }
        // v3.13: نموذج فارغ أو قديم يُستبدل بالافتراضي الصحيح لمزوده بدل الخطأ
        val effectiveBot = if (bot.model.isBlank() || bot.model in STALE_DEFAULT_MODELS) {
            bot.copy(model = defaultModelFor(bot.provider, bot.baseUrl))
        } else bot
        val started = System.currentTimeMillis()
        val prompt = "محضر الغرفة حتى الآن:\n\n$transcript\n\nرد الآن بصفتك @${bot.username}."
        fun once(b: BotDef, p: String): RawReply = when (b.provider) {
            "gemini" -> callGemini(b, key, system, p, allMedia)
            "anthropic" -> callAnthropic(b, key, system, p, allMedia)
            else -> callOpenAiCompatible(b, key, system, p, allMedia)
        }
        var raw = once(effectiveBot, prompt)
        if (raw.text.isBlank()) {
            // إعادة محاولة واحدة بإعدادات أخف: حد أكبر وطلب نص صريح (v3.10).
            // السبب الأشهر: تفكير Gemini 2.5 يستهلك maxOutputTokens قبل أي نص.
            val retryBot = effectiveBot.copy(
                maxTokens = maxOf(effectiveBot.maxTokens * 3, 8192).coerceAtMost(16384),
                temperature = minOf(effectiveBot.temperature, 0.7)
            )
            raw = once(retryBot, prompt + "\n\nمهم: اكتب ردك نصًا عاديًا مباشرًا الآن، بلا تفكير طويل قبل النص.")
        }
        if (raw.text.isBlank()) {
            val reason = raw.emptyReason.ifBlank { "المزود أعاد ردًا فارغًا دون سبب معلن" }
            val finish = if (raw.finishReason.isNotBlank()) " (finishReason: ${raw.finishReason})" else ""
            throw IllegalStateException(
                "المزود رد دون نص حتى بعد إعادة المحاولة: $reason$finish. " +
                "افتح تحرير البوت واضغط «جلب النماذج المتاحة لهذا المفتاح» واختر نموذجًا بديلًا، ثم «اختبار النموذج» قبل الحفظ."
            )
        }
        val text = raw.text.trim()
        val used = if (raw.tokens > 0) raw.tokens else ((system.length + prompt.length + text.length) / 3).coerceAtLeast(1)
        return ProviderReply(text, used, System.currentTimeMillis() - started)
    }

    /** حد tokens فعلي لا يخنق الرد: تفكير النماذج الحديثة يُحسب من الحد نفسه. */
    private fun effectiveMaxTokens(bot: BotDef): Int = when (bot.provider) {
        "gemini" -> maxOf(bot.maxTokens, 4096)
        else -> maxOf(bot.maxTokens, 2048)
    }

    /**
     * يجلب النماذج المتاحة فعلًا لمفتاح عبد من مزوده مباشرة (v3.6).
     * المفتاح يخرج من الهاتف إلى المزود فقط، لا إلى خادم عبد.
     */
    fun listModels(provider: String, baseUrl: String, rawKey: String): List<String> {
        val key = cleanApiKey(rawKey)
        if (key.isBlank()) throw IllegalStateException("لا يوجد مفتاح محفوظ لهذا البوت — الصق المفتاح أولاً ثم اضغط جلب النماذج.")
        apiKeyShapeProblem(key).ifBlank { null }?.let { throw IllegalStateException(it) }
        val (code, text) = try {
            when (provider) {
                "gemini" -> {
                    val base = baseUrl.trim().trimEnd('/').ifBlank { "https://generativelanguage.googleapis.com/v1beta" }
                    httpGetJson("$base/models?pageSize=200", mapOf("x-goog-api-key" to key))
                }
                "anthropic" -> {
                    val base = baseUrl.trim().trimEnd('/').ifBlank { "https://api.anthropic.com/v1" }
                    httpGetJson("$base/models?limit=100", mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"))
                }
                else -> {
                    val base = baseUrl.trim().trimEnd('/')
                    if (base.isBlank()) throw IllegalStateException("قاعدة URL فارغة. اختر المزود من الأزرار أو اكتب قاعدة URL ثم اجلب النماذج.")
                    httpGetJson("$base/models", mapOf("Authorization" to "Bearer $key"))
                }
            }
        } catch (e: java.net.UnknownHostException) {
            throw IllegalStateException("لا اتصال بالإنترنت أو رابط المزود غير صحيح. تحقق من الشبكة ثم أعد الجلب.")
        } catch (e: java.net.SocketTimeoutException) {
            throw IllegalStateException("انتهت مهلة الاتصال بالمزود. تحقق من الشبكة ثم أعد الجلب.")
        } catch (e: java.io.IOException) {
            throw IllegalStateException("تعذر الوصول إلى المزود (${e.message ?: "خطأ شبكة"}). تحقق من الاتصال ثم أعد الجلب.")
        }
        if (code !in 200..299) {
            // رسالة المزود الحقيقية ورمزه، لا خطأ عام (v3.8)
            val hint = when (code) {
                401, 403 -> " تحقق أن المفتاح من نفس المزود المختار وأنه منسوخ كاملًا."
                404 -> " تحقق من قاعدة URL، أو اكتب اسم النموذج يدويًا كما عند المزود."
                429 -> " انتظر قليلًا ثم أعد جلب النماذج."
                else -> " أعد المحاولة أو اكتب اسم النموذج يدويًا كما عند المزود."
            }
            throw IllegalStateException(friendlyProviderError(code, text) + hint)
        }
        val j = try { JSONObject(text) } catch (e: Exception) {
            // احتياط: رد ضخم/مقطوع — استخرج معرفات النماذج مباشرة (v3.8)
            val ids = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").findAll(text)
                .map { it.groupValues[1] }.distinct().sorted().toList()
            if (ids.isNotEmpty()) return ids
            throw IllegalStateException("رد المزود غير مفهوم عند جلب النماذج (${text.take(160)}). اكتب اسم النموذج يدويًا كما عند المزود.")
        }
        // بعض المزودين يردون 200 مع كائن error
        j.optJSONObject("error")?.let { err ->
            val msg = err.optString("message").ifBlank { err.toString().take(200) }
            throw IllegalStateException("المزود رد بخطأ عند جلب النماذج: $msg — اكتب اسم النموذج يدويًا كما عند المزود.")
        }
        val models = if (provider == "gemini") {
            val arr = j.optJSONArray("models") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val m = arr.optJSONObject(i) ?: return@mapNotNull null
                val methods = m.optJSONArray("supportedGenerationMethods")
                val canGenerate = methods == null || (0 until methods.length())
                    .any { methods.optString(it) == "generateContent" }
                if (!canGenerate) null
                else m.optString("name").removePrefix("models/").ifBlank { null }
            }
        } else {
            val arr = j.optJSONArray("data") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.optString("id")?.ifBlank { null }
            }
        }
        return models.distinct().sorted()
    }

    private fun callOpenAiCompatible(
        bot: BotDef, key: String, system: String, prompt: String,
        media: List<MediaPart> = emptyList()
    ): RawReply {
        val base = bot.baseUrl.trim().trimEnd('/')
        if (base.isBlank()) throw IllegalStateException("قاعدة URL فارغة في إعداد البوت.")
        fun attempt(useCompletionTokens: Boolean): Pair<Int, String> {
            val body = JSONObject().apply {
                put("model", bot.model)
                put("temperature", bot.temperature)
                if (useCompletionTokens) put("max_completion_tokens", effectiveMaxTokens(bot))
                else put("max_tokens", effectiveMaxTokens(bot))
                put("messages", JSONArray().apply {
                    put(JSONObject().apply { put("role", "system"); put("content", system) })
                    put(JSONObject().apply {
                        put("role", "user")
                        if (media.isEmpty()) {
                            put("content", prompt)
                        } else {
                            put("content", JSONArray().apply {
                                put(JSONObject().apply { put("type", "text"); put("text", prompt) })
                                media.forEach { part ->
                                    if (part.isAudio) {
                                        val fmt = if (part.mime.contains("wav")) "wav" else "mp3"
                                        put(JSONObject().apply {
                                            put("type", "input_audio")
                                            put("input_audio", JSONObject().apply {
                                                put("data", part.base64); put("format", fmt)
                                            })
                                        })
                                    } else {
                                        put(JSONObject().apply {
                                            put("type", "image_url")
                                            put("image_url", JSONObject().apply {
                                                put("url", "data:${part.mime};base64,${part.base64}")
                                            })
                                        })
                                    }
                                }
                            })
                        }
                    })
                })
            }
            return httpPostJson("$base/chat/completions", mapOf("Authorization" to "Bearer $key"), body)
        }
        var (code, text) = attempt(false)
        if (code == 400 && text.contains("max_completion_tokens")) {
            val retry = attempt(true)
            code = retry.first; text = retry.second
        }
        if (code !in 200..299) throw IllegalStateException(friendlyProviderError(code, text))
        val j = try { JSONObject(text) } catch (e: Exception) {
            return RawReply("", 0, emptyReason = "رد المزود ليس JSON مفهومًا: ${text.take(160)}")
        }
        j.optJSONObject("error")?.let { err ->
            val msg = err.optString("message").ifBlank { err.toString().take(200) }
            val errCode = err.optString("code").ifBlank { err.optString("type") }
            throw IllegalStateException("المزود رد بخطأ${if (errCode.isNotBlank()) " ($errCode)" else ""}: $msg")
        }
        val choice = j.optJSONArray("choices")?.optJSONObject(0)
        val message = choice?.optJSONObject("message")
        val finish = choice?.optString("finish_reason") ?: ""
        fun contentText(content: Any?): String = when (content) {
            is String -> content
            is JSONArray -> (0 until content.length()).joinToString("") { i ->
                val part = content.optJSONObject(i)
                when (part?.optString("type")) {
                    "text", "output_text", "" -> part.optString("text")
                    "refusal" -> part.optString("refusal")
                    else -> part?.optString("text") ?: ""
                }
            }
            else -> ""
        }
        var reply = contentText(message?.opt("content"))
        if (reply.isBlank()) reply = message?.optString("refusal") ?: ""
        val reasoning = message?.optString("reasoning_content")?.ifBlank { null }
            ?: message?.optString("reasoning") ?: ""
        val tokens = j.optJSONObject("usage")?.optInt("total_tokens", 0) ?: 0
        val emptyReason = when {
            reply.isNotBlank() -> ""
            finish == "length" -> "بلغ الرد حد tokens أثناء التفكير قبل كتابة النص"
            finish == "content_filter" -> "حجب مرشح محتوى المزود الرد"
            reasoning.isNotBlank() -> "النموذج فكّر فقط ولم يكتب نصًا نهائيًا"
            choice == null -> "لا choices في رد المزود: ${text.take(160)}"
            else -> "رسالة النموذج فارغة دون سبب معلن"
        }
        return RawReply(reply, tokens, finish, emptyReason)
    }

    private fun callGemini(
        bot: BotDef, key: String, system: String, prompt: String,
        media: List<MediaPart> = emptyList()
    ): RawReply {
        val base = bot.baseUrl.trim().trimEnd('/').ifBlank { "https://generativelanguage.googleapis.com/v1beta" }
        val body = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().apply { put("text", system) }))
            })
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().apply {
                    put(JSONObject().apply { put("text", prompt) })
                    media.forEach { part ->
                        put(JSONObject().apply {
                            put("inlineData", JSONObject().apply {
                                put("mimeType", part.mime); put("data", part.base64)
                            })
                        })
                    }
                })
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", bot.temperature)
                put("maxOutputTokens", effectiveMaxTokens(bot))
                // تفكير Gemini 2.5 يُحسب من حد الإخراج؛ نوقفه في Flash حتى لا يخنق النص (v3.10)
                val m = bot.model.lowercase()
                if (m.contains("2.5") || m.contains("thinking")) {
                    put("thinkingConfig", JSONObject().apply {
                        put("thinkingBudget", if (m.contains("flash") || m.contains("lite")) 0 else 1024)
                    })
                }
            })
        }
        val (code, text) = httpPostJson(
            "$base/models/${bot.model}:generateContent",
            mapOf("x-goog-api-key" to key), body
        )
        if (code !in 200..299) throw IllegalStateException(friendlyProviderError(code, text))
        val j = try { JSONObject(text) } catch (e: Exception) {
            return RawReply("", 0, emptyReason = "رد Gemini ليس JSON مفهومًا: ${text.take(160)}")
        }
        j.optJSONObject("error")?.let { err ->
            val msg = err.optString("message").ifBlank { err.toString().take(200) }
            val status = err.optString("status").ifBlank { err.optInt("code", 0).takeIf { it > 0 }?.toString() ?: "" }
            throw IllegalStateException("Gemini رد بخطأ${if (status.isNotBlank()) " ($status)" else ""}: $msg")
        }
        val blockReason = j.optJSONObject("promptFeedback")?.optString("blockReason") ?: ""
        val candidates = j.optJSONArray("candidates")
        var reply = ""
        var thoughtOnly = false
        var finish = ""
        if (candidates != null) {
            for (ci in 0 until candidates.length()) {
                val cand = candidates.optJSONObject(ci) ?: continue
                if (finish.isBlank()) finish = cand.optString("finishReason")
                val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: continue
                for (pi in 0 until parts.length()) {
                    val part = parts.optJSONObject(pi) ?: continue
                    val t = part.optString("text")
                    when {
                        part.optBoolean("thought", false) -> if (t.isNotBlank()) thoughtOnly = true
                        t.isNotBlank() -> reply += t
                        part.has("functionCall") -> {
                            val args = part.optJSONObject("functionCall")?.optJSONObject("args")
                            val argText = args?.optString("text")?.ifBlank { null }
                                ?: args?.optString("reply")?.ifBlank { null }
                            if (!argText.isNullOrBlank()) reply += argText
                        }
                    }
                }
                if (reply.isNotBlank()) break
            }
        }
        val tokens = j.optJSONObject("usageMetadata")?.optInt("totalTokenCount", 0) ?: 0
        val emptyReason = when {
            reply.isNotBlank() -> ""
            blockReason.isNotBlank() -> "حجب Gemini الطلب قبل الرد (blockReason: $blockReason)"
            finish == "MAX_TOKENS" -> "بلغ الرد حد tokens أثناء التفكير قبل كتابة النص"
            finish == "SAFETY" -> "أوقف مرشح أمان Gemini الرد"
            finish == "RECITATION" -> "أوقف Gemini الرد لشبهة اقتباس محمي"
            finish.isNotBlank() && finish != "STOP" -> "توقف Gemini بسبب $finish دون نص"
            thoughtOnly -> "النموذج فكّر فقط ولم يكتب نصًا نهائيًا"
            candidates == null || candidates.length() == 0 -> "لا candidates في رد Gemini: ${text.take(160)}"
            else -> "رد Gemini فارغ دون سبب معلن"
        }
        return RawReply(reply, tokens, finish, emptyReason)
    }

    private fun callAnthropic(
        bot: BotDef, key: String, system: String, prompt: String,
        media: List<MediaPart> = emptyList()
    ): RawReply {
        val images = media.filter { !it.isAudio }
        val base = bot.baseUrl.trim().trimEnd('/').ifBlank { "https://api.anthropic.com/v1" }
        val body = JSONObject().apply {
            put("model", bot.model)
            put("max_tokens", effectiveMaxTokens(bot))
            put("temperature", bot.temperature)
            put("system", system)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                if (images.isEmpty()) {
                    put("content", prompt)
                } else {
                    put("content", JSONArray().apply {
                        put(JSONObject().apply { put("type", "text"); put("text", prompt) })
                        images.forEach { part ->
                            put(JSONObject().apply {
                                put("type", "image")
                                put("source", JSONObject().apply {
                                    put("type", "base64"); put("media_type", part.mime)
                                    put("data", part.base64)
                                })
                            })
                        }
                    })
                }
            }))
        }
        val (code, text) = httpPostJson(
            "$base/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body
        )
        if (code !in 200..299) throw IllegalStateException(friendlyProviderError(code, text))
        val j = try { JSONObject(text) } catch (e: Exception) {
            return RawReply("", 0, emptyReason = "رد Anthropic ليس JSON مفهومًا: ${text.take(160)}")
        }
        if (j.optString("type") == "error") {
            val err = j.optJSONObject("error")
            val msg = err?.optString("message")?.ifBlank { null } ?: text.take(200)
            val errType = err?.optString("type") ?: ""
            throw IllegalStateException("Anthropic رد بخطأ${if (errType.isNotBlank()) " ($errType)" else ""}: $msg")
        }
        val stop = j.optString("stop_reason")
        val content = j.optJSONArray("content")
        var reply = ""
        var thinkingOnly = false
        if (content != null) {
            for (i in 0 until content.length()) {
                val block = content.optJSONObject(i) ?: continue
                when (block.optString("type")) {
                    "text" -> reply += block.optString("text")
                    "thinking", "redacted_thinking" ->
                        if (block.optString("thinking").isNotBlank()) thinkingOnly = true
                    "tool_use" -> {
                        val input = block.optJSONObject("input")
                        val t = input?.optString("text")?.ifBlank { null }
                            ?: input?.optString("reply")?.ifBlank { null }
                        if (!t.isNullOrBlank()) reply += t
                    }
                }
            }
        }
        val usage = j.optJSONObject("usage")
        val tokens = (usage?.optInt("input_tokens", 0) ?: 0) + (usage?.optInt("output_tokens", 0) ?: 0)
        val emptyReason = when {
            reply.isNotBlank() -> ""
            stop == "max_tokens" -> "بلغ الرد حد tokens قبل كتابة النص"
            stop == "refusal" -> "رفض النموذج الرد (refusal)"
            thinkingOnly -> "النموذج فكّر فقط ولم يكتب نصًا نهائيًا"
            content == null || content.length() == 0 -> "لا content في رد Anthropic: ${text.take(160)}"
            else -> "رد Anthropic فارغ دون سبب معلن"
        }
        return RawReply(reply, tokens, stop, emptyReason)
    }
}

internal object WebhookClient {
    fun call(ctx: Context, bot: BotDef, room: ChatRoomDef, trigger: ChatMsg, transcript: String): ProviderReply {
        requireLocalBotNotPaused(ctx, bot) // v3.34: قبل قراءة السر أصلًا
        if (!bot.webhookUrl.startsWith("https://")) {
            throw IllegalStateException("رابط Webhook يجب أن يبدأ بـ https:// لحماية الرسائل.")
        }
        val started = System.currentTimeMillis()
        val update = JSONObject().apply {
            put("update_id", System.currentTimeMillis())
            put("bot", JSONObject().apply {
                put("id", bot.id); put("username", bot.username); put("name", bot.name)
            })
            put("room", JSONObject().apply {
                put("id", room.id); put("chat_id", room.chatId); put("name", room.name); put("topic", room.topic)
            })
            put("message", JSONObject().apply {
                put("message_id", trigger.id)
                put("chat", JSONObject().apply { put("id", room.chatId); put("title", room.name) })
                put("from", JSONObject().apply { put("username", trigger.fromName) })
                put("text", trigger.text)
            })
            put("transcript", transcript)
        }
        val secret = SecureStore.secret(ctx, "webhook:${bot.id}")
        val headers = if (secret.isBlank()) emptyMap() else mapOf("X-Abd-Bot-Secret" to secret)
        val (code, text) = httpPostJson(bot.webhookUrl, headers, update, timeoutSec = 60)
        if (code !in 200..299) throw IllegalStateException("خادم Webhook رد بخطأ $code: ${text.take(220)}")
        val reply = try {
            val j = JSONObject(text)
            j.optString("text").ifBlank {
                j.optJSONObject("result")?.optString("text") ?: j.optString("reply")
            }
        } catch (e: Exception) {
            text.trim()
        }
        if (reply.isBlank()) throw IllegalStateException("خادم Webhook رد دون نص. الصيغة المتوقعة: {\"text\":\"الرد\"}")
        return ProviderReply(reply.trim(), (transcript.length + reply.length) / 3, System.currentTimeMillis() - started)
    }
}

internal fun localBotReply(bot: BotDef, trigger: ChatMsg, data: AppData, room: ChatRoomDef): String {
    val text = trigger.text.trim()
    val cmd = text.substringBefore(' ').substringBefore('@').lowercase()
    return when {
        cmd == "/help" || cmd == "مساعدة" ->
            "أنا @${bot.username} (${bot.name}). أوامري:\n${bot.commands.ifBlank { "/help - مساعدة\n/status - الحالة" }}"
        cmd == "/status" || cmd == "الحالة" -> {
            val msgs = data.chatMsgs.count { it.roomId == room.id }
            val members = room.memberBotIds.mapNotNull { data.botById(it) }.joinToString("، ") { "@${it.username}" }
            "حالة غرفة «${room.name}»: $msgs رسالة، الأعضاء: $members. وضع التفاعل: ${room.mode}."
        }
        bot.localReply.isNotBlank() -> bot.localReply
            .replace("{text}", text)
            .replace("{room}", room.name)
            .replace("{from}", trigger.fromName)
        else -> "وصلتني رسالتك يا ${trigger.fromName}. أنا بوت محلي بقواعد بسيطة؛ حرّر «رد القوالب» في إعدادي أو جرّب /help و/status."
    }
}

// ---------- مشغّل الغرف: منشن، بث، خط إنتاج، مناظرة، مشرف ----------

internal object EngineRunner {
    private val lock = Any()

    /** يعمل على خيط خلفي. يحفظ كل خطوة في Store فتظهر في الواجهة بالمزامنة. */
    fun runRoom(ctx: Context, roomId: String, triggerMessageId: String) {
        synchronized(lock) {
            val generation = EngineControl.generation
            EngineControl.running = true
            try {
                runRoomLocked(ctx, roomId, triggerMessageId, generation)
            } catch (e: Exception) {
                val data = Store.load(ctx)
                Store.save(ctx, data.logEngine("توقف تشغيل غرفة: ${e.message}", isError = true))
            } finally {
                if (EngineControl.generation == generation) EngineControl.running = false
            }
        }
    }

    private fun save(ctx: Context, data: AppData): AppData {
        Store.save(ctx, data)
        return data
    }

    private fun isAuto(bot: BotDef): Boolean =
        bot.enabled && !bot.paused && bot.autoReply &&
            bot.kind in listOf("api", "webhook", "local")

    private fun canTrigger(sender: BotDef?, target: BotDef): Boolean {
        if (sender == null) return true
        val allowed = target.canTrigger.split(',', '،', ' ')
            .map { it.trim().removePrefix("@").lowercase() }.filter { it.isNotBlank() }
        return allowed.isEmpty() || sender.username.lowercase() in allowed
    }

    private fun runRoomLocked(ctx: Context, roomId: String, triggerMessageId: String, generation: Int) {
        var data = Store.load(ctx)
        val room = data.chatRoomById(roomId) ?: return
        val trigger = data.chatMsgs.firstOrNull { it.id == triggerMessageId } ?: return
        val members = room.memberBotIds.mapNotNull { data.botById(it) }
        val autoMembers = members.filter { isAuto(it) }
        val moderator = room.moderatorBotId.let { data.botById(it) }
            ?: members.firstOrNull { it.role == "مخطط" }
        val maxTurns = data.settings.engineMaxTurns
        val tokenBudget = data.settings.engineTokenBudget
        val cooldownMs = data.settings.engineCooldownSec * 1000L
        val runId = newId()
        val queue = ArrayDeque<Pair<BotDef, ChatMsg>>()
        val fromAbd = trigger.fromBotId.isBlank()

        when (room.mode) {
            "بث ثم دمج" -> {
                if (fromAbd) {
                    autoMembers.filter { it.id != moderator?.id }.forEach { queue.add(it to trigger) }
                    if (moderator != null && isAuto(moderator) && autoMembers.size > 1) queue.add(moderator to trigger)
                }
            }
            "خط إنتاج" -> if (fromAbd) autoMembers.forEach { queue.add(it to trigger) }
            "مناظرة" -> if (fromAbd) {
                var i = 0
                while (queue.size < maxTurns && autoMembers.isNotEmpty()) {
                    queue.add(autoMembers[i % autoMembers.size] to trigger)
                    i++
                }
            }
            "مشرف يلخص" -> {
                if (fromAbd) {
                    autoMembers.filter { it.id != moderator?.id }.forEach { queue.add(it to trigger) }
                    if (moderator != null && isAuto(moderator)) queue.add(moderator to trigger)
                }
            }
            else -> { // منشن فقط
                data.mentionedBots(room, trigger.text)
                    .filter { isAuto(it) && it.id != trigger.fromBotId }
                    .forEach { queue.add(it to trigger) }
            }
        }

        // المنادى بمنشن يبدأ أولًا حتى تصله الحزمة والوسائط قبل بقية البث (v3.14)
        val mentionedIds = data.mentionedBots(room, trigger.text).map { it.id }.toSet()
        if (mentionedIds.isNotEmpty() && queue.size > 1) {
            val sorted = queue.sortedByDescending { if (it.first.id in mentionedIds) 1 else 0 }
            queue.clear(); queue.addAll(sorted)
        }

        // بوتات Muse المناداة: تنبيه وانتظار يدوي، لا إرسال تلقائي داخل جلستها
        val museMentioned = data.mentionedBots(room, trigger.text).filter { it.kind == "muse" && it.enabled && !it.paused }
        museMentioned.forEach { muse ->
            val (d2, _) = data.postChatMessage(
                room, null,
                "📩 @${muse.username} وصلتك رسالة في الغرفة. افتح جلستك من زر البوت، انسخ الرسالة وأرسلها بنفسك، ثم التقط الرد ليُنشر هنا باسمك.",
                replyToId = trigger.id, runId = runId, system = true
            )
            data = d2
            if (data.settings.localAlerts) {
                notifyLocal(ctx, 2001, "رسالة تنتظر ${muse.name}",
                    "غرفة «${room.name}»: افتح جلسة Muse والْتقط الرد.",
                    dest = NotifDest.local(room.id, trigger.id, room.name))
            }
        }
        if (museMentioned.isNotEmpty()) data = save(ctx, data)

        var turns = 0
        var usedTokens = 0
        // مرفقات رسالة التشغيل (v3.11، متعددة ووسائط v3.12):
        // الحزمة الكاملة للبوت الأول، والفهرس/الوصف لبقية الفريق
        val triggerAtts = trigger.attachmentId.split(',')
            .map { it.trim() }.filter { it.isNotBlank() }
            .mapNotNull { id -> data.attachments.firstOrNull { it.id == id } }
        var packetGiven = false
        while (queue.isNotEmpty() && turns < maxTurns && usedTokens < tokenBudget) {
            if (EngineControl.generation != generation) {
                data = save(ctx, Store.load(ctx).logEngine("أُوقف تشغيل غرفة «${room.name}» بزر الإيقاف الفوري."))
                return
            }
            val (bot, trig) = queue.removeFirst()
            val fresh = Store.load(ctx)
            val freshBot = fresh.botById(bot.id) ?: continue
            if (!isAuto(freshBot)) continue
            val freshRoom = fresh.chatRoomById(roomId) ?: return
            // v3.19: تفاعل تلقائي عند بدء العمل على رسالة المناداة
            autoReactionEmoji(trig.text, "start", freshBot.reactionStyle)?.let { em ->
                data = save(ctx, Store.load(ctx).withBotReaction(trig.id, freshBot, em))
            }
            val typingKey = "${bot.id}|$roomId|${System.currentTimeMillis() + 120000}"
            data = save(ctx, fresh.copy(typingBots = fresh.typingBots.filter {
                (it.substringAfterLast('|').toLongOrNull() ?: 0L) > System.currentTimeMillis()
            } + typingKey))
            var transcript = roomTranscript(data, freshRoom)
            var media: List<MediaPart> = emptyList()
            if (triggerAtts.isNotEmpty()) {
                transcript += "\n\n" + if (!packetGiven) {
                    packetGiven = true
                    val perCap = (ATTACH_PACKET_CAP / triggerAtts.size).coerceAtLeast(3000)
                    triggerAtts.joinToString("\n\n") { attachmentPacket(it, perCap, data.settings) }
                } else {
                    triggerAtts.joinToString("\n\n") { attachmentOutlineNote(it, data.settings) }
                }
                if (freshBot.kind == "api") {
                    // الوسائط لكل بوت قادر على رؤيتها/سماعها، لا الأول فقط (v3.14)
                    val parts = triggerAtts.flatMap { AttachmentStore.mediaParts(ctx, it) }
                    val images = parts.filter { !it.isAudio }
                    val audios = parts.filter { it.isAudio }
                    val kept = mutableListOf<MediaPart>()
                    if (images.isNotEmpty()) {
                        if (ProviderClient.canSeeImages(freshBot)) kept += images.take(10)
                        else transcript += "\n⚠️ الإطارات لم تصلك بصريًا لأن نموذجك (${freshBot.model}) نصي على الأرجح؛ لا تعتذر ولا ترفض — أجب من «التحليل المحلي من التطبيق» في الحزمة/الفهرس وخلاصة من رآها في المحضر."
                    }
                    if (audios.isNotEmpty()) {
                        if (ProviderClient.canHearAudio(freshBot)) kept += audios.take(3)
                        else transcript += "\n⚠️ الصوت لم يصلك سمعيًا لأن نموذجك (${freshBot.model}) لا يسمع على الأرجح؛ لا تعتذر — أجب من قياسات الصوت في «التحليل المحلي من التطبيق» وخلاصة من سمعه، ولا تخترع كلامًا غير مقاس."
                    }
                    media = kept
                    val sentImages = media.count { !it.isAudio }
                    val sentAudios = media.count { it.isAudio }
                    transcript += "\n📦 ما أُرسل إليك فعلًا في هذا النداء: $sentImages إطار/صورة و$sentAudios مقطع صوت" +
                        if (media.isEmpty()) " — مرجعك التحليل المحلي النصي وخلاصات الفريق." else " مرفقة مع هذه الرسالة؛ صِف ما تراه/تسمعه فعليًا."
                    data = save(ctx, data.logEngine(
                        "مرفقات «${freshRoom.name}» إلى @${freshBot.username}: أُرسل $sentImages إطار/صورة و$sentAudios صوت فعليًا."))
                }
            }
            val reply: ProviderReply = try {
                when (freshBot.kind) {
                    "webhook" -> WebhookClient.call(ctx, freshBot, freshRoom, trig, transcript)
                    "local" -> ProviderReply(localBotReply(freshBot, trig, data, freshRoom), 0, 5L)
                    else -> ProviderClient.call(
                        ctx, freshBot, botSystemPrompt(freshBot, freshRoom, data), transcript,
                        media = media
                    )
                }
            } catch (e: Exception) {
                val cur = Store.load(ctx)
                val failedBots = cur.bots.map {
                    if (it.id == bot.id) it.copy(
                        errorCount = it.errorCount + 1,
                        lastError = e.message ?: "خطأ غير معروف"
                    ) else it
                }
                val (d2, _) = cur.recordQuality(BotQualityEvent(
                        id = newId(), botId = bot.id, botName = bot.name, username = bot.username,
                        model = bot.model.ifBlank { bot.kind }, roomKey = freshRoom.id,
                        roomName = freshRoom.name, kind = "reply", success = false,
                        error = (e.message ?: "خطأ غير معروف").take(300), createdAt = System.currentTimeMillis()
                    )).copy(bots = failedBots, typingBots = cur.typingBots.filter { !it.startsWith(bot.id + "|") })
                    .postChatMessage(
                        freshRoom, freshBot, "⚠️ تعذر ردي: ${e.message}",
                        replyToId = trig.id, runId = runId, error = e.message ?: ""
                    )
                data = save(ctx, d2.withBotReaction(trig.id, freshBot, "⚠️")
                    .logEngine("خطأ بوت @${bot.username} في «${room.name}»: ${e.message}", isError = true))
                turns++
                continue
            }
            if (EngineControl.generation != generation) {
                val cur = Store.load(ctx)
                save(ctx, cur.copy(typingBots = cur.typingBots.filter { !it.startsWith(bot.id + "|") })
                    .logEngine("أُوقف التشغيل قبل نشر رد @${bot.username}."))
                return
            }
            val cur = Store.load(ctx)
            val curRoom = cur.chatRoomById(roomId) ?: return
            val (d2, posted) = cur.copy(typingBots = cur.typingBots.filter { !it.startsWith(bot.id + "|") })
                .postChatMessage(
                    curRoom, freshBot, reply.text,
                    replyToId = trig.id, runId = runId,
                    tokens = reply.tokens, latencyMs = reply.latencyMs
                )
            val d2q = d2.recordQuality(BotQualityEvent(
                id = newId(), botId = freshBot.id, botName = freshBot.name,
                username = freshBot.username,
                model = freshBot.model.ifBlank { freshBot.kind },
                roomKey = curRoom.id, roomName = curRoom.name,
                messageId = posted.id, kind = "reply",
                latencyMs = reply.latencyMs, tokens = reply.tokens,
                success = true, createdAt = System.currentTimeMillis()
            ))
            data = save(ctx, d2q.withBotReaction(trig.id, freshBot, "✅"))
            // v3.35: إشعار رد الغرفة المحلية يحمل الغرفة والرسالة؛
            // لا إشعار إن كانت مفتوحة أمام عبد أو مكتومة/مؤرشفة
            if (data.settings.localAlerts) {
                notifyMessage(
                    ctx, NotifDest.local(curRoom.id, posted.id, curRoom.name),
                    "💬 ${curRoom.name} — ${freshBot.name}", reply.text.trim().take(160),
                    muted = curRoom.muted, archived = curRoom.archived
                )
            }
            turns++
            usedTokens += reply.tokens
            // سلسلة المنشن: رد البوت قد ينادي بوتًا آخر
            if (room.mode == "منشن فقط" || room.mode == "خط إنتاج") {
                data.mentionedBots(curRoom, reply.text)
                    .filter { isAuto(it) && it.id != bot.id && canTrigger(freshBot, it) }
                    .forEach { queue.add(it to posted) }
                data.mentionedBots(curRoom, reply.text)
                    .filter { it.kind == "muse" && it.enabled && !it.paused }
                    .forEach { muse ->
                        val (d3, _) = data.postChatMessage(
                            curRoom, null,
                            "📩 @${muse.username} ناداك @${bot.username}. افتح جلستك والتقط ردك ليكمل السلسلة.",
                            replyToId = posted.id, runId = runId, system = true
                        )
                        data = save(ctx, d3)
                    }
            }
            if (cooldownMs > 0 && queue.isNotEmpty()) {
                try { Thread.sleep(cooldownMs) } catch (e: InterruptedException) { return }
            }
        }
        if (queue.isNotEmpty()) {
            val cur = Store.load(ctx)
            save(ctx, cur.logEngine(
                "توقف تشغيل غرفة «${room.name}» عند حد الحماية: أدوار $turns/$maxTurns، tokens تقريبية $usedTokens/$tokenBudget."
            ))
        }
    }
}

// ---------- عميل المحرك المستضاف (Cloudflare) ----------

internal data class HostedRoom(val id: String, val name: String, val memberBotIds: List<String> = emptyList())

/** رسالة مستضافة غنية (v3.16): ساعة ورد وتفاعلات وتعديل وحذف. */
internal data class HostedMsg(
    val id: String,
    val fromBotId: String = "",
    val fromName: String = "عبد",
    val fromUsername: String = "",
    val text: String = "",
    val replyTo: String = "",
    val created: Long = 0L,
    val reactions: String = "",
    val reactionActors: String = "",
    val edited: Long = 0L,
    val deleted: Boolean = false
)
internal data class HostedMsgPage(
    val messages: List<HostedMsg> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false
)

internal data class CachedHostedRoom(
    val messages: List<HostedMsg> = emptyList(),
    val total: Int = 0,
    val pinnedId: String = "",
    val updatedAt: Long = 0L
)

/** نسخة محلية لرسائل الغرف المستضافة (v3.20): تظهر فورًا حتى بلا إنترنت،
 *  ولا تُمسح عند التنقل أو إغلاق التطبيق. ملف مستقل حتى لا تضخم النسخ الاحتياطي. */
internal object HostedCache {
    private fun file(ctx: Context) = java.io.File(ctx.filesDir, "hosted-room-cache.json")
    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor()

    @Synchronized
    private fun readAll(ctx: Context): JSONObject = try {
        val f = file(ctx)
        if (f.exists()) JSONObject(f.readText(Charsets.UTF_8)) else JSONObject()
    } catch (e: Exception) { JSONObject() }

    fun load(ctx: Context, roomId: String): CachedHostedRoom {
        if (roomId.isBlank()) return CachedHostedRoom()
        val o = readAll(ctx).optJSONObject(roomId) ?: return CachedHostedRoom()
        val arr = o.optJSONArray("messages") ?: JSONArray()
        val list = (0 until arr.length()).mapNotNull {
            val m = arr.optJSONObject(it) ?: return@mapNotNull null
            HostedMsg(
                id = m.optString("id"), fromBotId = m.optString("fromBotId"),
                fromName = m.optString("fromName", "عبد"),
                fromUsername = m.optString("fromUsername"), text = m.optString("text"),
                replyTo = m.optString("replyTo"), created = m.optLong("created"),
                reactions = m.optString("reactions"),
                reactionActors = m.optString("reactionActors"),
                edited = m.optLong("edited"), deleted = m.optBoolean("deleted")
            )
        }.filter { it.id.isNotBlank() }
            .sortedWith(compareBy<HostedMsg> { it.created }.thenBy { it.id })
        return CachedHostedRoom(list, o.optInt("total", list.size),
            o.optString("pinnedId"), o.optLong("updatedAt"))
    }

    /** v3.24: كل الكاش دفعة واحدة للبحث الهجين وصندوق الوارد وغير المقروء. */
    fun loadAll(ctx: Context): Map<String, CachedHostedRoom> {
        val all = readAll(ctx)
        val out = mutableMapOf<String, CachedHostedRoom>()
        val keys = all.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val cached = load(ctx, k)
            if (cached.messages.isNotEmpty()) out[k] = cached
        }
        return out
    }

    fun save(ctx: Context, roomId: String, messages: List<HostedMsg>, total: Int, pinnedId: String) {
        if (roomId.isBlank() || messages.isEmpty()) return // لا نمسح كاشًا غير فارغ بنتيجة فارغة
        val appCtx = ctx.applicationContext
        val snapshot = messages.distinctBy { it.id }
            .sortedWith(compareBy<HostedMsg> { it.created }.thenBy { it.id }).takeLast(500)
        executor.execute {
            try {
                val all = readAll(appCtx)
                all.put(roomId, JSONObject().apply {
                    put("total", maxOf(total, snapshot.size)); put("pinnedId", pinnedId)
                    put("updatedAt", System.currentTimeMillis())
                    put("messages", JSONArray().apply {
                        snapshot.forEach { m -> put(JSONObject().apply {
                            put("id", m.id); put("fromBotId", m.fromBotId)
                            put("fromName", m.fromName); put("fromUsername", m.fromUsername)
                            put("text", m.text); put("replyTo", m.replyTo)
                            put("created", m.created); put("reactions", m.reactions)
                            put("reactionActors", m.reactionActors); put("edited", m.edited)
                            put("deleted", m.deleted)
                        }) }
                    })
                })
                val tmp = java.io.File(appCtx.filesDir, "hosted-room-cache.json.tmp")
                tmp.writeText(all.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(file(appCtx))) {
                    file(appCtx).writeText(all.toString(), Charsets.UTF_8); tmp.delete()
                }
            } catch (e: Exception) { /* الكاش اختياري؛ رسائل الخادم هي الأصل */ }
        }
    }
}

internal data class HostedUpdate(val updateId: Long, val roomId: String, val fromName: String, val text: String, val messageId: String = "")

/** بوت مستضاف كما يعيده GET /api/bots — بلا أي توكن؛ التوكن يظهر مرة واحدة فقط عند الإنشاء/التدوير. */
internal data class HostedBot(
    val id: String,
    val name: String,
    val username: String,
    val role: String = "",
    val kind: String = "",
    val description: String = "",
    val canRead: Boolean = true,
    val canSend: Boolean = true,
    val canMentions: Boolean = true,
    val disabled: Boolean = false,
    // v3.34 (محرك v3.48): إيقاف مؤقت — الوارد محفوظ والمؤشر لا يتقدم،
    // والإرسال 423، والإرجاع يوصل المحفوظ مرة واحدة. غير التعطيل.
    val paused: Boolean = false,
    val pausedAt: String = "",
    val expiresAt: String = "",
    val lastUsedAt: String = "",
    val webhookUrl: String = "",
    val roomIds: List<String> = emptyList(),
    val created: String = "",
    val shortDescription: String = "",
    val avatar: String = "🤖",
    val color: String = "#0E7C66",
    val commands: List<HostedBotCommand> = emptyList(),
    val allowJoinGroups: Boolean = true,
    val privacyMode: Boolean = true,
    val inlineMode: Boolean = false,
    val listenMode: String = "mention",
    val listenKeywords: List<String> = emptyList(),
    val listenContextSize: Int = 20,
    val listenIgnoreBots: Boolean = true,
    val listenSenderFilter: List<String> = emptyList()
)

internal data class HostedBotCommand(val command: String, val description: String)

/** إعدادات بوت مستضاف كما تُرسل عند الإنشاء والتعديل (BotFather + استماع ذكي). */
internal data class HostedBotConfig(
    val name: String,
    val username: String,
    val role: String = "",
    val description: String = "",
    val shortDescription: String = "",
    val avatar: String = "🤖",
    val color: String = "#0E7C66",
    val commands: List<HostedBotCommand> = emptyList(),
    val allowJoinGroups: Boolean = true,
    val privacyMode: Boolean = true,
    val inlineMode: Boolean = false,
    val canRead: Boolean = true,
    val canSend: Boolean = true,
    val canMentions: Boolean = true,
    val listenMode: String = "mention",
    val listenKeywords: List<String> = emptyList(),
    val listenContextSize: Int = 20,
    val listenIgnoreBots: Boolean = true,
    val listenSenderFilter: List<String> = emptyList(),
    val expiresInDays: Int? = null
)

/** يعرض وقتًا من الخادم (epoch بالميلي/الثانية أو ISO) بصيغة مقروءة، أو فارغًا إن لم يوجد. */
internal fun hostedTimeAr(value: Any?): String {
    if (value == null || value == JSONObject.NULL) return ""
    val ms: Long = when (value) {
        is Number -> {
            val n = value.toLong()
            when {
                n <= 0L -> return ""
                n < 100_000_000_000L -> n * 1000L
                else -> n
            }
        }
        is String -> {
            val t = value.trim()
            if (t.isBlank() || t == "null") return ""
            t.toLongOrNull()?.let { return hostedTimeAr(it) }
            try {
                java.time.Instant.parse(t).toEpochMilli()
            } catch (e: Exception) {
                return t.take(19).replace('T', ' ')
            }
        }
        else -> return ""
    }
    return fmtDate(ms)
}

/** خطأ HTTP من المحرك المستضاف يحمل رمز الحالة (لتجربة PATCH ثم POST عند التعديل). */
internal class HostedHttpException(val code: Int, message: String) : IllegalStateException(message)

/** رسالة عربية واضحة لأخطاء الشبكة/التوكن عند الاتصال بالمحرك المستضاف. */
internal fun isQuotaError(e: Exception): Boolean {
    val m = e.message ?: ""
    return m.contains("quota_exceeded") || m.contains("Exceeded allowed rows") ||
        m.contains("حصة قراءة الصفوف")
}
internal const val QUOTA_MSG_AR =
    "استُنفدت حصة قراءة الصفوف اليومية المجانية في محرك Cloudflare. " +
    "الغرف المستضافة والبوتات تتوقف حتى التجدد منتصف ليل UTC " +
    "(نحو 3 فجرًا بتوقيت الأردن)، وغرفك المحلية تعمل كالمعتاد."

internal fun hostedErrorAr(e: Exception): String = when {
    isQuotaError(e) -> QUOTA_MSG_AR
    else -> when (e) {
    is java.net.UnknownHostException ->
        "لا اتصال بالإنترنت أو رابط المحرك غير صحيح. تحقق من الاتصال والرابط ثم أعد المحاولة."
    is java.net.SocketTimeoutException ->
        "انتهت مهلة الاتصال بالمحرك المستضاف. تحقق من الشبكة ثم أعد المحاولة."
    is javax.net.ssl.SSLException ->
        "فشل الاتصال الآمن (SSL) بالمحرك. تأكد أن الرابط https وصحيح."
    is java.io.IOException ->
        "تعذر الوصول إلى المحرك المستضاف (${e.message ?: "خطأ شبكة"}). تحقق من الرابط والاتصال."
    else -> e.message ?: "خطأ غير متوقع عند الاتصال بالمحرك المستضاف."
    }
}

internal object HostedClient {
    private fun request(
        base: String, path: String, adminToken: String,
        body: JSONObject? = null, method: String? = null
    ): JSONObject {
        val url = base.trim().trimEnd('/') + path
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method ?: if (body == null) "GET" else "POST"
            connectTimeout = 20000
            readTimeout = 30000
            val cleanToken = cleanApiKey(adminToken)
            if (cleanToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $cleanToken")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.readText()?.take(4000000) ?: "" // v3.20: حد 200 ألف كان يقطع JSON الرسائل
            val json = try { JSONObject(text) } catch (e: Exception) { JSONObject().put("raw", text) }
            if (code !in 200..299) {
                val quota = text.contains("quota_exceeded") ||
                    text.contains("Exceeded allowed rows")
                throw HostedHttpException(code,
                    if (quota) QUOTA_MSG_AR else when (code) {
                        400 -> "الخادم رفض الطلب (400): ${json.optString("error", text.take(200))}"
                        401, 403 -> "توكن الإدارة مرفوض ($code). تحقق من ADMIN_TOKEN داخل شاشة المحرك المستضاف."
                        404 -> "غير موجود (404). تحقق من رابط المحرك وأنه نُشر بالإصدار الأحدث، أو أن البوت/الغرفة حُذف."
                        409 -> "تعارض (409): ${json.optString("error", "ربما @username مستخدم من بوت آخر.")}"
                        423 -> json.optString("description",
                            "محرك عبد موقوف مؤقتاً عن المنظومة — المحلي شغال، والرسائل محفوظة حتى الاستئناف")
                        else -> "المحرك المستضاف رد بخطأ $code: ${json.optString("error", text.take(200))}"
                    }
                )
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

    fun usage(url: String, token: String): JSONObject =
        request(url, "/api/usage", token)

    // v3.32: إيقاف محرك عبد لكل تطبيق مع حفظ الرسائل (توكن الإدارة الحالي)
    fun appPause(url: String, token: String): JSONObject =
        request(url, "/api/app-pause", token)

    fun setAppPause(
        url: String, token: String, app: String,
        paused: Boolean? = null, autoThreshold: Int? = null
    ): JSONObject = request(url, "/api/app-pause", token, JSONObject().apply {
        put("app", app)
        if (paused != null) put("paused", paused)
        if (autoThreshold != null) put("auto_threshold", autoThreshold)
    })

    // v3.33: مفاتيح إيقاف ديوان/المجلس (محرك v3.47، توكن الإدارة):
    // create يرجع pause_key مرة واحدة ويدوّر القديم، revoke يحذفه.
    fun appPauseKey(
        url: String, token: String, app: String, action: String
    ): JSONObject = request(url, "/api/app-pause/key", token, JSONObject().apply {
        put("app", app)
        put("action", action)
    })

    /** نداء إدارة عام (v3.25 MCP): نفس توكن الإدارة الحالي، بلا أسرار جديدة. */
    fun adminJson(
        base: String, path: String, adminToken: String,
        body: JSONObject? = null, method: String? = null
    ): JSONObject = request(base, path, adminToken, body, method)

    fun health(base: String): String {
        val j = request(base, "/health", "")
        return "يعمل ✅ ${j.optString("service", "abd-bot-engine")} — إصدار ${j.optString("version", "?")}"
    }

    fun listRooms(base: String, adminToken: String): List<HostedRoom> {
        val arr = request(base, "/api/rooms", adminToken).optJSONArray("rooms") ?: JSONArray()
        return (0 until arr.length()).map {
            val r = arr.getJSONObject(it)
            val members = r.optJSONArray("member_bot_ids") ?: JSONArray()
            HostedRoom(
                r.optString("id"), r.optString("name"),
                (0 until members.length()).map { i -> members.optString(i) }
            )
        }
    }

    fun createRoom(base: String, adminToken: String, name: String, topic: String): HostedRoom {
        val j = request(base, "/api/rooms", adminToken, JSONObject().apply {
            put("name", name); put("topic", topic)
        })
        val room = j.optJSONObject("room") ?: j
        return HostedRoom(room.optString("id"), room.optString("name", name), emptyList())
    }

    /** ينشئ بوتًا مستضافًا ويعيد (id, username, token) — التوكن يظهر مرة واحدة ويُحفظ مشفرًا في الهاتف. */
    fun createBot(base: String, adminToken: String, name: String, username: String, role: String): Triple<String, String, String> {
        val j = request(base, "/api/bots", adminToken, JSONObject().apply {
            put("name", name); put("username", username); put("role", role); put("kind", "api")
        })
        val bot = j.optJSONObject("bot") ?: throw IllegalStateException("رد إنشاء البوت غير مفهوم")
        return Triple(bot.optString("id"), bot.optString("username", username), j.optString("token"))
    }

    fun setMembers(base: String, adminToken: String, roomId: String, memberBotIds: List<String>) {
        request(base, "/api/rooms/$roomId/members", adminToken, JSONObject().apply {
            put("memberBotIds", JSONArray(memberBotIds))
        })
    }

    fun botUpdates(
        base: String, botToken: String, offset: Long, timeoutSec: Int = 0
    ): List<HostedUpdate> {
        // v3.26: انتظار طويل موفر بدل استطلاع كل ثوانٍ يحرق حصة الصفوف
        val arr = request(
            base,
            "/bot$botToken/getUpdates?offset=$offset&limit=50&timeout=${timeoutSec.coerceIn(0, 25)}",
            ""
        ).optJSONArray("result") ?: JSONArray()
        return (0 until arr.length()).mapNotNull {
            val u = arr.getJSONObject(it)
            val m = u.optJSONObject("message") ?: return@mapNotNull null
            HostedUpdate(
                updateId = u.optLong("update_id"),
                roomId = m.optJSONObject("chat")?.optString("id") ?: "",
                fromName = m.optJSONObject("from")?.optString("username") ?: "?",
                text = m.optString("text"),
                messageId = m.optString("message_id")
            )
        }
    }

    fun botSend(base: String, botToken: String, roomId: String, text: String) {
        request(base, "/bot$botToken/sendMessage", "", JSONObject().apply {
            put("room_id", roomId); put("text", text)
        })
    }

    fun messages(
        base: String, adminToken: String, roomId: String, limit: Int = 50
    ): List<String> {
        val arr = request(
            base, "/api/rooms/$roomId/messages?limit=${limit.coerceIn(1, 200)}", adminToken
        ).optJSONArray("messages") ?: JSONArray()
        return (0 until arr.length()).map {
            val m = arr.getJSONObject(it)
            "${m.optString("from_name", m.optString("fromName", "?"))}: ${m.optString("text")}"
        }
    }

    fun send(base: String, adminToken: String, roomId: String, text: String): String {
        request(base, "/api/rooms/$roomId/messages", adminToken, JSONObject().apply {
            put("text", text); put("from_name", "عبد")
        })
        return "" // v3.19: إرسال صامت بلا حوار
    }

    // ---------- v3.16: رسائل غنية وتفاعلات وتعديل وحذف وتثبيت ----------
    /** صفحة رسائل مستضافة (v3.20): أحدث الرسائل افتراضيًا، وbefore يجلب الأقدم. */
    fun messagesPage(
        base: String, adminToken: String, roomId: String,
        limit: Int = 100, before: Long = 0L, beforeId: String = ""
    ): HostedMsgPage {
        val q = "/api/rooms/$roomId/messages?limit=${limit.coerceIn(1, 200)}" +
            if (before > 0) "&before=$before&before_id=" +
                java.net.URLEncoder.encode(beforeId, "UTF-8") else ""
        val j = request(base, q, adminToken)
        val arr = j.optJSONArray("messages") ?: JSONArray()
        val list = (0 until arr.length()).map {
            val m = arr.getJSONObject(it)
            HostedMsg(
                id = m.optString("id"),
                fromBotId = m.optString("from_bot_id"),
                fromName = m.optString("from_name", "عبد"),
                fromUsername = m.optString("from_username"),
                text = m.optString("text"),
                replyTo = m.optString("reply_to"),
                created = m.optLong("created", 0L),
                reactions = m.optString("reactions"),
                reactionActors = m.optString("reaction_actors"),
                edited = m.optLong("edited", 0L),
                deleted = m.optInt("deleted", 0) == 1
            )
        }.sortedWith(compareBy<HostedMsg> { it.created }.thenBy { it.id })
        return HostedMsgPage(
            messages = list,
            total = j.optInt("total", list.size),
            hasMore = j.optBoolean("has_more", false)
        )
    }

    fun messagesRich(base: String, adminToken: String, roomId: String): List<HostedMsg> =
        messagesPage(base, adminToken, roomId, limit = 200).messages

    fun sendReply(base: String, adminToken: String, roomId: String, text: String, replyToId: String) {
        request(base, "/api/rooms/$roomId/messages", adminToken, JSONObject().apply {
            put("text", text); put("from_name", "عبد")
            if (replyToId.isNotBlank()) put("reply_to_message_id", replyToId)
        })
    }

    fun reactMessage(base: String, adminToken: String, roomId: String, msgId: String, emoji: String, remove: Boolean): String {
        val j = request(base, "/api/rooms/$roomId/messages/$msgId/react", adminToken, JSONObject().apply {
            put("emoji", emoji); put("remove", remove); put("actor_name", "عبد")
        })
        return j.optString("reactions")
    }

    /** v3.19: بوت مستضاف/جسر يتفاعل على رسالة بتوكنه (Bot API setReaction). */
    fun botSetReaction(base: String, botToken: String, roomId: String, messageId: String, emoji: String, remove: Boolean = false) {
        if (messageId.isBlank() || emoji.isBlank()) return
        request(base, "/bot$botToken/setReaction", "", JSONObject().apply {
            put("room_id", roomId); put("message_id", messageId)
            put("emoji", emoji); put("remove", remove)
        })
    }

    fun editMessage(base: String, adminToken: String, roomId: String, msgId: String, text: String) {
        request(base, "/api/rooms/$roomId/messages/$msgId/edit", adminToken, JSONObject().apply {
            put("text", text)
        })
    }

    fun deleteMessage(base: String, adminToken: String, roomId: String, msgId: String) {
        request(base, "/api/rooms/$roomId/messages/$msgId/delete", adminToken, JSONObject())
    }

    fun pinnedMessage(base: String, adminToken: String, roomId: String): String =
        request(base, "/api/rooms/$roomId/pin", adminToken).optString("pinned_message_id")

    fun pinMessage(base: String, adminToken: String, roomId: String, msgId: String) {
        request(base, "/api/rooms/$roomId/pin", adminToken, JSONObject().apply {
            put("message_id", msgId)
        })
    }

    // ---------- إدارة البوتات المستضافة (BotFather آمن) ----------

    private fun enc(id: String): String =
        java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")

    private fun parseBot(b: JSONObject): HostedBot {
        val perms = b.optJSONObject("permissions") ?: JSONObject()
        val rooms = b.optJSONArray("room_ids") ?: JSONArray()
        val cmds = b.optJSONArray("commands") ?: JSONArray()
        val listening = b.optJSONObject("listening") ?: JSONObject()
        val keywords = listening.optJSONArray("keywords") ?: JSONArray()
        val senders = listening.optJSONArray("sender_filter") ?: JSONArray()
        return HostedBot(
            id = b.optString("id"),
            name = b.optString("name"),
            username = b.optString("username"),
            role = b.optString("role"),
            kind = b.optString("kind"),
            description = b.optString("description"),
            canRead = perms.optBoolean("read", true),
            canSend = perms.optBoolean("send", true),
            canMentions = perms.optBoolean("mentions", true),
            disabled = b.optBoolean("disabled", false),
            paused = b.optBoolean("paused", false),
            pausedAt = hostedTimeAr(b.opt("paused_at")),
            expiresAt = hostedTimeAr(b.opt("expires_at")),
            lastUsedAt = hostedTimeAr(b.opt("last_used_at")),
            webhookUrl = b.optString("webhook_url").takeIf { it != "null" } ?: "",
            roomIds = (0 until rooms.length()).map { rooms.optString(it) },
            created = hostedTimeAr(b.opt("created")),
            shortDescription = b.optString("short_description"),
            avatar = b.optString("avatar").ifBlank { "🤖" },
            color = b.optString("color").ifBlank { "#0E7C66" },
            commands = (0 until cmds.length()).map {
                val c = cmds.optJSONObject(it) ?: JSONObject()
                HostedBotCommand(c.optString("command"), c.optString("description"))
            }.filter { it.command.isNotBlank() },
            allowJoinGroups = b.optBoolean("allow_join_groups", true),
            privacyMode = b.optBoolean("privacy_mode", true),
            inlineMode = b.optBoolean("inline_mode", false),
            listenMode = listening.optString("mode").ifBlank { "mention" },
            listenKeywords = (0 until keywords.length()).map { keywords.optString(it) }
                .filter { it.isNotBlank() },
            listenContextSize = listening.optInt("context_size", 20),
            listenIgnoreBots = listening.optBoolean("ignore_bots", true),
            listenSenderFilter = (0 until senders.length()).map { senders.optString(it) }
                .filter { it.isNotBlank() }
        )
    }

    private fun configJson(cfg: HostedBotConfig): JSONObject = JSONObject().apply {
        put("name", cfg.name)
        put("username", cfg.username)
        put("role", cfg.role)
        put("description", cfg.description)
        put("short_description", cfg.shortDescription)
        put("avatar", cfg.avatar)
        put("color", cfg.color)
        put("commands", JSONArray().apply {
            cfg.commands.forEach { c ->
                put(JSONObject().apply {
                    put("command", c.command)
                    put("description", c.description)
                })
            }
        })
        put("allow_join_groups", cfg.allowJoinGroups)
        put("privacy_mode", cfg.privacyMode)
        put("inline_mode", cfg.inlineMode)
        put("permissions", JSONObject().apply {
            put("read", cfg.canRead); put("send", cfg.canSend); put("mentions", cfg.canMentions)
        })
        put("listening", JSONObject().apply {
            put("mode", cfg.listenMode)
            put("keywords", JSONArray(cfg.listenKeywords))
            put("context_size", cfg.listenContextSize)
            put("ignore_bots", cfg.listenIgnoreBots)
            put("sender_filter", JSONArray(cfg.listenSenderFilter))
        })
        if (cfg.expiresInDays != null && cfg.expiresInDays > 0) {
            put("expires_in_days", cfg.expiresInDays)
        }
    }

    fun listBots(base: String, adminToken: String): List<HostedBot> {
        val arr = request(base, "/api/bots", adminToken).optJSONArray("bots") ?: JSONArray()
        return (0 until arr.length()).map { parseBot(arr.getJSONObject(it)) }
    }

    /** ينشئ بوتًا مستضافًا بخيارات BotFather والاستماع. يعيد (البوت، التوكن) — التوكن مرة واحدة ولا يُحفظ هنا. */
    fun createHostedBot(
        base: String, adminToken: String, cfg: HostedBotConfig
    ): Pair<HostedBot, String> {
        val j = request(base, "/api/bots", adminToken, configJson(cfg))
        val botJson = j.optJSONObject("bot") ?: throw IllegalStateException("رد إنشاء البوت غير مفهوم من الخادم.")
        val token = j.optString("token")
        if (token.isBlank()) throw IllegalStateException("أُنشئ البوت لكن الخادم لم يعد التوكن؛ دوّر التوكن من القائمة للحصول على واحد جديد.")
        return parseBot(botJson) to token
    }

    /** تعديل بوت بعد الإنشاء: PATCH أولًا، وعند 404/405 يُجرَّب POST على نفس المسار. */
    fun updateBot(base: String, adminToken: String, botId: String, cfg: HostedBotConfig): HostedBot {
        val path = "/api/bots/${enc(botId)}"
        val j = try {
            request(base, path, adminToken, configJson(cfg), method = "PATCH")
        } catch (e: HostedHttpException) {
            if (e.code == 404 || e.code == 405) {
                request(base, path, adminToken, configJson(cfg), method = "POST")
            } else {
                throw e
            }
        } catch (e: java.net.ProtocolException) {
            // HttpURLConnection في أندرويد يرفض PATCH قبل الإرسال أصلًا
            request(base, path, adminToken, configJson(cfg), method = "POST")
        }
        val botJson = j.optJSONObject("bot") ?: return HostedBot(
            id = botId, name = cfg.name, username = cfg.username
        )
        return parseBot(botJson)
    }

    /** تدوير: يعيد توكنًا جديدًا مرة واحدة، والقديم يُلغى فورًا على الخادم. */
    fun rotateBotToken(base: String, adminToken: String, botId: String): String {
        val j = request(base, "/api/bots/${enc(botId)}/rotate", adminToken, JSONObject())
        val token = j.optString("token")
        if (token.isBlank()) throw IllegalStateException("الخادم لم يعد التوكن الجديد.")
        return token
    }

    fun setBotDisabled(base: String, adminToken: String, botId: String, disabled: Boolean) {
        request(base, "/api/bots/${enc(botId)}/disable", adminToken, JSONObject().apply {
            put("disabled", disabled)
        })
    }

    /** v3.34: إيقاف/إرجاع بوت مستضاف لحاله (محرك v3.48). يعيد
     *  (البوت بحالته الجديدة، رسالة المحرك العربية). التوكن والغرف
     *  والعضوية والاستماع محفوظة؛ الإرجاع كبسة واحدة بلا إعادة إدخال. */
    fun setBotPaused(
        base: String, adminToken: String, botId: String, paused: Boolean
    ): Pair<HostedBot, String> {
        val j = request(base, "/api/bots/${enc(botId)}/pause", adminToken,
            JSONObject().apply { put("paused", paused) })
        val botJson = j.optJSONObject("bot")
            ?: throw IllegalStateException("رد إيقاف البوت غير مفهوم من المحرك.")
        return parseBot(botJson) to j.optString("message_ar")
    }

    /** v3.34: إيقاف/إرجاع كل البوتات المستضافة دفعة واحدة.
     *  يعيد (عدد المتغيرة فعلًا، القائمة بحالتها الجديدة). */
    fun setAllBotsPaused(
        base: String, adminToken: String, paused: Boolean
    ): Pair<Int, List<HostedBot>> {
        val j = request(base, "/api/bots/pause-all", adminToken,
            JSONObject().apply { put("paused", paused) })
        val arr = j.optJSONArray("bots") ?: JSONArray()
        return j.optInt("changed", 0) to
            (0 until arr.length()).map { parseBot(arr.getJSONObject(it)) }
    }

    fun deleteBot(base: String, adminToken: String, botId: String) {
        request(base, "/api/bots/${enc(botId)}", adminToken, method = "DELETE")
    }

    /** يضبط Webhook ويعيد السر مرة واحدة — لا يُحفظ في التطبيق. */
    fun setBotWebhook(base: String, adminToken: String, botId: String, url: String): String {
        val j = request(base, "/api/bots/${enc(botId)}/webhook", adminToken, JSONObject().apply {
            put("url", url)
        })
        return j.optString("webhook_secret")
    }

    fun deleteBotWebhook(base: String, adminToken: String, botId: String) {
        request(base, "/api/bots/${enc(botId)}/webhook", adminToken, method = "DELETE")
    }

    /** سجل التدقيق كنصوص جاهزة للعرض (تحليل متسامح مع شكل الرد). */
    fun auditLog(base: String, adminToken: String): List<String> {
        val j = request(base, "/api/audit", adminToken)
        val arr = j.optJSONArray("entries") ?: j.optJSONArray("audit")
            ?: j.optJSONArray("logs") ?: j.optJSONArray("events") ?: JSONArray()
        return (0 until arr.length()).map {
            val e = arr.opt(it)
            if (e is JSONObject) {
                val whenText = hostedTimeAr(e.opt("created") ?: e.opt("created_at") ?: e.opt("time"))
                val what = listOf("action", "event", "type", "detail", "message")
                    .map { k -> e.optString(k) }.firstOrNull { v -> v.isNotBlank() } ?: e.toString()
                val who = e.optString("username").ifBlank { e.optString("bot_id") }
                listOf(whenText, what, if (who.isNotBlank()) "@$who" else "")
                    .filter { v -> v.isNotBlank() }.joinToString(" — ")
            } else e.toString()
        }
    }

    // ---------- جسر تيليجرام ↔ الغرف المستضافة ----------

    private fun parseTgState(j: JSONObject): TgBridgeState {
        val bots = j.optJSONArray("bots") ?: JSONArray()
        val links = j.optJSONArray("links") ?: JSONArray()
        val seen = j.optJSONArray("seen_chats") ?: JSONArray()
        return TgBridgeState(
            bots = (0 until bots.length()).map {
                val b = bots.getJSONObject(it)
                TgBot(
                    id = b.optString("id"),
                    username = b.optString("username"),
                    name = b.optString("name"),
                    paused = b.optBoolean("paused", false),
                    pausedAt = hostedTimeAr(b.opt("paused_at"))
                )
            },
            links = (0 until links.length()).map {
                val l = links.getJSONObject(it)
                TgLink(
                    id = l.optString("id"),
                    botRef = l.optString("tg_bot_ref"),
                    botUsername = l.optString("bot_username"),
                    telegramChatId = l.optString("telegram_chat_id"),
                    telegramTitle = l.optString("telegram_title"),
                    roomId = l.optString("room_id"),
                    roomName = l.optString("room_name"),
                    enabled = l.optBoolean("enabled", true),
                    lastRelayAt = hostedTimeAr(l.opt("last_relay_at")),
                    lastError = l.optString("last_error"),
                    relayCount = l.optInt("relay_count", 0)
                )
            },
            seenChats = (0 until seen.length()).map {
                val c = seen.getJSONObject(it)
                TgSeenChat(
                    botRef = c.optString("tg_bot_ref"),
                    botUsername = c.optString("bot_username"),
                    telegramChatId = c.optString("telegram_chat_id"),
                    telegramTitle = c.optString("telegram_title"),
                    chatType = c.optString("chat_type"),
                    linked = c.optBoolean("linked", false)
                )
            }
        )
    }

    fun telegramState(base: String, adminToken: String): TgBridgeState =
        parseTgState(request(base, "/api/telegram", adminToken))

    /** اكتشاف مجموعات البوت من تحديثاته قبل الربط. يعيد (اسم البوت، المجموعات، ملاحظة). */
    fun telegramDiscover(
        base: String, adminToken: String, tgToken: String
    ): Triple<String, List<TgSeenChat>, String> {
        val j = request(base, "/api/telegram/discover", adminToken, JSONObject().apply {
            put("tg_token", tgToken)
        })
        val chats = j.optJSONArray("chats") ?: JSONArray()
        return Triple(
            j.optJSONObject("bot")?.optString("username") ?: "",
            (0 until chats.length()).map {
                val c = chats.getJSONObject(it)
                TgSeenChat(
                    botRef = "",
                    botUsername = "",
                    telegramChatId = c.optString("telegram_chat_id"),
                    telegramTitle = c.optString("telegram_title"),
                    chatType = c.optString("chat_type"),
                    linked = false
                )
            },
            j.optString("note")
        )
    }

    /** ربط مجموعة تيليجرام بغرفة مستضافة؛ الخادم يضبط Webhook ويحفظ التوكن مشفرًا. */
    fun telegramLink(
        base: String, adminToken: String, tgToken: String,
        telegramChatId: String, telegramTitle: String, roomId: String
    ): TgBridgeState = parseTgState(
        request(base, "/api/telegram/link", adminToken, JSONObject().apply {
            put("tg_token", tgToken)
            put("telegram_chat_id", telegramChatId)
            put("telegram_title", telegramTitle)
            put("room_id", roomId)
        })
    )

    /** ربط مجموعة إضافية ببوت مربوط أصلًا دون إعادة إدخال توكنه. */
    fun telegramLinkExisting(
        base: String, adminToken: String, botRef: String,
        telegramChatId: String, telegramTitle: String, roomId: String
    ): TgBridgeState = parseTgState(
        request(base, "/api/telegram/link-existing", adminToken, JSONObject().apply {
            put("tg_bot_ref", botRef)
            put("telegram_chat_id", telegramChatId)
            put("telegram_title", telegramTitle)
            put("room_id", roomId)
        })
    )

    fun telegramTest(base: String, adminToken: String, linkId: String): TgBridgeState =
        parseTgState(
            request(base, "/api/telegram/links/${enc(linkId)}/test", adminToken, JSONObject())
        )

    fun telegramSetEnabled(
        base: String, adminToken: String, linkId: String, enabled: Boolean
    ): TgBridgeState = parseTgState(
        request(base, "/api/telegram/links/${enc(linkId)}/enable", adminToken, JSONObject().apply {
            put("enabled", enabled)
        })
    )

    fun telegramUnlink(base: String, adminToken: String, linkId: String): TgBridgeState =
        parseTgState(
            request(base, "/api/telegram/links/${enc(linkId)}", adminToken, method = "DELETE")
        )

    /** v3.34: إيقاف/إرجاع بوت جسر تيليجرام لحاله (محرك v3.48):
     *  الوارد يُحفظ held ويُرحَّل عند الإرجاع، والصادر لا يُرسل باسمه.
     *  يعيد (حالة تيليجرام كاملة، عدد المرحّل من المحفوظ، رسالة عربية). */
    fun telegramSetBotPaused(
        base: String, adminToken: String, botId: String, paused: Boolean
    ): Triple<TgBridgeState, Int, String> {
        val j = request(base, "/api/telegram/bots/${enc(botId)}/pause",
            adminToken, JSONObject().apply { put("paused", paused) })
        return Triple(parseTgState(j), j.optInt("drained_held", 0),
            j.optString("message_ar"))
    }

    /** v3.34: إيقاف/إرجاع كل بوتات جسر تيليجرام دفعة واحدة. */
    fun telegramSetAllBotsPaused(
        base: String, adminToken: String, paused: Boolean
    ): Triple<TgBridgeState, Int, Int> {
        val j = request(base, "/api/telegram/bots/pause-all",
            adminToken, JSONObject().apply { put("paused", paused) })
        return Triple(parseTgState(j), j.optInt("changed", 0),
            j.optInt("drained_held", 0))
    }
}

/** رابط جسر تيليجرام كما يعيده الخادم — بلا توكن بوت تيليجرام أبدًا. */
internal data class TgLink(
    val id: String,
    val botRef: String = "",
    val botUsername: String,
    val telegramChatId: String,
    val telegramTitle: String,
    val roomId: String,
    val roomName: String,
    val enabled: Boolean,
    val lastRelayAt: String,
    val lastError: String,
    val relayCount: Int
)

internal data class TgSeenChat(
    val botRef: String = "",
    val botUsername: String,
    val telegramChatId: String,
    val telegramTitle: String,
    val chatType: String,
    val linked: Boolean
)

internal data class TgBridgeState(
    val bots: List<TgBot> = emptyList(),
    val links: List<TgLink> = emptyList(),
    val seenChats: List<TgSeenChat> = emptyList()
)

/** بوت جسر تيليجرام كما يعيده المحرك (v3.34) — بلا توكن أبدًا. */
internal data class TgBot(
    val id: String,
    val username: String,
    val name: String = "",
    val paused: Boolean = false,
    val pausedAt: String = ""
)
