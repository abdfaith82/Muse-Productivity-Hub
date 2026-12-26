package com.abd.musehub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

// ---------- Bot API خاص بنا على الهاتف، بأسلوب تيليجرام دون تيليجرام ----------
// أي برنامج/وكيل (Termux مثلًا) يدخل كبوت بتوكنه الداخلي:
//   GET  /bot<token>/getMe
//   GET  /bot<token>/getUpdates?offset=N
//   POST /bot<token>/sendMessage {"chat_id":1001,"text":"...","reply_markup":{...}}
//   POST /bot<token>/answerCallbackQuery {"callback_query_id":"...","text":"..."}
// الربط localhost افتراضيًا؛ LAN خيار صريح مع تحذير.

internal object LocalApiState {
    @Volatile var running: Boolean = false
    @Volatile var address: String = ""
    @Volatile var lastError: String = ""
}

class BotApiService : Service() {
    @Volatile private var running = false
    private var serverSocket: ServerSocket? = null
    private var thread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "محرك البوتات المحلي", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopPi = PendingIntent.getService(
            this, 11,
            Intent(this, BotApiService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openPi = notifPendingIntent(this, NotifDest.screen("BOTS"))
        val data = Store.load(this)
        val port = data.settings.localApiPort
        val lan = data.settings.localApiLan
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("محرك بوتات عبد يعمل")
            .setContentText("Bot API محلي على المنفذ $port${if (lan) " (شبكة محلية LAN)" else " (localhost فقط)"}")
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "إيقاف", stopPi).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(43, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(43, notification)
        }
        if (!running) {
            running = true
            thread = Thread { serve(port, lan) }.apply { isDaemon = true; start() }
        }
        return START_STICKY
    }

