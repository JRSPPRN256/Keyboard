package app.nazori.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import app.nazori.engine.KeyGeometry
import app.nazori.engine.KeyLayout
import app.nazori.engine.PunctuationStyle
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Draws the keys and turns touches into taps and traces. */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val listener: Listener) : View(context) {
    interface Listener {
        fun onChar(c: Char)
        /** A whole string, such as an emoji. */
        fun onText(text: String)
        fun onPunctuation(mark: Char)
        fun onSpace()
        /** The space key was held and slid sideways by [delta] steps. */
        fun onMoveSelection(delta: Int)
        fun onEnter()
        fun onBackspace()
        /** Goes to another keyboard app: the next one, or the one picked from a list when [choose] is true. */
        fun onSwitchKeyboard(choose: Boolean)
        fun onCycleMode()
        /** Points in the same unit as [keys]. The arrays belong to the listener. */
        fun onTrace(xs: FloatArray, ys: FloatArray, count: Int, keys: KeyGeometry, shift: Boolean)
    }

    enum class Page { LETTERS, SYMBOLS, MORE, EMOJI, EMOJI2, EMOJI3 }

    private enum class Kind { CHAR, EMOJI, PUNCTUATION, LONG_VOWEL, SHIFT, BACKSPACE, PAGE, LETTERS, SWITCH, SPACE, ENTER }

    private class Key(
        val kind: Kind, val label: String, val x: Float, val y: Float, val w: Float,
        /** Typed by a long press. */
        val extra: Char? = null, val page: Page? = null,
    ) {
        val rect = RectF()
    }

    var page = Page.LETTERS
        set(v) { if (field != v) { field = v; build() } }

    var punctuation = PunctuationStyle.FULL_LATIN
        set(v) { if (field != v) { field = v; build() } }

    var enterLabel = ""
        set(v) { if (field != v) { field = v; build() } }

    var spaceLabel = ""
        set(v) { if (field != v) { field = v; build() } }

    var haptics = true


    var keyHeightDp = 52
        set(v) { if (field != v) { field = v; requestLayout() } }

    private enum class Shift { OFF, ONCE, LOCKED }

    private var shift = Shift.OFF
    private var shiftTappedAt = 0L

    private val density = resources.displayMetrics.density
    private val rowHeight: Float get() = keyHeightDp * density
    private var keyWidth = 0f
    private var keys: List<Key> = emptyList()
    private var geometry: KeyGeometry? = null

    private val handler = Handler(Looper.getMainLooper())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val trail = Path()

    // The finger being followed.
    private var pointer = -1
    private var pressed: Key? = null
    private var traceOn = false
    private var usedLongPress = false
    private var spaceSteps = 0
    /** The space key was slid, also when the finger came back to where it started. */
    private var slid = false
    private var xs = FloatArray(512)
    private var ys = FloatArray(512)
    private var count = 0
    private var travelled = 0f

    private val longPress = Runnable { onLongPress() }
    private val repeat = object : Runnable {
        override fun run() {
            listener.onBackspace()
            handler.postDelayed(this, REPEAT_MS)
        }
    }

    init { contentDescription = context.getString(R.string.app_name) }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), (rowHeight * ROWS).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) = build()

    private fun build() {
        if (width == 0) return
        keyWidth = width / COLUMNS.toFloat()
        val out = ArrayList<Key>()
        fun add(kind: Kind, label: String, col: Float, row: Int, w: Float = 1f, extra: Char? = null, page: Page? = null) =
            out.add(Key(kind, label, col, row.toFloat(), w, extra, page))

        when (page) {
            Page.LETTERS -> {
                val layout = KeyLayout.SWIPE
                for ((r, row) in layout.rows.withIndex()) {
                    val left = (COLUMNS - row.length) / 2f
                    for ((c, ch) in row.withIndex()) {
                        add(Kind.CHAR, ch.toString(), left + c, r, extra = if (r == 0) "1234567890"[c] else null)
                    }
                }
                add(Kind.SHIFT, "⇧", 0f, 2, 1.5f)
                add(Kind.BACKSPACE, "⌫", COLUMNS - 1.5f, 2, 1.5f)
            }
            Page.SYMBOLS -> {
                // Gboard symbol layout.
                symbols(out, listOf("1234567890", "@#¥%&-+()/", "*\"':;!?"))
                add(Kind.PAGE, "=\\<", 0f, 2, 1.5f, page = Page.MORE)
                add(Kind.BACKSPACE, "⌫", COLUMNS - 1.5f, 2, 1.5f)
            }
            Page.MORE -> {
                symbols(out, listOf("~`|•√π÷×§Δ", "£€$¢^°={}\\", "_©®™✓[]"))
                add(Kind.PAGE, "?123", 0f, 2, 1.5f, page = Page.SYMBOLS)
                add(Kind.BACKSPACE, "⌫", COLUMNS - 1.5f, 2, 1.5f)
            }
            Page.EMOJI, Page.EMOJI2, Page.EMOJI3 -> {
                emojis(out, EMOJI_PAGES[page.ordinal - Page.EMOJI.ordinal])
                val next = when (page) { Page.EMOJI -> Page.EMOJI2; Page.EMOJI2 -> Page.EMOJI3; else -> Page.EMOJI }
                add(Kind.PAGE, "次へ", 0f, 2, 1.5f, page = next)
                add(Kind.BACKSPACE, "⌫", COLUMNS - 1.5f, 2, 1.5f)
            }
        }
        // Gboard-style bottom row: ?123, comma, globe, space, period, enter.
        if (page == Page.LETTERS) add(Kind.PAGE, "?123", 0f, 3, 1.5f, page = Page.SYMBOLS)
        else add(Kind.LETTERS, "ABC", 0f, 3, 1.5f)
        add(Kind.PUNCTUATION, punctuation.comma.toString(), 1.5f, 3, extra = 'ー')
        add(Kind.SWITCH, "", 2.5f, 3, 1.1f)
        add(Kind.SPACE, spaceLabel, 3.6f, 3, 3.6f)
        add(Kind.PUNCTUATION, punctuation.period.toString(), 7.2f, 3, extra = '!')
        add(Kind.ENTER, enterLabel, 8.2f, 3, 1.8f)
        for (k in out) k.rect.set(k.x * keyWidth, k.y * rowHeight, (k.x + k.w) * keyWidth, (k.y + 1) * rowHeight)
        keys = out
        geometry = KeyLayout.SWIPE.geometry(keyWidth, rowHeight).apply {
            // The comma key in the bottom row: tracing through it means the long vowel mark.
            longVowelX = 2.0f * keyWidth
            longVowelY = 3.5f * rowHeight
        }
        invalidate()
    }

    private fun emojis(out: MutableList<Key>, rows: List<List<String>>) {
        for ((r, row) in rows.withIndex()) {
            val left = (COLUMNS - row.size) / 2f
            for ((c, e) in row.withIndex()) out.add(Key(Kind.EMOJI, e, left + c, r.toFloat(), 1f))
        }
    }

    private fun symbols(out: MutableList<Key>, rows: List<String>) {
        for ((r, row) in rows.withIndex()) {
            val left = (COLUMNS - row.length) / 2f
            for ((c, ch) in row.withIndex()) out.add(Key(Kind.CHAR, ch.toString(), left + c, r.toFloat(), 1f))
        }
    }

    // Drawing

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(context.getColor(R.color.board))
        val gapX = 2.5f * density
        val gapY = 4f * density
        val radius = 7f * density
        for (k in keys) {
            val special = k.kind !in PLAIN
            fill.color = context.getColor(
                when {
                    k === pressed && !traceOn -> R.color.key_pressed
                    k.kind == Kind.ENTER || k.kind == Kind.SHIFT && shift != Shift.OFF -> R.color.key_accent
                    special -> R.color.key_special
                    else -> R.color.key
                }
            )
            val r = k.rect
            canvas.drawRoundRect(r.left + gapX, r.top + gapY, r.right - gapX, r.bottom - gapY, radius, radius, fill)
            val accent = k.kind == Kind.ENTER || k.kind == Kind.SHIFT && shift != Shift.OFF
            text.color = context.getColor(if (accent) R.color.on_accent else R.color.text)
            text.textSize = when (k.kind) {
                Kind.CHAR, Kind.EMOJI, Kind.PUNCTUATION, Kind.LONG_VOWEL -> 22f
                Kind.SHIFT, Kind.BACKSPACE -> 20f
                else -> 15f
            } * density
            var label = k.label
            if (k.kind == Kind.CHAR && page == Page.LETTERS && shift != Shift.OFF) label = label.uppercase()
            if (k.kind == Kind.SHIFT && shift == Shift.LOCKED) label = "⇪"
            canvas.drawText(label, r.centerX(), r.centerY() - (text.ascent() + text.descent()) / 2, text)
            if (k.kind == Kind.SWITCH) drawGlobe(canvas, r.centerX(), r.centerY(), 9f * density)
            if (k.extra != null) {
                text.textSize = 10f * density
                text.color = context.getColor(R.color.text_dim)
                canvas.drawText(k.extra.toString(), r.right - gapX - 7f * density, r.top + gapY + 11f * density, text)
            }
        }
        if (traceOn) {
            line.color = context.getColor(R.color.trail)
            line.strokeWidth = 6f * density
            canvas.drawPath(trail, line)
        }
    }

    private fun drawGlobe(canvas: Canvas, x: Float, y: Float, radius: Float) {
        line.color = context.getColor(R.color.text)
        line.strokeWidth = 1.5f * density
        canvas.drawCircle(x, y, radius, line)
        canvas.drawOval(x - radius * 0.45f, y - radius, x + radius * 0.45f, y + radius, line)
        canvas.drawLine(x - radius, y, x + radius, y, line)
    }

    // Touch

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                if (pointer >= 0) {
                    // A second finger while tapping: the first key is done. During a trace it is ignored.
                    if (traceOn) return true
                    release()
                }
                press(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_MOVE -> {
                val i = e.findPointerIndex(pointer)
                if (i >= 0) {
                    for (h in 0 until e.historySize) move(e.getHistoricalX(i, h), e.getHistoricalY(i, h))
                    move(e.getX(i), e.getY(i))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (e.getPointerId(e.actionIndex) == pointer) release()
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }

    private fun keyAt(x: Float, y: Float): Key? =
        // Special keys win any overlap, so backspace can never be read as a symbol.
        keys.sortedBy { it.kind == Kind.CHAR }.firstOrNull { it.rect.contains(x, y) }
            ?: keys.minByOrNull { k ->
                val dx = max(0f, max(k.rect.left - x, x - k.rect.right))
                val dy = max(0f, max(k.rect.top - y, y - k.rect.bottom))
                hypot(dx, dy)
            }

    private fun press(id: Int, x: Float, y: Float) {
        val key = keyAt(x, y) ?: return
        pointer = id
        pressed = key
        usedLongPress = false
        spaceSteps = 0
        slid = false
        traceOn = false
        count = 0
        travelled = 0f
        point(x, y)
        trail.rewind()
        trail.moveTo(x, y)
        if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (key.kind == Kind.BACKSPACE) {
            listener.onBackspace()
            handler.postDelayed(repeat, ViewConfiguration.getLongPressTimeout().toLong())
        } else if (key.extra != null || key.kind == Kind.SWITCH) {
            handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
        }
        invalidate()
    }

    private fun point(x: Float, y: Float) {
        if (count == xs.size) { xs = xs.copyOf(count * 2); ys = ys.copyOf(count * 2) }
        if (count > 0) travelled += hypot(x - xs[count - 1], y - ys[count - 1])
        xs[count] = x; ys[count] = y
        count++
    }

    private fun move(x: Float, y: Float) {
        val key = pressed ?: return
        if (usedLongPress) return
        point(x, y)
        trail.lineTo(x, y)
        // A finger that has started moving is tracing or sliding, not long-pressing.
        // Without this, a slow first trace from a key with a long-press character is cancelled.
        if (hypot(x - xs[0], y - ys[0]) > ViewConfiguration.get(context).scaledTouchSlop) {
            handler.removeCallbacks(longPress)
        }
        if (key.kind == Kind.SPACE) {
            val steps = ((x - xs[0]) / (keyWidth * 0.45f)).toInt()
            if (steps != spaceSteps) {
                listener.onMoveSelection(steps - spaceSteps)
                spaceSteps = steps
                slid = true
            }
            return
        }
        val letter = page == Page.LETTERS && (key.kind == Kind.CHAR ||
            key.kind == Kind.PUNCTUATION && key.label[0] == punctuation.comma)
        if (!traceOn && letter) {
            val away = hypot(x - xs[0], y - ys[0])
            // A finger can roll within a key while tapping.
            if (away > min(keyWidth * 0.45f, rowHeight * 0.45f) && !key.rect.contains(x, y)) {
                traceOn = true
                handler.removeCallbacks(longPress)
            }
        }
        if (traceOn) invalidate()
    }

    private fun release() {
        handler.removeCallbacks(longPress)
        handler.removeCallbacks(repeat)
        val key = pressed
        val traced = traceOn
        val done = usedLongPress || slid
        pointer = -1; pressed = null; traceOn = false
        if (key != null && !done) {
            val g = geometry
            if (traced && g != null) {
                val shifted = shift != Shift.OFF
                endShift()
                listener.onTrace(xs.copyOf(count), ys.copyOf(count), count, g, shifted)
            } else tap(key)
        }
        invalidate()
    }

    private fun cancel() {
        handler.removeCallbacks(longPress)
        handler.removeCallbacks(repeat)
        pointer = -1; pressed = null; traceOn = false
        invalidate()
    }

    private fun onLongPress() {
        val key = pressed ?: return
        if (traceOn || travelled > ViewConfiguration.get(context).scaledTouchSlop) return
        usedLongPress = true
        if (haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (key.kind == Kind.SWITCH) listener.onSwitchKeyboard(choose = true) else key.extra?.let(listener::onChar)
    }

    private fun tap(key: Key) {
        when (key.kind) {
            Kind.CHAR -> {
                val c = key.label[0]
                listener.onChar(if (page == Page.LETTERS && shift != Shift.OFF) c.uppercaseChar() else c)
                if (page == Page.LETTERS) endShift()
            }
            Kind.EMOJI -> listener.onText(key.label)
            Kind.LONG_VOWEL -> listener.onChar('ー')
            Kind.PUNCTUATION -> listener.onPunctuation(if (key.label[0] == punctuation.comma) ',' else '.')
            Kind.SHIFT -> {
                val now = System.currentTimeMillis()
                shift = when {
                    shift == Shift.LOCKED -> Shift.OFF
                    shift == Shift.ONCE && now - shiftTappedAt < ViewConfiguration.getDoubleTapTimeout() * 2 -> Shift.LOCKED
                    shift == Shift.ONCE -> Shift.OFF
                    else -> Shift.ONCE
                }
                shiftTappedAt = now
            }
            Kind.PAGE -> page = key.page!!
            Kind.LETTERS -> page = Page.LETTERS
            // Gboard-style: tap cycles input mode (letters/symbols/emoji),
            // long-press opens the IME chooser.
            Kind.SWITCH -> listener.onCycleMode()
            Kind.SPACE -> listener.onSpace()
            Kind.ENTER -> listener.onEnter()
            Kind.BACKSPACE -> Unit // Done when it was pressed.
        }
    }

    private fun endShift() { if (shift == Shift.ONCE) shift = Shift.OFF }

    fun reset(page: Page) {
        cancel()
        shift = Shift.OFF
        this.page = page
    }

    override fun onDetachedFromWindow() {
        cancel()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val COLUMNS = 10
        const val ROWS = 4
        const val REPEAT_MS = 55L
        val PLAIN = setOf(Kind.CHAR, Kind.EMOJI, Kind.PUNCTUATION, Kind.LONG_VOWEL, Kind.SPACE)
        val EMOJI_PAGES = listOf(
            listOf(
                listOf("😀", "😁", "😂", "🤣", "😊", "😍", "😘", "😎", "😭", "😡"),
                listOf("👍", "👎", "👏", "🙏", "💪", "🔥", "✨", "🎉", "❤️", "💯"),
                listOf("🤔", "😴", "🥺", "😳", "🫠", "🙄", "😅", "😇", "🥰", "😋"),
            ),
            listOf(
                listOf("😇", "🤯", "🥳", "😱", "🤬", "😤", "😋", "😜", "🤪", "😌"),
                listOf("🐶", "🐱", "🐰", "🐻", "🐼", "🦊", "🐸", "🐵", "🐷", "🐥"),
                listOf("🍙", "🍜", "🍣", "🍺", "☕", "🍰", "🍓", "🍔", "🍕", "🍦"),
            ),
            listOf(
                listOf("⚽", "⚾", "🏀", "🎮", "🎵", "📷", "🚗", "✈️", "🏠", "💡"),
                listOf("📱", "💻", "⌚", "📚", "✏️", "💰", "🎁", "🌸", "🌙", "⭐"),
                listOf("☀️", "☁️", "☔", "❄️", "🌈", "⚡", "💤", "🌊", "🍀", "🔑"),
            ),
        )
    }
}
