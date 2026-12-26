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
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// ---------- جسر تيليجرام الرسمي (Bot API) ----------
// التوكن لبوت عبد نفسه، يُدخل داخل التطبيق فقط، ويُحفظ مشفرًا بـ AndroidKeyStore.
// لا يدخل النسخ الاحتياطي ولا السجلات. البوت غرفة تحكم وناقل، لا يرسل داخل Muse.

internal object SecureStore {
    private const val PREFS = "telegram-secure"
    private const val ALIAS = "musehub-telegram-key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val parts = stored.split(":", limit = 2)
        if (parts.size != 2) return ""
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    // أسرار عامة مشفرة: مفاتيح API البوتات، سر Webhook، توكن المحرك المستضاف
    fun saveSecret(ctx: Context, name: String, value: String) {
        if (value.isBlank()) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("secret:$name").apply()
        } else {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("secret:$name", encrypt(value.trim())).apply()
        }
    }

    fun secret(ctx: Context, name: String): String = try {
        val stored = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("secret:$name", "") ?: ""
        if (stored.isBlank()) "" else decrypt(stored)
    } catch (e: Exception) {
        ""
    }

    fun hasSecret(ctx: Context, name: String): Boolean = secret(ctx, name).isNotBlank()

    fun saveToken(ctx: Context, token: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("token", encrypt(token.trim())).apply()
    }

    fun token(ctx: Context): String = try {
        val stored = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("token", "") ?: ""
        if (stored.isBlank()) "" else decrypt(stored)
    } catch (e: Exception) {
        ""
    }

    fun hasToken(ctx: Context): Boolean = token(ctx).isNotBlank()

    fun clearToken(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("token").remove("chatId").remove("offset").apply()
    }

    fun chatId(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("chatId", 0L)

    fun saveChatId(ctx: Context, id: Long) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("chatId", id).apply()
    }

    fun offset(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("offset", 0L)

    fun saveOffset(ctx: Context, value: Long) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("offset", value).apply()
    }

    fun serviceWanted(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("serviceWanted", false)

    fun setServiceWanted(ctx: Context, wanted: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("serviceWanted", wanted).apply()
    }
}

internal data class TgUpdate(
    val updateId: Long,
    val chatId: Long = 0L,
    val text: String = "",
    val callbackId: String = "",
    val callbackData: String = ""
)

