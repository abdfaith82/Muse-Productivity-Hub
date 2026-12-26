package com.abd.musehub

// v3.35: اختبارات مسار وجهة الإشعار — بارد/دافئ (نفس الخطة)، مجمّع،
// محذوف، رجوع، كتم/أرشفة/غرفة مفتوحة، وتمرير لرسالة الإشعار.

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifNavTest {

    // ---- وجهة المحادثة نفسها (حالة عبد: muse_chat / muse_osama) ----

    @Test fun hostedRoomOpensItselfWithMessage() {
        val plan = notifNavPlan(
            NotifDest.hosted("muse_chat", "msg-9", "muse_chat"), emptySet()
        )
        assertEquals("CHATROOMS", plan.screen)
        assertEquals("muse_chat", plan.hostedRoomId)
        assertEquals("msg-9", plan.msgId)
        assertNull(plan.localRoomId)
        assertNull(plan.notice)
    }

    @Test fun localRoomOpensItselfWithMessage() {
        val plan = notifNavPlan(
            NotifDest.local("room1", "m5", "فريق"), setOf("room1", "room2")
        )
        assertEquals("CHATROOMS", plan.screen)
        assertEquals("room1", plan.localRoomId)
        assertEquals("m5", plan.msgId)
    }

    @Test fun botAndTelegramOpenTheirScreens() {
        assertEquals("BOTS", notifNavPlan(NotifDest.bot("b1", "بوت"), emptySet()).screen)
        assertEquals(
            "TELEGRAM",
            notifNavPlan(NotifDest.telegram("123", "جسر تيليجرام"), emptySet()).screen
        )
    }

    @Test fun statusNotificationsOpenRelevantScreenNeverDashboard() {
        // موقوف مؤقتًا → لوحة الإيقاف في شاشة المحرك المستضاف
        assertEquals("HOSTED", notifNavPlan(NotifDest.screen("HOSTED"), emptySet()).screen)
        // يحتاج انتباهك → صندوق الوارد
        val inbox = notifNavPlan(NotifDest.inbox(), emptySet())
        assertEquals("INBOX", inbox.screen)
        assertTrue(inbox.clearAllMessageNotifs)
        listOf("HOSTED", "TGBRIDGE", "JOBS", "STUDIO", "SCHEDULE", "TASKS", "RELAY")
            .forEach {
                assertFalse(notifNavPlan(NotifDest.screen(it), emptySet()).screen == "DASHBOARD")
            }
    }

    // ---- محادثة محذوفة: قائمة + تنبيه صادق ----

    @Test fun deletedLocalRoomGoesToListWithNotice() {
        val plan = notifNavPlan(NotifDest.local("gone", "m1", "غرفة قديمة"), setOf("room1"))
        assertEquals("CHATROOMS", plan.screen)
        assertNull(plan.localRoomId)
        assertTrue(plan.notice!!.contains("غرفة قديمة"))
        assertTrue(plan.notice!!.contains("لم تعد موجودة"))
    }

    @Test fun deletedHostedRoomGoesToListWithNotice() {
        val plan = notifNavPlan(
            NotifDest.hosted("gone", "m1", "muse_old"), emptySet(), hostedKnown = false
        )
        assertEquals("CHATROOMS", plan.screen)
        assertNull(plan.hostedRoomId)
        assertTrue(plan.notice!!.contains("muse_old"))
    }

    @Test fun hostedUnknownYetStillOpensRoomForValidation() {
        // لم تُجلب القائمة بعد (بارد/موقوف): نفتح الغرفة واللوحة تتحقق،
        // لا نعلنها محذوفة ظلمًا
        val plan = notifNavPlan(
            NotifDest.hosted("muse_chat", "m1", "muse_chat"), emptySet(), hostedKnown = null
        )
        assertEquals("muse_chat", plan.hostedRoomId)
        assertNull(plan.notice)
    }

    // ---- المجمّع ----

    @Test fun summarySingleConversationOpensIt() {
        val only = NotifDest.hosted("muse_chat", "m9", "muse_chat")
        assertEquals(only, summaryDest(listOf(only)))
    }

    @Test fun summaryManyConversationsOpensInbox() {
        val dest = summaryDest(
            listOf(
                NotifDest.hosted("muse_chat", "m9", "muse_chat"),
                NotifDest.local("room1", "m2", "فريق")
            )
        )
        assertEquals(NotifKind.INBOX, dest!!.kind)
        assertEquals("INBOX", notifNavPlan(dest, setOf("room1")).screen)
    }

    @Test fun summaryEmptyIsNull() {
        assertNull(summaryDest(emptyList()))
    }

    // ---- زر الرجوع: محادثة → قائمة → لوحة → خروج مزدوج ----

    @Test fun backStackFromConversationIsDashboardOnly() {
        // داخل المحادثة الرجوع للقائمة (داخلي)، ومن القائمة المكدس
        // [DASHBOARD] فيصل اللوحة، ومنها الخروج المزدوج القائم
        val plans = listOf(
            notifNavPlan(NotifDest.hosted("muse_chat", "m1", "muse_chat"), emptySet()),
            notifNavPlan(NotifDest.local("room1", "m1", "فريق"), setOf("room1")),
            notifNavPlan(NotifDest.local("gone", "m1", "قديمة"), emptySet()),
            notifNavPlan(NotifDest.inbox(), emptySet()),
            notifNavPlan(NotifDest.screen("HOSTED"), emptySet())
        )
        plans.forEach { assertEquals(listOf("DASHBOARD"), it.backStack) }
    }

    // ---- لا إشعار للغرفة المفتوحة / المكتومة / المؤرشفة ----

    @Test fun noNotifyForOpenRoomInForeground() {
        val dest = NotifDest.hosted("muse_chat", "m9", "muse_chat")
        assertFalse(shouldNotifyMessage(dest, "HOSTED", "muse_chat", true, false, false))
        // نفس الغرفة والتطبيق بالخلفية → إشعار
        assertTrue(shouldNotifyMessage(dest, "HOSTED", "muse_chat", false, false, false))
        // غرفة أخرى مفتوحة → إشعار
        assertTrue(shouldNotifyMessage(dest, "HOSTED", "other", true, false, false))
        assertTrue(shouldNotifyMessage(dest, "LOCAL", "muse_chat", true, false, false))
    }

    @Test fun noNotifyForMutedOrArchived() {
        val dest = NotifDest.local("room1", "m1", "فريق")
        assertFalse(shouldNotifyMessage(dest, "", "", false, muted = true, archived = false))
        assertFalse(shouldNotifyMessage(dest, "", "", false, muted = false, archived = true))
        assertTrue(shouldNotifyMessage(dest, "", "", false, muted = false, archived = false))
    }

    // ---- التمرير لرسالة الإشعار / أول غير مقروء ----

    @Test fun scrollToNotifMessage() {
        val ids = listOf("a", "b", "c", "d")
        assertEquals(2, scrollTargetIndex(ids, "c", firstUnreadIndex = 1))
        assertEquals(3, scrollTargetIndex(ids, "c", firstUnreadIndex = 1, headerOffset = 1))
    }

    @Test fun scrollFallsBackToFirstUnreadThenLast() {
        val ids = listOf("a", "b", "c", "d")
        assertEquals(1, scrollTargetIndex(ids, "missing", firstUnreadIndex = 1))
        assertEquals(3, scrollTargetIndex(ids, "", firstUnreadIndex = -1))
        assertEquals(-1, scrollTargetIndex(emptyList(), "x", firstUnreadIndex = -1))
    }

    // ---- ترميز الوجهة داخل Intent/التفضيلات ----

    @Test fun destEncodeDecodeRoundTrip() {
        val dest = NotifDest.hosted("muse_chat", "msg|9", "غرفة | عبد")
        assertEquals(dest, NotifDest.decode(dest.encode()))
        assertNull(NotifDest.decode("garbage"))
    }

    @Test fun roomKeyDestMapping() {
        assertEquals(
            NotifKind.HOSTED,
            NotifDest.fromRoomKey("hosted:muse_chat", "muse_chat", "SCHEDULE").kind
        )
        assertEquals(
            "muse_chat",
            NotifDest.fromRoomKey("hosted:muse_chat", "muse_chat", "SCHEDULE").id
        )
        assertEquals(
            NotifKind.LOCAL,
            NotifDest.fromRoomKey("room1", "فريق", "SCHEDULE").kind
        )
        assertEquals(
            "SCHEDULE",
            NotifDest.fromRoomKey("", "", "SCHEDULE").screen
        )
    }
}
