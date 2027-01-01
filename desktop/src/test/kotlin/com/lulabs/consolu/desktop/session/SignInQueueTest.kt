package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.service.Prompt
import com.lulabs.consolu.service.SessionInfo
import com.lulabs.consolu.service.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.18.0: Connect all with hosts that ask: they take turns, and one trusted jump host key answers them all. */
class SignInQueueTest {
    private fun host(id: String, auth: HostAuth) = Host(id = id, name = id, hostname = "192.0.2.10", username = "ops", auth = auth)
    private fun info(sid: String) = SessionInfo(id = sid, host = host("h-$sid", HostAuth.AskEveryTime), state = SessionState.CONNECTING, startedAtMs = 0)

    @Test fun whoAsks() {
        val saved = setOf("ref-saved")
        assertTrue(SignInQueue.asks(host("a", HostAuth.AskEveryTime)) { it in saved })
        assertTrue(SignInQueue.asks(host("b", HostAuth.Password("ref-gone"))) { it in saved })
        assertFalse(SignInQueue.asks(host("c", HostAuth.Password("ref-saved"))) { it in saved })
        assertFalse(SignInQueue.asks(host("d", HostAuth.Key("k1"))) { it in saved })
    }

    @Test fun eachWaitsForTheOneBefore() {
        val q = SignInQueue()
        val past = HashSet<String>()
        val held = HashSet<String>()
        assertFalse(q.busy { it in past })
        q.start("t1", 0)
        assertTrue(q.busy { it in past })
        q.hold("t2"); held += "t2"
        q.hold("t3"); held += "t3"
        assertEquals(listOf("t2", "t3"), q.waiting())
        // t1 is still asking: nobody dials
        assertNull(q.next(1_000, { it in past }, { it in held }))
        // t1 answered: t2 dials, t3 still waits for t2
        past += "t1"
        assertEquals("t2", q.next(2_000, { it in past }, { it in held })); held -= "t2"
        assertNull(q.next(3_000, { it in past }, { it in held }))
        past += "t2"
        assertEquals("t3", q.next(4_000, { it in past }, { it in held })); held -= "t3"
        assertFalse(q.idle())
        past += "t3"
        assertNull(q.next(5_000, { it in past }, { it in held }))
        assertTrue(q.idle())
    }

    @Test fun aClosedOrOpenedTabLeavesTheQueueAndALongSignInStopsHoldingUp() {
        val q = SignInQueue()
        q.start("t1", 0)
        q.hold("t2"); q.hold("t3")
        val held = hashSetOf("t3")           // t2 was closed (or shown, so it dialled itself)
        assertNull(q.next(1_000, { false }, { it in held }))
        assertEquals(listOf("t3"), q.waiting())
        // t1 never finishes: after MAX_WAIT_MS the next one goes anyway
        assertEquals("t3", q.next(SignInQueue.MAX_WAIT_MS + 1, { false }, { it in held }))
    }

    @Test fun oneTrustedKeyAnswersTheSameQuestionFromOtherHosts() {
        val book = PromptBook()
        val a = Prompt.HostKey(info("s1"), "gate-id", "ssh-ed25519", "SHA256:aaa")
        val b = Prompt.HostKey(info("s2"), "gate-id", "ssh-ed25519", "SHA256:aaa")
        val otherKey = Prompt.HostKey(info("s3"), "gate-id", "ssh-ed25519", "SHA256:bbb")
        val otherHost = Prompt.HostKey(info("s4"), "db-id", "ssh-ed25519", "SHA256:aaa")
        val pw = Prompt.Password(info("s5"), "Password:", false)
        for (p in listOf(a, b, otherKey, otherHost, pw)) assertFalse(book.offered(p, 0))
        a.accept()
        assertEquals(listOf(b), book.trust(a, listOf(a, b, otherKey, otherHost, pw), 1_000))
        // one that comes in a moment later is answered too; a different key, or much later, still asks
        assertTrue(book.offered(Prompt.HostKey(info("s6"), "gate-id", "ssh-ed25519", "SHA256:aaa"), 2_000))
        assertFalse(book.offered(Prompt.HostKey(info("s7"), "gate-id", "ssh-ed25519", "SHA256:bbb"), 2_000))
        assertFalse(book.offered(Prompt.HostKey(info("s8"), "gate-id", "ssh-ed25519", "SHA256:aaa"), 1_000 + PromptBook.TRUST_MS + 1))
    }

