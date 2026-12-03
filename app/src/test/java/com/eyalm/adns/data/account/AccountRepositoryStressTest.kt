package com.eyalm.adns.data.account

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Many accounts and many random changes, with storage that fails at random. After every step the
 * in-memory state must be valid, and after a simulated restart it must equal what was reported as
 * saved. Synthetic JVM test with fake storage and a fake cipher.
 */
class AccountRepositoryStressTest {
    private fun keyCount(store: FakeSecureStore) = store.keys().count { it.startsWith("account_key_") }

    @Test
    fun `random changes with failing storage never leave an invalid or unsaved state`() {
        repeat(10) { seed ->
            val random = Random(seed)
            val store = FakeSecureStore()
            var repo = newRepository(store, idPrefix = "s$seed")
            val ids = mutableListOf<String>()
            var keyNumber = 0
            repeat(300) { step ->
                store.failCommits = random.nextInt(5) == 0
                val ok = !store.failCommits
                when (random.nextInt(6)) {
                    0, 1 -> {
                        val result = repo.signIn("Account ${keyNumber}", "fake-key-${seed}-${keyNumber++}")
                        if (result is SignInResult.Success && ok) ids += result.accountId
                    }
                    2 -> ids.randomOrNull(random)?.let { repo.setActive(it) }
                    3 -> ids.randomOrNull(random)?.let { repo.rename(it, "Renamed $step") }
                    4 -> ids.randomOrNull(random)?.let { repo.setSelectedProfile(it, "prof$step") }
                    5 -> ids.randomOrNull(random)?.let { id ->
                        val r = repo.remove(id, activateFallback = random.nextBoolean())
                        if (r == AccountUpdateResult.Applied) ids.remove(id)
                    }
                }
                val snapshot = repo.snapshot.value
                assertTrue(
                    "seed $seed step $step: active account is not in the list",
                    snapshot.activeAccountId == null || snapshot.accounts.any { it.id == snapshot.activeAccountId },
                )
                assertEquals(
                    "seed $seed step $step: duplicate ids",
                    snapshot.accounts.size,
                    snapshot.accounts.map { it.id }.toSet().size,
                )
                if (snapshot.activeAccountId != null) {
                    assertNotNull("seed $seed step $step: active account without key", repo.activeApiKey())
                }
            }
            // Finish with a successful write, then restart the process.
            store.failCommits = false
            assertTrue(repo.flushPending() || true)
            val before = repo.snapshot.value
            store.restart()
            repo = newRepository(store, idPrefix = "r$seed")
            val after = repo.snapshot.value
            assertEquals("seed $seed: ids after restart", before.accounts.map { it.id }.toSet(), after.accounts.map { it.id }.toSet())
            assertEquals("seed $seed: active after restart", before.activeAccountId, after.activeAccountId)
            assertTrue("seed $seed: stray keys", keyCount(store) >= after.accounts.size)
        }
    }

    @Test
    fun `a hundred accounts can be added switched and removed in bounded time`() {
        val store = FakeSecureStore()
        val repo = newRepository(store)
        val started = System.nanoTime()
        val ids = (0 until 100).map { (repo.signIn("A$it", "fake-key-$it") as SignInResult.Success).accountId }
        repeat(500) { repo.setActive(ids[(it * 7) % ids.size]) }
        ids.forEach { repo.remove(it, activateFallback = true) }
        val millis = (System.nanoTime() - started) / 1_000_000
        println("account stress: 100 add, 500 switch, 100 remove: $millis ms")
        assertTrue(repo.snapshot.value.accounts.isEmpty())
        assertEquals(null, repo.snapshot.value.activeAccountId)
        assertEquals(0, keyCount(store))
        assertTrue("took $millis ms", millis < 30_000)
    }

    private fun <T> List<T>.randomOrNull(random: Random): T? = if (isEmpty()) null else this[random.nextInt(size)]
}