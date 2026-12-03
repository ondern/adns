package com.eyalm.adns.data.security

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Random sequences of lifecycle events and prompt results. Whatever the order, the app may only
 * go from locked to unlocked through a successful result of the current prompt, or when the lock
 * is turned off. Synthetic JVM test with a seeded random generator; no device, no real prompt.
 */
class ProtectionLockStressTest {
    private class Store(var enabled: Boolean = true) : ProtectionLockStore {
        override fun isEnabled() = enabled
        override fun setEnabled(enabled: Boolean): Boolean { this.enabled = enabled; return true }
    }

    @Test
    fun `no sequence of events unlocks without a successful current prompt`() {
        repeat(40) { seed ->
            val random = Random(seed)
            var now = 1_000L
            val lock = ProtectionLockController(Store(), clock = { now }, gracePeriodMs = 30_000L)
            val issued = mutableListOf<Long>()
            val used = mutableSetOf<Long>()
            var visible = 0
            repeat(2_000) { step ->
                val before = lock.locked.value
                var legitimateUnlock = false
                when (random.nextInt(9)) {
                    0 -> { lock.onActivityStarted(); visible++ }
                    1 -> if (visible > 0) { lock.onActivityStopped(); visible-- }
                    2 -> now += random.nextLong(0, 70_000)
                    3 -> if (random.nextInt(20) == 0) now -= random.nextLong(0, 5_000)
                    4 -> lock.beginAuthentication()?.let { issued += it }
                    5, 6 -> if (issued.isNotEmpty()) {
                        val token = issued[random.nextInt(issued.size)]
                        val success = random.nextBoolean()
                        val accepted = lock.endAuthentication(token, success)
                        if (accepted) {
                            assertTrue("seed $seed step $step: accepted a failure", success)
                            assertTrue("seed $seed step $step: token used twice", used.add(token))
                            legitimateUnlock = true
                        } else {
                            used += token
                        }
                    }
                    7 -> if (issued.isNotEmpty()) lock.abandonAuthentication(issued[random.nextInt(issued.size)])
                    8 -> if (random.nextInt(10) == 0) {
                        val turnOn = random.nextBoolean()
                        lock.setEnabled(turnOn)
                        legitimateUnlock = !turnOn
                    }
                }
                val after = lock.locked.value
                if (before && !after) {
                    assertTrue("seed $seed step $step: unlocked without a successful prompt", legitimateUnlock)
                }
                if (!lock.enabled.value) assertFalse("locked while the lock is off", after)
            }
        }
    }

    @Test
    fun `a second prompt is refused while one is live and accepted after it ends`() {
        var now = 0L
        val lock = ProtectionLockController(Store(), clock = { now })
        lock.onActivityStarted()
        val first = lock.beginAuthentication()
        assertTrue(first != null)
        assertEquals(null, lock.beginAuthentication())
        lock.endAuthentication(first!!, success = false)
        assertTrue(lock.beginAuthentication() != null)
    }
}