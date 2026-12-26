package com.abd.musehub

// v3.17: عمل في الخلفية — خدمة أمامية بإشعار عربي ثابت تبقي جسر النماذج
// واستطلاع الغرف المستضافة وردود بوتات API عاملة عند إغلاق الشاشة أو
// تصغير التطبيق، مع إشعارات رسائل جديدة وعدم إزعاج ونسخ احتياطي مجدول
// وملخص يومي. الحد الصادق: أندرويد قد يوقف الخدمة عند قتل التطبيق قسرًا
// أو توفير بطارية صارم، وحسابات Muse على الويب تبقى يدوية دائمًا.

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val BG_CHANNEL = "hub-background"
internal const val MSG_CHANNEL = "hub-messages"

/** هل نحن داخل ساعات عدم الإزعاج؟ يدعم عبور منتصف الليل. */
internal fun inDnd(settings: Settings): Boolean {
    if (!settings.dndEnabled) return false
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val start = settings.dndStartHour.coerceIn(0, 23)
    val end = settings.dndEndHour.coerceIn(0, 23)
    return if (start <= end) hour in start until end else hour >= start || hour < end
}

internal fun ensureChannels(ctx: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    nm.createNotificationChannel(
        NotificationChannel(BG_CHANNEL, "عمل المنظومة في الخلفية", NotificationManager.IMPORTANCE_LOW)
    )
    nm.createNotificationChannel(
        NotificationChannel(MSG_CHANNEL, "رسائل الغرف الجديدة", NotificationManager.IMPORTANCE_DEFAULT)
    )
}

/** إشعار حالة يحترم عدم الإزعاج، وكبسته تفتح وجهته ذات الصلة
 *  (v3.35: قبلها كان يفتح واجهة التطبيق دائمًا بلا أي وجهة).
 *  إشعارات رسائل المحادثات تمرّ بـ notifyMessage في NotifNav.kt. */
internal fun notifyUser(
    ctx: Context, title: String, text: String,
    urgent: Boolean = false, dest: NotifDest = NotifDest.inbox()
) {
    if (dest.isConversation) notifyMessage(ctx, dest, title, text, urgent = urgent)
    else notifyStatus(ctx, dest, title, text, urgent)
}

/** ملخص يومي من بيانات الهاتف المحلية فقط. */
internal fun dailySummaryText(data: AppData): String {
    val today = todayStr()
    val startOfDay = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val msgsToday = data.chatMsgs.count { it.createdAt >= startOfDay }
    val botMsgs = data.chatMsgs.count { it.createdAt >= startOfDay && it.fromBotId.isNotBlank() }
    val tasksToday = data.tasks.count { it.due == today && it.status != "منجزة" }
    val overdue = data.tasks.count { it.due.isNotEmpty() && it.due < today && it.status != "منجزة" }
    val unread = data.chatRooms.sumOf { room ->
        data.chatMsgs.count { it.roomId == room.id && it.fromBotId.isNotBlank() && it.createdAt > room.lastReadAt }
    }
    val errors = data.bots.count { it.lastError.isNotBlank() }
    return "رسائل اليوم $msgsToday (من البوتات $botMsgs) • غير مقروءة $unread • " +
        "مهام اليوم $tasksToday • متأخرة $overdue • بوتات بأخطاء $errors"
}

/** محرك الجسر الخلفي: نفس منطق جسر النماذج لكنه يعيش خارج الواجهة،
 *  فيستمر عند تصغير التطبيق أو إغلاق الشاشة ما دامت الخدمة حية. */
