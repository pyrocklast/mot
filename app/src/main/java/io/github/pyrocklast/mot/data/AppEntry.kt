package io.github.pyrocklast.mot.data

import android.os.UserHandle
import io.github.pyrocklast.mot.util.Search

/** Which profile an app belongs to. Work covers any profile other than yours and Private Space. */
enum class Profile { PERSONAL, WORK, PRIVATE }

/** An app or pinned shortcut as the drawer and home screen show it. */
data class AppEntry(
    val target: AppTarget,
    /** The name shown: the one you chose, or else the app's own. */
    val label: String,
    /** The app's own name. */
    val ownLabel: String,
    val user: UserHandle,
    val profile: Profile,
    /** When the app was installed (0 for shortcuts); the drawer marks it for a day. */
    val installedAt: Long,
) {
    /** Installed in the last 24 hours. */
    fun isNew(now: Long): Boolean = installedAt > 0 && now - installedAt in 0 until NEW_FOR_MS

    val key: String get() = target.key

    /** For your name for it and hiding it; see [AppTarget.appKey]. */
    val appKey: String get() = target.appKey

    /** What search finds it by: the name shown, and the app's own if you've renamed it. */
    private val searchNames = listOf(label, ownLabel).distinct().map { Search.Name(it) }

    /**
     * Whether a search finds it, [query] being normalised. An app you've [hidden] takes its whole
     * name, as a hidden Private Space does.
     */
    fun isFoundBy(query: String, hidden: Boolean = false): Boolean =
        if (hidden) query.isNotEmpty() && searchNames.any { it.text == query }
        else searchNames.any { Search.matches(it.text, query) }

    /** [Search.rank] for whichever of its names matches best. */
    fun rank(query: String): Int = searchNames.minOf { Search.rank(it.text, it.words, query) }

    private companion object {
        const val NEW_FOR_MS = 24 * 60 * 60 * 1000L
    }
}
