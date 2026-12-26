package com.abd.musehub

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// ---------- v3.22: اتصال حي بغرفة مستضافة ----------
// السبب الجذري قبل v3.22: المحرك يبث كل رسالة/تفاعل عبر WebSocket منذ زمن،
// لكن التطبيق لم يفتح أي اتصال حي أصلًا؛ كان يجلب عند فتح الغرفة وبعد
// أفعال عبد فقط، فلا تظهر ردود البوتات إلا بزر «تحديث الرسائل».
// الآن: WebSocket أثناء فتح الغرفة فقط (توفير بيانات وبطارية)، إعادة اتصال
// تلقائية بتراجع تدريجي، واستطلاع احتياطي قصير عند تعذر الاتصال الحي.

internal enum class LiveState { CONNECTING, LIVE, POLLING, PAUSED }

internal sealed class LiveEvent {
    data class NewMessage(val msg: HostedMsg) : LiveEvent()
    data class React(val messageId: String, val reactions: String, val actors: String) : LiveEvent()
    data class Edit(val messageId: String, val text: String, val edited: Long) : LiveEvent()
    data class Delete(val messageId: String) : LiveEvent()
    data class Pin(val pinnedId: String) : LiveEvent()
}

/** يحول رسالة JSON من المحرك (REST أو WebSocket) إلى HostedMsg. */
internal fun parseHostedMsg(m: JSONObject): HostedMsg = HostedMsg(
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
    deleted = m.optInt("deleted", 0) == 1 || m.optBoolean("deleted", false)
)

internal fun parseLiveEvent(raw: String): LiveEvent? = try {
    val j = JSONObject(raw)
    when (j.optString("type")) {
        "message" -> j.optJSONObject("message")
            ?.let { parseHostedMsg(it) }
            ?.takeIf { it.id.isNotBlank() }
            ?.let { LiveEvent.NewMessage(it) }
        "react" -> LiveEvent.React(
            j.optString("message_id"), j.optString("reactions"),
            j.optString("reaction_actors")
        )
        "edit" -> LiveEvent.Edit(
            j.optString("message_id"), j.optString("text"), j.optLong("edited", 0L)
        )
        "delete" -> LiveEvent.Delete(j.optString("message_id"))
        "pin" -> LiveEvent.Pin(j.optString("pinned_message_id"))
        else -> null // أحداث عابرة (كتابة/أزرار) لا تغير قائمة الرسائل
    }
} catch (e: Exception) { null }

internal class LiveRoomConnection(
    private val base: String,
    private val adminToken: String,
    private val roomId: String,
    private val onEvent: (LiveEvent) -> Unit,
    private val onState: (LiveState) -> Unit
) {
    @Volatile private var closed = false
    @Volatile private var socket: WebSocket? = null

    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // مقبس حي طويل العمر
        .build()

    /** يفتح الاتصال مرة واحدة؛ إعادة المحاولة يديرها المستدعي بتراجع تدريجي. */
    fun connect() {
        if (closed) return
        val httpBase = base.trim().trimEnd('/')
        val wsBase = when {
            httpBase.startsWith("https://") -> "wss://" + httpBase.removePrefix("https://")
            httpBase.startsWith("http://") -> "ws://" + httpBase.removePrefix("http://")
            else -> httpBase
        }
        val req = Request.Builder()
            .url("$wsBase/api/rooms/$roomId/ws")
            .apply {
                val clean = cleanApiKey(adminToken)
                if (clean.isNotBlank()) header("Authorization", "Bearer $clean")
            }
            .build()
        onState(LiveState.CONNECTING)
        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!closed) onState(LiveState.LIVE)
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (closed) return
                parseLiveEvent(text)?.let(onEvent)
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                try { webSocket.close(1000, null) } catch (e: Exception) { /* مغلق */ }
                if (!closed) onState(LiveState.POLLING)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!closed) onState(LiveState.POLLING)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!closed) onState(LiveState.POLLING)
            }
        })
    }

    fun close() {
        closed = true
        try { socket?.close(1000, "غادر عبد الغرفة") } catch (e: Exception) { /* مغلق */ }
        socket = null
        client.dispatcher.executorService.shutdown()
    }
}