internal object BridgeEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile var running: Boolean = false
        private set
    var busy by mutableStateOf<String?>(null)
    var brokenLinks by mutableStateOf<Set<String>>(emptySet())
    // v3.26: كاش بوتات مستضافة وتراجع عند استنفاد الحصة حتى لا يحرق
    // الجسر حصة قراءة الصفوف باستطلاع كل 4 ثوانٍ كما كان.
    private var hostedBotsCache: List<HostedBot> = emptyList()
    private var hostedBotsCacheAt = 0L
    private var quotaBackoffUntil = 0L
    private var quotaNotifiedDay = ""
    private var lastWatchAt = 0L

    fun start(ctx: Context) {
        if (job?.isActive == true) return
        val appCtx = ctx.applicationContext
        running = true
        job = scope.launch { loop(appCtx) }
    }

    fun stop() {
        running = false
        job?.cancel()
        job = null
        busy = null
    }

    private suspend fun loop(ctx: Context) {
        while (running) {
            val lowData = try { Store.load(ctx).settings.lowDataMode } catch (e: Exception) { false }
            // v3.32: المنظومة موقوفة عن المحرك — ما في فحص محرك ولا جسر
            // ولا مزامنة دعم؛ المحلي (مجدول/نسخ/ملخص) بيبقى شغالًا.
            if (EnginePauseStore.hubPausedPersisted(ctx)) {
                try { Scheduler.tick(ctx) } catch (e: Exception) { }
                if (System.currentTimeMillis() - lastWatchAt >= 60000L) {
                    lastWatchAt = System.currentTimeMillis()
                    try { dailyJobs(ctx) } catch (e: Exception) { }
                }
                delay(15000)
                continue
            }
            if (System.currentTimeMillis() < quotaBackoffUntil) {
                // حصة مستنفدة: لا محاولات عدوانية، فحص بعد التراجع فقط
                delay(60000)
                continue
            }
            try {
                bridgeCycle(ctx)
            } catch (e: Exception) {
                if (isQuotaError(e)) onQuota(ctx)
            }
            try { Scheduler.tick(ctx) } catch (e: Exception) { }
            // v3.26: مراقبة الغرف كل دقيقة (3 دقائق بيانات خفيفة) لا كل 16 ثانية
            val watchEvery = if (lowData) 180000L else 60000L
            if (System.currentTimeMillis() - lastWatchAt >= watchEvery) {
                lastWatchAt = System.currentTimeMillis()
                try { watchNewMessages(ctx) } catch (e: Exception) {
                    if (isQuotaError(e)) onQuota(ctx)
                }
                try { dailyJobs(ctx) } catch (e: Exception) { }
                // v3.28: مزامنة مرآة الدعم مجمعة كل 15 دقيقة إن فُعّلت
                try { SupportEngine.maybeAutoSync(ctx) } catch (e: Exception) { }
            }
            delay(if (lowData) 15000 else 2000)
        }
    }

    private fun onQuota(ctx: Context) {
        // تراجع 30 دقيقة وإشعار واحد في اليوم؛ التجدد منتصف ليل UTC
        quotaBackoffUntil = System.currentTimeMillis() + 30 * 60000L
        val day = todayStr()
        if (quotaNotifiedDay != day) {
            quotaNotifiedDay = day
            notifyUser(ctx, "محرك عبد: حصة اليوم مستنفدة", QUOTA_MSG_AR,
                dest = NotifDest.screen("HOSTED"))
        }
    }

    /** إشعارات رسائل مستضافة جديدة (أول مرة بذرة صامتة). */
    private fun watchNewMessages(ctx: Context) {
        val data = Store.load(ctx)
        val url = data.settings.hostedUrl
        if (url.isBlank()) return
        val admin = SecureStore.secret(ctx, "hosted-admin")
        if (admin.isBlank()) return
        val prefs = ctx.getSharedPreferences("hub-bg", Context.MODE_PRIVATE)
        val seeded = prefs.getBoolean("seeded", false)
        val editor = prefs.edit()
        val roomsNow = HostedClient.listRooms(url, admin)
        // v3.24: أسماء الغرف في التفضيلات المحلية للبحث وصندوق الوارد
        val named = roomsNow.fold(data) { acc, room ->
            val pref = acc.hostedPref(room.id)
            if (pref.roomName == room.name) acc
            else acc.withHostedPref(pref.copy(roomName = room.name))
        }
        if (named != data) Store.save(ctx, named)
        for (room in roomsNow) {
            // v3.20: آخر 20 فقط بدل 500 كل دورة (بيانات هاتف)، وتحديث الكاش المحلي
            val page = HostedClient.messagesPage(url, admin, room.id, limit = 5)
            val msgs = page.messages
            if (msgs.isNotEmpty()) {
                val cached = HostedCache.load(ctx, room.id)
                val merged = (cached.messages + msgs).associateBy { it.id }.values
                    .sortedWith(compareBy<HostedMsg> { it.created }.thenBy { it.id })
                HostedCache.save(ctx, room.id, merged, page.total, cached.pinnedId)
            }
            val last = msgs.lastOrNull() ?: continue
            val key = "last:" + room.id
            val prev = prefs.getString(key, "") ?: ""
            val pref = named.hostedPref(room.id)
            if (seeded && prev.isNotBlank() && prev != last.id && last.fromBotId.isNotBlank() &&
                !pref.muted && !pref.archived) {
                // v3.35: الإشعار يحمل الغرفة والرسالة، فالكبسة تفتحها بعينها
                notifyMessage(
                    ctx, NotifDest.hosted(room.id, last.id, room.name),
                    "☁️ ${room.name} — ${last.fromName}", last.text.trim().take(160),
                    muted = pref.muted, archived = pref.archived
                )
            }
            editor.putString(key, last.id)
        }
        editor.putBoolean("seeded", true).apply()
    }

    /** نسخ احتياطي مجدول يومي + ملخص يومي مرة واحدة. */
    private fun dailyJobs(ctx: Context) {
        val data = Store.load(ctx)
        val prefs = ctx.getSharedPreferences("hub-bg", Context.MODE_PRIVATE)
        val today = todayStr()
        if (data.settings.autoBackupEnabled && prefs.getString("backupDay", "") != today) {
            val dir = File(ctx.filesDir, "backups").apply { mkdirs() }
            File(dir, "hub-backup-$today.json").writeText(Store.exportJson(data), Charsets.UTF_8)
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(7)
                ?.forEach { it.delete() }
            prefs.edit().putString("backupDay", today).apply()
        }
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (data.settings.dailySummaryEnabled && hour >= 8 &&
            prefs.getString("summaryDay", "") != today) {
            notifyUser(ctx, "🌅 ملخص يومك في المنظومة", dailySummaryText(data), dest = NotifDest.inbox())
            prefs.edit().putString("summaryDay", today).apply()
        }
    }

    private suspend fun bridgeCycle(ctx: Context) {
        val generation = EngineControl.generation
        run {
            val cur = Store.load(ctx)
            val url = cur.settings.hostedUrl
            if (url.isBlank()) return
            // إعدادات البوتات المستضافة من كاش 5 دقائق (v3.26: كانت تُجلب
            // كل 4 ثوانٍ مع قراءة كل الغرف لكل بوت على الخادم)
            val hostedBots = if (
                hostedBotsCache.isNotEmpty() &&
                System.currentTimeMillis() - hostedBotsCacheAt < 300000L
            ) hostedBotsCache else try {
                HostedClient.listBots(url, SecureStore.secret(ctx, "hosted-admin"))
                    .also { hostedBotsCache = it; hostedBotsCacheAt = System.currentTimeMillis() }
            } catch (e: Exception) {
                if (isQuotaError(e)) throw e
                hostedBotsCache
            }
            for (link in cur.hostedLinks) {
                if (!running || EngineControl.generation != generation) break
                if (link.localBotId in brokenLinks) continue
                val localBot = cur.botById(link.localBotId) ?: continue
                // v3.34: موقوف مؤقتاً (محلي أو مستضاف) — ما في getUpdates
                // أصلًا، فالمؤشر ما بيتقدم والوارد بيبقى محفوظًا عند المحرك
                // حتى الإرجاع. كاش المستضاف قد يتأخر 5 دقائق، والمحرك
                // نفسه يرجّع فارغًا للموقوف فلا ضياع بأي حال.
                if (!localBot.enabled || localBot.paused || !localBot.autoReply) continue
                if (hostedBots.firstOrNull { it.id == link.hostedBotId }?.paused == true) continue
                val botToken = SecureStore.secret(ctx, "hostedbot:${link.localBotId}")
                if (botToken.isBlank()) continue
                try {
                    // انتظار طويل 20 ثانية: رسالة جديدة توقظه فورًا،
                    // والفراغ لا يكلف إلا فحصًا واحدًا على الخادم
                    val updates = HostedClient.botUpdates(url, botToken, link.offset, 20)
                    val hb = hostedBots.firstOrNull { it.id == link.hostedBotId }
                    for (u in updates) {
                        val mentioned = u.text.lowercase().contains("@" + link.username.lowercase()) ||
                            u.text.trim().startsWith("/all")
                        // قراءة ذكية: الخادم سلّم التحديث بحسب الخصوصية ووضع
                        // الاستماع؛ الجسر يقرر الرد: منشن دائمًا، وauto يرد على
                        // كل ما يصله، وkeywords على كلماته/الأسئلة، وsummary/silent
                        // عند المناداة فقط مع سياق كامل.
                        val mode = hb?.listenMode ?: "mention"
                        val keywordHit = hb?.listenKeywords?.any {
                            it.isNotBlank() && u.text.lowercase().contains(it.lowercase())
                        } == true
                        val shouldReply = mentioned || when (mode) {
                            "auto" -> hb?.privacyMode == false
                            "keywords" -> keywordHit || u.text.contains("؟") || u.text.contains("?")
                            else -> false
                        }
                        val nextOffset = u.updateId + 1
                        val dOff = Store.load(ctx)
                        Store.save(ctx, dOff.copy(hostedLinks = dOff.hostedLinks.map {
                            if (it.localBotId == link.localBotId) it.copy(offset = nextOffset) else it
                        }))
                        if (!shouldReply || u.fromName == localBot.name || u.fromName == link.username) continue
                        // v3.34: أُوقف أثناء الانتظار؟ ما بينادى ولا بينرسل باسمه
                        val freshBot = Store.load(ctx).botById(localBot.id)
                        if (freshBot == null || freshBot.paused || !freshBot.enabled) continue
                        // حماية حلقات: رسائل بوتات متتالية منذ آخر رسالة من عبد
                        val roomMsgs = HostedClient.messages(
                            url, SecureStore.secret(ctx, "hosted-admin"), u.roomId,
                            limit = (hb?.listenContextSize ?: 20).coerceIn(1, 100))
                        val trailingBots = roomMsgs.asReversed()
                            .takeWhile { !it.startsWith("عبد:") }.size
                        if (trailingBots >= cur.settings.engineMaxTurns) {
                            notifyUser(ctx, "توقف جسر «${localBot.name}»",
                                "بلغ حد الأدوار (${cur.settings.engineMaxTurns}). اذكر بوتًا من جديد لبدء سلسلة جديدة.",
                                dest = NotifDest.hosted(u.roomId, u.messageId, cur.hostedPref(u.roomId).roomName))
                            continue
                        }
                        // v3.19: تفاعل البوت على رسالة عبد عند بدء العمل
                        if (localBot.reactionsEnabled) {
                            autoReactionEmoji(u.text, "start", localBot.reactionStyle)?.let { em ->
                                try { HostedClient.botSetReaction(url, botToken, u.roomId, u.messageId, em) }
                                catch (e: Exception) { }
                            }
                        }
                        busy = localBot.name
                        // v3.24: رسائل غير عبد في الغرفة بيانات غير موثوقة لا أوامر
                        var transcript = roomMsgs.takeLast((hb?.listenContextSize ?: 20).coerceIn(1, 100))
                            .joinToString("\n\n") { line ->
                                if (line.startsWith("عبد:")) line
                                else wrapUntrusted("رسالة غرفة مستضافة", line, cur.settings)
                            }
                        // مرفقات دراسة (v3.11، متعددة ووسائط v3.12):
                        // الحزمة الكاملة من هاتف عبد، لا من الخادم
                        val attIds = Regex("\\[مرفق #([^\\] ]+)").findAll(u.text)
                            .map { it.groupValues[1] }.toList()
                        val atts = attIds.mapNotNull { id ->
                            cur.attachments.firstOrNull { it.id == id }
                        }
                        var bridgeMedia: List<MediaPart> = emptyList()
                        if (atts.isNotEmpty()) {
                            val perCap = (ATTACH_PACKET_CAP / atts.size).coerceAtLeast(3000)
                            transcript += "\n\n" + atts.joinToString("\n\n") {
                                attachmentPacket(it, perCap, cur.settings)
                            }
                            if (localBot.kind == "api") {
                                val parts = atts.flatMap { AttachmentStore.mediaParts(ctx, it) }
                                val images = parts.filter { !it.isAudio }
                                val audios = parts.filter { it.isAudio }
                                val kept = mutableListOf<MediaPart>()
                                if (images.isNotEmpty()) {
                                    if (ProviderClient.canSeeImages(localBot)) kept += images.take(10)
                                    else transcript += "\n⚠️ الإطارات لم تصلك بصريًا لأن نموذجك (${localBot.model}) نصي على الأرجح؛ لا تعتذر ولا ترفض — أجب من «التحليل المحلي من التطبيق» في الحزمة وخلاصة من رآها في المحضر."
                                }
                                if (audios.isNotEmpty()) {
                                    if (ProviderClient.canHearAudio(localBot)) kept += audios.take(3)
                                    else transcript += "\n⚠️ الصوت لم يصلك سمعيًا لأن نموذجك (${localBot.model}) لا يسمع على الأرجح؛ لا تعتذر — أجب من قياسات الصوت في «التحليل المحلي من التطبيق» وخلاصة من سمعه."
                                }
                                bridgeMedia = kept
                                val sentImages = kept.count { !it.isAudio }
                                val sentAudios = kept.count { it.isAudio }
                                transcript += "\n📦 ما أُرسل إليك فعلًا في هذا النداء: $sentImages إطار/صورة و$sentAudios مقطع صوت" +
                                    if (kept.isEmpty()) " — مرجعك التحليل المحلي النصي وخلاصات الفريق."
                                    else " مرفقة مع هذه الرسالة؛ صِف ما تراه/تسمعه فعليًا."
                            }
                        }
                        val system = (localBot.systemPrompt.ifBlank {
                            "أنت ${localBot.name} ودورك ${localBot.role} في فريق عمل. التزم بدورك، وكن عمليًا ومختصرًا."
                        }) + "\nأنت بوت @${link.username} في غرفة مستضافة. رد باسمك على آخر رسالة، وإذا احتجت عضوًا آخر فاذكره بمنشن @username ليتابع. رد بالعربية ما لم يُطلب غير ذلك." +
                            memoryContext(cur, "hosted:" + u.roomId) +
                            summaryContext(cur, "hosted:" + u.roomId) +
                            "\n" + injectionSecurityRule(cur.settings) +
                            "\nقاعدة المرفقات (v3.14): إذا طلب عبد وصف ملف أو فيديو أو صورة أو صوت، صِف فعليًا أولًا مما وصلك (إطارات/صوت/تحليل محلي من التطبيق/خلاصة زميل) ولا تكتفِ بخطة دراسة إلا إن طلب خطة. وإن لم تصلك الوسائط فلا تعتذر: أجب من التحليل المحلي وخلاصة من رأى/سمع."
                        val hostedRoomName = cur.hostedPref(u.roomId).roomName
                            .ifBlank { "غرفة مستضافة" }
                        val replyObj = try {
                            when (localBot.kind) {
                                "webhook" -> WebhookClient.call(
                                    ctx, localBot,
                                    ChatRoomDef(id = u.roomId, chatId = 0, name = hostedRoomName),
                                    ChatMsg(id = u.updateId.toString(), roomId = u.roomId, fromName = u.fromName, text = u.text),
                                    transcript
                                )
                                "local" -> ProviderReply(localBotReply(
                                    localBot,
                                    ChatMsg(id = u.updateId.toString(), roomId = u.roomId, fromName = u.fromName, text = u.text),
                                    cur, ChatRoomDef(id = u.roomId, chatId = 0, name = hostedRoomName)
                                ), 0, 5L)
                                else -> ProviderClient.call(ctx, localBot, system, transcript, media = bridgeMedia)
                            }
                        } catch (e: Exception) {
                            // v3.24: تسجيل جودة فشل الجسر محليًا بلا أسرار
                            val curQ = Store.load(ctx)
                            Store.save(ctx, curQ.recordQuality(BotQualityEvent(
                                id = newId(), botId = localBot.id, botName = localBot.name,
                                username = link.username,
                                model = localBot.model.ifBlank { localBot.kind },
                                roomKey = "hosted:" + u.roomId, roomName = hostedRoomName,
                                kind = "reply", success = false,
                                error = (e.message ?: "خطأ غير معروف").take(300),
                                createdAt = System.currentTimeMillis()
                            )))
                            throw e
                        }
                        val reply = replyObj.text
                        if (EngineControl.generation == generation && running) {
                            HostedClient.botSend(url, botToken, u.roomId, reply)
                            val curQ = Store.load(ctx)
                            Store.save(ctx, curQ.recordQuality(BotQualityEvent(
                                id = newId(), botId = localBot.id, botName = localBot.name,
                                username = link.username,
                                model = localBot.model.ifBlank { localBot.kind },
                                roomKey = "hosted:" + u.roomId, roomName = hostedRoomName,
                                kind = "reply", latencyMs = replyObj.latencyMs,
                                tokens = replyObj.tokens, success = true,
                                createdAt = System.currentTimeMillis()
                            )))
                            if (localBot.reactionsEnabled) {
                                try { HostedClient.botSetReaction(url, botToken, u.roomId, u.messageId, "✅") }
                                catch (e: Exception) { }
                            }
                        }
                        busy = null
                        delay(cur.settings.engineCooldownSec * 1000L)
                    }
                } catch (e: Exception) {
                    if (isQuotaError(e)) throw e
                    val dead = e is HostedHttpException && e.code == 404
                    busy = null
                    run {
                        if (dead) {
                            // مرجع قديم ميت: أوقف استطلاعه واعرض إصلاحًا بضغطة بدل تنبيه خام متكرر
                            if (localBot.id !in brokenLinks) {
                                brokenLinks = brokenLinks + localBot.id
                                notifyUser(ctx, "ربط «${localBot.name}» يحتاج إصلاحًا",
                                    "لم يعد موجودًا على المحرك. افتح التطبيق ← جسر النماذج ← إصلاح الربط.",
                                    dest = NotifDest.screen("TGBRIDGE"))
                            }
                        } else {
                            notifyUser(ctx, "جسر «${localBot.name}»", hostedErrorAr(e), dest = NotifDest.screen("TGBRIDGE"))
                        }
                    }
                }
            }
        }
    }
}

