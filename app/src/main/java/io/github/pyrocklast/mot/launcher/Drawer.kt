package io.github.pyrocklast.mot.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.os.SystemClock
import android.text.Editable
import android.text.Spannable
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.github.pyrocklast.mot.R
import io.github.pyrocklast.mot.data.AppEntry
import io.github.pyrocklast.mot.data.AppRepository
import io.github.pyrocklast.mot.data.Prefs
import io.github.pyrocklast.mot.data.Profile
import io.github.pyrocklast.mot.databinding.ActivityLauncherBinding
import io.github.pyrocklast.mot.util.Apps
import io.github.pyrocklast.mot.util.HomeFit
import io.github.pyrocklast.mot.util.Search
import io.github.pyrocklast.mot.util.alignInk

/**
 * The app drawer, a panel over the home screen. It lists your apps for opening, or, when
 * [open] is given a [Slot], for choosing the app that spot opens.
 */
class Drawer(
    private val activity: Activity,
    private val binding: ActivityLauncherBinding,
    private val prefs: Prefs,
    private val repo: AppRepository,
    private val menu: AppMenu,
    /** An app was chosen for a spot, or put on the home screen or taken off it. */
    private val redrawHome: () -> Unit,
    /** How many apps the home screen has room for. */
    private val homeCapacity: () -> Int,
    private val openSettings: () -> Unit,
) {
    var isOpen = false
        private set

    /** Unlocking Private Space shows Android's lock screen; the drawer stays open behind it. */
    var keepOpenWhileAway = false
        private set

    /** Back from Android's lock screen (or anywhere else): the next trip away closes the drawer again. */
    fun onLauncherResumed() {
        keepOpenWhileAway = false
    }

    private var choosingFor: Slot? = null

    /** Showing Private Space's apps instead of yours. */
    private var inPrivateSpace = false

    /**
     * When Private Space was last unlocked from the drawer, to open it once it is. Cancelling
     * Android's lock screen leaves this set, so it only counts for a short while, and never
     * after the drawer is closed or opened again.
     */
    private var unlockRequestedAt = NO_REQUEST
    private val search = binding.search
    private val list = binding.appList

    /**
     * Whether you've moved the list yourself. Until you have, it stays at the top as it fills:
     * apps arriving, or a package installed while you look, shouldn't take you somewhere you
     * didn't ask to be. Once you've scrolled, your place is yours until the list is a new one.
     */
    private var userScrolled = false

    private val nameSizePx = HomeFit.appNameSizePx(activity, prefs)

    private val adapter = DrawerAdapter(
        nameSizePx = nameSizePx,
        onClick = ::onRowClick,
        onLongClick = ::onRowLongClick,
    )

    // Touches on the drawer's empty space stay in the drawer (they'd reach the home screen
    // underneath otherwise), and a swipe down there closes it
    private val swipeDown = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val start = e1 ?: return false
            if (e2.y - start.y > 0 && velocityY > 0 && velocityY > kotlin.math.abs(velocityX)) close()
            return true
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    private fun onDrawerTouch(@Suppress("UNUSED_PARAMETER") view: View, event: MotionEvent): Boolean {
        swipeDown.onTouchEvent(event)
        return true
    }

    init {
        // TalkBack says where you've arrived when the drawer appears. What order things come
        // in it needn't be told: the word, the search box and the list are read in the order
        // they are written in, which is the order they appear in
        ViewCompat.setAccessibilityPaneTitle(binding.drawer, activity.getString(R.string.app_drawer))
        // A text box shows focus with its caret. Touch has no focus to show, and a caret
        // blinking under the hint only adds movement nobody asked for.
        search.isCursorVisible = !search.isInTouchMode
        search.viewTreeObserver.addOnTouchModeChangeListener { inTouchMode ->
            search.isCursorVisible = !inTouchMode
        }
        binding.drawer.setOnTouchListener(::onDrawerTouch)
        binding.drawerSettings.setOnClickListener {
            close()
            openSettings()
        }
        // A word that does something is still a button, and TalkBack should say so, as it did
        // when this was one
        binding.drawerSettings.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        }
        list.adapter = adapter
        list.itemAnimator = null
        list.layoutManager = object : LinearLayoutManager(activity) {
            // Pulling down past the top of the list closes the drawer
            override fun scrollVerticallyBy(dy: Int, recycler: RecyclerView.Recycler, state: RecyclerView.State): Int {
                val scrolled = super.scrollVerticallyBy(dy, recycler, state)
                if (dy - scrolled < -OVERSCROLL_TO_CLOSE && list.scrollState == RecyclerView.SCROLL_STATE_DRAGGING) close()
                return scrolled
            }
        }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                // The keyboard makes way while you scroll, and comes back when you're at the top again
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    userScrolled = true
                    hideKeyboard()
                }
                else if (newState == RecyclerView.SCROLL_STATE_IDLE && !recyclerView.canScrollVertically(-1) && isOpen)
                    showKeyboardIfWanted()
            }
        })

        search.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, nameSizePx)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                // What you type makes a new list, which starts at the top wherever you'd scrolled to
                userScrolled = false
                if (isOpen) update(typed = true)
            }
        })
        // Enter opens the first app listed
        search.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_GO) return@setOnEditorActionListener false
            adapter.currentList.firstOrNull { it is DrawerRow.App }?.let { onRowClick(it, search) }
            true
        }

        // Room for the navigation bar, or the keyboard when it's open. On its side, a phone's
        // cutout and navigation bar are beside the list, and the drawer keeps clear of them as
        // the home screen does, so the search box still starts where the time does
        ViewCompat.setOnApplyWindowInsetsListener(binding.drawer) { view, insets ->
            val bottom = maxOf(
                insets.getInsets(WindowInsetsCompat.Type.ime()).bottom,
                insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom,
            )
            val top = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            ).top
            val sides = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(left = sides.left, top = top, right = sides.right, bottom = bottom)
            placeHeader(top)
            insets
        }
        placeHeader(binding.drawer.paddingTop)
    }

    /**
     * Puts the search box on the line the time is on, so that opening the drawer puts "Search"
     * where the time was, and the word "Settings" on its own line in the room above it. The
     * drawer's top padding already holds the status bar's room, so both are placed under it.
     *
     * That room is about 42 dp on this phone, which holds the word and its text comfortably but
     * not the 48 dp anything you tap must be: the word's target reaches a little way up behind
     * the status bar, where there is nothing to press. Where the word really doesn't fit — a
     * large text size, or names big enough to pull the time's line up — it takes the room it
     * needs and the search box moves down rather than the two overlapping.
     */
    private fun placeHeader(topInset: Int = binding.drawer.paddingTop) {
        val fit = HomeFit.forWindow(activity, prefs)
        val settings = binding.drawerSettings
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        settings.measure(unspecified, unspecified)
        // The word's box sits directly on top of the search box, its text in the middle of it.
        // The text starts half the difference down, so this is where the box must end for the
        // text to clear the status bar; the room above the search box is usually more than that
        val clears = (settings.measuredHeight + settings.lineHeight + 1) / 2
        val top = maxOf(fit.searchTop - topInset, clears)
        val params = search.layoutParams as ViewGroup.MarginLayoutParams
        if (params.topMargin != top) {
            params.topMargin = top
            search.layoutParams = params
        }
        settings.translationY = (top - settings.measuredHeight).toFloat()
    }

    fun open(slot: Slot? = null, query: String? = null) {
        choosingFor = slot
        binding.drawerSettings.isVisible = slot == null
        placeHeader()
        isOpen = true
        inPrivateSpace = false
        unlockRequestedAt = NO_REQUEST
        search.text = null
        setSearchHint()
        userScrolled = false
        update()
        if (query != null) {
            search.setText(query)
            search.setSelection(query.length)
        }

        binding.drawer.isVisible = true
        binding.drawer.alpha = 0f
        binding.drawer.animate().alpha(1f).setDuration(OPEN_MS).start()
        // Only the wallpaper shows through, not the home screen
        binding.home.animate().alpha(0f).setDuration(OPEN_MS).start()
        settleAfter(OPEN_MS)
        // The rows rise into place while the keyboard comes up
        list.scheduleLayoutAnimation()
        showKeyboardIfWanted()
    }

    fun close(animate: Boolean = true) {
        if (!isOpen) return
        isOpen = false
        choosingFor = null
        inPrivateSpace = false
        unlockRequestedAt = NO_REQUEST
        keepOpenWhileAway = false
        menu.dismiss()
        hideKeyboard()
        binding.drawerEmpty.removeCallbacks(showLoading)
        binding.drawerEmpty.isVisible = false
        search.text = null
        // Focus follows the screen you're on: it would be left on a hidden box otherwise
        if (!binding.home.isInTouchMode) binding.home.requestFocus()
        binding.home.isInvisible = false
        if (animate) {
            binding.drawer.animate().alpha(0f).setDuration(CLOSE_MS).start()
            binding.home.animate().alpha(1f).setDuration(CLOSE_MS).start()
            settleAfter(CLOSE_MS)
        } else {
            settle()
        }
    }

    /**
     * What the drawer and the home screen actually look like, from whether the drawer is open.
     *
     * The fades are decoration. One that doesn't finish — cancelled by the next gesture, or by
     * the window changing under it — used to leave the drawer open at no opacity: working, since
     * a see-through view still takes taps, but never drawn, so the home screen appeared stuck
     * with the keyboard over it. So the state is set outright a moment after each fade, and
     * again whenever the launcher comes back to the front.
     */
    fun settle() {
        binding.drawer.removeCallbacks(settleRunnable)
        binding.drawer.animate().cancel()
        binding.home.animate().cancel()
        if (isOpen) {
            binding.drawer.isVisible = true
            binding.drawer.alpha = 1f
            binding.drawer.scaleX = 1f
            binding.drawer.scaleY = 1f
            binding.home.isInvisible = true
        } else {
            hideDrawer()
            binding.home.isInvisible = false
            binding.home.alpha = 1f
        }
    }

    private val settleRunnable = Runnable { settle() }

    private fun settleAfter(animation: Long) {
        binding.drawer.removeCallbacks(settleRunnable)
        binding.drawer.postDelayed(settleRunnable, animation + SETTLE_AFTER_MS)
    }

    private fun hideDrawer() {
        binding.drawer.isVisible = false
        // The next opening starts from an empty list rather than this one (often a search's few
        // matches), so it fills from the top instead of keeping a row from last time in view
        adapter.submitList(null)
        // Undo any shrinking from a back gesture
        binding.drawer.scaleX = 1f
        binding.drawer.scaleY = 1f
    }

    /** Back: from Private Space to your apps, otherwise closes the drawer. */
    fun back() {
        if (inPrivateSpace) showPrivateSpace(false) else close()
    }

    /** Android's back gesture in progress (0 to 1): the drawer shrinks and fades a little, following it. */
    fun backProgress(progress: Float) {
        // Back from Private Space doesn't close the drawer, so nothing shrinks
        if (!isOpen || inPrivateSpace) return
        binding.drawer.removeCallbacks(settleRunnable)
        val scale = 1f - BACK_SHRINK * progress
        binding.drawer.scaleX = scale
        binding.drawer.scaleY = scale
        binding.drawer.alpha = 1f - BACK_FADE * progress
    }

    /** The back gesture was let go of without going back: the drawer returns to full size. */
    fun backCancelled() {
        if (!isOpen) return
        binding.drawer.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(CLOSE_MS).start()
        settleAfter(CLOSE_MS)
    }

    /**
     * Rebuilds the list from the current apps, hidden apps and search. Unless you've scrolled it
     * yourself, it ends up at the top once the new list is in: rows added above where you are
     * keep the row you were looking at in place, which on the first opening left the drawer
     * showing the end of the list, the apps having arrived above the Private space row.
     */
    fun update(typed: Boolean = false) {
        if (!isOpen) return
        val apps = repo.apps.value.orEmpty()
        val space = repo.privateSpace.value
        val unlocked = space != null && !space.locked
        // Unlocked from here: go in. Locked (here, from quick settings or by Android): come out.
        val unlockRequested = unlockRequestedAt != NO_REQUEST &&
            SystemClock.elapsedRealtime() - unlockRequestedAt < UNLOCK_WAIT_MS
        if (unlockRequested && unlocked) {
            unlockRequestedAt = NO_REQUEST
            showPrivateSpace(true)
            return
        }
        if (inPrivateSpace && !unlocked) {
            showPrivateSpace(false)
            return
        }

        val query = Search.normalize(search.text ?: "")
        val choosing = choosingFor != null
        val hidden = if (choosing) emptySet() else prefs.hiddenApps
        // Choosing a home app, the ones already there aren't offered again
        val onHome = if (choosingFor is Slot.Home) prefs.homeApps.toSet() else emptySet()
        val now = System.currentTimeMillis()

        // Your apps, then a small "Private space" row; or Private Space's apps, then "Lock".
        // The two never mix, in the list or in search.
        val rows = ArrayList<DrawerRow>()
        var matches = apps.filter {
            (it.profile == Profile.PRIVATE) == inPrivateSpace && it.appKey !in hidden &&
                it.target !in onHome && Search.matches(it.searchText, query)
        }
        // Searching, the names that start with what you typed come first, then those with a word
        // that does, then the rest; alphabetical within each (the sort keeps the list's order)
        if (query.isNotEmpty()) matches = matches.sortedBy { Search.rank(it.searchText, it.searchWords, query) }
        matches.mapTo(rows) { DrawerRow.App(it, isNew = it.isNew(now)) }
        // Last, Private Space's row, or Lock inside it. If you've asked Android to hide it while
        // it's locked, it only shows when you type its whole name, as on Pixel phones; it shows
        // then even on a phone without one, so no one can tell from that whether there is one.
        val spaceRow: DrawerRow? = when {
            inPrivateSpace -> DrawerRow.LockPrivateSpace.takeIf { query.isEmpty() }
            query.isNotEmpty() && query == Search.normalize(activity.getString(R.string.private_space)) ->
                DrawerRow.OpenPrivateSpace(locked = space?.locked ?: true)
            query.isEmpty() && space != null && !space.concealed -> DrawerRow.OpenPrivateSpace(space.locked)
            else -> null
        }
        spaceRow?.let { rows += it }

        showWhyEmpty(empty = rows.isEmpty(), loading = repo.apps.value == null, searching = query.isNotEmpty())
        adapter.submitList(rows) {
            if (!userScrolled) list.scrollToPosition(0)
            if (typed && !choosing) maybeOpenOnlyMatch()
        }
    }

    /**
     * The line where the first app would be, when there is no first app: why the list is empty.
     * Loading is the one case that passes on its own, and usually within a frame or two of the
     * drawer opening, so that line waits a moment rather than flashing up and straight back out.
     */
    private fun showWhyEmpty(empty: Boolean, loading: Boolean, searching: Boolean) {
        binding.drawerEmpty.removeCallbacks(showLoading)
        if (!empty) {
            binding.drawerEmpty.isVisible = false
            return
        }
        binding.drawerEmpty.setText(
            when {
                loading -> R.string.loading_apps
                searching -> R.string.no_search_results
                else -> R.string.no_apps_available
            }
        )
        binding.drawerEmpty.isVisible = !loading
        if (loading) binding.drawerEmpty.postDelayed(showLoading, LOADING_SHOWS_AFTER_MS)
    }

    private val showLoading = Runnable { binding.drawerEmpty.isVisible = isOpen }

    // Typing that leaves only one app opens it, if you've turned that on
    private fun maybeOpenOnlyMatch() {
        val query = search.text?.toString().orEmpty()
        if (!Search.shouldAutoOpenOnlyMatch(
                prefs.autoOpenUniqueSearchResult, query, adapter.currentList.size, isComposingCjk(),
            )
        ) return
        val only = adapter.currentList.singleOrNull() as? DrawerRow.App ?: return
        onRowClick(only, search)
    }

    private fun onRowClick(row: DrawerRow, view: View) {
        when (row) {
            is DrawerRow.OpenPrivateSpace -> {
                // No Private Space yet: Android's settings, to set one up
                if (repo.privateSpace.value == null) Apps.openPrivateSpaceSettings(activity)
                else if (row.locked) {
                    // Unlocking shows Android's lock screen; the drawer waits behind it, then goes in
                    unlockRequestedAt = SystemClock.elapsedRealtime()
                    keepOpenWhileAway = true
                    repo.setPrivateSpaceLocked(false)
                } else showPrivateSpace(true)
            }
            DrawerRow.LockPrivateSpace -> {
                repo.setPrivateSpaceLocked(true)
                showPrivateSpace(false)
            }
            is DrawerRow.App -> {
                val slot = choosingFor
                if (slot != null) {
                    slot.save(prefs, row.entry.target)
                    close()
                    redrawHome()
                } else {
                    // The drawer closes when the app covers the launcher (LauncherActivity.onStop)
                    Apps.open(activity, row.entry.target, view)
                }
            }
        }
    }

    private fun onRowLongClick(row: DrawerRow, view: View) {
        when (row) {
            is DrawerRow.OpenPrivateSpace, DrawerRow.LockPrivateSpace -> Apps.openPrivateSpaceSettings(activity)
            is DrawerRow.App -> menu.show(
                anchor = view,
                entry = row.entry,
                extras = if (choosingFor == null) homeItems(row.entry) else emptyList(),
                canHide = choosingFor == null,
                onHidden = { update() },
            )
        }
    }

    // Puts the app on the home screen, or takes it off, from where all your apps are. The drawer
    // stays open, so you can add a few in a row.
    private fun homeItems(entry: AppEntry): List<AppMenu.Extra> {
        val target = entry.target
        val onHome = prefs.homeApps
        return when {
            target in onHome -> listOf(AppMenu.Extra(R.string.remove_from_home) {
                prefs.removeHomeApp(target)
                redrawHome()
                Apps.toast(activity, R.string.removed_from_home)
            })
            onHome.size < homeCapacity() -> listOf(AppMenu.Extra(R.string.add_to_home_screen) {
                if (prefs.addHomeApp(target)) {
                    redrawHome()
                    Apps.toast(activity, R.string.added_to_home)
                }
            })
            else -> emptyList()
        }
    }

    // Switches between your apps and Private Space's, starting from an empty search at the top
    private fun showPrivateSpace(show: Boolean) {
        inPrivateSpace = show
        search.text = null
        setSearchHint()
        userScrolled = false
        update()
        list.scheduleLayoutAnimation()
        if (show) showKeyboardIfWanted()
    }

    // The search's hint says what the list is for. Its first letter starts where the time's first
    // figure does, so opening the drawer puts it in the time's place; what you type keeps that
    // place rather than shifting a little with each first letter.
    private fun setSearchHint() {
        search.hint = activity.getString(
            when {
                inPrivateSpace -> R.string.private_space
                choosingFor != null -> R.string.choose_an_app
                else -> R.string.search_hint
            }
        )
        search.alignInk(search.hint)
    }

    // Keyboard

    private fun showKeyboardIfWanted() {
        // Typing goes where the focus is, keyboard on screen or not
        search.requestFocus()
        if (!prefs.autoKeyboard) return
        search.post { WindowCompat.getInsetsController(activity.window, search).show(WindowInsetsCompat.Type.ime()) }
    }

    private fun hideKeyboard() {
        WindowCompat.getInsetsController(activity.window, search).hide(WindowInsetsCompat.Type.ime())
        search.clearFocus()
    }

    // Chinese, Japanese and Korean keyboards compose a word before committing it: don't open
    // an app halfway through
    private fun isComposingCjk(): Boolean {
        val text = search.text as? Spannable ?: return false
        val start = BaseInputConnection.getComposingSpanStart(text)
        val end = BaseInputConnection.getComposingSpanEnd(text)
        if (start < 0 || end <= start) return false
        val language = activity.getSystemService(InputMethodManager::class.java).currentInputMethodSubtype?.languageTag.orEmpty()
        return language.startsWith("zh") || language.startsWith("ja") || language.startsWith("ko")
    }

    private companion object {
        const val OPEN_MS = 150L
        const val CLOSE_MS = 120L
        const val BACK_SHRINK = 0.1f
        const val BACK_FADE = 0.4f
        const val OVERSCROLL_TO_CLOSE = 10
        const val NO_REQUEST = -1L
        const val UNLOCK_WAIT_MS = 60_000L

        /** How long after a fade the drawer is simply put in the state it should be in. */
        const val SETTLE_AFTER_MS = 50L

        /** How long the apps have to load before the drawer says it's waiting for them. */
        const val LOADING_SHOWS_AFTER_MS = 400L
    }
}