internal object TelegramApi {
    private fun call(token: String, method: String, body: JSONObject?, timeoutSec: Int = 35): JSONObject {
        val url = URL("https://api.telegram.org/bot$token/$method")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = timeoutSec * 1000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { out ->
                out.write((body ?: JSONObject()).toString().toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
            val json = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
            if (!json.optBoolean("ok", false)) {
                val desc = json.optString("description", "HTTP $code")
                throw IllegalStateException(friendlyError(code, desc))
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

    private fun friendlyError(code: Int, desc: String): String = when {
        code == 401 || desc.contains("Unauthorized", true) ->
            "التوكن غير صحيح أو أُلغي. انسخه من BotFather كما هو والصقه داخل التطبيق فقط."
        code == 409 || desc.contains("webhook", true) ->
            "يوجد Webhook مفعّل على هذا البوت يمنع getUpdates. أوقفه أو استخدم بوتًا جديدًا من BotFather."
        code == 400 && desc.contains("chat not found", true) ->
            "المحادثة غير معروفة بعد. افتح بوتك في تيليجرام وأرسل /start ثم اضغط «اكتشاف المحادثة»."
        else -> "تيليجرام رفض الطلب ($code): $desc"
    }

    fun getMe(token: String): String {
        val r = call(token, "getMe", null).optJSONObject("result") ?: JSONObject()
        val username = r.optString("username")
        val name = r.optString("first_name")
        return if (username.isNotBlank()) "@$username ($name)" else name.ifBlank { "بوت" }
    }

    fun getUpdates(token: String, offset: Long, timeoutSec: Int): List<TgUpdate> {
        val body = JSONObject().apply {
            put("offset", offset)
            put("timeout", timeoutSec)
            put("allowed_updates", JSONArray(listOf("message", "callback_query")))
        }
        val arr = call(token, "getUpdates", body, timeoutSec + 15).optJSONArray("result") ?: JSONArray()
        val out = mutableListOf<TgUpdate>()
        for (i in 0 until arr.length()) {
            val u = arr.getJSONObject(i)
            val msg = u.optJSONObject("message")
            val cb = u.optJSONObject("callback_query")
            out += TgUpdate(
                updateId = u.optLong("update_id"),
                chatId = msg?.optJSONObject("chat")?.optLong("id")
                    ?: cb?.optJSONObject("message")?.optJSONObject("chat")?.optLong("id") ?: 0L,
                text = msg?.optString("text") ?: "",
                callbackId = cb?.optString("id") ?: "",
                callbackData = cb?.optString("data") ?: ""
            )
        }
        return out
    }

    fun sendMessage(token: String, chatId: Long, text: String, withButtons: Boolean = true) {
        // حد تيليجرام 4096 حرفًا للرسالة
        val chunks = text.chunked(3900).ifEmpty { listOf("—") }
        chunks.forEachIndexed { idx, chunk ->
            val body = JSONObject().apply {
                put("chat_id", chatId)
                put("text", chunk)
                if (withButtons && idx == chunks.lastIndex) {
                    put("reply_markup", JSONObject().apply {
                        put("inline_keyboard", JSONArray().apply {
                            put(JSONArray().apply {
                                put(JSONObject().apply { put("text", "▶ التالي"); put("callback_data", "next") })
                                put(JSONObject().apply { put("text", "📊 الحالة"); put("callback_data", "status") })
                            })
                            put(JSONArray().apply {
                                put(JSONObject().apply { put("text", "✅ اعتماد التالي"); put("callback_data", "ack") })
                                put(JSONObject().apply { put("text", "⏭ تخطي"); put("callback_data", "skip") })
                            })
                        })
                    })
                }
            }
            call(token, "sendMessage", body)
        }
    }

    fun answerCallback(token: String, callbackId: String, text: String) {
        try {
            call(token, "answerCallbackQuery", JSONObject().apply {
                put("callback_query_id", callbackId)
                put("text", text.take(180))
            })
        } catch (e: Exception) {
            // استعلام قديم — لا نوقف المعالجة بسببه
        }
    }
}

/** يعالج تحديثات تيليجرام: أوامر نصية وأزرار، ويعيد عدد ما عولج. يعمل على خيط خلفي. */
internal fun processTelegramUpdates(ctx: Context, updates: List<TgUpdate>): Int {
    val token = SecureStore.token(ctx)
    if (token.isBlank()) return 0
    var processed = 0
    var maxId = SecureStore.offset(ctx)
    for (u in updates) {
        if (u.updateId >= maxId) maxId = u.updateId + 1
        // أمان: لا ننفّذ إلا من محادثة عبد المكتشفة
        val knownChat = SecureStore.chatId(ctx)
        if (knownChat != 0L && u.chatId != 0L && u.chatId != knownChat) continue
        var data = Store.load(ctx).syncQueueToMessages()
        when {
            u.callbackData.isNotBlank() -> {
                val reply = when (u.callbackData) {
                    "next" -> data.nextText()
                    "status" -> data.statusText()
                    "ack" -> {
                        val m = data.nextRelayMessage()
                        if (m == null) "لا خطوة معلقة للاعتماد."
                        else if (m.status == "waiting") "هذه الخطوة بانتظار نتيجة من ${data.accountName(m.toAccountId)} — التقط النتيجة في التطبيق أولًا."
                        else {
                            data = data.setMessageStatus(m.id, "waiting")
                            "اعتُمدت: ${m.kind} إلى ${data.accountName(m.toAccountId)} أصبحت «بانتظار نتيجة». الصق الحزمة في الحساب وأرسلها بنفسك — أنا لا أرسل داخل Muse."
                        }
                    }
                    "skip" -> {
                        val m = data.nextRelayMessage()
                        if (m == null) "لا خطوة معلقة للتخطي."
                        else {
                            data = data.setMessageStatus(m.id, "skipped")
                            "تُخطيت خطوة ${m.kind} إلى ${data.accountName(m.toAccountId)}.\n${data.nextText()}"
                        }
                    }
                    else -> "زر غير معروف."
                }
                data = data.botSay("زر تيليجرام: ${u.callbackData}", reply)
                Store.save(ctx, data)
                TelegramApi.answerCallback(token, u.callbackId, "تم")
                if (u.chatId != 0L) TelegramApi.sendMessage(token, u.chatId, reply)
                processed++
            }
            u.text.isNotBlank() -> {
                if (knownChat == 0L && u.chatId != 0L) SecureStore.saveChatId(ctx, u.chatId)
                val cmd = if (u.text.trim().startsWith("/start")) "/help" else u.text
                val (newData, reply) = data.botCommand(cmd)
                // v3.35: إشعار جسر تيليجرام يحمل محادثته، فالكبسة تفتح شاشة الجسر
                if (data.settings.localAlerts) {
                    notifyMessage(
                        ctx, NotifDest.telegram(u.chatId.toString(), "جسر تيليجرام"),
                        "✈️ جسر تيليجرام", reply.take(160)
                    )
                }
                Store.save(ctx, newData.botSay("تيليجرام: ${u.text}", reply))
                if (u.chatId != 0L) TelegramApi.sendMessage(token, u.chatId, reply)
                processed++
            }
        }
    }
    SecureStore.saveOffset(ctx, maxId)
    return processed
}

/** تنبيه محلي بوجهة (v3.35): الكبسة تفتح المحادثة/الشاشة ذات الصلة،
 *  لا واجهة التطبيق. بلا وجهة صريحة يفتح صندوق الوارد. */
internal fun notifyLocal(
    ctx: Context, id: Int, title: String, text: String,
    dest: NotifDest = NotifDest.inbox()
) {
    try {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "musehub-alerts"
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "تنبيهات المنظومة", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val pi = notifPendingIntent(ctx, dest)
        val n = Notification.Builder(ctx, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(id, n)
    } catch (e: Exception) {
        // إذن إشعارات مرفوض — لا نعطّل العمل
    }
}

/** خدمة أمامية اختيارية: polling تيليجرام أثناء إغلاق الواجهة، بإشعار ثابت وزر إيقاف. */
class TelegramService : Service() {
    @Volatile private var running = false
    private var thread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            SecureStore.setServiceWanted(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "جسر تيليجرام", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopIntent = Intent(this, TelegramService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(
            this, 7, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openPi = notifPendingIntent(this, NotifDest.telegram())
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("جسر تيليجرام يعمل")
            .setContentText("يستقبل أوامر بوتك ويحوّلها إلى مهام ورسائل تراسل. اضغط للإيقاف من التطبيق.")
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "إيقاف", stopPi).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(42, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(42, notification)
        }
        if (!running) {
            running = true
            thread = Thread {
                while (running) {
                    try {
                        val token = SecureStore.token(this)
                        if (token.isBlank()) break
                        val updates = TelegramApi.getUpdates(token, SecureStore.offset(this), 25)
                        if (updates.isNotEmpty()) processTelegramUpdates(this, updates)
                    } catch (e: Exception) {
                        try { Thread.sleep(8000) } catch (ie: InterruptedException) { break }
                    }
                }
            }.apply { isDaemon = true; start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        thread?.interrupt()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.abd.musehub.STOP_TELEGRAM"
        private const val CHANNEL = "musehub-telegram"

        fun start(ctx: Context) {
            SecureStore.setServiceWanted(ctx, true)
            val intent = Intent(ctx, TelegramService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent)
            else ctx.startService(intent)
        }

        fun stop(ctx: Context) {
            SecureStore.setServiceWanted(ctx, false)
            ctx.stopService(Intent(ctx, TelegramService::class.java))
        }
    }
}
