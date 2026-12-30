package io.github.pyrocklast.mot.launcher

import android.app.Application
import android.app.role.RoleManager
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** Which presses of the recent apps button count as unanswered, and what is done about them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecentsButtonTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val launcher = Robolectric.buildActivity(ComponentActivity::class.java)
    private var hasButtons = true

    @Before fun openLauncher() {
        shadowOf(app.getSystemService(RoleManager::class.java)).addHeldRole(RoleManager.ROLE_HOME)
        launcher.create()
        RecentsButton(launcher.get()) { hasButtons }
        launcher.start().resume()
    }

    private fun letPass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    @Suppress("DEPRECATION")
    private fun announce(reason: String) {
        app.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS).putExtra("reason", reason))
        letPass(100)
    }

    private fun press() = announce("recentapps")

    /** The packages whose home screens were opened, in order: Robolectric hands back the latest first. */
    private fun homesOpened() = generateSequence { shadowOf(app).nextStartedActivity }
        .onEach { assertEquals(setOf(Intent.CATEGORY_HOME), it.categories) }
        .map { it.`package` }.toList().reversed()

    /** Android's home screen covers the launcher, which then comes back. */
    private fun beFreed() {
        letPass(1500)
        launcher.pause().stop()
        letPass(2000)
        homesOpened()
        launcher.restart().start().resume()
    }

    @Test fun `an unanswered press opens the phone's own home screen twice, then comes back`() {
        press()
        letPass(5000)
        assertEquals(listOf(PHONES, PHONES, app.packageName), homesOpened())
    }

    @Test fun `an answered press is left alone, even when you're back at once`() {
        press()
        launcher.pause()
        launcher.resume()
        letPass(5000)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun `an answer can come before the news of the press`() {
        launcher.pause()
        press()
        letPass(5000)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun `the Home button and the gesture bar are not it`() {
        announce("homekey")
        hasButtons = false
        press()
        letPass(5000)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun `Home pressed on the way comes back for good`() {
        press()
        letPass(1500)
        launcher.pause().stop()
        launcher.restart().start().resume()
        letPass(5000)
        assertEquals(listOf(PHONES), homesOpened())
    }

    @Test fun `still stuck after that, the phone's launcher is shown for you to force stop`() {
        press()
        beFreed()
        press()
        letPass(5000)
        val shown = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shown.action)
        assertEquals("package:$PHONES", shown.dataString)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun `stuck again another day, it is freed again`() {
        press()
        beFreed()
        press()
        launcher.pause()
        letPass(5000)
        launcher.resume()
        press()
        letPass(5000)
        assertEquals(listOf(PHONES, PHONES, app.packageName), homesOpened())
    }

    private companion object {
        const val PHONES = "com.android.launcher3"
    }
}
