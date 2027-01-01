package io.github.pyrocklast.mot.data

import android.app.Application
import android.os.Process
import io.github.pyrocklast.mot.util.Search
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a search finds: renamed apps by either name, hidden ones by their whole name. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppEntryTest {

    private fun app(ownName: String, yourName: String = ownName) = AppEntry(
        target = AppTarget("org.example.app", "Main", null, 0L),
        label = yourName,
        ownLabel = ownName,
        user = Process.myUserHandle(),
        profile = Profile.PERSONAL,
        installedAt = 0,
    )

    private fun AppEntry.found(typed: String, hidden: Boolean = false) = isFoundBy(Search.normalize(typed), hidden)

    @Test fun `a renamed app is found by your name for it and by its own`() {
        val photos = app("Fossify Gallery", yourName = "Photos")
        assertTrue(photos.found("pho"))
        assertTrue(photos.found("gallery"))
        assertFalse(photos.found("camera"))
    }

    @Test fun `and ranked by the name that matches best`() {
        val photos = app("Fossify Gallery", yourName = "Photos")
        assertEquals(0, photos.rank("pho"))
        assertEquals(0, photos.rank("fos"))
        assertEquals(1, photos.rank("gal"))
        assertEquals(2, photos.rank("oto"))
    }

    @Test fun `a hidden app takes its whole name, accents and case aside`() {
        val cafe = app("Café Crème")
        assertFalse(cafe.found("", hidden = true))
        assertFalse(cafe.found("cafe", hidden = true))
        assertTrue(cafe.found("cafe creme", hidden = true))
        assertTrue(app("Fossify Gallery", yourName = "Photos").found("photos", hidden = true))
    }

    @Test fun `a hidden app with nothing but signs for a name stays hidden`() {
        assertFalse(app("+").found("", hidden = true))
    }
}
