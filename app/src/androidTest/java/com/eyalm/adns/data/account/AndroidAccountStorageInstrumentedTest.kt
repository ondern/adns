package com.eyalm.adns.data.account

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the account storage on a real Android runtime: SharedPreferences, the Android Keystore
 * and Tink. These are the parts the JVM tests replace with fakes. The API keys are made up.
 */
@RunWith(AndroidJUnit4::class)
class AndroidAccountStorageInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    // Same values as the storage format uses; they are internal to the app module.
    private val INDEX_KEY_NAME = "accounts_v1"
    private val BACKUP_KEY = "accounts_v1_unreadable_backup"
    private val KEY_PREFIX_NAME = "account_key_"
    private val prefsName = "adns_instrumented_test_secure_prefs"
    private val cipher = TinkSecretCipher(context)

    private fun newStore() = SharedPreferencesSecureStore(
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    )

    private fun newRepository() = NextDnsAccountRepository(newStore(), cipher)

    @Before
    @After
    fun clear() {
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun cipherRoundTripsAndRejectsWrongContextOrTampering() {
        val sealed = cipher.encrypt("fake-key-0001", "ctx-a")
        assertFalse(sealed.contains("fake-key-0001"))
        assertEquals("fake-key-0001", cipher.decrypt(sealed, "ctx-a"))
        assertNull(cipher.decrypt(sealed, "ctx-b"))
        assertNull(cipher.decrypt(sealed.dropLast(4) + "AAAA", "ctx-a"))
        assertNull(cipher.decrypt("not base64 at all", "ctx-a"))
    }

    @Test
    fun accountsSurviveARestartAndNothingIsStoredInPlainText() {
        val first = newRepository()
        val a = first.signIn("Work", "fake-key-AAAA-1111") as SignInResult.Success
        val b = first.signIn("Home", "fake-key-BBBB-2222") as SignInResult.Success
        assertEquals("fake-key-BBBB-2222", first.activeApiKey())

        // A new repository over the same storage, like a new process.
        val second = newRepository()
        assertEquals(2, second.snapshot.value.accounts.size)
        assertEquals(b.accountId, second.snapshot.value.activeAccountId)
        assertEquals("fake-key-BBBB-2222", second.activeApiKey())
        assertEquals(AccountUpdateResult.Applied, second.setActive(a.accountId))
        assertEquals("fake-key-AAAA-1111", second.activeApiKey())

        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val everything = prefs.all.entries.joinToString("\n") { "${it.key}=${it.value}" }
        assertFalse(everything.contains("fake-key-AAAA-1111"))
        assertFalse(everything.contains("fake-key-BBBB-2222"))
        assertFalse(everything.contains("Work"))
        assertFalse(everything.contains("Home"))
    }

    @Test
    fun removingAnAccountDeletesItsKey() {
        val repo = newRepository()
        val a = repo.signIn("Work", "fake-key-AAAA-1111") as SignInResult.Success
        repo.signIn("Home", "fake-key-BBBB-2222")
        val keysBefore = newStore().keys().filter { it.startsWith(KEY_PREFIX_NAME) }
        assertEquals(2, keysBefore.size)
        assertEquals(AccountUpdateResult.Applied, repo.remove(a.accountId, activateFallback = false))
        assertEquals(1, newStore().keys().count { it.startsWith(KEY_PREFIX_NAME) })
        assertEquals(1, newRepository().snapshot.value.accounts.size)
    }

    @Test
    fun anUnreadableIndexKeepsEveryKeyAndIsNeverOverwritten() {
        val repo = newRepository()
        repo.signIn("Work", "fake-key-AAAA-1111")
        val keysBefore = newStore().keys().filter { it.startsWith(KEY_PREFIX_NAME) }.toSet()
        assertEquals(1, keysBefore.size)

        // Damage the encrypted index the way a failed restore or a lost Keystore key would.
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val original = prefs.getString(INDEX_KEY_NAME, null)
        assertNotNull(original)
        assertTrue(prefs.edit().putString(INDEX_KEY_NAME, "damaged").commit())

        val reopened = newRepository()
        assertTrue(reopened.snapshot.value.accounts.isEmpty())
        assertNull(reopened.activeApiKey())
        // The encrypted keys are still there; nothing was cleaned up.
        assertEquals(keysBefore, newStore().keys().filter { it.startsWith(KEY_PREFIX_NAME) }.toSet())

        // A new sign-in must not destroy the damaged index: it is kept in a backup slot.
        reopened.signIn("Other", "fake-key-CCCC-3333")
        assertEquals("damaged", prefs.getString(BACKUP_KEY, null))
        assertTrue(keysBefore.all { newStore().keys().contains(it) })
    }
}
