package com.abd.musehub

// v3.35: كبسة الإشعار تفتح المحادثة نفسها لا واجهة التطبيق (طلب عبد
// 2026-12-26: «عند فتح الرساله من الاشعارات فتح المحادثه الخاصه بها وليس
// التطبيق»). قبلها كان كل إشعار PendingIntent عاريًا إلى MainActivity بلا
// أي معرّف غرفة، فالكبسة تفتح اللوحة الرئيسية دائمًا.
//
// كل إشعار رسالة يحمل نوع المحادثة ومعرّفها ومعرّف الرسالة، وإشعارات
// الحالة تحمل شاشتها ذات الصلة. المنطق النقي (الوجهة/المجمّع/الرجوع/
// التمرير/الكتم) منفصل عن أندرويد ليُختبر آليًا على JVM.

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri

internal enum class NotifKind { HOSTED, LOCAL, BOT, TELEGRAM, INBOX, SCREEN }

/** وجهة إشعار: نوع المحادثة + معرّفها + معرّف الرسالة إن وُجد.
 *  SCREEN تعني شاشة حالة باسمها في Screen (مثل HOSTED للوحة الإيقاف). */
internal data class NotifDest(
    val kind: NotifKind,
    val id: String = "",
    val msgId: String = "",
    val name: String = "",
    val screen: String = ""
) {
    val isConversation: Boolean
        get() = kind == NotifKind.HOSTED || kind == NotifKind.LOCAL ||
            kind == NotifKind.BOT || kind == NotifKind.TELEGRAM

    /** مفتاح ثابت للمحادثة (بلا معرّف الرسالة) للتجميع والإلغاء. */
    val convKey: String get() = kind.name + ":" + id

    fun encode(): String =
        listOf(kind.name, id, msgId, name, screen).joinToString(SEP)

    companion object {
        private const val SEP = "\u0001"
        fun decode(raw: String): NotifDest? {
            val p = raw.split(SEP)
            if (p.size < 5) return null
            val kind = try { NotifKind.valueOf(p[0]) } catch (e: Exception) { return null }
            return NotifDest(kind, p[1], p[2], p[3], p[4])
        }
        fun hosted(roomId: String, msgId: String = "", name: String = "") =
            NotifDest(NotifKind.HOSTED, roomId, msgId, name)
        fun local(roomId: String, msgId: String = "", name: String = "") =
            NotifDest(NotifKind.LOCAL, roomId, msgId, name)
        fun bot(botId: String, name: String = "") =
            NotifDest(NotifKind.BOT, botId, "", name, screen = "BOTS")
        fun telegram(chatId: String = "", name: String = "") =
            NotifDest(NotifKind.TELEGRAM, chatId, "", name, screen = "TELEGRAM")
        fun inbox() = NotifDest(NotifKind.INBOX, screen = "INBOX")
        fun screen(name: String) = NotifDest(NotifKind.SCREEN, screen = name)
        /** وجهة من مفتاح غرفة الجدولة/الاستوديو: hosted:<id> أو معرّف محلي. */
        fun fromRoomKey(roomKey: String, roomName: String = "", fallbackScreen: String): NotifDest =
            when {
                roomKey.startsWith("hosted:") ->
                    hosted(roomKey.removePrefix("hosted:"), name = roomName)
                roomKey.isNotBlank() -> local(roomKey, name = roomName)
                else -> screen(fallbackScreen)
            }
    }
}

/** خطة تنقّل جاهزة للتطبيق في الواجهة: الشاشة + مكدس الرجوع + الغرفة. */
internal data class NotifNavPlan(
    val screen: String,
    val backStack: List<String>,
    val localRoomId: String? = null,
    val hostedRoomId: String? = null,
    val msgId: String = "",
    val notice: String? = null,
    val clearAllMessageNotifs: Boolean = false
)

/**
 * وجهة الإشعار → خطة تنقّل. باردًا أو دافئًا نفس الخطة:
 * محادثة → قائمة الغرف خلفها، ثم اللوحة، ثم خروج مزدوج.
 * محادثة محذوفة (محلية غير موجودة، أو مستضافة ثبت غيابها) →
 * قائمة الغرف + تنبيه عربي صادق، لا شاشة فارغة ولا لوحة رئيسية.
 * hostedKnown=null يعني لم يُجلب بعد — نفتح الغرفة واللوحة تتحقق.
 */