    private fun serve(port: Int, lan: Boolean) {
        try {
            val bind = if (lan) null else InetAddress.getByName("127.0.0.1")
            val socket = if (bind == null) ServerSocket(port) else ServerSocket(port, 50, bind)
            serverSocket = socket
            LocalApiState.running = true
            LocalApiState.address = if (lan) "0.0.0.0:$port" else "127.0.0.1:$port"
            LocalApiState.lastError = ""
            while (running) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                Thread { handle(client) }.apply { isDaemon = true; start() }
            }
        } catch (e: Exception) {
            LocalApiState.lastError = "تعذر فتح المنفذ $port: ${e.message}. جرّب منفذًا آخر من شاشة المحرك."
        } finally {
            LocalApiState.running = false
            LocalApiState.address = ""
            running = false
            try { serverSocket?.close() } catch (e: Exception) { }
            stopSelf()
        }
    }

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 15000
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return respond(client, 400, errJson("طلب غير صالح"))
            val method = parts[0]
            val rawPath = parts[1]
            var contentLength = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) break
                if (line.lowercase().startsWith("content-length:")) {
                    contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            if (contentLength > 262144) return respond(client, 413, errJson("حجم الطلب أكبر من 256KB"))
            val bodyChars = CharArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val n = reader.read(bodyChars, read, contentLength - read)
                if (n < 0) break
                read += n
            }
            val bodyText = String(bodyChars, 0, read)
            val path = rawPath.substringBefore('?')
            val query = rawPath.substringAfter('?', "")
                .split('&').filter { it.contains('=') }
                .associate {
                    URLDecoder.decode(it.substringBefore('='), "UTF-8") to
                        URLDecoder.decode(it.substringAfter('='), "UTF-8")
                }
            route(client, method, path, query, bodyText)
        } catch (e: Exception) {
            try { respond(client, 500, errJson("خطأ داخلي: ${e.message}")) } catch (ignored: Exception) { }
        } finally {
            try { client.close() } catch (e: Exception) { }
        }
    }

    private fun errJson(description: String): JSONObject = JSONObject().apply {
        put("ok", false); put("description", description)
    }

    private fun okJson(result: Any): JSONObject = JSONObject().apply {
        put("ok", true); put("result", result)
    }

    private fun respond(client: Socket, code: Int, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $code OK\r\nContent-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        client.getOutputStream().apply {
            write(head.toByteArray(Charsets.UTF_8))
            write(bytes)
            flush()
        }
    }

    private fun route(client: Socket, method: String, path: String, query: Map<String, String>, bodyText: String) {
        if (path == "/health") {
            return respond(client, 200, okJson(JSONObject().apply {
                put("service", "abd-bot-engine"); put("version", "3.25"); put("local", true)
            }))
        }
        val match = Regex("^/bot([^/]+)/([A-Za-z]+)$").matchEntire(path)
            ?: return respond(client, 404, errJson("مسار غير معروف. الصيغة: /bot<token>/getMe"))
        val token = URLDecoder.decode(match.groupValues[1], "UTF-8")
        val apiMethod = match.groupValues[2]
        var data = Store.load(this)
        val bot = data.bots.firstOrNull { it.enabled && it.tokenHash.isNotBlank() && it.tokenHash == sha256Raw(token) }
            ?: return respond(client, 401, errJson("توكن البوت غير صحيح أو البوت معطّل"))
        // v3.34: موقوف مؤقتاً — getUpdates فارغ بلا تقدم مؤشر، والإرسال
        // 423، وgetMe يصرّح بالحالة. التوكن والغرف محفوظة للإرجاع.
        if (bot.paused && apiMethod != "getMe") {
            return if (apiMethod == "getUpdates") {
                respond(client, 200, okJson(JSONArray()))
            } else {
                respond(client, 423, errJson("البوت موقوف مؤقتاً من عبد"))
            }
        }
        val body = try {
            if (bodyText.isBlank()) JSONObject() else JSONObject(bodyText)
        } catch (e: Exception) {
            return respond(client, 400, errJson("جسم الطلب ليس JSON صالحًا"))
        }
        when (apiMethod) {
            "getMe" -> respond(client, 200, okJson(JSONObject().apply {
                put("id", bot.id); put("is_bot", true)
                put("first_name", bot.name); put("username", bot.username)
                put("role", bot.role); put("kind", bot.kind)
                put("paused", bot.paused)
            }))
            "getUpdates" -> {
                val offset = query["offset"]?.toLongOrNull()
                    ?: body.optLong("offset", bot.updateOffset)
                // تأكيد الاستلام بأسلوب تيليجرام: offset أعلى يؤكد ما قبله
                if (offset > bot.updateOffset) {
                    data = data.copy(bots = data.bots.map {
                        if (it.id == bot.id) it.copy(updateOffset = offset) else it
                    })
                    Store.save(this, data)
                }
                val updates = data.botUpdates
                    .filter { it.botId == bot.id && it.updateId >= offset }
                    .take(100)
                val arr = JSONArray()
                updates.forEach { u ->
                    val room = data.chatRoomById(u.roomId)
                    arr.put(JSONObject().apply {
                        put("update_id", u.updateId)
                        if (u.kind == "callback_query") {
                            put("callback_query", JSONObject().apply {
                                put("id", u.updateId.toString())
                                put("from", JSONObject().apply { put("username", u.fromName) })
                                put("data", u.callbackData)
                                put("message", JSONObject().apply {
                                    put("message_id", u.messageId)
                                    put("chat", JSONObject().apply {
                                        put("id", room?.chatId ?: 0); put("title", room?.name ?: "")
                                    })
                                    put("text", u.text)
                                })
                            })
                        } else {
                            put("message", JSONObject().apply {
                                put("message_id", u.messageId)
                                put("date", u.createdAt / 1000)
                                put("chat", JSONObject().apply {
                                    put("id", room?.chatId ?: 0); put("title", room?.name ?: "")
                                    put("type", "group")
                                })
                                put("from", JSONObject().apply { put("username", u.fromName) })
                                put("text", u.text)
                            })
                        }
                    })
                }
                respond(client, 200, okJson(arr))
            }
            "sendMessage" -> {
                if (method != "POST") return respond(client, 405, errJson("استخدم POST"))
                val chatId = body.optLong("chat_id", 0L)
                val roomIdText = body.optString("room_id")
                val room = data.chatRooms.firstOrNull { it.chatId == chatId || it.id == roomIdText }
                    ?: return respond(client, 404, errJson("الغرفة غير موجودة: chat_id=$chatId"))
                if (bot.id !in room.memberBotIds) {
                    return respond(client, 403, errJson("هذا البوت ليس عضوًا في الغرفة «${room.name}»"))
                }
                val text = body.optString("text")
                if (text.isBlank()) return respond(client, 400, errJson("text فارغ"))
                val buttons = mutableListOf<ChatButton>()
                val keyboard = body.optJSONObject("reply_markup")?.optJSONArray("inline_keyboard")
                if (keyboard != null) {
                    for (i in 0 until keyboard.length()) {
                        val row = keyboard.optJSONArray(i) ?: continue
                        for (j in 0 until row.length()) {
                            val btn = row.optJSONObject(j) ?: continue
                            buttons += ChatButton(
                                btn.optString("text", "زر"),
                                btn.optString("callback_data", btn.optString("text", "زر"))
                            )
                        }
                    }
                }
                val (d2, msg) = data.postChatMessage(room, bot, text.take(8000), buttons = buttons)
                Store.save(this, d2)
                // v3.35: رسالة بوت خارجي في غرفة محلية — الإشعار يفتحها بعينها
                if (d2.settings.localAlerts) {
                    notifyMessage(
                        this, NotifDest.local(room.id, msg.id, room.name),
                        "💬 ${room.name} — ${bot.name}", text.trim().take(160),
                        muted = room.muted, archived = room.archived
                    )
                }
                respond(client, 200, okJson(JSONObject().apply {
                    put("message_id", msg.id)
                    put("chat", JSONObject().apply { put("id", room.chatId); put("title", room.name) })
                    put("text", msg.text)
                }))
                // رد البوت الخارجي قد ينادي نماذج أخرى في الغرفة
                Thread { EngineRunner.runRoom(this, room.id, msg.id) }.apply { isDaemon = true; start() }
            }
            "sendPhoto", "sendVideo", "sendAudio", "sendVoice", "sendDocument" -> {
                // v3.21 محليًا: رابط https مباشر + caption؛ الرفع وfile_id في المحرك المستضاف.
                if (method != "POST") return respond(client, 405, errJson("استخدم POST"))
                val field = when (apiMethod) {
                    "sendPhoto" -> "photo"; "sendVideo" -> "video"
                    "sendAudio" -> "audio"; "sendVoice" -> "voice"; else -> "document"
                }
                val chatId = body.optLong("chat_id", 0L)
                val roomIdText = body.optString("room_id")
                val room = data.chatRooms.firstOrNull { it.chatId == chatId || it.id == roomIdText }
                    ?: return respond(client, 404, errJson("الغرفة غير موجودة: chat_id=$chatId"))
                if (bot.id !in room.memberBotIds) {
                    return respond(client, 403, errJson("هذا البوت ليس عضوًا في الغرفة «${room.name}»"))
                }
                val link = body.optString(field).ifBlank { body.optString("url") }.trim()
                if (!link.startsWith("https://")) {
                    return respond(client, 400, errJson("$field مطلوب رابط https مباشر محليًا؛ الرفع وfile_id عبر المحرك المستضاف"))
                }
                val caption = body.optString("caption").take(4000)
                val text = (if (caption.isNotBlank()) caption + "\n" else "") + link
                val (d2, msg) = data.postChatMessage(room, bot, text.take(8000))
                Store.save(this, d2)
                if (d2.settings.localAlerts) {
                    notifyMessage(
                        this, NotifDest.local(room.id, msg.id, room.name),
                        "💬 ${room.name} — ${bot.name}", text.trim().take(160),
                        muted = room.muted, archived = room.archived
                    )
                }
                respond(client, 200, okJson(JSONObject().apply {
                    put("message_id", msg.id)
                    put("chat", JSONObject().apply { put("id", room.chatId); put("title", room.name) })
                    put("caption", caption)
                    put(field, JSONObject().apply { put("file_url", link) })
                }))
                Thread { EngineRunner.runRoom(this, room.id, msg.id) }.apply { isDaemon = true; start() }
            }
            "answerCallbackQuery" -> {
                val id = body.optString("callback_query_id")
                val text = body.optString("text")
                if (text.isNotBlank() && data.settings.localAlerts) {
                    notifyLocal(this, 2002, bot.name, text, dest = NotifDest.bot(bot.id, bot.name))
                }
                respond(client, 200, okJson(true))
            }
            else -> respond(client, 404, errJson("طريقة غير مدعومة: $apiMethod. المدعوم: getMe/getUpdates/sendMessage/sendPhoto/sendVideo/sendAudio/sendVoice/sendDocument/answerCallbackQuery"))
        }
    }

    override fun onDestroy() {
        running = false
        LocalApiState.running = false
        try { serverSocket?.close() } catch (e: Exception) { }
        thread?.interrupt()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.abd.musehub.STOP_BOT_API"
        private const val CHANNEL = "musehub-bot-engine"

        fun start(ctx: Context) {
            val intent = Intent(ctx, BotApiService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent)
            else ctx.startService(intent)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, BotApiService::class.java))
        }
    }
}
