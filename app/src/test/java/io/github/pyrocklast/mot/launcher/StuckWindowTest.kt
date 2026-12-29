package io.github.pyrocklast.mot.launcher

import android.app.Application
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Looper
import android.view.Display
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.TimeUnit

/**
 * Android can stop drawing the launcher without its knowing: it notices, and starts afresh. The
 * window here is Android 15's own, kept from hearing that the screen came back on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w392dp-h850dp-xhdpi")
// The home screen is laid out from its fonts' measurements, so it needs real ones
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StuckWindowTest {

    private fun launcher(category: String = Intent.CATEGORY_HOME) = Robolectric.buildActivity(
        LauncherActivity::class.java, Intent(Intent.ACTION_MAIN).addCategory(category),
    ).setup()

    private val ActivityController<LauncherActivity>.root
        get() = get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as LauncherRoot

    private fun letPass(ms: Long = 200) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    /** The launcher is left, and the screen goes off and on: the window hears both, or misses the second. */
    private fun ActivityController<LauncherActivity>.awayWhileScreenGoesOffAndOn(hearsItComeOn: Boolean) {
        pause().stop()
        val screen = shadowOf(root.display)
        screen.setState(Display.STATE_OFF)
        letPass()
        if (!hearsItComeOn) get().getSystemService(DisplayManager::class.java).unregisterDisplayListener(
            ReflectionHelpers.getField(root.rootView.parent, "mDisplayListener")
        )
        screen.setState(Display.STATE_ON)
        letPass()
    }

    /** What the launcher starts, if anything, within a second of coming back. */
    private fun ActivityController<LauncherActivity>.startsOnReturn(): Intent? {
        restart().start().resume()
        letPass(1000)
        return shadowOf(get()).nextStartedActivity
    }

    @Test fun `Android draws nothing for a window that missed the screen coming on, and it is noticed`() {
        val launcher = launcher()
        launcher.awayWhileScreenGoesOffAndOn(hearsItComeOn = false)
        launcher.startsOnReturn()
        launcher.root.invalidate()
        letPass()
        val window = launcher.root.rootView.parent
        assertEquals("screen_off", ReflectionHelpers.getField<String>(window, "mLastPerformDrawSkippedReason"))
        assertTrue(launcher.root.isStuck)
    }

    @Test fun `the launcher then starts afresh, as the Home app`() {
        val launcher = launcher()
        launcher.awayWhileScreenGoesOffAndOn(hearsItComeOn = false)
        val restart = launcher.startsOnReturn()
        assertNotNull(restart)
        assertEquals(setOf(Intent.CATEGORY_HOME), restart!!.categories)
        // Naming the class would stop Android taking it for the Home app
        assertNull(restart.component)
        assertTrue(restart.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK != 0)
    }

    @Test fun `opened from another launcher, it starts afresh as an app`() {
        val launcher = launcher(Intent.CATEGORY_LAUNCHER)
        launcher.awayWhileScreenGoesOffAndOn(hearsItComeOn = false)
        assertEquals(setOf(Intent.CATEGORY_LAUNCHER), launcher.startsOnReturn()?.categories)
    }

    @Test fun `redrawn for a new look in the same window, it still knows`() {
        val launcher = launcher()
        launcher.awayWhileScreenGoesOffAndOn(hearsItComeOn = false)
        launcher.get().setContentView(LauncherRoot(launcher.get(), null))
        assertTrue(launcher.root.isStuck)
    }

    @Test fun `having heard the screen come on, it stays as it is`() {
        val launcher = launcher()
        launcher.awayWhileScreenGoesOffAndOn(hearsItComeOn = true)
        assertNull(launcher.startsOnReturn())
    }
}
