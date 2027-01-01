package io.github.pyrocklast.mot.launcher

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import io.github.pyrocklast.mot.R
import io.github.pyrocklast.mot.data.AppEntry
import io.github.pyrocklast.mot.data.AppTarget
import io.github.pyrocklast.mot.data.Prefs
import io.github.pyrocklast.mot.data.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** Removing an app from the home screen, or hiding one, can be undone until you do something else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w392dp-h850dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UndoTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(context)
    private val launcher by lazy {
        Robolectric.buildActivity(
            LauncherActivity::class.java, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        ).setup()
    }
    private val menu get() = ReflectionHelpers.getField<AppMenu>(launcher.get(), "menu")
    private val drawer get() = ReflectionHelpers.getField<Drawer>(launcher.get(), "drawer")
    private val line get() = launcher.get().findViewById<View>(R.id.undo)
    private val text get() = launcher.get().findViewById<TextView>(R.id.undoText)
    private val button get() = launcher.get().findViewById<TextView>(R.id.undoButton)

    private fun target(name: String) = AppTarget("org.example.$name", "Main", null, 0L)
    private val maps = target("maps")
    private val mail = target("mail")
    private val music = target("music")

    private fun app(name: String) = AppEntry(
        target = maps, label = name, ownLabel = name,
        user = Process.myUserHandle(), profile = Profile.PERSONAL, installedAt = 0,
    )

    @Before fun threeApps() {
        context.getSharedPreferences("mot", Context.MODE_PRIVATE).edit().clear().commit()
        prefs.homeApps = listOf(maps, mail, music)
    }

    private fun letPass() = shadowOf(Looper.getMainLooper()).idle()

    private fun remove(target: AppTarget) {
        menu.removeFromHome(target) {}
        letPass()
    }

    private fun hide(name: String) {
        menu.hide(app(name)) {}
        letPass()
    }

    private fun touch(x: Int, y: Int) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL)) {
            launcher.get().dispatchTouchEvent(MotionEvent.obtain(now, now, action, x.toFloat(), y.toFloat(), 0))
        }
        letPass()
    }

    @Test fun `a removed app goes back to its place`() {
        remove(mail)
        assertEquals(listOf(maps, music), prefs.homeApps)
        assertTrue(line.isVisible)
        button.performClick()
        assertEquals(listOf(maps, mail, music), prefs.homeApps)
        assertFalse(line.isVisible)
    }

    @Test fun `a hidden app is shown again`() {
        hide("Maps")
        assertEquals(setOf(maps.appKey), prefs.hiddenApps)
        button.performClick()
        assertEquals(emptySet<String>(), prefs.hiddenApps)
        assertFalse(line.isVisible)
    }

    @Test fun `hiding says where hidden apps are the first time, then just the name`() {
        hide("Maps")
        assertTrue(text.text.toString(), text.text.contains(context.getString(R.string.hidden_apps)))
        hide("Maps")
        assertEquals("Maps hidden", text.text.toString())
    }

    @Test fun `it stays until you touch something else`() {
        remove(mail)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(5))
        touch(line.left + 8, line.top + 8)
        assertTrue(line.isVisible)
        touch(line.left + 8, line.top - 8)
        assertFalse(line.isVisible)
    }

    @Test fun `it goes when you open or close the drawer, or leave`() {
        remove(mail)
        drawer.open()
        assertFalse(line.isVisible)
        hide("Maps")
        drawer.close()
        assertFalse(line.isVisible)
        remove(music)
        launcher.pause().stop()
        assertFalse(line.isVisible)
    }

    @Test fun `it goes when you type a search`() {
        drawer.open()
        hide("Maps")
        launcher.get().findViewById<TextView>(R.id.search).text = "ma"
        assertFalse(line.isVisible)
    }

    private fun assertFits() {
        val root = line.parent as View
        assertTrue("on screen", line.left >= 0 && line.right <= root.width && line.top >= 0 && line.bottom <= root.height)
        assertTrue("button inside", button.right <= line.width && button.bottom <= line.height)
        assertTrue("text clear of the button", text.right <= button.left)
        val target = 48 * context.resources.displayMetrics.density
        assertTrue("big enough to tap", button.width >= target && button.height >= target)
        assertEquals("button on one line", 1, button.lineCount)
        assertTrue("all the text shows", text.layout.height <= text.height - text.paddingTop - text.paddingBottom)
    }

    @Test fun `upright it's as wide as the screen allows`() {
        remove(mail)
        assertFits()
        val margin = (12 * context.resources.displayMetrics.density).toInt()
        assertEquals((line.parent as View).width - 2 * margin, line.width)
    }

    @Test @Config(qualifiers = "fr-w320dp-h640dp-xhdpi") fun `long names and very large text fit a small screen`() {
        RuntimeEnvironment.setFontScale(2f)
        prefs.hiddenBefore = true
        hide("Une application au nom vraiment très long")
        assertFits()
    }

    @Test @Config(qualifiers = "w850dp-h392dp-land-xhdpi") fun `on its side Undo stays beside the words`() {
        remove(mail)
        assertFits()
        assertEquals((400 * context.resources.displayMetrics.density).toInt(), line.width)
    }
}
