package app.nazori.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** The row above the keys: candidates while typing, shortcuts otherwise. */
@SuppressLint("ViewConstructor")
class CandidateBar(context: Context, private val onPick: (Int) -> Unit) : HorizontalScrollView(context) {
    class Shortcut(val label: String, val description: String, val action: () -> Unit)

    private val density = resources.displayMetrics.density
    private val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val chips = ArrayList<TextView>()

    init {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        setBackgroundColor(context.getColor(R.color.board))
        addView(row, LayoutParams(WRAP_CONTENT, MATCH_PARENT))
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec((HEIGHT * density).toInt(), MeasureSpec.EXACTLY))

    private fun chip(i: Int): TextView {
        while (chips.size <= i) {
            val t = TextView(context).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                maxWidth = (280 * density).toInt()
                minWidth = (44 * density).toInt()
                setPadding((12 * density).toInt(), 0, (12 * density).toInt(), 0)
            }
            chips.add(t)
            row.addView(t, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        }
        return chips[i].apply { visibility = VISIBLE; background = null; contentDescription = null; setOnClickListener(null); isClickable = false }
    }

    private fun hideFrom(n: Int) { for (i in n until chips.size) chips[i].visibility = GONE }

    fun showCandidates(texts: List<String>, selected: Int) {
        for ((i, s) in texts.withIndex()) chip(i).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            setTextColor(context.getColor(R.color.text))
            if (i == selected) background = GradientDrawable().apply {
                setColor(context.getColor(R.color.chosen)); cornerRadius = 8 * density
            }
            setOnClickListener { onPick(i) }
        }
        hideFrom(texts.size)
        if (selected <= 0) scrollTo(0, 0)
        else post { chips.getOrNull(selected)?.let { smoothScrollTo((it.left - width / 3).coerceAtLeast(0), 0) } }
    }

    fun showShortcuts(items: List<Shortcut>) {
        for ((i, s) in items.withIndex()) chip(i).apply {
            text = s.label
            contentDescription = s.description
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(context.getColor(R.color.text_dim))
            setOnClickListener { s.action() }
        }
        hideFrom(items.size)
        scrollTo(0, 0)
    }

    fun showMessage(message: String) {
        chip(0).apply {
            text = message
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(context.getColor(R.color.text_dim))
        }
        hideFrom(1)
    }

    private companion object { const val HEIGHT = 44 }
}
