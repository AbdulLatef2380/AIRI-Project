package com.airi.assistant.voice

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.airi.assistant.R
import kotlin.math.abs

/**
 * The small control that stays over other apps during a live conversation: a dot showing the state
 * (drag it to move the control), mute, screen sharing, and end. It needs the person's "display over other apps"
 * permission and takes touches only on itself. Main thread only.
 */
class FloatingBubble(
    private val context: Context,
    private val onMute: () -> Unit,
    private val onClose: () -> Unit,
    private val onShare: () -> Unit,
) {
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: View? = null
    private var dot: View? = null
    private var mute: TextView? = null
    private var share: TextView? = null

    /** False when the permission is missing or the system refused the window. */
    fun show(): Boolean {
        if (root != null) return true
        if (!Settings.canDrawOverlays(context)) return false
        val density = context.resources.displayMetrics.density
        fun px(value: Int) = (value * density).toInt()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = px(16)
            y = px(120)
        }
        val state = View(context).apply { contentDescription = context.getString(R.string.assistant_bubble_move) }
        fun control(label: String, action: () -> Unit) = TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(px(12), px(12), px(12), px(12))
            setOnClickListener { action() }
        }
        val muteControl = control(context.getString(R.string.assistant_bubble_mute), onMute)
        val shareControl = control(context.getString(R.string.screen_share_start), onShare)
            .apply { visibility = View.GONE }
        val closeControl = control("✕", onClose).apply {
            contentDescription = context.getString(R.string.assistant_bar_stop)
        }
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(8), px(4), px(8), px(4))
            background = GradientDrawable().apply { setColor(0xF2141620.toInt()); cornerRadius = 32 * density }
            addView(state, LinearLayout.LayoutParams(px(40), px(40)))
            addView(muteControl)
            addView(shareControl)
            addView(closeControl)
        }
        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        state.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    downX = event.rawX
                    downY = event.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > px(4) || abs(dy) > px(4)) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        runCatching { windows.updateViewLayout(pill, params) }
                    }
                }
            }
            true
        }
        return runCatching { windows.addView(pill, params) }
            .onSuccess {
                root = pill
                dot = state
                mute = muteControl
                share = shareControl
                paint(RealtimePhase.CONNECTING)
            }
            .onFailure { Log.w("AIRI_BUBBLE", "Overlay refused: ${it.message}") }
            .isSuccess
    }

    fun update(ui: RealtimeUi) {
        if (root == null) return
        paint(ui.phase, thinking = ui.phase == RealtimePhase.CONNECTING && ui.connectedAtMs > 0L)
        mute?.text = context.getString(
            if (ui.muted) R.string.assistant_bubble_unmute else R.string.assistant_bubble_mute,
        )
        share?.apply {
            visibility = if (ui.canShareScreen) View.VISIBLE else View.GONE
            text = context.getString(
                when {
                    ui.screenWithheld -> R.string.screen_share_withheld
                    ui.sharingScreen -> R.string.screen_share_stop
                    else -> R.string.screen_share_start
                },
            )
            // Red while pictures of the screen leave the phone.
            setTextColor(if (ui.sharingScreen) 0xFFFF6B6B.toInt() else Color.WHITE)
        }
    }

    fun remove() {
        val view = root ?: return
        root = null
        dot = null
        mute = null
        share = null
        runCatching { windows.removeView(view) }
    }

    private fun paint(phase: RealtimePhase, thinking: Boolean = false) {
        dot?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                when (if (thinking) null else phase) {
                    null -> 0xFFFFB020.toInt()
                    RealtimePhase.SPEAKING -> 0xFF4C8DFF.toInt()
                    RealtimePhase.LISTENING -> 0xFF2FBF71.toInt()
                    else -> 0xFF8A8F9C.toInt()
                },
            )
        }
    }
}
