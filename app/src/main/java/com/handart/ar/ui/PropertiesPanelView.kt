package com.handart.ar.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.handart.ar.R
import com.handart.ar.core.AppConfig
import com.handart.ar.scene.SceneController
import java.util.Locale

private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

/**
 * Floating glass panel that edits the selected cube: size slider, colour palette and a
 * short reminder of the manipulation gestures. Changes are forwarded to the scene via
 * callbacks; [bind] updates the controls without firing them.
 */
class PropertiesPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GlassPanelView(context, attrs) {

    var onScaleChanged: ((Float) -> Unit)? = null
    var onColorChanged: ((Int) -> Unit)? = null
    var onClose: (() -> Unit)? = null

    private val titleView = TextView(context)
    private val valueView = TextView(context)
    private val sizeSeek = SeekBar(context)
    private val colorRow = ColorRowView(context)
    private val infoView = TextView(context)
    private var binding = false

    init {
        orientation = VERTICAL
        setPadding(dp(16f).toInt(), dp(14f).toInt(), dp(16f).toInt(), dp(12f).toInt())

        // ---- title row
        val titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleView.apply {
            text = context.getString(R.string.panel_title)
            textSize = 11f
            setTextColor(Color.argb(235, 255, 255, 255))
            letterSpacing = 0.12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        titleRow.addView(titleView, LinearLayout.LayoutParams(0, WRAP, 1f))
        val closeButton = GlassButton(context).apply {
            label = context.getString(R.string.panel_close)
            setOnClickListener { onClose?.invoke() }
        }
        titleRow.addView(closeButton, LinearLayout.LayoutParams(dp(66f).toInt(), dp(34f).toInt()))
        addView(titleRow, LinearLayout.LayoutParams(MATCH, WRAP))

        // ---- size row
        val sizeRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sizeRow.addView(makeLabel(context.getString(R.string.panel_label_size)), LinearLayout.LayoutParams(dp(44f).toInt(), WRAP))
        sizeSeek.apply {
            max = 100
            progressTintList = ColorStateList.valueOf(Color.rgb(124, 231, 255))
            progressBackgroundTintList = ColorStateList.valueOf(Color.argb(70, 255, 255, 255))
            thumbTintList = ColorStateList.valueOf(Color.rgb(160, 236, 255))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (binding) return
                    val s = AppConfig.MIN_CUBE_SCALE +
                        (AppConfig.MAX_CUBE_SCALE - AppConfig.MIN_CUBE_SCALE) * progress / 100f
                    valueView.text = String.format(Locale.US, "%.2f×", s)
                    if (fromUser) onScaleChanged?.invoke(s)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        sizeRow.addView(sizeSeek, LinearLayout.LayoutParams(0, dp(36f).toInt(), 1f))
        valueView.apply {
            text = "—"
            textSize = 12f
            gravity = Gravity.END
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        sizeRow.addView(valueView, LinearLayout.LayoutParams(dp(56f).toInt(), WRAP))
        addView(sizeRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10f).toInt() })

        // ---- colour row
        val colorLayout = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        colorLayout.addView(makeLabel(context.getString(R.string.panel_label_color)), LinearLayout.LayoutParams(dp(44f).toInt(), WRAP))
        colorRow.onColorSelected = { idx -> if (!binding) onColorChanged?.invoke(idx) }
        colorLayout.addView(colorRow, LinearLayout.LayoutParams(0, dp(40f).toInt(), 1f))
        addView(colorLayout, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4f).toInt() })

        // ---- hint
        infoView.apply {
            text = context.getString(R.string.panel_hint)
            textSize = 10.5f
            setTextColor(Color.argb(180, 255, 255, 255))
            setLineSpacing(0f, 1.15f)
        }
        addView(infoView, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6f).toInt() })
    }

    private fun makeLabel(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 12f
        setTextColor(Color.argb(215, 255, 255, 255))
    }

    fun bind(info: SceneController.CubeInfo?) {
        binding = true
        if (info == null) {
            titleView.text = context.getString(R.string.panel_title)
            valueView.text = "—"
            sizeSeek.isEnabled = false
            colorRow.isEnabled = false
            colorRow.selectedIndex = -1
        } else {
            titleView.text = context.getString(R.string.panel_title_cube, info.id)
            sizeSeek.isEnabled = true
            colorRow.isEnabled = true
            val span = AppConfig.MAX_CUBE_SCALE - AppConfig.MIN_CUBE_SCALE
            sizeSeek.progress = ((info.scale - AppConfig.MIN_CUBE_SCALE) / span * 100f).toInt().coerceIn(0, 100)
            valueView.text = String.format(Locale.US, "%.2f×", info.scale)
            colorRow.selectedIndex = info.colorIndex
        }
        binding = false
    }
}
