package io.github.pyrocklast.mot.settings

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.recyclerview.widget.RecyclerView
import io.github.pyrocklast.mot.R
import io.github.pyrocklast.mot.data.AppTarget
import io.github.pyrocklast.mot.data.Prefs
import io.github.pyrocklast.mot.launcher.LauncherActivity
import io.github.pyrocklast.mot.launcher.Slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

/** Choosing an app for a spot: one list, from settings and from the home screen alike. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w392dp-h850dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChooseAppTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val maps = AppTarget("org.example.maps", "Main", null, 0L)

    @Before fun startEmpty() {
        context.getSharedPreferences("mot", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun `a long press on the time or the date opens the list`() {
        val launcher = Robolectric.buildActivity(
            LauncherActivity::class.java, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        ).setup().get()
        for ((view, slot) in listOf(R.id.clock to Slot.Clock, R.id.date to Slot.Calendar)) {
            launcher.findViewById<View>(view).performAccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, null)
            val started = shadowOf(launcher).nextStartedActivity
            val expected = AppListActivity.chooseApp(context, slot)
            assertEquals(expected.component, started.component)
            assertEquals(expected.getStringExtra("slot"), started.getStringExtra("slot"))
        }
    }

    @Test fun `its first row goes back to Android's own app`() {
        val prefs = Prefs(context)
        prefs.clockApp = maps
        val screen = Robolectric.buildActivity(
            AppListActivity::class.java, AppListActivity.chooseApp(context, Slot.Clock),
        ).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        val first = screen.findViewById<RecyclerView>(R.id.list).findViewHolderForAdapterPosition(0)
        first!!.itemView.performClick()
        assertNull(prefs.clockApp)
        assertTrue(screen.isFinishing)
    }

    @Test fun `every spot survives the trip to the list, a home app's included`() {
        val shortcut = AppTarget("org.example.maps", null, "home", 10L)
        val slots = listOf(
            Slot.Home(maps), Slot.Home(shortcut), Slot.Clock, Slot.Calendar, Slot.SwipeLeft, Slot.SwipeRight,
        )
        assertEquals(slots, slots.map { Slot.decode(it.encode()) })
    }
}
