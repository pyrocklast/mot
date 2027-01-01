package io.github.pyrocklast.mot.launcher

import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import io.github.pyrocklast.mot.databinding.ActivityLauncherBinding

/**
 * The line at the bottom of the screen that says an app was just removed or hidden, and puts it
 * back. There's one, over the home screen and the drawer alike.
 *
 * It stays until you do something else rather than for so many seconds, so it's still there
 * however long it takes to reach: [LauncherActivity] and the [Drawer] say when that is.
 */
class Undo(private val binding: ActivityLauncherBinding) {
    private val line = binding.undo
    private var putBack: () -> Unit = {}

    init {
        binding.undoButton.setOnClickListener {
            dismiss()
            putBack()
        }
        // Clear of the navigation bar, and of the keyboard while that's up
        val margin = (line.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin
        ViewCompat.setOnApplyWindowInsetsListener(line) { view, insets ->
            val taken = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                setMargins(margin + taken.left, 0, margin + taken.right, margin + taken.bottom)
            }
            insets
        }
    }

    /** Shows [text], what was just done, and runs [putBack] if you take it back. */
    fun offer(text: CharSequence, putBack: () -> Unit) {
        this.putBack = putBack
        // Shown first, so that TalkBack reads the text as news
        line.isVisible = true
        binding.undoText.text = text
    }

    fun dismiss() {
        line.isVisible = false
    }

    /** Whether the line is showing at this spot in the window. */
    fun isAt(x: Float, y: Float): Boolean =
        line.isVisible && x >= line.left && x < line.right && y >= line.top && y < line.bottom
}