    @Test fun aSessionIsDoneAskingOnceItsQuestionsAreAnswered() {
        val book = PromptBook()
        val p = Prompt.Password(info("s1"), "Password:", false)
        assertFalse(book.answered("s1", emptyList()))        // hasn't asked yet
        book.offered(p, 0)
        assertFalse(book.answered("s1", listOf(p)))
        p.submit("x".toCharArray(), save = false)
        assertTrue(book.answered("s1", listOf(p)))
        assertTrue(book.answered("s1", emptyList()))
        book.forget("s1")
        assertFalse(book.answered("s1", emptyList()))
    }

    /** 1.19.0 (review S2): a jump host on the way that asks makes the host behind it ask too. */
    @Test fun aJumpHostThatAsksCounts() {
        val saved = setOf("ref-saved")
        val gatePw = host("gate-pw", HostAuth.AskEveryTime)
        val gateKey = host("gate-key", HostAuth.Key("k1"))
        val gateSaved = host("gate-saved", HostAuth.Password("ref-saved"))
        val hosts = listOf(gatePw, gateKey, gateSaved).associateBy { it.id }
        fun behind(id: String, vararg via: String) = host(id, HostAuth.Key("k2")).copy(route = Route.Jump(via.toList()))
        assertTrue(SignInQueue.asks(behind("t1", "gate-pw"), { hosts[it] }) { it in saved })
        assertFalse(SignInQueue.asks(behind("t2", "gate-key"), { hosts[it] }) { it in saved })
        assertFalse(SignInQueue.asks(behind("t3", "gate-saved"), { hosts[it] }) { it in saved })
        assertTrue(SignInQueue.asks(behind("t4", "gate-key", "gate-pw"), { hosts[it] }) { it in saved })
        // a typed-in hop (user@host) has nothing saved: it asks
        assertTrue(SignInQueue.asks(behind("t5", "ssh://ops@192.0.2.7:22"), { hosts[it] }) { it in saved })
        // a hop that can't be found: the chain won't dial, so it doesn't hold anyone up
        assertFalse(SignInQueue.asks(behind("t6", "gone"), { hosts[it] }) { it in saved })
    }

    /** 1.19.0 (review S1): trust is recorded before the open questions are read, and checked again for a late one. */
    @Test fun aQuestionThatArrivesWhileTrustingIsNotAskedAgain() {
        val book = PromptBook()
        val a = Prompt.HostKey(info("s1"), "gate-id", "ssh-ed25519", "SHA256:aaa")
        val late = Prompt.HostKey(info("s2"), "gate-id", "ssh-ed25519", "SHA256:aaa")
        assertFalse(book.offered(a, 0))
        assertFalse(book.offered(late, 0))   // came in before the trust, but after any snapshot the caller took
        book.markTrusted(a, 500)
        assertTrue(book.trustedNow(late, 600))
        assertEquals(listOf(late), book.sameKey(a, listOf(a, late)))
        assertFalse(book.trustedNow(Prompt.Password(info("s3"), "Password:", false), 600))
        assertFalse(book.trustedNow(late, 500 + PromptBook.TRUST_MS + 1))
    }

    /** 1.19.0 (review S7): several sessions saving the same trusted key at once leave one known-hosts entry. */
    @Test fun trustingTheSameKeyFromManyThreadsKeepsOneEntry() {
        val dir = java.nio.file.Files.createTempDirectory("kh119").toFile()
        try {
            val store = com.lulabs.consolu.data.KnownHostsStore(java.io.File(dir, "known_hosts.json"), com.lulabs.consolu.data.Notifier { it.run() })
            val blob = ByteArray(51) { it.toByte() }
            val start = java.util.concurrent.CountDownLatch(1)
            val threads = (1..8).map { Thread { start.await(); store.trust("gate:22", "ssh-ed25519", blob, "gate") } }
            threads.forEach { it.start() }
            start.countDown()
            threads.forEach { it.join(10_000) }
            assertEquals(1, store.all().size)
            assertEquals(1, com.lulabs.consolu.data.KnownHostsStore(java.io.File(dir, "known_hosts.json"), com.lulabs.consolu.data.Notifier { it.run() }).all().size)
        } finally { dir.deleteRecursively() }
    }
}
