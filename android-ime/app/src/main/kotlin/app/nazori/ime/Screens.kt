package app.nazori.ime

import android.app.Activity
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView

internal fun Activity.dp(n: Int): Int = (n * resources.displayMetrics.density).toInt()

/** Keeps [root] clear of the system bars and the keyboard, which the window draws behind. */
internal fun Activity.padForBars(root: View) {
    val side = dp(20)
    root.setPadding(side, side, side, side)
    if (Build.VERSION.SDK_INT < 30) return
    root.setOnApplyWindowInsetsListener { v, insets ->
        val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
        v.setPadding(side + i.left, side + i.top, side + i.right, side + i.bottom)
        WindowInsets.CONSUMED
    }
}

internal fun LinearLayout.heading(text: String) = addView(TextView(context).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
    setTextColor(context.getColor(R.color.key_accent))
    val d = resources.displayMetrics.density
    setPadding(0, (24 * d).toInt(), 0, (6 * d).toInt())
    isAccessibilityHeading(this)
}, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

private fun isAccessibilityHeading(v: View) { if (Build.VERSION.SDK_INT >= 28) v.isAccessibilityHeading = true }

internal fun LinearLayout.note(text: String) = addView(TextView(context).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
    setTextColor(context.getColor(R.color.text_dim))
}, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
