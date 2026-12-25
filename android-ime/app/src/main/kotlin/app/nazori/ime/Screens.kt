package app.nazori.ime

import android.app.Activity
import android.content.res.Configuration
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.TextView

internal fun Activity.dp(n: Int): Int = (n * resources.displayMetrics.density).toInt()

/** Keeps [root] clear of the system bars and the keyboard, which the window draws behind. */
internal fun Activity.padForBars(root: View) {
    val side = dp(20)
    root.setPadding(side, side, side, side)
    if (Build.VERSION.SDK_INT < 30) return
    val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    // Dark icons on the light background. The controller exists once the window has its decor view.
    window.decorView.windowInsetsController?.setSystemBarsAppearance(if (night) 0 else LIGHT_BARS, LIGHT_BARS)
    root.setOnApplyWindowInsetsListener { v, insets ->
        val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
        v.setPadding(side + i.left, side + i.top, side + i.right, side + i.bottom)
        WindowInsets.CONSUMED
    }
}

private const val LIGHT_BARS = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS

internal fun LinearLayout.title(text: String) = addView(TextView(context).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
    setTextColor(context.getColor(R.color.text))
    isAccessibilityHeading(this)
}, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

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
