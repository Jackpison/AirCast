package com.aircast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS

class ApprovalTest {
    private var devices = emptyList<KnownDevice>()
    private var now = 0L
    private val access = AccessControl(object : AccessControl.Store {
        override val mode = AccessMode.ASK
        override fun load() = devices
        override fun save(devices: List<KnownDevice>) { this@ApprovalTest.devices = devices }
    }, clock = { now })
    private val questions = LinkedBlockingQueue<AccessControl.Request>()
    private val answers = LinkedBlockingQueue<Boolean>()
    private val approval = Approval(access) { answers += it }

    init { access.onAsk = { it?.let(questions::add) } }

    @Test fun `what arrives before the yes is shown after it, in order`() {
        val shown = LinkedBlockingQueue<Int>()
        assertTrue(approval.begin("a", "Phone"))
        val question = questions.poll(5, SECONDS)!!
        for (i in 1..3) assertTrue(approval.hold(10) { shown += i })
        assertTrue(shown.isEmpty())
        question.answer(true)
        assertEquals(true, answers.poll(5, SECONDS))
        assertEquals(listOf(1, 2, 3), List(3) { shown.poll(5, SECONDS) })
        assertFalse(approval.isWaiting)
        assertFalse("later pictures go straight through", approval.hold(10) {})
        assertTrue(access.isKnown("a"))
    }

    @Test fun `a no shows nothing, and passes soon the first time`() {
        fun refuse() { assertTrue(approval.begin("a", "Phone")); val q = questions.poll(5, SECONDS)!!; approval.hold(1) { throw AssertionError("shown") }; q.answer(false); assertEquals(false, answers.poll(5, SECONDS)) }
        refuse()
        assertFalse(approval.begin("a", "Phone"))
        now += 9_000
        refuse()
        now += 9_000
        assertFalse("the second no lasts longer", approval.begin("a", "Phone"))
        now += 60_000
        assertTrue(approval.begin("a", "Phone"))
    }

    @Test fun `the TV says once why a device was turned away`() {
        val notices = ArrayList<String>()
        access.onNotice = { notices += it }
        assertTrue(approval.begin("a", "Phone"))
        questions.poll(5, SECONDS)!!.answer(false)
        assertEquals(false, answers.poll(5, SECONDS))
        assertTrue("the owner knows what they chose", notices.isEmpty())
        repeat(5) { assertFalse(approval.begin("a", "Phone")) }
        assertEquals(1, notices.size)
        assertTrue(notices[0], notices[0].startsWith("Phone was turned away") && notices[0].contains("8 seconds") || notices[0].contains("9 seconds"))
    }

    @Test fun `a yes while another device shares invites it to try again`() {
        val notices = LinkedBlockingQueue<String>()
        access.onNotice = { notices += it }
        access.onAsk = { it?.answer(true) }
        access.askForNextTry("b", "Tablet", "AirPlay")
        assertTrue(notices.poll(5, SECONDS)!!.startsWith("Tablet may connect now"))
        assertTrue(access.isKnown("b"))
        access.onAsk = { it?.answer(false) }
        access.askForNextTry("c", "Other", "AirPlay")
        assertTrue(notices.isEmpty())
    }

    @Test fun `the same device may reconnect while the question is open, another may not`() {
        assertTrue(approval.begin("a", "Phone"))
        val question = questions.poll(5, SECONDS)!!
        approval.hold(1) { throw AssertionError("from the first try") }
        assertFalse(approval.begin("b", "Other"))
        assertTrue(approval.begin("a", "Phone"))
        val shown = LinkedBlockingQueue<Int>()
        approval.hold(1) { shown += 1 }
        question.answer(true)
        assertEquals(1, shown.poll(5, SECONDS))
        assertTrue("one question was enough", questions.isEmpty())
    }

    @Test fun `leaving takes the question away without a refusal`() {
        assertTrue(approval.begin("a", "Phone"))
        questions.poll(5, SECONDS)!!
        approval.cancel()
        assertFalse(approval.isWaiting)
        assertTrue(approval.begin("a", "Phone"))
        assertEquals("a", questions.poll(5, SECONDS)?.id)
        assertTrue(answers.isEmpty())
    }
}
