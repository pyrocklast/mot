package io.github.pyrocklast.mot.launcher

import android.content.Context
import android.util.AttributeSet
import android.view.Display
import android.view.View
import android.widget.FrameLayout
import io.github.pyrocklast.mot.R

/**
 * The launcher's outermost view, which knows when Android has stopped drawing its window.
 *
 * Android draws nothing for a window it takes to be on a dark screen. It holds back news of the
 * screen from an app that's in the background, and the news that it came back on can go missing:
 * wake the phone straight into another app, then go home. The window gets the one frame Android
 * insists on when you return, and no other. Everything still works, unseen: the drawer opens and
 * takes taps and typing, with the home screen's last picture left over it.
 *
 * Android tells views the screen went off or on from the very place it decides whether to draw,
 * so what this view last heard is what the window believes.
 */
class LauncherRoot(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {

    /**
     * Kept with the window, not in this view: a launcher that redraws itself for a new look can
     * get a new view in the window it had, which still believes what it was told. Null until
     * the window's first view looks.
     */
    private var toldScreenIsOff: Boolean?
        get() = rootView.getTag(R.id.told_screen_is_off) as Boolean?
        set(value) = rootView.setTag(R.id.told_screen_is_off, value)

    /** The screen is on and the window hasn't heard: nothing drawn now will be seen. */
    val isStuck: Boolean
        get() = toldScreenIsOff == true && display?.state == Display.STATE_ON

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // A new window asks for itself rather than waiting to be told
        if (toldScreenIsOff == null) toldScreenIsOff = display?.state == Display.STATE_OFF
    }

    override fun onScreenStateChanged(screenState: Int) {
        super.onScreenStateChanged(screenState)
        toldScreenIsOff = screenState == View.SCREEN_STATE_OFF
    }
}
