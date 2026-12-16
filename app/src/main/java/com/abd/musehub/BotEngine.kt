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

internal fun generateBotToken(): String {
    val bytes = ByteArray(24)
    SecureRandom().nextBytes(bytes)
    return "abd_" + bytes.joinToString("") { "%02x".format(it) }
}

internal fun AppData.botById(id: String): BotDef? = bots.firstOrNull { it.id == id }
internal fun AppData.chatRoomById(id: String): ChatRoomDef? = chatRooms.firstOrNull { it.id == id }

internal fun AppData.mentionedBots(room: ChatRoomDef, text: String): List<BotDef> {
    val lower = text.lowercase()
    return room.memberBotIds.mapNotNull { botById(it) }
        .filter { it.enabled && lower.contains("@" + it.username.lowercase()) }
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
    system: Boolean = false
): Pair<AppData, ChatMsg> {
    val msg = ChatMsg(
        id = newId(), roomId = room.id,
        fromBotId = if (system) "system" else (fromBot?.id ?: ""),
        fromName = if (system) "المحرك" else (fromBot?.name ?: "عبد"),
        text = text, replyToId = replyToId, threadId = threadId, buttons = buttons,
        runId = runId, tokens = tokens, latencyMs = latencyMs, error = error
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
    val msgs = data.chatMsgs.filter { it.roomId == room.id }.takeLast(limit)
    if (msgs.isEmpty()) return "(لا رسائل بعد)"
    return msgs.joinToString("\n\n") { m ->
        val bot = data.botById(m.fromBotId)
        val who = if (bot != null) "@${bot.username} (${bot.name}، ${bot.role})" else m.fromName
        "$who: ${m.text}"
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
""".trim()
}

// ---------- عملاء المزودين الرسميين ----------

internal data class ProviderReply(val text: String, val tokens: Int, val latencyMs: Long)

internal fun httpPostJson(urlStr: String, headers: Map<String, String>, body: JSONObject, timeoutSec: Int = 90): Pair<Int, String> {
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
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText()?.take(200000) ?: ""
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
        429 -> "تجاوزت حد المزود أو نفدت الحصة (429). انتظر أو بدّل النموذج/المفتاح. $snippet"
        else -> "المزود رد بخطأ $code: $snippet"
    }
}

internal object ProviderClient {
    fun call(ctx: Context, bot: BotDef, system: String, transcript: String): ProviderReply {
        val key = SecureStore.secret(ctx, "botkey:${bot.id}")
        if (key.isBlank()) throw IllegalStateException("لا مفتاح API محفوظ لهذا البوت. افتح إعداد البوت والصق المفتاح داخل التطبيق فقط.")
        if (bot.model.isBlank()) throw IllegalStateException("اسم النموذج فارغ في إعداد البوت.")
        val started = System.currentTimeMillis()
        val prompt = "محضر الغرفة حتى الآن:\n\n$transcript\n\nرد الآن بصفتك @${bot.username}."
        val (text, tokens) = when (bot.provider) {
            "gemini" -> callGemini(bot, key, system, prompt)
            "anthropic" -> callAnthropic(bot, key, system, prompt)
            else -> callOpenAiCompatible(bot, key, system, prompt)
        }
        if (text.isBlank()) throw IllegalStateException("المزود رد دون نص. جرّب نموذجًا آخر أو أعد المحاولة.")
        val used = if (tokens > 0) tokens else ((system.length + prompt.length + text.length) / 3).coerceAtLeast(1)
        return ProviderReply(text.trim(), used, System.currentTimeMillis() - started)
    }

    private fun callOpenAiCompatible(bot: BotDef, key: String, system: String, prompt: String): Pair<String, Int> {
        val base = bot.baseUrl.trim().trimEnd('/')
        if (base.isBlank()) throw IllegalStateException("قاعدة URL فارغة في إعداد البوت.")
        fun attempt(useCompletionTokens: Boolean): Pair<Int, String> {
            val body = JSONObject().apply {
                put("model", bot.model)
                put("temperature", bot.temperature)
                if (useCompletionTokens) put("max_completion_tokens", bot.maxTokens)
                else put("max_tokens", bot.maxTokens)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply { put("role", "system"); put("content", system) })
                    put(JSONObject().apply { put("role", "user"); put("content", prompt) })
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
        val j = JSONObject(text)
        val choice = j.optJSONArray("choices")?.optJSONObject(0)
        val message = choice?.optJSONObject("message")
        val content = message?.opt("content")
        val reply = when (content) {
            is String -> content
            is JSONArray -> (0 until content.length()).joinToString("") {
                content.optJSONObject(it)?.optString("text") ?: ""
            }
            else -> ""
        }
        val tokens = j.optJSONObject("usage")?.optInt("total_tokens", 0) ?: 0
        return reply to tokens
    }

    private fun callGemini(bot: BotDef, key: String, system: String, prompt: String): Pair<String, Int> {
        val base = bot.baseUrl.trim().trimEnd('/').ifBlank { "https://generativelanguage.googleapis.com/v1beta" }
        val body = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().apply { put("text", system) }))
            })
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().apply { put("text", prompt) }))
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", bot.temperature)
                put("maxOutputTokens", bot.maxTokens)
            })
        }
        val (code, text) = httpPostJson(
            "$base/models/${bot.model}:generateContent",
            mapOf("x-goog-api-key" to key), body
        )
        if (code !in 200..299) throw IllegalStateException(friendlyProviderError(code, text))
        val j = JSONObject(text)
        val parts = j.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts")
        val reply = if (parts == null) "" else (0 until parts.length()).joinToString("") {
            parts.optJSONObject(it)?.optString("text") ?: ""
        }
        val tokens = j.optJSONObject("usageMetadata")?.optInt("totalTokenCount", 0) ?: 0
        return reply to tokens
    }

    private fun callAnthropic(bot: BotDef, key: String, system: String, prompt: String): Pair<String, Int> {
        val base = bot.baseUrl.trim().trimEnd('/').ifBlank { "https://api.anthropic.com/v1" }
        val body = JSONObject().apply {
            put("model", bot.model)
            put("max_tokens", bot.maxTokens)
            put("temperature", bot.temperature)
            put("system", system)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user"); put("content", prompt)
            }))
        }
        val (code, text) = httpPostJson(
            "$base/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body
        )
        if (code !in 200..299) throw IllegalStateException(friendlyProviderError(code, text))
        val j = JSONObject(text)
        val content = j.optJSONArray("content")
        val reply = if (content == null) "" else (0 until content.length()).joinToString("") {
            val block = content.optJSONObject(it)
            if (block?.optString("type") == "text") block.optString("text") else ""
        }
        val usage = j.optJSONObject("usage")
        val tokens = (usage?.optInt("input_tokens", 0) ?: 0) + (usage?.optInt("output_tokens", 0) ?: 0)
        return reply to tokens
    }
}

internal object WebhookClient {
    fun call(ctx: Context, bot: BotDef, room: ChatRoomDef, trigger: ChatMsg, transcript: String): ProviderReply {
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
        bot.enabled && bot.autoReply && bot.kind in listOf("api", "webhook", "local")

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

        // بوتات Muse المناداة: تنبيه وانتظار يدوي، لا إرسال تلقائي داخل جلستها
        val museMentioned = data.mentionedBots(room, trigger.text).filter { it.kind == "muse" && it.enabled }
        museMentioned.forEach { muse ->
            val (d2, _) = data.postChatMessage(
                room, null,
                "📩 @${muse.username} وصلتك رسالة في الغرفة. افتح جلستك من زر البوت، انسخ الرسالة وأرسلها بنفسك، ثم التقط الرد ليُنشر هنا باسمك.",
                replyToId = trigger.id, runId = runId, system = true
            )
            data = d2
            if (data.settings.localAlerts) {
                notifyLocal(ctx, 2001, "رسالة تنتظر ${muse.name}", "غرفة «${room.name}»: افتح جلسة Muse والْتقط الرد.")
            }
        }
        if (museMentioned.isNotEmpty()) data = save(ctx, data)

        var turns = 0
        var usedTokens = 0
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
            val typingKey = "${bot.id}|$roomId|${System.currentTimeMillis() + 120000}"
            data = save(ctx, fresh.copy(typingBots = fresh.typingBots.filter {
                (it.substringAfterLast('|').toLongOrNull() ?: 0L) > System.currentTimeMillis()
            } + typingKey))
            val transcript = roomTranscript(data, freshRoom)
            val reply: ProviderReply = try {
                when (freshBot.kind) {
                    "webhook" -> WebhookClient.call(ctx, freshBot, freshRoom, trig, transcript)
                    "local" -> ProviderReply(localBotReply(freshBot, trig, data, freshRoom), 0, 5L)
                    else -> ProviderClient.call(ctx, freshBot, botSystemPrompt(freshBot, freshRoom, data), transcript)
                }
            } catch (e: Exception) {
                val cur = Store.load(ctx)
                val failedBots = cur.bots.map {
                    if (it.id == bot.id) it.copy(
                        errorCount = it.errorCount + 1,
                        lastError = e.message ?: "خطأ غير معروف"
                    ) else it
                }
                val (d2, _) = cur.copy(bots = failedBots, typingBots = cur.typingBots.filter { !it.startsWith(bot.id + "|") })
                    .postChatMessage(
                        freshRoom, freshBot, "⚠️ تعذر ردي: ${e.message}",
                        replyToId = trig.id, runId = runId, error = e.message ?: ""
                    )
                data = save(ctx, d2.logEngine("خطأ بوت @${bot.username} في «${room.name}»: ${e.message}", isError = true))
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
            data = save(ctx, d2)
            turns++
            usedTokens += reply.tokens
            // سلسلة المنشن: رد البوت قد ينادي بوتًا آخر
            if (room.mode == "منشن فقط" || room.mode == "خط إنتاج") {
                data.mentionedBots(curRoom, reply.text)
                    .filter { isAuto(it) && it.id != bot.id && canTrigger(freshBot, it) }
                    .forEach { queue.add(it to posted) }
                data.mentionedBots(curRoom, reply.text)
                    .filter { it.kind == "muse" && it.enabled }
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
internal data class HostedUpdate(val updateId: Long, val roomId: String, val fromName: String, val text: String)

internal object HostedClient {
    private fun request(base: String, path: String, adminToken: String, body: JSONObject? = null): JSONObject {
        val url = base.trim().trimEnd('/') + path
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = if (body == null) "GET" else "POST"
            connectTimeout = 20000
            readTimeout = 30000
            if (adminToken.isNotBlank()) setRequestProperty("Authorization", "Bearer $adminToken")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.readText()?.take(200000) ?: ""
            val json = try { JSONObject(text) } catch (e: Exception) { JSONObject().put("raw", text) }
            if (code !in 200..299) {
                throw IllegalStateException(
                    when (code) {
                        401, 403 -> "توكن الإدارة مرفوض ($code). تحقق منه داخل شاشة المحرك المستضاف."
                        404 -> "المسار غير موجود (404). تحقق من رابط المحرك وأنه نُشر بنجاح."
                        else -> "المحرك المستضاف رد بخطأ $code: ${json.optString("error", text.take(200))}"
                    }
                )
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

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

    fun botUpdates(base: String, botToken: String, offset: Long): List<HostedUpdate> {
        val arr = request(base, "/bot$botToken/getUpdates?offset=$offset", "")
            .optJSONArray("result") ?: JSONArray()
        return (0 until arr.length()).mapNotNull {
            val u = arr.getJSONObject(it)
            val m = u.optJSONObject("message") ?: return@mapNotNull null
            HostedUpdate(
                updateId = u.optLong("update_id"),
                roomId = m.optJSONObject("chat")?.optString("id") ?: "",
                fromName = m.optJSONObject("from")?.optString("username") ?: "?",
                text = m.optString("text")
            )
        }
    }

    fun botSend(base: String, botToken: String, roomId: String, text: String) {
        request(base, "/bot$botToken/sendMessage", "", JSONObject().apply {
            put("room_id", roomId); put("text", text)
        })
    }

    fun messages(base: String, adminToken: String, roomId: String): List<String> {
        val arr = request(base, "/api/rooms/$roomId/messages", adminToken)
            .optJSONArray("messages") ?: JSONArray()
        return (0 until arr.length()).map {
            val m = arr.getJSONObject(it)
            "${m.optString("from_name", m.optString("fromName", "?"))}: ${m.optString("text")}"
        }
    }

    fun send(base: String, adminToken: String, roomId: String, text: String): String {
        request(base, "/api/rooms/$roomId/messages", adminToken, JSONObject().apply {
            put("text", text); put("from_name", "عبد")
        })
        return "أُرسلت إلى الغرفة المستضافة ✅"
    }
}
