package dev.cadviewer.app.view

import android.graphics.Typeface
import dev.cadviewer.app.data.Store
import java.io.File

/**
 * Text is drawn with Noto Sans CJK KR, the Korean face that ships with Android, loaded straight from
 * the system font collection. Loading it by file keeps drawings and labels in the same legible face
 * even when the device's own UI font has been replaced by the manufacturer or the user.
 */
object Fonts {
    val korean: Typeface by lazy {
        val candidates = listOf(
            "/system/fonts/NotoSansCJK-Regular.ttc" to 1,      // collection order: JP, KR, SC, TC
            "/system/fonts/NotoSansCJKkr-Regular.otf" to 0,
            "/system/fonts/NotoSansKR-Regular.otf" to 0,
            "/product/fonts/NotoSansKR-VF.ttf" to 0,
        )
        for ((path, index) in candidates) {
            try {
                val f = File(path)
                if (f.canRead()) return@lazy Typeface.Builder(f).setTtcIndex(index).build()
            } catch (_: Exception) {
            }
        }
        Typeface.create("sans-serif", Typeface.NORMAL)
    }

    val koreanBold: Typeface by lazy { Typeface.create(korean, Typeface.BOLD) }

    fun current(): Typeface = if (Store.fontMode == 0) korean else Typeface.DEFAULT
}
