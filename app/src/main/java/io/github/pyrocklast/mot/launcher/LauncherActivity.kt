package io.github.pyrocklast.mot.launcher

import android.annotation.SuppressLint
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.pyrocklast.mot.R
import io.github.pyrocklast.mot.data.AppEntry
import io.github.pyrocklast.mot.data.AppRepository
import io.github.pyrocklast.mot.data.Prefs
import io.github.pyrocklast.mot.databinding.ActivityLauncherBinding
import io.github.pyrocklast.mot.settings.AppListActivity
import io.github.pyrocklast.mot.settings.SettingsActivity
import io.github.pyrocklast.mot.util.Apps
import io.github.pyrocklast.mot.util.KeyAction
import io.github.pyrocklast.mot.util.Keys
import io.github.pyrocklast.mot.util.Look
import kotlinx.coroutines.launch

/**
 * mot launcher's launcher: the home screen, with the app drawer as a panel over it. Settings is a
 * separate, ordinary activity, so it follows the phone's theme while this one uses yours.
 */
class LauncherActivity : ComponentActivity() {

    private lateinit var prefs: Prefs
    private lateinit var repo: AppRepository
    private lateinit var binding: ActivityLauncherBinding
    private lateinit var home: HomeScreen
    private lateinit var drawer: Drawer
    private lateinit var menu: AppMenu
    private lateinit var undo: Undo

    /** The look this screen was drawn with; when settings change it, the screen is redrawn. */
    private var look = ""

    /**
     * The wallpaper's colours, asked for once and then kept up to date by Android telling us when
     * they change, so coming back to the home screen doesn't have to ask again.
     */
    private var wallpaperColours: WallpaperColors? = null

    // A live wallpaper can report new colours all the time, and some phones report the same
    // ones twice: redraw only when they're really different
    private var wallpaperPalette: List<Int>? = null
    private var wallpaperId: Int = -1
    private fun systemWallpaperId(): Int = runCatching {
        WallpaperManager.getInstance(this).getWallpaperId(WallpaperManager.FLAG_SYSTEM)
    }.getOrDefault(-1)

    private fun palette(colours: WallpaperColors?): List<Int>? = colours?.let {
        listOf(
            it.primaryColor.toArgb(),
            it.secondaryColor?.toArgb() ?: -1,
            it.tertiaryColor?.toArgb() ?: -1,
            it.colorHints,
        )
    }

    private val wallpaperListener = WallpaperManager.OnColorsChangedListener { colours, which ->
        if (which and WallpaperManager.FLAG_SYSTEM == 0) return@OnColorsChangedListener
        wallpaperColours = colours
        val next = palette(colours)
        if (next == wallpaperPalette) return@OnColorsChangedListener
        wallpaperPalette = next
        // A new wallpaper gets a new ID, and the text colours that go with it. A live wallpaper's
        // colours can drift without one: only redraw for those if the text has to change.
        val nextId = systemWallpaperId()
        val wallpaperReplaced = nextId >= 0 && nextId != wallpaperId
        wallpaperId = nextId
        if (wallpaperReplaced || currentLook() != look) recreate()
    }

    private val homeRoleRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        home.render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        // Crashing over and over while drawing leaves a phone with no home screen, so after a few
        // the look goes back to its defaults, which is where such a crash comes from
        val lookWasReset = prefs.resetLookAfterCrashes()
        wallpaperColours = Look.wallpaperColours(this)
        wallpaperPalette = palette(wallpaperColours)
        wallpaperId = systemWallpaperId()
        look = currentLook()
        // Your text colour, over the launcher theme
        val light = lightText()
        theme.applyStyle(if (light) R.style.ThemeOverlay_Mot_LightText else R.style.ThemeOverlay_Mot_DarkText, true)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        binding = ActivityLauncherBinding.inflate(layoutInflater)
        setContentView(binding.root)
        repo = AppRepository.get(this)

        undo = Undo(binding)
        menu = AppMenu(this, prefs, repo, undo)
        drawer = Drawer(
            this, binding, prefs, repo, menu, undo,
            redrawHome = { home.render() },
            homeCapacity = { home.capacity },
            openSettings = ::openSettings,
        )
        home = HomeScreen(
            context = this,
            binding = binding,
            prefs = prefs,
            repo = repo,
            menu = menu,
            openDrawer = { drawer.open() },
            chooseApp = { slot -> startActivity(AppListActivity.chooseApp(this, slot)) },
            openSettings = ::openSettings,
            requestHomeRole = ::requestHomeRole,
        )
        binding.undo.setOnTouchListener(::onUndoTouch)

