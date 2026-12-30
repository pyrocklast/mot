package io.github.pyrocklast.mot.launcher

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import io.github.pyrocklast.mot.R
import io.github.pyrocklast.mot.util.Apps

/**
 * Frees Android's recent apps button when it has stopped working.
 *
 * Whatever your launcher, the recent apps are drawn by the phone's own. It queues presses of the
 * button, and now and then one never finishes: two more wait behind it and the rest are dropped,
 * until the phone restarts. It empties the queue when its own home screen is opened while already
 * running, as the Home button does all day long, unless your Home app is another one.
 *
 * So mot launcher does that in its place. Android announces every press, answered or not, and an
 * answer takes the launcher from the front. When none comes, the phone's own home screen is opened
 * twice (the first time may only start it) and mot launcher comes back. Should the next press fail
 * too, what's left is to force stop the phone's launcher. Only you can, so its App info opens.
 */
class RecentsButton(
    private val activity: ComponentActivity,
    /** Swiping the gesture bar is announced as a press too, and can rightly end on the home screen. */
    private val hasButtons: () -> Boolean,
) : DefaultLifecycleObserver {

    private val handler = Handler(Looper.getMainLooper())

    /** Whether the launcher has left the front since the last press. */
    private var answered = true

    /** Opening the phone's own home screen was the answer to the last press. */
    private var triedFreeing = false

    /** On the way back from the phone's own home screen. */
    private var returning = false

    private val presses = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getStringExtra("reason") != "recentapps" || !hasButtons()) return
            // The news can come after the answer
            answered = !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            handler.removeCallbacks(judge)
            handler.postDelayed(judge, ANSWER_MS)
        }
    }

    private val judge = Runnable {
        if (answered) {
            triedFreeing = false
        } else {
            free()
        }
    }

    init {
        activity.lifecycle.addObserver(this)
    }

    @Suppress("DEPRECATION") // Deprecated for sending, which only Android may do now
    override fun onStart(owner: LifecycleOwner) {
        activity.registerReceiver(
            presses, IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS), Context.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onResume(owner: LifecycleOwner) {
        // Back, on our own or by the Home button: nothing more to open
        handler.removeCallbacksAndMessages(null)
        if (!returning) return
        returning = false
        Apps.toast(activity, R.string.recents_freed)
    }

    override fun onPause(owner: LifecycleOwner) {
        answered = true
    }

    override fun onStop(owner: LifecycleOwner) = activity.unregisterReceiver(presses)

    private fun free() {
        // Android only lets the Home app open screens while another is in front
        if (!Apps.isDefaultLauncher(activity)) return
        val phonesLauncher = recentsPackage() ?: return
        if (triedFreeing || !openHome(phonesLauncher)) {
            triedFreeing = false
            Apps.openAppInfo(activity, phonesLauncher)
            Apps.toast(activity, R.string.recents_stuck)
            return
        }
        triedFreeing = true
        handler.postDelayed({ openHome(phonesLauncher) }, START_MS)
        handler.postDelayed({
            returning = true
            openHome(activity.packageName)
        }, START_MS + FREE_MS)
    }

    private fun openHome(packageName: String): Boolean = runCatching {
        activity.startActivity(
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setPackage(packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }.isSuccess

    /** The app that draws the recent apps, which Android names in its own settings and nowhere public. */
    @SuppressLint("DiscouragedApi")
    private fun recentsPackage(): String? {
        val id = activity.resources.getIdentifier("config_recentsComponentName", "string", "android")
        if (id == 0) return null
        return ComponentName.unflattenFromString(activity.getString(id))?.packageName
    }

    private companion object {
        /** How long the recent apps get to take over the screen. Much longer than they need. */
        const val ANSWER_MS = 1500L

        /** For the phone's own home screen to start and find its queue. */
        const val START_MS = 1000L

        /** For it to empty the queue. */
        const val FREE_MS = 300L
    }
}
