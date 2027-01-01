package com.airi.assistant.assistant

import androidx.compose.ui.graphics.toArgb
import com.airi.assistant.ui.theme.AiriBg
import com.airi.assistant.ui.theme.AiriBorder
import com.airi.assistant.ui.theme.AiriCard
import com.airi.assistant.ui.theme.AiriSurfaceColor
import com.airi.assistant.ui.theme.AiriText
import com.airi.assistant.ui.theme.AiriTextMuted
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.airi.assistant.R
import android.text.TextUtils
import android.widget.HorizontalScrollView

/** The look of the assistant bar. It holds no state about the conversation; [AiriSession] does. */
internal class AssistantBarView(
    private val context: Context,
    onAsk: (withScreen: Boolean) -> Unit,
    onQuick: (String) -> Unit,
    onAttach: (String) -> Unit,
    onShareScreen: () -> Unit,
    onSpeak: () -> Unit,
    onLive: () -> Unit,
    onStop: () -> Unit,
    onMute: () -> Unit,
    onAllowBubble: () -> Unit,
    onMicPermission: () -> Unit,
    onOpenApp: () -> Unit,
    onType: () -> Unit,
    onDismiss: () -> Unit,
) {
    private val dp = context.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    // The app's theme; only the orbit buttons and the atom add colour.
    private val bg = AiriBg.toArgb()
    private val surface = AiriSurfaceColor.toArgb()
    private val card = AiriCard.toArgb()
    private val edge = AiriBorder.toArgb()
    private val ink = AiriText.toArgb()
    private val soft = AiriTextMuted.toArgb()

    val input = EditText(context).apply {
        hint = context.getString(R.string.assistant_ask_hint)
        setTextColor(ink)
        setHintTextColor(soft)
        textSize = 16f
        background = null
        maxLines = 3
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEND
        setOnEditorActionListener { _, action, _ ->
            (action == EditorInfo.IME_ACTION_SEND).also { if (it) onAsk(AssistantAttachments.items.isEmpty()) }
        }
    }
    /** While empty it shows a greeting, or the words being heard. */
    val reply = TextView(context).apply {
        setTextColor(ink)
        setHintTextColor(ink)
        hint = context.getString(R.string.assistant_bar_greeting)
        textSize = 17f
        setLineSpacing(0f, 1.25f)
        setTextIsSelectable(true)
    }
    val askScreen = chip(context.getString(R.string.assistant_send)) { onAsk(true) }
    val allowBubble = chip(context.getString(R.string.assistant_bubble_allow), onAllowBubble)
    private val micPermission = chip(context.getString(R.string.assistant_bar_mic_permission), onMicPermission)
    private val describe = chip(context.getString(R.string.assistant_bar_describe)) { onAsk(false) }

    private val dock = FrameLayout(context).apply { clipChildren = false }
    private val atom = ImageView(context).apply { setImageResource(R.drawable.airi_atom) }
    private val rings = List(2) {
        View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(px(2), CYAN)
            }
            alpha = 0f
        }
    }
    private val core = FrameLayout(context).apply {
        clipChildren = false
        rings.forEach { addView(it, FrameLayout.LayoutParams(px(120), px(120), Gravity.CENTER)) }
        addView(atom, FrameLayout.LayoutParams(-1, -1))
        contentDescription = context.getString(R.string.assistant_bar_speak)
        isFocusable = true
    }

    private val attach = Orb(R.drawable.ic_bar_attach, R.string.assistant_bar_attach, PINK, 128, 28) { openTray(!trayOpen) }
    private val share = Orb(R.drawable.ic_bar_screen, R.string.assistant_bar_share, TEAL, 96, -84, onShareScreen)
    private val live = Orb(R.drawable.ic_bar_wave, R.string.assistant_bar_live, VIOLET, -96, -84, onLive)
    private val mute = Orb(R.drawable.ic_bar_mic, R.string.assistant_bubble_mute, VIOLET, -96, -84, onMute)
    private val keys = Orb(R.drawable.ic_bar_key, R.string.assistant_bar_type, INDIGO, -128, 28) { typing(true); onType() }
    private val halt = Orb(R.drawable.ic_bar_stop, R.string.assistant_bar_stop, RED, 0, -112, onStop)
    val stop: View = halt.view
    private val tray = listOf(
        Orb(R.drawable.ic_bar_camera, R.string.assistant_bar_camera, RED, 86, -164) { onAttach(AssistantPickActivity.CAMERA) },
        Orb(R.drawable.ic_bar_image, R.string.assistant_bar_photo, MAGENTA, 0, -180) { onAttach(AssistantPickActivity.PHOTO) },
        Orb(R.drawable.ic_bar_file, R.string.assistant_bar_file, PURPLE, -86, -164) { onAttach(AssistantPickActivity.FILE) },
    )
    private var trayOpen = false
    private var muted = false
    private var liveNow = false

    private val attachedRow = row()
    private val capsule = row()
    private val border = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(CYAN, PURPLE, PINK))
        .apply { cornerRadius = 40 * dp }

    private val floating = ObjectAnimator.ofFloat(core, View.TRANSLATION_Y, 0f, -px(9).toFloat()).apply {
        duration = 2000
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
    }
    private val flow = ValueAnimator.ofFloat(0f, 3f).apply {
        duration = 4000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        val palette = intArrayOf(CYAN, PURPLE, PINK)
        addUpdateListener {
            val step = (it.animatedValue as Float).toInt()
            border.colors = IntArray(3) { i -> palette[(i + step) % 3] }
        }
    }
    private val ripples = rings.mapIndexed { index, ring ->
        ObjectAnimator.ofPropertyValuesHolder(
            ring,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.8f, 1.8f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.8f, 1.8f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.9f, 0f),
        ).apply {
            duration = 1600
            startDelay = index * 800L
            repeatCount = ValueAnimator.INFINITE
        }
    }
    private val spin = ObjectAnimator.ofFloat(atom, View.ROTATION, 0f, 360f).apply {
        duration = 1400
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
    }

    val root: View

    init {
        core.setOnClickListener { if (liveNow) onMute() else onSpeak() }
        dock.addView(core, at(0, 150, 150))
        (listOf(attach, share, live, mute, keys, halt) + tray).forEach { dock.addView(it.view, at(it.y, 80, 80)) }
        (tray.map { it.view } + mute.view + halt.view).forEach { it.visibility = View.GONE }

        val scroller = object : ScrollView(context) {
            override fun onMeasure(width: Int, height: Int) =
                super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(px(220), View.MeasureSpec.AT_MOST))
        }.apply {
            addView(reply)
            isClickable = true
            setPadding(px(20), px(14), px(20), px(14))
            background = shape(card, 26)
        }
        val corner = row().apply {
            gravity = Gravity.END
            addView(small(R.drawable.ic_bar_open, R.string.assistant_bar_open_app, onOpenApp))
            addView(small(R.drawable.ic_bar_close, R.string.assistant_bar_close, onDismiss))
        }
        val chips = row().apply {
            listOf(
                describe,
                askScreen,
                chip(context.getString(R.string.assistant_bar_summarize)) {
                    onQuick(context.getString(R.string.assistant_bar_summarize_prompt))
                },
                chip(context.getString(R.string.assistant_bar_translate)) {
                    onQuick(context.getString(R.string.assistant_bar_translate_prompt))
                },
                micPermission,
                allowBubble,
            ).forEach { addView(it, LinearLayout.LayoutParams(-2, px(44)).apply { marginEnd = px(8) }) }
        }
        val field = row().apply {
            background = shape(surface, 40)
            setPadding(px(4), px(4), px(4), px(4))
            addView(small(R.drawable.ic_bar_close, R.string.assistant_bar_close) { typing(false) })
            addView(input, LinearLayout.LayoutParams(0, -2, 1f))
            addView(small(R.drawable.ic_bar_send, R.string.assistant_send) { onAsk(AssistantAttachments.items.isEmpty()) })
        }
        capsule.apply {
            background = border
            setPadding(px(2), px(2), px(2), px(2))
            addView(field, LinearLayout.LayoutParams(-1, -2))
            visibility = View.GONE
        }
        input.watch { reply.hint = it.ifBlank { context.getString(R.string.assistant_bar_greeting) } }

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(corner)
            addView(scroller, LinearLayout.LayoutParams(-1, -2).apply { setMargins(px(8), px(6), px(8), px(6)) })
            addView(HorizontalScrollView(context).apply { addView(attachedRow) })
            addView(HorizontalScrollView(context).apply { addView(chips) })
            addView(dock, LinearLayout.LayoutParams(-1, px(300)))
            addView(capsule, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
        }
        root = FrameLayout(context).apply {
            clipChildren = false
            // Dims the other app from below in the theme's background colour.
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(faded(0xF5), faded(0xE6), faded(0x40)),
            )
            setOnClickListener { onDismiss() }
            addView(column, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(px(8), px(8), px(8), px(24)) })
        }
        showAttachments()
    }

    /** Animations run only while the bar is on screen. */
    fun awake(on: Boolean) {
        if (on) {
            floating.start()
            flow.start()
        } else {
            floating.cancel()
            flow.cancel()
            listening(false)
            thinking(false)
        }
    }

    fun listening(on: Boolean) {
        if (on) {
            ripples.forEach { if (!it.isStarted) it.start() }
        } else {
            ripples.forEach { it.cancel() }
            rings.forEach { it.alpha = 0f }
            level(0f)
        }
    }

    fun thinking(on: Boolean) {
        if (on) {
            if (!spin.isStarted) spin.start()
        } else {
            spin.cancel()
            atom.rotation = 0f
        }
    }

    fun level(rmsdB: Float) {
        val scale = 1f + rmsdB.coerceIn(0f, 10f) / 40f
        atom.scaleX = scale
        atom.scaleY = scale
    }

    private fun typing(on: Boolean) {
        openTray(false)
        dock.visibility = if (on) View.GONE else View.VISIBLE
        capsule.visibility = if (on) View.VISIBLE else View.GONE
        val keyboard = context.getSystemService(InputMethodManager::class.java)
        if (on) {
            input.requestFocus()
            input.post { keyboard.showSoftInput(input, 0) }
        } else {
            keyboard.hideSoftInputFromWindow(input.windowToken, 0)
        }
    }

    private fun openTray(open: Boolean) {
        if (open == trayOpen) return
        trayOpen = open
        // Stop sits where the tray unfolds.
        halt.view.alpha = if (open) 0f else 1f
        tray.forEach { orb ->
            orb.view.animate().cancel()
            orb.view.visibility = if (open) View.VISIBLE else View.GONE
            if (open) {
                orb.view.translationX = 0f
                orb.view.translationY = -px(orb.y).toFloat()
                orb.view.alpha = 0f
                orb.view.animate().translationX(px(orb.x).toFloat()).translationY(0f).alpha(1f)
                    .setInterpolator(OvershootInterpolator()).setDuration(400).start()
            }
        }
    }

    /** Each attached file stays for follow-up questions until tapped away. */
    fun showAttachments() {
        openTray(false)
        attachedRow.removeAllViews()
        AssistantAttachments.items.toList().forEach { item ->
            val tag = chip(item.name + "  ✕") {
                AssistantAttachments.items.remove(item)
                showAttachments()
            }
            tag.maxWidth = px(200)
            tag.maxLines = 1
            tag.ellipsize = TextUtils.TruncateAt.MIDDLE
            tag.contentDescription = context.getString(R.string.assistant_bar_remove, item.name)
            attachedRow.addView(tag, LinearLayout.LayoutParams(-2, px(44)).apply { setMargins(0, px(4), px(8), px(4)) })
        }
        describe.visibility = if (AssistantAttachments.items.isEmpty()) View.GONE else View.VISIBLE
    }

    fun showMicPermission(visible: Boolean) {
        micPermission.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun showMute(visible: Boolean, muted: Boolean = false) {
        liveNow = visible
        mute.view.visibility = if (visible) View.VISIBLE else View.GONE
        live.view.visibility = if (visible) View.GONE else View.VISIBLE
        core.contentDescription = context.getString(
            if (!visible) R.string.assistant_bar_speak
            else if (muted) R.string.assistant_bubble_unmute else R.string.assistant_bubble_mute,
        )
        if (muted == this.muted) return
        this.muted = muted
        mute.image.setImageResource(if (muted) R.drawable.ic_bar_mic_off else R.drawable.ic_bar_mic)
        mute.label.text =
            context.getString(if (muted) R.string.assistant_bubble_unmute else R.string.assistant_bubble_mute)
    }

    fun showSharing(sharing: Boolean) {
        share.image.background = disc(if (sharing) CYAN else TEAL)
    }

    private fun faded(alpha: Int) = (bg and 0x00FFFFFF) or (alpha shl 24)

    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    /** A height around the atom, in dp from its centre; the sideways offset is translationX. */
    private fun at(y: Int, width: Int, height: Int) =
        FrameLayout.LayoutParams(px(width), px(height), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = px(210 + y - if (height > 80) height / 2 else 28)
        }

    private fun disc(color: Int) = RippleDrawable(
        ColorStateList.valueOf(0x50FFFFFF),
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(px(1), 0x66FFFFFF)
        },
        null,
    )

    private inner class Orb(icon: Int, title: Int, color: Int, val x: Int, val y: Int, action: () -> Unit) {
        val image = ImageView(context).apply {
            setImageResource(icon)
            scaleType = ImageView.ScaleType.CENTER
            background = disc(color)
            elevation = 8 * dp
        }
        val label = TextView(context).apply {
            text = context.getString(title)
            textSize = 12f
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(ink)
        }
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(image, LinearLayout.LayoutParams(px(56), px(56)))
            addView(label)
            translationX = this@Orb.x * dp
            isFocusable = true
            setOnClickListener { action() }
            image.isDuplicateParentStateEnabled = true
        }
    }

    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius * dp
    }

    private fun ripple(color: Int, radius: Int) =
        RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape(color, radius), shape(Color.WHITE, radius))

    private fun chip(label: String, action: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        setTextColor(ink)
        stateListAnimator = null
        background = RippleDrawable(
            ColorStateList.valueOf(0x40FFFFFF),
            shape(card, 30).apply { setStroke(px(1), edge) },
            null,
        )
        setPadding(px(14), 0, px(14), 0)
        setOnClickListener { action() }
    }

    private fun small(image: Int, label: Int, action: () -> Unit) = ImageButton(context).apply {
        setImageResource(image)
        setColorFilter(ink)
        contentDescription = context.getString(label)
        background = ripple(Color.TRANSPARENT, 22)
        layoutParams = LinearLayout.LayoutParams(px(44), px(44))
        setOnClickListener { action() }
    }

    private fun TextView.watch(changed: (CharSequence) -> Unit) =
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = changed(s ?: "")
            override fun afterTextChanged(s: Editable?) = Unit
        })

    private companion object {
        val CYAN = 0xFF22D3EE.toInt()
        val TEAL = 0xFF0891B2.toInt()
        val VIOLET = 0xFF7C3AED.toInt()
        val INDIGO = 0xFF4F46E5.toInt()
        val PURPLE = 0xFF9333EA.toInt()
        val MAGENTA = 0xFFC026D3.toInt()
        val PINK = 0xFFDB2777.toInt()
        val RED = 0xFFE11D48.toInt()
    }
}