        // The home screen draws edge to edge, and keeps the clock and the names clear of the bars
        ViewCompat.setOnApplyWindowInsetsListener(binding.home) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or
                    WindowInsetsCompat.Type.navigationBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            home.applyInsets(bars.top, bars.bottom, bars.left, bars.right)
            insets
        }

        // A new wallpaper can call for the other text colour
        WallpaperManager.getInstance(this).addOnColorsChangedListener(wallpaperListener, Handler(Looper.getMainLooper()))

        // Back leaves Private Space, or closes the drawer, which follows the back gesture as you
        // swipe (Android 15's predictive back). On the home screen it does nothing.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackProgressed(backEvent: BackEventCompat) = drawer.backProgress(backEvent.progress)
            override fun handleOnBackCancelled() = drawer.backCancelled()
            override fun handleOnBackPressed() = drawer.back()
        })

        if (lookWasReset) Apps.toast(this, R.string.look_reset)

        // Both lists hand over their latest value again each time the launcher comes back, which
        // onResume draws anyway, so the screen is only drawn again for a real change
        shownApps = repo.apps.value
        shownSpace = repo.privateSpace.value
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    repo.apps.collect {
                        if (it == shownApps) return@collect
                        shownApps = it
                        redraw()
                    }
                }
                // Locking Private Space, or hiding it, can change the home screen as well
                launch {
                    repo.privateSpace.collect {
                        if (it == shownSpace) return@collect
                        shownSpace = it
                        // It could be naming an app that's now locked away
                        undo.dismiss()
                        redraw()
                    }
                }
            }
        }
    }

    /** The apps and Private Space as last drawn. */
    private var shownApps: List<AppEntry>? = null
    private var shownSpace: AppRepository.PrivateSpace? = null

    private fun redraw() {
        home.render()
        drawer.update()
    }

    // The undo line lies over both: a swipe that starts on it does what it would beside it
    @SuppressLint("ClickableViewAccessibility")
    private fun onUndoTouch(view: View, event: MotionEvent): Boolean =
        if (drawer.isOpen) drawer.onTouch(view, event) else home.onTouch(view, event)

    /** Touching anything but the undo line is doing something else, so it goes. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && !undo.isAt(event.x, event.y)) undo.dismiss()
        return super.dispatchTouchEvent(event)
    }

    /**
     * Keys the screen itself didn't take. Typing a letter on the home screen opens the drawer
     * and starts searching for it, which is the quickest way to an app from a keyboard, and the
     * drawer's own keys go through [Keys] like the home screen's.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (Keys.action(keyCode)) {
            KeyAction.DRAWER -> if (!drawer.isOpen) {
                drawer.open()
                return true
            }
            KeyAction.CLOSE -> if (drawer.isOpen) {
                drawer.close()
                return true
            }
            else -> Unit
        }
        if (!drawer.isOpen) {
            Keys.typed(event)?.let {
                drawer.open(query = it.toString())
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        // Settings may have changed the look while you were away
        val light = lightText()
        if (currentLook(light) != look) {
            recreate()
            return
        }
        drawer.onLauncherResumed()
        // Back at the front: whatever became of a fade while we were away, the drawer and the
        // home screen look like what they are
        drawer.settle()
        applySystemBars(light)
        home.render()
        home.startTicking()
        // A crash while laying out or drawing comes after this, so the crashes so far only stop
        // counting once a whole frame has made it to the screen
        binding.root.doOnPreDraw { view ->
            view.viewTreeObserver.registerFrameCommitCallback { prefs.crashesSurvived() }
        }
        binding.root.postDelayed(restartIfStuck, STUCK_CHECK_MS)
    }

    /**
     * Only a new window draws again once Android has stopped drawing this one ([LauncherRoot]),
     * and [recreate] would keep the one there is. So the launcher starts afresh in its place, as
     * the Home app if that's how it was started. The new window knows the screen is on, so this
     * can't go round in circles.
     */
    private val restartIfStuck = Runnable {
        if (!binding.root.isStuck) return@Runnable
        val asHome = intent.hasCategory(Intent.CATEGORY_HOME)
        startActivity(
            Intent(Intent.ACTION_MAIN)
                .addCategory(if (asHome) Intent.CATEGORY_HOME else Intent.CATEGORY_LAUNCHER)
                // Not by its class: Android only takes this for the Home app when it isn't named
                .setPackage(packageName)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
        )
    }

    override fun onPause() {
        binding.root.removeCallbacks(restartIfStuck)
        home.stopTicking()
        super.onPause()
    }

    override fun onDestroy() {
        WallpaperManager.getInstance(this).removeOnColorsChangedListener(wallpaperListener)
        super.onDestroy()
    }

    override fun onStop() {
        // Coming back to mot launcher always starts on the home screen, except after unlocking Private Space
        if (!drawer.keepOpenWhileAway) {
            drawer.close(animate = false)
            menu.dismiss()
        }
        undo.dismiss()
        home.cancelDrag()
        super.onStop()
    }

    // The Home button, pressed while mot launcher is already showing: back to a bare home screen
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        menu.dismiss()
        undo.dismiss()
        home.cancelDrag()
        drawer.close()
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun requestHomeRole() {
        val request = Apps.homeRoleRequest(this)
        if (request != null) homeRoleRequest.launch(request) else Apps.openHomeSettings(this)
    }

    private fun lightText(): Boolean = Look.lightText(this, prefs, wallpaperColours)

    // The drawer's rows are made with these, so a change redraws the screen
    private fun currentLook(light: Boolean = lightText()): String =
        listOf(light, prefs.appNameSize).joinToString()

    // Status and navigation bar icons that match the text they sit over
    private fun applySystemBars(light: Boolean) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !light
            isAppearanceLightNavigationBars = !light
        }
    }

    private companion object {
        /** How long after coming back the news that the screen is on has to arrive by itself. */
        const val STUCK_CHECK_MS = 500L
    }
}
