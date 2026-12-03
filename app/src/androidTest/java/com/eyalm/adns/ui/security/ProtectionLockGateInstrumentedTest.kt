package com.eyalm.adns.ui.security

import android.app.KeyguardManager
import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.assertIsDisplayed
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import androidx.test.core.app.ApplicationProvider
import com.eyalm.adns.data.security.ProtectionLockController
import com.eyalm.adns.data.security.ProtectionLockStore
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Compose tests of the lock gate on a real Android runtime. They use a controller with an
 * in-memory store, so the app's own setting is not touched.
 *
 * The outcome depends on whether the device has a screen lock, so each test states the setup it
 * needs and is skipped otherwise. Run once on a device without a screen lock and once after
 * `adb shell locksettings set-pin 1234`. This does not enrol or use a fingerprint or face.
 */
class ProtectionLockGateInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    private class Store(var enabled: Boolean = true) : ProtectionLockStore {
        override fun isEnabled() = enabled
        override fun setEnabled(enabled: Boolean): Boolean {
            this.enabled = enabled
            return true
        }
    }

    private val deviceHasScreenLock: Boolean
        get() = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(KeyguardManager::class.java).isDeviceSecure

    private fun lockedController(store: Store = Store()): ProtectionLockController {
        var now = 0L
        val controller = ProtectionLockController(store, clock = { now })
        controller.onActivityStarted() // first foreground: starts locked
        return controller
    }

    /**
     * With a screen lock the system confirmation screen opens on top of the test activity (the
     * test activity is a plain ComponentActivity, so the combined biometric prompt is not used
     * here). Compose can then no longer be queried, so this records whether the protected content
     * was ever composed and checks the controller afterwards.
     */
    @Test
    fun protectedContentIsNeverComposedWhileLockedAndCancelDoesNotUnlock() {
        assumeTrue("needs a device with a screen lock", deviceHasScreenLock)
        val controller = lockedController()
        var contentComposed = false
        composeRule.setContent {
            ProtectionLockGate(controller) {
                SideEffect { contentComposed = true }
                Text("PROTECTED-CONTENT")
            }
        }
        Thread.sleep(3_000) // the lock screen asks for the screen lock
        assertFalse("content composed while locked", contentComposed)
        assertTrue(controller.locked.value)
        // Cancel the system screen: back out of it.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        Thread.sleep(2_000)
        assertFalse("content composed after cancel", contentComposed)
        assertTrue("cancel unlocked the app", controller.locked.value)
        assertTrue(controller.enabled.value)
    }
    @Test
    fun withoutAScreenLockTheLockTurnsItselfOffInsteadOfLockingTheOwnerOut() {
        assumeFalse("needs a device without a screen lock", deviceHasScreenLock)
        val store = Store()
        val controller = lockedController(store)
        composeRule.setContent { ProtectionLockGate(controller) { Text("PROTECTED-CONTENT") } }
        composeRule.waitForIdle()
        assert(!controller.enabled.value)
        assert(!store.enabled)
        composeRule.onNodeWithText("PROTECTED-CONTENT").assertIsDisplayed()
    }

    @Test
    fun aDisabledLockShowsContentImmediately() {
        val controller = lockedController(Store(enabled = false))
        composeRule.setContent { ProtectionLockGate(controller) { Text("PROTECTED-CONTENT") } }
        composeRule.onNodeWithText("PROTECTED-CONTENT").assertIsDisplayed()
    }
}
