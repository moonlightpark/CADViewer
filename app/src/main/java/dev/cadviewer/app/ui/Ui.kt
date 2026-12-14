package dev.cadviewer.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

const val BLUE = 0xFF2F86E0.toInt()

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dp(v: Float): Float = v * resources.displayMetrics.density

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun rounded(color: Int, radius: Float, strokeColor: Int = 0, strokeWidth: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius
    if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
}

fun Context.ripple(borderless: Boolean = true) = TypedValue().let {
    theme.resolveAttribute(if (borderless) android.R.attr.selectableItemBackgroundBorderless else android.R.attr.selectableItemBackground, it, true)
    getDrawable(it.resourceId)
}

fun Context.icon(name: String, color: Int, sizeDp: Int = 44, padDp: Int = 9, onClick: (() -> Unit)? = null) = ImageView(this).apply {
    setImageDrawable(Icons.get(name, color))
    val p = dp(padDp)
    setPadding(p, p, p, p)
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    if (onClick != null) {
        background = ripple()
        setOnClickListener { onClick() }
    }
}

fun Context.label(text: String, sizeSp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
    this.text = text
    textSize = sizeSp
    setTextColor(color)
    typeface = if (bold) dev.cadviewer.app.view.Fonts.koreanBold else dev.cadviewer.app.view.Fonts.korean
    // CJK fonts declare very tall bounding metrics; without this every line of text gets large blank bands
    includeFontPadding = false
}

/** Shows text that does not fit by scrolling it right-to-left on one line instead of cutting it off. */
fun TextView.marquee() = apply {
    setSingleLine(true)
    ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
    marqueeRepeatLimit = -1
    setHorizontallyScrolling(true)
    isFocusable = false
    isSelected = true          // the marquee only runs while the view is selected (or focused)
}

/** Icon above a caption, as used in toolbars and tool grids. */
fun Context.iconButton(name: String, caption: String, color: Int, iconDp: Int = 30, textSp: Float = 11.5f, onClick: () -> Unit) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER
    addView(ImageView(context).apply {
        setImageDrawable(Icons.get(name, color))
        layoutParams = LinearLayout.LayoutParams(dp(iconDp), dp(iconDp))
    })
    addView(label(caption, textSp, color).apply {
        gravity = Gravity.CENTER; maxLines = 1
        setAutoSizeTextTypeUniformWithConfiguration(7, textSp.toInt().coerceAtLeast(8), 1, TypedValue.COMPLEX_UNIT_SP)
    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(19)))
    background = ripple(false)
    setOnClickListener { onClick() }
}

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

fun View.pad(l: Int, t: Int, r: Int, b: Int) = setPadding(context.dp(l), context.dp(t), context.dp(r), context.dp(b))

fun Activity.shareFile(file: File) {
    try {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val mime = when (file.extension.lowercase()) {
            "pdf" -> "application/pdf"; "png" -> "image/png"; else -> "application/octet-stream"
        }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "공유"))
    } catch (e: Exception) {
        toast("공유할 수 없습니다: ${e.message}")
    }
}

val TEXT_DARK = Color.rgb(0x22, 0x22, 0x22)
