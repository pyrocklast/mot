package io.github.pyrocklast.mot.util

import android.graphics.Rect
import android.view.View
import android.widget.TextView

/**
 * Puts the first letter or figure of [text] itself on the view's text edge, rather than the room
 * the font keeps before it, which at the time's size is a few dp, and different for each letter.
 * The time, the date and the drawer's search box line up by what you see this way. Right to left,
 * where the room falls on the other side, the text stays as it is.
 */
fun TextView.alignInk(text: CharSequence = this.text) {
    if (text.isEmpty() || layoutDirection != View.LAYOUT_DIRECTION_LTR) {
        translationX = 0f
        return
    }
    val first = Rect()
    paint.getTextBounds(text, 0, 1, first)
    translationX = -first.left.toFloat()
}