internal fun notifNavPlan(
    dest: NotifDest,
    localRoomIds: Set<String>,
    hostedKnown: Boolean? = null
): NotifNavPlan {
    val root = listOf("DASHBOARD")
    return when (dest.kind) {
        NotifKind.HOSTED -> if (hostedKnown == false) {
            NotifNavPlan("CHATROOMS", root, notice = missingRoomNotice(dest.name))
        } else {
            NotifNavPlan("CHATROOMS", root, hostedRoomId = dest.id, msgId = dest.msgId)
        }
        NotifKind.LOCAL -> if (dest.id in localRoomIds) {
            NotifNavPlan("CHATROOMS", root, localRoomId = dest.id, msgId = dest.msgId)
        } else {
            NotifNavPlan("CHATROOMS", root, notice = missingRoomNotice(dest.name))
        }
        NotifKind.BOT -> NotifNavPlan(dest.screen.ifBlank { "BOTS" }, root)
        NotifKind.TELEGRAM -> NotifNavPlan(dest.screen.ifBlank { "TELEGRAM" }, root)
        NotifKind.INBOX -> NotifNavPlan(
            "INBOX", root, clearAllMessageNotifs = true
        )
        NotifKind.SCREEN -> NotifNavPlan(dest.screen.ifBlank { "INBOX" }, root)
    }
}

internal fun missingRoomNotice(name: String): String =
    if (name.isBlank()) "هذه المحادثة لم تعد موجودة — فتحت لك قائمة الغرف."
    else "محادثة «$name» لم تعد موجودة — فتحت لك قائمة الغرف."

/**
 * وجهة إشعار المجمّع: محادثة واحدة يفتحها بعينها، وعدة يفتح صندوق
 * الوارد (غير المقروء أولًا بالأهمية) — لا اللوحة الرئيسية أبدًا.
 */
internal fun summaryDest(active: List<NotifDest>): NotifDest? = when {
    active.isEmpty() -> null
    active.size == 1 -> active.first()
    else -> NotifDest.inbox()
}

/** هل نُشعر عن رسالة؟ لا للغرفة المفتوحة أمام عبد، ولا للمكتومة/المؤرشفة. */
internal fun shouldNotifyMessage(
    dest: NotifDest,
    openKind: String,
    openId: String,
    foreground: Boolean,
    muted: Boolean,
    archived: Boolean
): Boolean {
    if (muted || archived) return false
    if (foreground && dest.isConversation &&
        openKind == dest.kind.name && openId == dest.id && dest.id.isNotBlank()
    ) return false
    return true
}

/**
 * موضع التمرير عند فتح محادثة من إشعار: الرسالة نفسها إن وُجدت،
 * وإلا أول غير مقروء، وإلا آخر رسالة. -1 إن لا رسائل.
 * الإزاحة headerOffset لعناصر القائمة قبل الرسائل (زر الأقدم مثلًا).
 */
internal fun scrollTargetIndex(
    ids: List<String>,
    msgId: String,
    firstUnreadIndex: Int,
    headerOffset: Int = 0
): Int {
    if (ids.isEmpty()) return -1
    val byMsg = if (msgId.isBlank()) -1 else ids.indexOf(msgId)
    val base = when {
        byMsg >= 0 -> byMsg
        firstUnreadIndex in ids.indices -> firstUnreadIndex
        else -> ids.lastIndex
    }
    return base + headerOffset
}

/** المحادثة المفتوحة الآن أمام عبد — لمنع إشعارها وهي مفتوحة. */
internal object OpenConversation {
    @Volatile var kind: String = ""
    @Volatile var id: String = ""
    @Volatile var foreground: Boolean = false

    fun set(kind: NotifKind?, id: String?) {
        this.kind = kind?.name ?: ""
        this.id = id ?: ""
    }

    fun isOpen(dest: NotifDest): Boolean =
        foreground && dest.isConversation && dest.id.isNotBlank() &&
            kind == dest.kind.name && id == dest.id
}

// ---------- نشر الإشعارات بوجهاتها ----------

internal const val EXTRA_NOTIF_DEST = "com.abd.musehub.NOTIF_DEST"
private const val GROUP_MESSAGES = "hub-messages-group"
private const val SUMMARY_NOTIF_ID = 7001
private const val PREFS_NOTIF = "hub-notif"
private const val KEY_ACTIVE = "active-conversations"

/** Intent فتح الوجهة: data مميّز لكل وجهة حتى لا يبتلع PendingIntent
 *  وجهةً أخرى (الإضافات وحدها لا تميّز هوية PendingIntent). */
internal fun notifOpenIntent(ctx: Context, dest: NotifDest): Intent =
    Intent(ctx, MainActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        data = Uri.parse(
            "hub://notif/" + dest.kind.name.lowercase() + "/" +
                Uri.encode(dest.id.ifBlank { dest.screen }) +
                if (dest.msgId.isBlank()) "" else "/" + Uri.encode(dest.msgId)
        )
        putExtra(EXTRA_NOTIF_DEST, dest.encode())
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }

internal fun notifPendingIntent(ctx: Context, dest: NotifDest): PendingIntent =
    PendingIntent.getActivity(
        ctx,
        10000 + (dest.convKey + "|" + dest.screen).hashCode().mod(50000),
        notifOpenIntent(ctx, dest),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

internal fun notifDestFromIntent(intent: Intent?): NotifDest? =
    intent?.getStringExtra(EXTRA_NOTIF_DEST)?.let { NotifDest.decode(it) }

private fun activeConversations(ctx: Context): List<NotifDest> =
    ctx.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        .getStringSet(KEY_ACTIVE, emptySet())
        .orEmpty().mapNotNull { NotifDest.decode(it) }

private fun saveActiveConversations(ctx: Context, active: List<NotifDest>) {
    ctx.getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE).edit()
        .putStringSet(KEY_ACTIVE, active.map { it.encode() }.toSet()).apply()
}

private fun childNotifId(dest: NotifDest): Int =
    20000 + dest.convKey.hashCode().mod(50000)

/** تحديث إشعار المجمّع بحسب المحادثات ذات الإشعارات الحية. */
private fun refreshSummary(ctx: Context, active: List<NotifDest>) {
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val dest = summaryDest(active)
    if (dest == null) {
        nm.cancel(SUMMARY_NOTIF_ID)
        return
    }
    ensureChannels(ctx)
    val names = active.map { it.name.ifBlank { "محادثة" } }.distinct()
    val text = if (active.size == 1) {
        "رسالة جديدة في «${names.first()}» — اضغط لفتح المحادثة"
    } else {
        "${active.size} محادثات فيها رسائل جديدة: ${names.joinToString("، ")} — اضغط لصندوق الوارد"
    }
    val n = Notification.Builder(ctx, MSG_CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle("💬 رسائل جديدة في المنظومة")
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setContentIntent(notifPendingIntent(ctx, dest))
        .setGroup(GROUP_MESSAGES)
        .setGroupSummary(true)
        .setAutoCancel(true)
        .build()
    nm.notify(SUMMARY_NOTIF_ID, n)
}

/**
 * إشعار رسالة محادثة: يحمل نوعها ومعرّفها ومعرّف الرسالة، ويُجمّع مع
 * بقية المحادثات. يُحترم عدم الإزعاج والكتم/الأرشفة والغرفة المفتوحة.
 */
internal fun notifyMessage(
    ctx: Context,
    dest: NotifDest,
    title: String,
    text: String,
    muted: Boolean = false,
    archived: Boolean = false,
    urgent: Boolean = false
) {
    val settings = try { Store.load(ctx).settings } catch (e: Exception) { Settings() }
    if (!urgent && inDnd(settings)) return
    if (!shouldNotifyMessage(
            dest, OpenConversation.kind, OpenConversation.id,
            OpenConversation.foreground, muted, archived
        )
    ) return
    ensureChannels(ctx)
    val n = Notification.Builder(ctx, MSG_CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle(title)
        .setContentText(text.take(180))
        .setStyle(Notification.BigTextStyle().bigText(text.take(500)))
        .setContentIntent(notifPendingIntent(ctx, dest))
        .setGroup(GROUP_MESSAGES)
        .setAutoCancel(true)
        .build()
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    nm.notify(childNotifId(dest), n)
    val active = activeConversations(ctx).filter { it.convKey != dest.convKey } + dest
    saveActiveConversations(ctx, active)
    refreshSummary(ctx, active)
}

/** إشعار حالة (إيقاف/انتباه/تنزيل…): كبسته تفتح شاشته ذات الصلة. */
internal fun notifyStatus(
    ctx: Context,
    dest: NotifDest,
    title: String,
    text: String,
    urgent: Boolean = false
) {
    val settings = try { Store.load(ctx).settings } catch (e: Exception) { Settings() }
    if (!urgent && inDnd(settings)) return
    ensureChannels(ctx)
    val n = Notification.Builder(ctx, MSG_CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle(title)
        .setContentText(text.take(180))
        .setStyle(Notification.BigTextStyle().bigText(text.take(500)))
        .setContentIntent(notifPendingIntent(ctx, dest))
        .setAutoCancel(true)
        .build()
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    nm.notify(30000 + (dest.convKey + dest.screen + title).hashCode().mod(50000), n)
}

/** فتح المحادثة يلغي إشعارها ويحدّث المجمّع (واحدة→تلك، عدة→الوارد). */
internal fun clearConversationNotif(ctx: Context, kind: NotifKind, id: String) {
    if (id.isBlank()) return
    try {
        val dest = NotifDest(kind, id)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(childNotifId(dest))
        val active = activeConversations(ctx).filter { it.convKey != dest.convKey }
        saveActiveConversations(ctx, active)
        refreshSummary(ctx, active)
    } catch (e: Exception) { /* الإشعار لا يعطّل الفتح */ }
}

/** فتح صندوق الوارد من المجمّع يصفّي إشعارات الرسائل كلها. */
internal fun clearAllMessageNotifs(ctx: Context) {
    try {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        activeConversations(ctx).forEach { nm.cancel(childNotifId(it)) }
        nm.cancel(SUMMARY_NOTIF_ID)
        saveActiveConversations(ctx, emptyList())
    } catch (e: Exception) { /* الإشعار لا يعطّل الفتح */ }
}
