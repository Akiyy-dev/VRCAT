package dev.akiyy.vrcat

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.view.WindowManager.LayoutParams as WindowParams
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

class FloatingControl(
    private val context: Context,
    private val onPause: (Boolean) -> Unit,
    private val onStop: () -> Unit
) {
    private var bar: Bar? = null

    fun show(): Boolean {
        try {
            if (!Settings.canDrawOverlays(context)) {
                close()
                return false
            }
            if (bar != null) return true
            val ui = if (Build.VERSION.SDK_INT >= 30) {
                val display = context.getSystemService(DisplayManager::class.java)
                    .getDisplay(Display.DEFAULT_DISPLAY)
                context.createDisplayContext(display)
                    .createWindowContext(WindowParams.TYPE_APPLICATION_OVERLAY, null)
            } else context
            val view = Bar(ui)
            bar = view
            view.manager.addView(view, view.params)
            return true
        } catch (_: RuntimeException) {
            // Permission, display or token can disappear between checking and adding.
            close()
            return false
        }
    }

    fun update(status: String, hits: Int, paused: Boolean) {
        val view = bar ?: return
        view.render(status, hits, paused)
    }

    fun close() {
        val view = bar ?: return
        bar = null
        view.cancelPendingInputEvents()
        runCatching { view.manager.removeView(view) }
    }

    private inner class Bar(ui: Context) : LinearLayout(ui) {
        private val ink = Color.rgb(14, 44, 60)
        private val mint = Color.rgb(107, 230, 200)
        private fun dp(n: Int) = (resources.displayMetrics.density * n).roundToInt()
        private fun pill(fill: Int) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(28).toFloat()
        }

        val manager = ui.getSystemService(WindowManager::class.java)
        val params = WindowParams(dp(218), dp(56), WindowParams.TYPE_APPLICATION_OVERLAY,
            WindowParams.FLAG_NOT_FOCUSABLE or WindowParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = dp(12)
            y = dp(56)
            if (Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                setFitInsetsIgnoringVisibility(true)
            }
        }
        private val limit = Point()
        private var dragX = 0f
        private var dragY = 0f
        private var dragging = false
        private var nextCheck = SystemClock.uptimeMillis() + 1000L

        private fun label(size: Float, color: Int) = TextView(context).apply {
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        }

        private fun button(fill: Int, color: Int) = label(14f, color).apply {
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(0x33669CA0), pill(fill), null)
            addView(this, LayoutParams(dp(54), dp(48)).apply { leftMargin = dp(4) })
        }

        private val state = label(12f, Color.WHITE)
        private val count = label(11f, mint)
        private val pause: TextView

        init {
            gravity = Gravity.CENTER_VERTICAL
            background = pill(ink)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            isMotionEventSplittingEnabled = false
            val grip = LinearLayout(ui).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(20f, mint).apply { text = "⋮"; gravity = Gravity.CENTER }, dp(18), dp(48))
                addView(LinearLayout(ui).apply {
                    orientation = VERTICAL
                    addView(state, LayoutParams.MATCH_PARENT, dp(21))
                    addView(count, LayoutParams.MATCH_PARENT, dp(19))
                })
                setOnTouchListener { _, event -> drag(event) }
            }
            addView(grip, LayoutParams(0, dp(48), 1f))
            pause = button(mint, ink)
            button(Color.rgb(124, 51, 48), Color.WHITE).apply {
                text = "停止"
                setOnClickListener { if (bar === this@Bar) onStop() }
            }
            render("自动钓鱼", 0, false)
        }

        fun render(status: String, hits: Int, paused: Boolean) {
            val now = SystemClock.uptimeMillis()
            if (now >= nextCheck) {
                nextCheck = now + 1000L
                if (!runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)) {
                    close()
                    return
                }
            }
            val title = if (paused) "已暂停" else status
            if (state.text != title) state.text = title
            if (count.tag != hits) {
                count.tag = hits
                count.text = "命中 $hits 次"
            }
            if (pause.tag == paused) return
            // Discard queued clicks and gestures begun before the button changed meaning.
            pause.cancelPendingInputEvents()
            pause.isPressed = false
            pause.tag = paused
            pause.text = if (paused) "继续" else "暂停"
            pause.setOnTouchListener { _, event -> event.downTime < now }
            pause.setOnClickListener { if (bar === this) onPause(!paused) }
        }

        @Suppress("DEPRECATION")
        private fun measureLimits() {
            if (Build.VERSION.SDK_INT >= 30) {
                val metrics = manager.currentWindowMetrics
                val bars = metrics.windowInsets.getInsetsIgnoringVisibility(params.fitInsetsTypes)
                limit.set(metrics.bounds.width() - bars.left - bars.right,
                    metrics.bounds.height() - bars.top - bars.bottom)
            } else manager.defaultDisplay.getSize(limit)
            limit.x = (limit.x - params.width).coerceAtLeast(0)
            limit.y = (limit.y - params.height).coerceAtLeast(0)
        }

        private fun move(x: Int, y: Int, resize: Boolean = false) {
            if (bar !== this) return
            try {
                if (resize) measureLimits()
                val left = x.coerceIn(0, limit.x)
                val top = y.coerceIn(0, limit.y)
                if (left == params.x && top == params.y) return
                params.x = left
                params.y = top
                manager.updateViewLayout(this, params)
            } catch (_: RuntimeException) {
                close()
            }
        }

        private fun drag(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    move(params.x, params.y, resize = true)
                    dragX = event.rawX - params.x
                    dragY = event.rawY - params.y
                    dragging = true
                }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    move((event.rawX - dragX).roundToInt(), (event.rawY - dragY).roundToInt())
                }
                else -> dragging = false
            }
            return true
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            dragging = false
            post { move(params.x, params.y, resize = true) }
        }

        override fun onDetachedFromWindow() {
            if (bar === this) bar = null
            super.onDetachedFromWindow()
        }
    }
}