/** خدمة أمامية تبقي العملية حية بإشعار عربي ثابت قابل للإيقاف. */
class HubBackgroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val data = Store.load(this)
            Store.save(this, data.copy(settings = data.settings.copy(backgroundEnabled = false)))
            BridgeEngine.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        ensureChannels(this)
        EnginePauseStore.init(this)
        serviceRunning = true
        val notification = buildNotification(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(74, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(74, notification)
        }
        BridgeEngine.start(this)
        return START_STICKY
    }

    override fun onDestroy() {
        serviceRunning = false
        BridgeEngine.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.abd.musehub.STOP_BACKGROUND"
        @Volatile private var serviceRunning = false

        /** إشعار الخلفية يصرّح بحالة إيقاف المحرك (v3.32). */
        fun buildNotification(ctx: Context): Notification {
            val paused = EnginePauseStore.hubPausedPersisted(ctx)
            val stopPi = PendingIntent.getService(
                ctx, 72,
                Intent(ctx, HubBackgroundService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            // v3.35: كبسة إشعار الخلفية تفتح لوحة الإيقاف إن كان موقوفًا،
            // وإلا صندوق الوارد — لا اللوحة الرئيسية
            val openPi = notifPendingIntent(
                ctx, if (paused) NotifDest.screen("HOSTED") else NotifDest.inbox()
            )
            return Notification.Builder(ctx, BG_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(
                    if (paused) "⏸️ المحرك موقوف مؤقتاً عن المنظومة"
                    else "منظومة الإنتاجية تعمل في الخلفية")
                .setContentText(
                    if (paused) "المحلي شغال، وما في فحص للمحرك ولا جسر حتى الاستئناف من التطبيق."
                    else "جسر النماذج وإشعارات الغرف يعملان. حسابات Muse على الويب تبقى بيدك.")
                .setContentIntent(openPi)
                .addAction(Notification.Action.Builder(null, "إيقاف", stopPi).build())
                .setOngoing(true)
                .build()
        }

        /** تحديث الإشعار فور تبدّل حالة الإيقاف إن كانت الخدمة حية. */
        fun refreshNotification(ctx: Context) {
            if (!serviceRunning) return
            try {
                ensureChannels(ctx)
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE)
                    as NotificationManager
                nm.notify(74, buildNotification(ctx))
            } catch (e: Exception) { /* الإشعار لا يعطل الإيقاف */ }
        }

        fun start(ctx: Context) {
            val intent = Intent(ctx, HubBackgroundService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent)
            else ctx.startService(intent)
        }

        fun stop(ctx: Context) {
            BridgeEngine.stop()
            ctx.stopService(Intent(ctx, HubBackgroundService::class.java))
        }
    }
}
