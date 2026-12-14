package dev.cadviewer.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import dev.cadviewer.app.cad.DxfParser
import dev.cadviewer.app.cad.Drawing
import dev.cadviewer.app.cad.COLOR_FG
import dev.cadviewer.app.data.Anno
import dev.cadviewer.app.data.Fmt
import dev.cadviewer.app.data.Store
import dev.cadviewer.app.dwg.DwgNative
import dev.cadviewer.app.view.CadView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ViewerActivity : Activity(), CadView.Listener {
    private lateinit var file: File
    private lateinit var cad: CadView
    private lateinit var panel: LinearLayout
    private lateinit var strip: LinearLayout
    private lateinit var stripText: TextView
    private lateinit var stripButtons: LinearLayout
    private lateinit var loading: LinearLayout
    private lateinit var lwButton: View
    private lateinit var hlButton: View
    private lateinit var gridButton: View
    private lateinit var adviceButton: View
    private lateinit var adviceCard: LinearLayout
    private lateinit var adviceText: TextView
    private lateinit var adviceImage: android.widget.ImageView
    private lateinit var adviceScroll: ScrollView
    private var channelChart: Bitmap? = null
    private lateinit var topBar: View
    private lateinit var subBar: View
    private lateinit var bottomBar: View
    private lateinit var fullExit: View
    private var fullscreen = false
    private lateinit var canvasFrame: FrameLayout
    private val toolbarButtons = HashMap<String, LinearLayout>()
    private var openPanel: String? = null
    private var drawing: Drawing? = null

    private val white = Color.WHITE
    private val panelBg = 0xFF000000.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        file = File(intent.getStringExtra("path") ?: run { finish(); return })
        // one file reached by two spellings of its path (/sdcard and /storage/emulated/0) is still one file
        file = try { file.canonicalFile } catch (e: Exception) { file }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setBackgroundColor(white) }

        // top bar
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(white); pad(4, 0, 4, 0) }
        top.addView(icon("back", BLUE, 48, 10) { finish() })
        top.addView(label(file.nameWithoutExtension, 19f, TEXT_DARK).apply { gravity = Gravity.CENTER }.marquee(), lp(0, WRAP, 1f))
        top.addView(icon("searchText", BLUE, 48, 9) { searchText() })
        val menuBtn = icon("menu", BLUE, 48, 9)
        menuBtn.background = ripple()
        menuBtn.setOnClickListener { showMenu(it) }
        top.addView(menuBtn)
        root.addView(top, lp(MATCH, dp(54)))

        // canvas + overlays
        val frame = FrameLayout(this)
        canvasFrame = frame
        cad = CadView(this).also { it.listener = this }
        cad.topInset = dp(48)
        frame.addView(cad, FrameLayout.LayoutParams(MATCH, MATCH))

        val overlay = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sub = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0xE6121416.toInt()); pad(2, 0, 4, 0) }
        sub.addView(icon("extents", 0xFFB8BCC0.toInt(), 41, 7) { setFullscreen(true) })
        lwButton = icon("lineweight", 0xFFB8BCC0.toInt(), 41, 7) {
            Store.lineweights = !Store.lineweights
            cad.applySettings(); updateLw()
            toast(if (Store.lineweights) "선을 굵게 표시합니다" else "선을 가늘게 표시합니다")
        }
        sub.addView(lwButton)
        sub.addView(icon("contrast", 0xFFB8BCC0.toInt(), 41, 7) { cycleBackground() })
        sub.addView(icon("rotate", 0xFFB8BCC0.toInt(), 41, 7) { toggleOrientation() })
        hlButton = icon("marker", Store.highlightColor, 41, 7) { toggleHighlight() }
        sub.addView(hlButton)
        gridButton = icon("gridlines", 0xFF35D0FF.toInt(), 41, 7) { toggleGrid() }
        sub.addView(gridButton)
        sub.addView(View(this), lp(0, 1, 1f))
        sub.addView(icon("pages", 0xFF4FA3E8.toInt(), 41, 6) { switchDrawing() })
        overlay.addView(sub, lp(MATCH, dp(48)))

        strip = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0xF01E2A38.toInt()); pad(12, 0, 4, 0); visibility = View.GONE }
        stripText = label("", 13.5f, white).apply {
            maxLines = 2
            setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        strip.addView(stripText, lp(0, dp(40), 1f))
        stripButtons = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        strip.addView(stripButtons)
        overlay.addView(strip, lp(MATCH, dp(46)))
        frame.addView(overlay, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        fullExit = LinearLayout(this).apply {
            background = rounded(0x99202428.toInt(), dp(23f)); visibility = View.GONE
            addView(icon("collapse", Color.WHITE, 46, 10) { setFullscreen(false) })
            addView(icon("rotate", Color.WHITE, 46, 10) { toggleOrientation() })
        }
        frame.addView(fullExit, FrameLayout.LayoutParams(WRAP, dp(46), Gravity.TOP or Gravity.START).apply { setMargins(dp(10), dp(34), 0, 0) })

        // floating buttons on the right edge: zoom in/out, reading guide, materials
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun sideButton(name: String, color: Int, action: () -> Unit) = icon(name, color, 44, 10, action).apply {
            background = rounded(0xCC202428.toInt(), dp(22f))
            side.addView(this, lp(dp(44), dp(44)).apply { bottomMargin = dp(8) })
        }
        sideButton("zoomIn", Color.WHITE) { cad.zoomBy(1.6) }
        sideButton("zoomOut", Color.WHITE) { cad.zoomBy(1 / 1.6) }
        adviceButton = sideButton("advice", 0xFF9AA0A6.toInt()) { setAdvice(!Store.adviceOn) }
        sideButton("materials", 0xFF4FC3F7.toInt()) { showMaterials() }
        frame.addView(side, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(8) })

        // reading-guide card along the bottom of the canvas
        adviceText = label("", 14f, Color.WHITE).apply { setLineSpacing(dp(3f), 1f) }
        adviceCard = LinearLayout(this).apply {
            background = rounded(0xF01E2A38.toInt(), dp(10f), 0xFFE0B83C.toInt(), dp(1)); pad(12, 10, 6, 10); visibility = View.GONE; isClickable = true
            addView(icon("advice", 0xFFFFD21F.toInt(), 30, 3))
            adviceImage = android.widget.ImageView(context).apply {
                adjustViewBounds = true; visibility = View.GONE; setBackgroundColor(Color.WHITE)
                setOnClickListener { showChannelChart() }
            }
            val body = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(adviceText); addView(adviceImage, lp(MATCH, WRAP).apply { topMargin = dp(8) })
            }
            adviceScroll = ScrollView(context).apply { addView(body) }
            addView(adviceScroll, lp(0, WRAP, 1f).apply { marginStart = dp(8) })
            addView(icon("close", 0xFFB8BCC0.toInt(), 36, 9) { adviceCard.visibility = View.GONE })
        }
        frame.addView(adviceCard, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { setMargins(dp(8), 0, dp(60), dp(8)) })

        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; isClickable = true }
        frame.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        loading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(Color.BLACK); isClickable = true
            // explicit WRAP widths: a vertical LinearLayout would otherwise stretch children and left-align the text
            addView(ProgressBar(context), lp(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(label("도면을 여는 중…", 15f, 0xFFB8BCC0.toInt()).apply { pad(0, 14, 0, 0); gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER },
                lp(MATCH, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
        frame.addView(loading, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(frame, lp(MATCH, 0, 1f))

        // bottom toolbar
        val bar = LinearLayout(this).apply { setBackgroundColor(0xFF4A4D50.toInt()); pad(4, 5, 4, 5) }
        fun tb(key: String, iconName: String, caption: String, action: () -> Unit) {
            val b = iconButton(iconName, caption, white, 30, 11.5f, action)
            toolbarButtons[key] = b
            bar.addView(b, lp(0, MATCH, 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
        }
        tb("draw", "draw", "그리기") { toggle("draw") }
        tb("measure", "measure", "측정") { toggle("measure") }
        tb("photo", "camera", "사진") { closePanel(); saveSnapshot() }
        tb("layer", "layers", "레이어") { toggle("layer") }
        tb("layout", "layout", "레이아웃") { toggle("layout") }
        tb("tools", "tools", "도구") { toggle("tools") }
        tb("settings", "settings", "설정") { toggle("settings") }
        root.addView(bar, lp(MATCH, dp(72)))
        topBar = top; subBar = sub; bottomBar = bar
        setContentView(root)
        window.statusBarColor = white
        applyOrientationLayout()
        updateLw()
        load()
    }

    /**
     * Full-screen view: hides the title bar, tool bars and system bars so the canvas takes the whole
     * display, then fits the drawing to it. Leaving it restores the bars and fits again.
     */
    private fun setFullscreen(on: Boolean) {
        if (drawing == null) return
        fullscreen = on
        if (on) {
            closePanel(); cad.cancelTool(); cad.select(null)
        }
        val v = if (on) View.GONE else View.VISIBLE
        topBar.visibility = v; subBar.visibility = v; bottomBar.visibility = v
        fullExit.visibility = if (on) View.VISIBLE else View.GONE
        cad.topInset = if (on) 0 else dp(48)
        if (!on) updateStrip() else strip.visibility = View.GONE
        applySystemUi()
        // fit once the canvas has its new size
        cad.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                cad.viewTreeObserver.removeOnGlobalLayoutListener(this)
                cad.post { cad.zoomExtents() }
            }
        })
        cad.requestLayout()
        if (on) toast("전체 화면 보기입니다. 왼쪽 위 버튼이나 뒤로 키로 돌아갑니다")
    }

    private fun isLandscape() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    /** System bars are hidden in full-screen view, and the status bar also in landscape where height is scarce. */
    private fun applySystemUi() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = when {
            fullscreen -> View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            isLandscape() -> View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN
            else -> View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }
    }

    /** Landscape leaves little height, so the title bar and tool bar are made slimmer there. */
    private fun applyOrientationLayout() {
        val land = isLandscape()
        topBar.layoutParams = topBar.layoutParams.apply { height = dp(if (land) 44 else 54) }
        bottomBar.layoutParams = bottomBar.layoutParams.apply { height = dp(if (land) 60 else 72) }
        applySystemUi()
    }

    /**
     * Switches between portrait and landscape from inside the app, so it works even when the phone's
     * auto-rotate is off. Landscape follows the sensor between its two directions.
     */
    private fun toggleOrientation() {
        requestedOrientation = if (isLandscape()) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientationLayout()
        // panels are sized against the canvas height, which has just changed
        canvasFrame.post {
            when (openPanel) {
                "settings" -> showSettings(0)
                "layerList" -> showLayerList()
                "layout" -> showLayouts()
            }
        }
    }

    /** Tallest a pop-up panel may be: its preferred height, but never more than the canvas can show. */
    private fun panelMax(preferredDp: Int): Int {
        val available = canvasFrame.height - dp(8)
        return if (available > 0) minOf(dp(preferredDp), available) else dp(preferredDp)
    }

    /** Reference lines through X/Y grid labels. */
    private fun toggleGrid() {
        Store.gridOn = !Store.gridOn
        cad.applySettings()
        val n = cad.space?.gridLines?.size ?: 0
        toast(if (!Store.gridOn) "기준선 끔" else if (n > 0) "기준선 켬 (${n}개)" else "이 화면에는 X/Y 기준 표기가 없습니다")
        updateHl()
        if (openPanel == "settings") showSettings(0)
    }

    private fun updateHl() {
        (gridButton as android.widget.ImageView).setImageDrawable(Icons.get("gridlines", if (Store.gridOn) 0xFF35D0FF.toInt() else 0xFF70757A.toInt()))
        (hlButton as android.widget.ImageView).setImageDrawable(Icons.get("marker", if (Store.highlightOn) Store.highlightColor else 0xFF70757A.toInt()))
    }

    /**
     * Fluorescent highlighting of tray-installation content. Which items match is decided while the
     * drawing is read, so switching it on for a drawing opened with it off reads the drawing again.
     */
    private fun toggleHighlight() {
        val on = !Store.highlightOn
        Store.highlightOn = on
        updateHl()
        cad.applySettings()
        val d = drawing
        toast(if (!on) "형광 강조 끔" else if (d != null && d.hlLayers + d.hlBlocks + d.hlTexts == 0) "형광 강조 켬 (이 도면에는 강조 단어에 해당하는 내용이 없습니다)" else "형광 강조 켬")
        if (openPanel == "settings") showSettings(0)
    }

    private fun reload() {
        if (drawing == null) return
        closePanel(); cad.cancelTool()
        loading.visibility = View.VISIBLE
        load()
    }

    private fun editHighlightWords() {
        val input = EditText(this).apply { setText(Store.highlightWords); minLines = 3; gravity = Gravity.TOP }
        AlertDialog.Builder(this).setTitle("강조 단어")
            .setMessage("쉼표로 구분해 적습니다. 레이어 이름, 블록 이름, 도면 문자에 이 단어가 들어 있으면 형광색으로 표시합니다. 영문 대소문자는 구분하지 않습니다.")
            .setView(FrameLayout(this).apply { pad(20, 0, 20, 0); addView(input) })
            .setNegativeButton("취소", null)
            .setNeutralButton("기본값") { _, _ -> Store.highlightWords = Store.DEFAULT_HIGHLIGHT_WORDS; reload() }
            .setPositiveButton("저장") { _, _ -> Store.highlightWords = input.text.toString(); reload() }
            .show()
    }

    /** One tap switches the canvas background: black, white, grey. */
    private fun cycleBackground() {
        val next = (Store.bgMode + 1) % 3
        Store.bgMode = next
        cad.applySettings()
        loading.setBackgroundColor(CadView.BACKGROUNDS[next])
        toast("배경: " + listOf("검정색", "흰색", "회색")[next])
        if (openPanel == "settings") showSettings(0)
    }

    private fun updateLw() {
        lwButton.alpha = if (Store.lineweights) 1f else 0.55f
    }

    // ------------------------------------------------------------------ loading

    private fun load() {
        Thread {
            try {
                var src = file
                if (file.extension.equals("dwg", true)) {
                    if (!DwgNative.available) throw IllegalStateException("이 빌드에는 DWG 변환 모듈이 없습니다")
                    // "v2": bump when the bundled converter changes so stale conversions are not reused
                    val key = "dwg_v2_${file.absolutePath.hashCode().toUInt()}_"
                    val out = File(cacheDir, "$key${file.lastModified()}_${file.length()}.dxf")
                    pruneConversions(out, key)
                    if (!out.exists() || out.length() == 0L) {
                        // the converted drawing is roughly eight times the size of the DWG
                        val need = file.length() * 9
                        if (cacheDir.usableSpace < need)
                            throw IllegalStateException("저장 공간이 부족합니다. 이 도면을 열려면 약 ${need / 1048576 + 1}MB의 여유 공간이 필요합니다.")
                        val rc = DwgNative.dwgToDxf(file.absolutePath, out.absolutePath)
                        if (rc != 0) {
                            out.delete()
                            throw IllegalStateException("DWG 파일을 읽지 못했습니다 (코드 $rc)")
                        }
                        if (!out.exists() || out.length() == 0L) {
                            out.delete()
                            throw IllegalStateException("변환한 도면을 저장하지 못했습니다. 저장 공간을 확인해 주세요.")
                        }
                    }
                    src = out
                }
                // Keywords are always applied while reading. The highlight switch only changes how matches are
                // drawn, so counts, the materials list and the reading guide stay the same whether it is on or off.
                val d = DxfParser.parse(src, Store.highlightList) { isDestroyed }
                if (src != file) src.setLastModified(System.currentTimeMillis())
                val annos = Anno.load(Store.annoFile(this, file.absolutePath))
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    drawing = d
                    cad.annos.clear(); cad.annos.addAll(annos)
                    cad.setDrawing(d)
                    loading.visibility = View.GONE
                    Store.addRecent(file.absolutePath)
                    if (d.model.isEmpty && d.spaces.all { it.isEmpty }) toast("표시할 객체가 없습니다")
                    else if (Store.highlightOn && d.hlLayers + d.hlBlocks + d.hlTexts > 0)
                        toast("형광 강조: 레이어 ${d.hlLayers}개, 블록 ${d.hlBlocks}종, 문자 ${d.hlTexts}개" +
                            (if (Store.gridOn && d.model.gridLines.isNotEmpty()) "\n기준선: ${d.model.gridLines.size}개" else ""))
                    else if (Store.gridOn && d.model.gridLines.isNotEmpty()) toast("기준선: ${d.model.gridLines.size}개")
                    updateHl()
                    if (Store.adviceOn) setAdvice(true)
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    val msg = if (t is OutOfMemoryError) "도면이 너무 커서 메모리가 부족합니다. 다른 앱을 닫고 다시 시도해 주세요." else t.message ?: t.toString()
                    AlertDialog.Builder(this).setTitle("도면을 열 수 없습니다").setMessage(msg)
                        .setPositiveButton("확인") { _, _ -> finish() }.setCancelable(false).show()
                }
            }
        }.start()
    }

    /**
     * Converted drawings can be hundreds of megabytes. Keeps the one about to be used plus the two most
     * recent others within a 600 MB budget; older converter versions and earlier conversions of the same
     * file (it was edited or re-imported) are always dropped.
     */
    private fun pruneConversions(current: File, sameFilePrefix: String) {
        val all = cacheDir.listFiles { f -> f.name.startsWith("dwg_") && f.name.endsWith(".dxf") } ?: return
        var budget = 600L * 1024 * 1024
        var kept = 0
        for (f in all.sortedByDescending { it.lastModified() }) {
            if (f == current) continue
            val keep = f.name.startsWith("dwg_v2_") && !f.name.startsWith(sameFilePrefix) && kept < 2 && f.length() <= budget
            if (keep) {
                kept++; budget -= f.length()
            } else f.delete()
        }
    }

    // ------------------------------------------------------------------ CadView.Listener

    override fun onToolChanged() {
        // the guide card would sit on top of the area being measured or drawn on
        if (cad.tool != null) adviceCard.visibility = View.GONE
        updateStrip()
    }
    override fun onSelection(anno: Anno?) = updateStrip()
    override fun onMessage(msg: String) = toast(msg)
    override fun onAnnosChanged() = Anno.save(Store.annoFile(this, file.absolutePath), cad.annos)
    override fun onLayersChanged() {
        if (openPanel == "layerList") showLayerList()
    }

    override fun onNavChanged() = updateStrip()

    // ------------------------------------------------------------------ reading guide

    /** Turns the beginner's reading guide on or off. On, it shows an overview and explains whatever is tapped. */
    private fun setAdvice(on: Boolean) {
        Store.adviceOn = on
        cad.adviceMode = on
        (adviceButton as android.widget.ImageView).setImageDrawable(Icons.get("advice", if (on) 0xFFFFD21F.toInt() else 0xFF9AA0A6.toInt()))
        val d = drawing
        val sp = cad.space
        if (on && d != null && sp != null) showAdvice(dev.cadviewer.app.cad.Advisor.summary(d, sp), dev.cadviewer.app.cad.Advisor.hasChannelWork(d, sp))
        else adviceCard.visibility = View.GONE
    }

    private fun rodKey() = Integer.toHexString(file.absolutePath.hashCode())

    /** Asks for the threaded rod length, how many and the stock length; the result shows in the materials list. */
    private fun askRod() {
        val sp = cad.space ?: return
        val plan = dev.cadviewer.app.cad.InkPlan
        val fit = dev.cadviewer.app.cad.Fittings
        val old = Store.rodSpec(rodKey())
        // one rod per anchor or rod symbol is the usual starting point
        val counted = sp.blockStats.values.filter { !fit.isFitting(it.name) && plan.isAnchor(it.name) }.sumOf { it.count }
        fun num(v: Double) = if (v == Math.floor(v)) v.toLong().toString() else v.toString()
        fun field(value: String, hint: String, decimal: Boolean) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
            setText(value); this.hint = hint
        }
        val length = field(old?.let { num(it[0]) } ?: "", "전산볼트 한 개의 길이", true)
        val count = field((old?.get(1)?.toInt() ?: counted).let { if (it > 0) it.toString() else "" }, "개수", false)
        val stock = field(num(old?.get(2) ?: 3000.0), "정척 길이", true)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; pad(22, 0, 22, 0)
            addView(label("한 개의 길이 (천장에서 트레이나 찬넬까지 내려오는 길이)", 13f, 0xFF555555.toInt())); addView(length)
            addView(label("개수" + (if (counted > 0) " (도면의 앙카·전산볼트 기호 ${counted}개)" else ""), 13f, 0xFF555555.toInt()).apply { pad(0, 8, 0, 0) }); addView(count)
            addView(label("정척(한 본의 길이)", 13f, 0xFF555555.toInt()).apply { pad(0, 8, 0, 0) }); addView(stock)
        }
        AlertDialog.Builder(this).setTitle("전산볼트 수량 계산").setMessage("같은 길이의 전산볼트를 정척에서 몇 개씩 잘라 몇 본이 필요한지 계산합니다.")
            .setView(box).setNegativeButton("취소", null)
            .setPositiveButton("계산") { _, _ ->
                val l = length.text.toString().toDoubleOrNull()
                val c = count.text.toString().toIntOrNull()
                val s = stock.text.toString().toDoubleOrNull()
                if (l == null || c == null || s == null || l <= 0 || c <= 0 || s <= 0) toast("길이, 개수, 정척을 숫자로 입력하세요")
                else {
                    Store.setRodSpec(rodKey(), l, c, s); showMaterials()
                }
            }.show()
    }

    /** The fittings chart for channel and trapeze work, read from the app's assets once. */
    private fun chartBitmap(): Bitmap? {
        if (channelChart == null) channelChart = try {
            assets.open("channel_fittings.jpg").use { android.graphics.BitmapFactory.decodeStream(it) }
        } catch (e: Exception) { null }
        return channelChart
    }

    private fun showChannelChart() {
        val bmp = chartBitmap() ?: return
        android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar).apply {
            val box = FrameLayout(context)
            box.addView(ZoomImageView(context, bmp), FrameLayout.LayoutParams(MATCH, MATCH))
            box.addView(label("닫기", 15f, Color.WHITE).apply {
                background = rounded(0xCC222222.toInt(), dp(18f)); pad(18, 9, 18, 9); setOnClickListener { dismiss() }
            }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(14), dp(14), 0) })
            setContentView(box)
            show()
        }
    }

    private fun showAdvice(text: String, chart: Boolean = false) {
        adviceText.text = dev.cadviewer.app.cad.Advisor.wrap(text)
        val bmp = if (chart) chartBitmap() else null
        adviceImage.setImageBitmap(bmp)
        adviceImage.visibility = if (bmp != null) View.VISIBLE else View.GONE
        adviceCard.visibility = View.VISIBLE
        // the card may not cover more than about a third of the canvas
        adviceScroll.layoutParams = adviceScroll.layoutParams.apply { height = WRAP }
        adviceScroll.scrollTo(0, 0)
        adviceText.maxLines = 80
        adviceCard.post {
            // with the chart the card may take half the canvas, so the picture is not a sliver
            val limit = if (adviceImage.visibility == View.VISIBLE) canvasFrame.height / 2 else canvasFrame.height / 3
            val sv = adviceScroll
            if (sv.height > limit) sv.layoutParams = sv.layoutParams.apply { height = limit }
        }
    }

    override fun onAdviceTap(text: String?, block: dev.cadviewer.app.cad.BlockStat?, layer: Int) {
        val d = drawing ?: return
        val adv = dev.cadviewer.app.cad.Advisor
        val parts = ArrayList<String>()
        if (text != null) parts.add(adv.text(text) ?: "문자 '$text'입니다. 이 문자에 대한 설명은 준비되어 있지 않습니다.")
        if (block != null && text == null) parts.add(adv.block(block.name, block.count))
        if (layer >= 0) {
            val l = d.layers[layer]
            parts.add(adv.layer(l.name) + if (l.highlight) " 트레이 설치 관련 내용이라 형광색으로 강조됩니다." else "")
        }
        // channel and trapeze work comes with the fittings chart
        val chart = adv.isChannelWork(text) || adv.isChannelWork(block?.name) || (layer >= 0 && adv.isChannelWork(d.layers[layer].name))
        if (chart) parts.add(adv.channelChart())
        showAdvice(if (parts.isEmpty()) "여기에는 설명할 객체가 없습니다. 선이나 글자를 탭해 보세요." else parts.joinToString("\n"), chart)
    }

    // ------------------------------------------------------------------ materials

    /** Asks which material a path is for and its stock length, then starts tracing the path. */
    private fun askMaterial() {
        val name = EditText(this).apply { setText(Store.matName); setSingleLine(); hint = "자재 이름 (예: 트레이 W600, 찬넬 41x41)" }
        val stock = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(Store.matStock.toString().removeSuffix(".0")); hint = "정척 길이"
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; pad(22, 0, 22, 0)
            addView(label("자재 이름", 13f, 0xFF555555.toInt())); addView(name)
            addView(label("정척(한 본의 길이)", 13f, 0xFF555555.toInt()).apply { pad(0, 8, 0, 0) }); addView(stock)
        }
        AlertDialog.Builder(this).setTitle("자재 경로").setMessage("자재가 놓일 경로를 도면 위에 따라 그리면, 정척 몇 본이 필요하고 어떻게 잘라야 하는지 계산합니다.")
            .setView(box).setNegativeButton("취소", null)
            .setPositiveButton("경로 그리기") { _, _ ->
                val n = name.text.toString().trim().replace("|", "/").ifEmpty { "자재" }
                val st = stock.text.toString().toFloatOrNull()
                if (st == null || st <= 0f) {
                    toast("정척 길이를 숫자로 입력하세요"); return@setPositiveButton
                }
                Store.matName = n; Store.matStock = st
                cad.materialSpec = n + "|" + stock.text.toString().trim()
                cad.startTool("matpath")
            }.show()
    }

    /** Material list: cutting plan for the traced material paths, plus counts of support symbols. */
    private fun showMaterials() {
        val sp = cad.space ?: return
        val sb = StringBuilder()
        val k = Store.measureScale.toDouble()
        fun len(v: Double) = dev.cadviewer.app.cad.Units.num(v, -1).let { s ->
            // thousands separators make cut lengths easier to read off
            val whole = s.substringBefore('.')
            val frac = s.substringAfter('.', "")
            String.format(Locale.US, "%,d", whole.toLongOrNull() ?: 0L) + (if (frac.isEmpty()) "" else ".$frac")
        }
        val paths = cad.annos.filter { it.space == sp.name && it.type == "matpath" }
        val groups = paths.groupBy { it.text }
        if (groups.isEmpty() && Store.rodSpec(rodKey()) == null) {
            sb.append("아직 자재 경로가 없습니다.\n\n아래 '자재 추가'의 '자재 경로 그리기'를 눌러 자재 이름과 정척 길이를 정하고, 자재가 놓일 경로를 도면 위에 따라 그리세요. " +
                "꺾이는 곳마다 점을 찍으면 곧은 구간마다 정척 몇 본과 재단 길이를 계산합니다.\n")
        }
        val mats = dev.cadviewer.app.cad.Materials
        val fit = dev.cadviewer.app.cad.Fittings
        fun n(v: Int) = String.format(Locale.US, "%,d", v)
        // cut plans, one block of text per material, filed under the material's category
        val plans = HashMap<String, StringBuilder>()
        for ((spec, list) in groups) {
            val name = spec.substringBefore('|')
            val stock = spec.substringAfter('|', "").toDoubleOrNull() ?: continue
            // every straight leg between two tapped points is one run, in displayed (scaled) length
            val runs = ArrayList<Double>()
            for (a in list) {
                var i = 2
                while (i + 1 < a.pts.size) {
                    runs.add(Math.hypot(a.pts[i] - a.pts[i - 2], a.pts[i + 1] - a.pts[i - 1]) * k); i += 2
                }
            }
            val r = dev.cadviewer.app.cad.CutPlan.plan(runs, stock)
            val o = plans.getOrPut(mats.category(name)) { StringBuilder() }
            o.append("  ▸ ").append(name).append("  (정척 ").append(len(stock)).append(")\n")
            o.append("    곧은 구간 ").append(runs.size).append("개, 합계 ").append(len(r.total)).append("\n")
            o.append("    필요 수량: 정척 ").append(r.bars).append("본\n")
            if (r.fullBars > 0) o.append("    · 자르지 않고 쓰는 것: ").append(r.fullBars).append("본\n")
            if (r.cutBars.isNotEmpty()) {
                o.append("    · 잘라 쓰는 것: ").append(r.cutBars.size).append("본\n")
                r.cutBars.forEachIndexed { i, b ->
                    o.append("       ").append(i + 1).append("번: ").append(b.pieces.joinToString(" + ") { len(it) })
                        .append("  (남는 길이 ").append(len(b.rest)).append(")\n")
                }
                o.append("    남는 길이 합계 ").append(len(r.waste)).append("\n")
            }
        }
        // threaded rod: so many pieces of one length out of stock bars
        Store.rodSpec(rodKey())?.let { r ->
            val o = plans.getOrPut(mats.ROD) { StringBuilder() }
            o.append("  ▸ 전산볼트  길이 ").append(len(r[0])).append(" × ").append(n(r[1].toInt())).append("개  (정척 ").append(len(r[2])).append(")\n")
            val rp = dev.cadviewer.app.cad.Rods.plan(r[0], r[1].toInt(), r[2])
            if (rp == null) o.append("    길이가 정척보다 깁니다. 값을 다시 확인하세요.\n")
            else {
                o.append("    정척 한 본에서 ").append(rp.perBar).append("개씩 자릅니다.\n")
                o.append("    필요 수량: 정척 ").append(n(rp.bars)).append("본\n")
                o.append("    남는 길이 합계 ").append(len(rp.rest)).append("\n")
            }
        }
        // symbols counted from the drawing: tray parts by their size in the name, the rest by keyword
        val symbols = sp.blockStats.values.filter { it.highlighted || fit.isFitting(it.name) }.groupBy { mats.category(it.name) }
        for (cat in mats.ORDER) {
            val plan = plans[cat]
            val list = symbols[cat]?.sortedByDescending { it.count } ?: emptyList()
            if (plan == null && list.isEmpty()) continue
            sb.append("■ ").append(cat)
            if (list.isNotEmpty()) sb.append("  (기호 ").append(n(list.size)).append("종 ").append(n(list.sumOf { it.count })).append("개)")
            sb.append("\n")
            if (plan != null) sb.append(plan)
            for (b in list) {
                sb.append("  · ").append(b.name).append("  ").append(n(b.count)).append("개")
                fit.label(b.name)?.let { sb.append("  (").append(it).append(")") }
                sb.append("\n")
            }
            sb.append("\n")
        }
        if (symbols.isNotEmpty()) sb.append("기호 수량은 도면의 기호 이름으로 센 값입니다. ")
        sb.append("재단 계획은 그린 경로의 길이만으로 계산합니다. 톱날 두께, 이음 부속, 여유분은 포함하지 않았으니 발주 전에 확인하세요.")
        val text = sb.toString()
        val view = TextView(this).apply { this.text = text; textSize = 14.5f; setTextColor(TEXT_DARK); setTextIsSelectable(true); pad(22, 8, 22, 0) }
        AlertDialog.Builder(this).setTitle("자재 목록").setView(ScrollView(this).apply { addView(view) })
            .setPositiveButton("자재 추가") { _, _ ->
                AlertDialog.Builder(this).setTitle("자재 추가")
                    .setItems(arrayOf("자재 경로 그리기 (트레이, 찬넬 등의 재단 계획)", "전산볼트 수량 계산")) { _, i -> if (i == 0) askMaterial() else askRod() }
                    .setNegativeButton("취소", null).show()
            }
            .setNeutralButton("복사") { _, _ ->
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("CAD", text))
                toast("클립보드에 복사했습니다")
            }
            .setNegativeButton("닫기", null).create().apply {
                // a stray touch beside the list should not close it
                setCanceledOnTouchOutside(false)
                show()
            }
    }

    override fun onAskMark(callback: (Int, String) -> Unit) {
        var status = 0
        var answered = false
        val memo = EditText(this).apply { hint = "메모 (선택)"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("작업 표시")
            .setSingleChoiceItems(CadView.MARK_NAMES, 0) { _, which -> status = which }
            .setView(FrameLayout(this).apply { pad(20, 0, 20, 0); addView(memo) })
            .setPositiveButton("확인") { _, _ -> answered = true; callback(status, memo.text.toString().trim().replace("|", "/")) }
            .setNegativeButton("취소", null)
            .setOnDismissListener { if (!answered) callback(-1, "") }
            .show()
    }

    override fun onAskText(title: String, callback: (String) -> Unit) {
        val input = EditText(this).apply { setSingleLine() }
        val box = FrameLayout(this).apply { pad(20, 8, 20, 0); addView(input) }
        var answered = false
        AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("확인") { _, _ -> answered = true; callback(input.text.toString()) }
            .setNegativeButton("취소", null)
            .setOnDismissListener { if (!answered) callback("") }
            .create().apply {
                window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
                show()
            }
        input.requestFocus()
    }

    private fun stripButton(text: String, color: Int = white, action: () -> Unit) {
        stripButtons.addView(label(text, 13.5f, color, true).apply {
            pad(12, 9, 12, 9); background = ripple(false); setOnClickListener { action() }
        })
    }

    private fun updateStrip() {
        stripButtons.removeAllViews()
        val tool = cad.tool
        when {
            tool != null -> {
                stripText.text = cad.toolHint()
                if (tool != "pickHide" && tool != "pickKeep") stripButton("실행취소") { cad.undoPoint() }
                if (cad.needsFinish) stripButton("완료", 0xFF6FD08C.toInt()) {
                    val before = cad.annos.size
                    cad.finishTool()
                    // a finished material path goes straight back to the list, where its cutting plan now appears
                    if (tool == "matpath" && cad.annos.size > before) {
                        cad.cancelTool(); showMaterials()
                    }
                }
                stripButton("닫기") { cad.cancelTool() }
                strip.visibility = View.VISIBLE
            }
            cad.navPts != null -> {
                stripText.text = cad.navTitle + "   " + (cad.navIndex + 1) + "/" + (cad.navPts!!.size / 2)
                stripButton("이전") { cad.navStep(-1) }
                stripButton("다음", 0xFF6FD08C.toInt()) { cad.navStep(1) }
                stripButton("닫기") { cad.stopNav() }
                strip.visibility = View.VISIBLE
            }
            cad.selected == null && cad.fitMarks != null -> {
                stripText.text = "크로스(분홍)와 이형(하늘색) 표시 중"
                stripButton("목록", 0xFF6FD08C.toInt()) { showOddCross() }
                stripButton("끄기") { cad.fitMarks = null; updateStrip() }
                strip.visibility = View.VISIBLE
            }
            cad.selected == null && cad.inkRows != null -> {
                stripText.text = "먹줄 " + cad.inkRows!!.size + "개 표시 중"
                stripButton("작업표", 0xFF6FD08C.toInt()) { showInkLines() }
                stripButton("끄기") { cad.inkRows = null; updateStrip() }
                strip.visibility = View.VISIBLE
            }
            cad.selected != null -> {
                stripText.text = cad.describe(cad.selected!!)
                stripButton("삭제", 0xFFFF7B6B.toInt()) { cad.deleteSelected() }
                stripButton("닫기") { cad.select(null) }
                strip.visibility = View.VISIBLE
            }
            else -> strip.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------------ panels

    private fun toggle(key: String) {
        if (openPanel == key || (key == "layer" && openPanel == "layerList")) closePanel() else show(key)
    }

    private fun closePanel() {
        panel.visibility = View.GONE
        panel.removeAllViews()
        openPanel = null
        highlightToolbar(null)
    }

    private fun highlightToolbar(key: String?) {
        for ((k, v) in toolbarButtons) v.background = if (k == key) rounded(BLUE, dp(6f)) else ripple(false)
    }

    private fun header(title: String) {
        panel.removeAllViews()
        panel.setBackgroundColor(BLUE)
        panel.addView(label(title, 14f, 0xFFD9E9FA.toInt()).apply { pad(8, 3, 8, 3) }, lp(MATCH, WRAP))
    }

    private fun grid(title: String, items: List<Triple<String, String, () -> Unit>>) {
        header(title)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(panelBg); pad(2, 4, 2, 4) }
        val perRow = if (items.size <= 6) items.size.coerceAtLeast(1) else 7
        for (chunk in items.chunked(perRow)) {
            val row = LinearLayout(this)
            if (items.size <= 2) row.gravity = Gravity.CENTER_HORIZONTAL
            for ((ic, cap, act) in chunk) {
                val b = iconButton(ic, cap, white, 32, 12f, act)
                row.addView(b, if (items.size <= 2) lp(dp(84), dp(64)) else lp(0, dp(64), 1f))
            }
            if (items.size > 2) repeat(perRow - chunk.size) { row.addView(View(this), lp(0, 1, 1f)) }
            body.addView(row, lp(MATCH, WRAP))
        }
        panel.addView(body, lp(MATCH, WRAP).apply { setMargins(dp(1), 0, dp(1), dp(1)) })
    }

    private fun show(key: String) {
        openPanel = key
        highlightToolbar(key)
        fun tool(icon: String, caption: String, name: String) = Triple(icon, caption) { closePanel(); cad.startTool(name) }
        when (key) {
            "draw" -> grid("그리기 도구", listOf(
                tool("line", "선", "line"), tool("cloud", "클라우드", "cloud"), tool("leader", "지시선", "leader"),
                tool("rect", "사각형", "rect"), tool("ellipse", "타원", "ellipse"), tool("sketch", "스케치", "sketch"),
                tool("text", "텍스트", "text"), tool("seq", "시퀀스", "seq"),
                tool("donepath", "완료 구간", "donepath"), tool("mark", "작업 표시", "mark"),
            ))
            "measure" -> grid("측정 도구", listOf(
                tool("dist", "거리", "dist"), tool("chain", "연속", "chain"), tool("area", "영역", "area"),
                tool("angle", "각도", "angle"), tool("arclen", "호 길이", "arclen"), tool("radius", "반지름", "radius"),
                tool("coord", "좌표", "coord"), Triple("scale", "스케일") { closePanel(); askScale() },
                tool("gridpos", "기준 위치", "gridpos"), Triple("pitch", "등간격") { closePanel(); askPitch() },
            ))
            "layer" -> grid("레이어 관리", listOf(
                Triple("layers", "레이어") { showLayerList() },
                tool("hideSel", "선택 항목 숨기기", "pickHide"),
                tool("keepSel", "선택 항목 유지", "pickKeep"),
                Triple("marker", if (cad.focusHighlight) "전체 보기" else "강조만 보기") {
                    cad.focusHighlight = !cad.focusHighlight
                    closePanel()
                    toast(if (!cad.focusHighlight) "전체를 원래대로 표시합니다" else if (Store.highlightOn) "강조된 내용만 또렷하게 표시합니다" else "형광 강조가 꺼져 있습니다. 형광펜 버튼으로 켜 주세요")
                },
                Triple("eye", "모두 표시") { setAllLayers(true) },
                Triple("eyeOff", "모두 숨기기") { setAllLayers(false) },
                Triple("reset", "초기화") {
                    drawing?.layers?.forEach { it.visible = it.initiallyVisible }
                    cad.redraw(); toast("레이어를 초기 상태로 되돌렸습니다")
                },
            ))
            "layout" -> showLayouts()
            "tools" -> grid("도구 상자", listOf(
                Triple("reset", "재생성") { closePanel(); cad.applySettings(); cad.zoomExtents() },
                Triple("extractText", "텍스트 추출") { closePanel(); extractText() },
                Triple("count", "수량 집계") { closePanel(); showCounts() },
                Triple("traylist", "트레이 목록") { closePanel(); showTrayList() },
                Triple("status", "작업 현황") { closePanel(); showWorkStatus() },
                Triple("materials", "자재 목록") { closePanel(); showMaterials() },
                Triple("inkline", "먹줄 작업") { closePanel(); showInkLines() },
                Triple("oddcross", "이형·크로스") { closePanel(); showOddCross() },
            ))
            "settings" -> showSettings(0)
        }
        panel.visibility = View.VISIBLE
    }

    private fun setAllLayers(visible: Boolean) {
        drawing?.layers?.forEach { it.visible = visible }
        cad.redraw()
    }

    private fun listBody(maxDp: Int, fill: (LinearLayout) -> Unit) {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fill(list)
        val scroll = object : ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(panelMax(maxDp + 30) - dp(30), MeasureSpec.AT_MOST))
        }
        scroll.setBackgroundColor(0xFF3A3C3E.toInt())
        scroll.addView(list)
        panel.addView(scroll, lp(MATCH, WRAP).apply { setMargins(dp(1), 0, dp(1), dp(1)) })
    }

    private fun showLayerList() {
        val d = drawing ?: return
        openPanel = "layerList"
        header("레이어 목록")
        listBody(300) { list ->
            for (layer in d.layers) {
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; pad(10, 0, 10, 0); background = ripple(false) }
                val swatch = View(this).apply {
                    background = rounded(if (layer.color == COLOR_FG) Color.WHITE else layer.color, 0f, 0xFF777777.toInt(), 1)
                }
                row.addView(swatch, lp(dp(26), dp(26)))
                val eye = icon(if (layer.visible) "eye" else "eyeOff", if (layer.visible) 0xFFFFD21F.toInt() else 0xFF8A8A8A.toInt(), 44, 9)
                row.addView(eye)
                row.addView(label(layer.name, 18f, white).apply { maxLines = 1; alpha = if (layer.visible) 1f else 0.5f }, lp(0, WRAP, 1f))
                row.setOnClickListener {
                    layer.visible = !layer.visible
                    cad.redraw()
                    showLayerList()
                }
                list.addView(row, lp(MATCH, dp(52)))
                list.addView(View(this).apply { setBackgroundColor(0xFF2A2B2D.toInt()) }, lp(MATCH, dp(1)))
            }
        }
        panel.visibility = View.VISIBLE
    }

    private fun showLayouts() {
        val d = drawing ?: return
        header("모델/레이아웃")
        listBody(300) { list ->
            d.spaces.forEachIndexed { i, sp ->
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; pad(16, 0, 16, 0); background = ripple(false) }
                row.addView(label(sp.name, 20f, white), lp(0, WRAP, 1f))
                val on = i == cad.spaceIndex
                row.addView(FrameLayout(this).apply {
                    background = rounded(0xFF2B2C2E.toInt(), dp(20f))
                    addView(View(context).apply { background = rounded(if (on) BLUE else 0xFF1C1D1E.toInt(), dp(8f)) },
                        FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
                }, lp(dp(38), dp(38)))
                row.setOnClickListener {
                    cad.setSpace(i); showLayouts()
                    if (sp.isEmpty) toast("이 레이아웃에는 표시할 객체가 없습니다")
                }
                list.addView(row, lp(MATCH, dp(66)))
                list.addView(View(this).apply { setBackgroundColor(0xFF2A2B2D.toInt()) }, lp(MATCH, dp(1)))
            }
        }
        panel.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------------ settings panel

    private fun radios(options: List<String>, selected: Int, onPick: (Int) -> Unit) = RadioGroup(this).apply {
        orientation = RadioGroup.HORIZONTAL
        options.forEachIndexed { i, s ->
            addView(RadioButton(context).apply {
                text = s; id = 1000 + i; setTextColor(white); textSize = 16f
                buttonTintList = android.content.res.ColorStateList.valueOf(0xFF4FA3E8.toInt())
                pad(0, 0, 14, 0)
            })
        }
        check(1000 + selected.coerceIn(0, options.size - 1))
        setOnCheckedChangeListener { _, id -> onPick(id - 1000); cad.applySettings() }
    }

    private fun precision(selected: Int, onPick: (Int) -> Unit) = Spinner(this).apply {
        val opts = listOf("자동", "0", "0.0", "0.00", "0.000", "0.0000")
        adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_spinner_item, opts) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply { setTextColor(white); textSize = 16f }
        }.apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        background = rounded(0xFF10151C.toInt(), dp(3f), 0xFF5A6470.toInt(), dp(1))
        setSelection((selected + 1).coerceIn(0, opts.size - 1))
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos - 1 != selected) {
                    onPick(pos - 1); cad.applySettings()
                }
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun showSettings(tab: Int) {
        panel.removeAllViews()
        panel.setBackgroundColor(0xFF2A2B2D.toInt())
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF1B1C1E.toInt()); pad(6, 0, 6, 10) }
        val close = LinearLayout(this).apply { gravity = Gravity.END }
        close.addView(icon("close", white, 44, 10) { closePanel() })
        box.addView(close)
        val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER }
        listOf("색상 설정", "표시 & 정밀도").forEachIndexed { i, s ->
            tabs.addView(label(s, 17f, white).apply {
                pad(14, 6, 14, 6)
                background = rounded(if (i == tab) 0xFF0A84E8.toInt() else 0xFF3A3B3D.toInt(), dp(3f))
                setOnClickListener { showSettings(i) }
            })
        }
        box.addView(tabs, lp(MATCH, WRAP).apply { bottomMargin = dp(12) })
        fun section(t: String) {
            box.addView(label(t, 17f, white).apply { pad(6, 10, 6, 6) })
            box.addView(View(this).apply { setBackgroundColor(0xFF3A3B3D.toInt()) }, lp(MATCH, dp(1)))
        }
        if (tab == 0) {
            section("주석 색상")
            val gridBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(0, 8, 0, 0) }
            for (chunk in Store.ANNO_COLORS.toList().chunked(4)) {
                val row = LinearLayout(this)
                for (c in chunk) {
                    val cell = FrameLayout(this)
                    val sel = c == Store.annoColor
                    cell.addView(View(this).apply { background = rounded(c, dp(20f), if (sel) white else 0, if (sel) dp(3) else 0) },
                        FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
                    cell.setOnClickListener { Store.annoColor = c; showSettings(0) }
                    row.addView(cell, lp(0, dp(52), 1f))
                }
                gridBox.addView(row)
            }
            box.addView(gridBox)
            section("배경색")
            box.addView(radios(listOf("검정색", "흰색", "회색"), Store.bgMode) { Store.bgMode = it }.apply { pad(10, 6, 0, 0) })
            section("도면 색상")
            box.addView(radios(listOf("원본 색상", "검정색/흰색"), if (Store.mono) 1 else 0) { Store.mono = it == 1 }.apply { pad(10, 6, 0, 0) })
            section("형광 강조 (트레이 설치 관련)")
            box.addView(radios(listOf("켜기", "끄기"), if (Store.highlightOn) 0 else 1) { if ((it == 0) != Store.highlightOn) toggleHighlight() }.apply { pad(10, 6, 0, 0) })
            val neon = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; pad(6, 4, 0, 4) }
            for (c in Store.NEON_COLORS) {
                val sel = c == Store.highlightColor
                val cell = FrameLayout(this)
                cell.addView(View(this).apply { background = rounded(c, dp(17f), if (sel) white else 0, if (sel) dp(3) else 0) },
                    FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
                cell.setOnClickListener { Store.highlightColor = c; cad.applySettings(); updateHl(); showSettings(0) }
                neon.addView(cell, lp(dp(54), dp(46)))
            }
            neon.addView(label("강조 단어 편집", 15f, white).apply {
                pad(12, 7, 12, 7); background = rounded(0xFF3A3B3D.toInt(), dp(3f)); setOnClickListener { editHighlightWords() }
            }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
            box.addView(neon)
            section("기준선 (X/Y 표기)")
            box.addView(radios(listOf("켜기", "끄기"), if (Store.gridOn) 0 else 1) { if ((it == 0) != Store.gridOn) toggleGrid() }.apply { pad(10, 6, 0, 0) })
            section("글꼴")
            box.addView(radios(listOf("Noto Sans KR", "기기 글꼴"), Store.fontMode) { Store.fontMode = it }.apply { pad(10, 6, 0, 0) })
        } else {
            fun rowOf(caption: String, v: View) = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; pad(6, 4, 6, 4)
                addView(label(caption, 15.5f, white).apply { pad(0, 0, 10, 0) })
                addView(v)
            }
            box.addView(rowOf("그리기 단위:", radios(listOf("mm", "m", "in"), Store.drawUnit) { Store.drawUnit = it }))
            fun card(title: String, units: List<String>, unit: Int, onUnit: (Int) -> Unit, prec: Int, onPrec: (Int) -> Unit) {
                val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rounded(0xFF2A3442.toInt(), dp(4f)); pad(8, 6, 8, 8) }
                card.addView(label("▎$title", 16.5f, white))
                card.addView(rowOf("표시 단위:", radios(units, unit, onUnit)))
                card.addView(rowOf("정밀도:", precision(prec, onPrec).apply { layoutParams = lp(dp(150), dp(40)) }))
                box.addView(card, lp(MATCH, WRAP).apply { topMargin = dp(8) })
            }
            card("길이", listOf("없음", "mm", "m"), Store.lenUnit, { Store.lenUnit = it }, Store.lenPrec, { Store.lenPrec = it })
            card("면적", listOf("없음", "mm²", "m²"), Store.areaUnit, { Store.areaUnit = it }, Store.areaPrec, { Store.areaPrec = it })
            card("좌표", listOf("없음", "mm", "m"), Store.coordUnit, { Store.coordUnit = it }, Store.coordPrec, { Store.coordPrec = it })
        }
        val scroll = object : ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(panelMax(560), MeasureSpec.AT_MOST))
        }
        scroll.addView(box)
        panel.addView(scroll, lp(MATCH, WRAP).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        panel.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------------ dialogs / actions

    private fun askScale() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(Fmt.run { Store.measureScale.toString().removeSuffix(".0") }); selectAll()
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; pad(24, 8, 24, 0); addView(label("1 : ", 18f, TEXT_DARK)); addView(input, lp(0, WRAP, 1f)) }
        AlertDialog.Builder(this).setTitle("측정 스케일").setMessage("도면 축척이 1:N이면 N을 입력하세요. 측정한 길이에 N을 곱해 표시합니다.")
            .setView(row).setNegativeButton("취소", null)
            .setPositiveButton("확인") { _, _ ->
                val v = input.text.toString().toFloatOrNull()
                if (v != null && v > 0f) {
                    Store.measureScale = v; cad.invalidate(); toast("스케일 1:${input.text}")
                } else toast("올바른 숫자를 입력하세요")
            }.show()
    }

    /** Equal-spacing tool: asks for the spacing first, then the path is tapped out. */
    private fun askPitch() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(Store.pitch.toString().removeSuffix(".0")); selectAll()
        }
        AlertDialog.Builder(this).setTitle("등간격 표시").setMessage("행거나 서포트 간격을 입력하세요. 경로를 따라 이 간격마다 위치를 표시하고 개수를 알려 줍니다.")
            .setView(FrameLayout(this).apply { pad(24, 0, 24, 0); addView(input) }).setNegativeButton("취소", null)
            .setPositiveButton("확인") { _, _ ->
                val v = input.text.toString().toFloatOrNull()
                if (v != null && v > 0f) {
                    Store.pitch = v
                    cad.pitchSpacing = v.toDouble() / Store.measureScale
                    cad.startTool("pitch")
                } else toast("올바른 숫자를 입력하세요")
            }.show()
    }

    /** A filterable list where each row runs an action; used by the count, tray and status screens. */
    private fun listDialog(title: String, summary: String, rows: List<Pair<String, () -> Unit>>, copyText: String?, action: String? = null, onAction: (() -> Unit)? = null) {
        val list = ListView(this)
        val input = EditText(this).apply { hint = "목록에서 찾기"; setSingleLine() }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(18, 4, 18, 0) }
        if (summary.isNotEmpty()) box.addView(label(summary, 13.5f, 0xFF555555.toInt()).apply { pad(4, 0, 4, 6) })
        if (rows.size > 10) box.addView(input)
        box.addView(list, lp(MATCH, dp(360)))
        val b = AlertDialog.Builder(this).setTitle(title).setView(box).setNegativeButton("닫기", null)
        if (action != null) b.setPositiveButton(action) { _, _ -> onAction?.invoke() }
        if (copyText != null) b.setNeutralButton("모두 복사") { _, _ ->
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("CAD", copyText))
            toast("클립보드에 복사했습니다")
        }
        val dialog = b.create()
        var shown = rows
        fun refresh() {
            val q = input.text.toString().trim()
            shown = if (q.isEmpty()) rows else rows.filter { it.first.contains(q, true) }
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, shown.map { it.first })
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = refresh()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        list.setOnItemClickListener { _, _, pos, _ -> dialog.dismiss(); shown[pos].second() }
        refresh()
        dialog.show()
    }

    /** Symbol counts: how many hangers, anchors, brackets and so on the current view contains. */
    private fun showCounts() {
        val sp = cad.space ?: return
        val blocks = sp.blockStats.values.sortedWith(compareBy({ !it.highlighted }, { -it.count }, { it.name }))
        // highlighted texts that are not tray run labels (those have their own list): notes like "앙카작업"
        val texts = sp.texts.filter { it.hl }.groupBy { it.text.trim() }
            .filter { dev.cadviewer.app.cad.TrayLabels.parse(it.key) == null }.entries.sortedByDescending { it.value.size }
        if (blocks.isEmpty() && texts.isEmpty()) {
            toast("집계할 기호나 강조 문자가 없습니다"); return
        }
        val rows = ArrayList<Pair<String, () -> Unit>>()
        val copy = StringBuilder()
        for (b in blocks) {
            val line = (if (b.highlighted) "[강조] " else "") + b.name + "   " + b.count + "개"
            copy.append(b.name).append('\t').append(b.count).append('\n')
            rows.add(line to { cad.startNav(b.name, b.positions.toFloatArray(), 0.0) })
        }
        for ((t, items) in texts) {
            copy.append(t).append('\t').append(items.size).append('\n')
            rows.add(("[문자] " + t + "   " + items.size + "곳") to {
                cad.startNav(t, FloatArray(items.size * 2) { i -> if (i % 2 == 0) items[i / 2].x else items[i / 2].y }, items[0].h * 40.0)
            })
        }
        val hl = blocks.count { it.highlighted }
        listDialog("수량 집계", "기호 ${blocks.size}종 (강조 ${hl}종), 강조 문자 ${texts.size}종. 항목을 누르면 도면에서 하나씩 찾아갑니다.", rows, copy.toString())
    }

    /** Tray and duct runs read from labels such as "LV-4 TRAY 1000W FL.4500". */
    private fun showTrayList() {
        val sp = cad.space ?: return
        val trays = dev.cadviewer.app.cad.TrayLabels.find(sp.texts)
        if (trays.isEmpty()) {
            toast("'이름 폭W FL.높이' 형식의 트레이 표기를 찾지 못했습니다"); return
        }
        val rows = trays.map { t ->
            (t.name + "   폭 " + t.width + "   FL " + String.format(Locale.US, "%,d", t.level) + (if (t.note.isEmpty()) "" else " " + t.note) + "   " + t.items.size + "곳") to {
                cad.startNav(t.title, FloatArray(t.items.size * 2) { i -> if (i % 2 == 0) t.items[i / 2].x else t.items[i / 2].y }, t.items[0].h * 40.0)
            }
        }
        val copy = trays.joinToString("\n") { it.name + "\t" + it.width + "\t" + it.level + "\t" + it.note + "\t" + it.items.size }
        val levels = trays.map { it.level }.distinct().sorted()
        listDialog("트레이 목록", "${trays.size}종, 설치 높이 FL ${levels.first()}~${levels.last()}. 폭이나 높이 숫자로 찾을 수 있고, 항목을 누르면 표기 위치로 이동합니다.", rows, copy)
    }

    /** Rings cross and odd-size (이형) tray fittings on the drawing in two colours and lists them. */
    private fun showOddCross() {
        val sp = cad.space ?: return
        val fit = dev.cadviewer.app.cad.Fittings
        val cross = sp.blockStats.values.filter { fit.isCross(it.name) }.sortedByDescending { it.count }
        val odd = sp.blockStats.values.filter { fit.isOdd(it.name) && !fit.isCross(it.name) }.sortedByDescending { it.count }
        if (cross.isEmpty() && odd.isEmpty()) {
            toast("이름으로 알 수 있는 크로스나 이형 부속이 없습니다"); return
        }
        fun pts(list: List<dev.cadviewer.app.cad.BlockStat>) = list.flatMap { it.positions }.toFloatArray()
        cad.fitMarks = listOf(CadView.FitMark(pts(odd), CadView.ODD_COLOR, "이형"), CadView.FitMark(pts(cross), CadView.CROSS_COLOR, "크로스"))
        updateStrip()
        val rows = ArrayList<Pair<String, () -> Unit>>()
        for ((head, list) in listOf("크로스" to cross, "이형" to odd)) for (b in list) {
            val w = fit.widths(b.name).distinct()
            val size = if (w.size >= 2) "  폭 " + w.joinToString("→") else ""
            rows.add(("[$head] ${b.name}  ${b.count}개$size" + (fit.label(b.name)?.let { "  ($it)" } ?: "")) to { cad.startNav(b.name, b.positions.toFloatArray(), 0.0) })
        }
        val summary = "크로스 ${cross.size}종 ${cross.sumOf { it.count }}개(분홍 원), 이형 ${odd.size}종 ${odd.sumOf { it.count }}개(하늘색 원)를 도면에 표시했습니다. " +
            "이형은 폭이 다른 트레이를 잇는 부속으로, 레듀서와 폭이 다른 티를 포함합니다. 항목을 누르면 하나씩 찾아갑니다."
        listDialog("이형·크로스 부속", summary, rows, rows.joinToString("\n") { it.first })
    }

    /** symbol names chosen for chalk-line marking in this session; null means the anchors found by name */
    private var inkNames: Set<String>? = null

    /**
     * Chalk-line work: finds the anchor symbols, groups them into lines parallel to the X/Y reference lines
     * and lists, line by line, how far to shift the laser and where to mark along it.
     */
    private fun showInkLines() {
        val sp = cad.space ?: return
        if (sp.gridLines.isEmpty()) {
            toast("이 도면에는 X/Y 기준 표기가 없어 먹줄 위치를 계산할 수 없습니다"); return
        }
        val plan = dev.cadviewer.app.cad.InkPlan
        val fit = dev.cadviewer.app.cad.Fittings
        val all = sp.blockStats.values.filter { !fit.isFitting(it.name) && it.positions.isNotEmpty() }
        val names = inkNames ?: all.filter { plan.isAnchor(it.name) }.map { it.name }.toSet()
        val chosen = all.filter { it.name in names }
        if (chosen.isEmpty()) {
            if (all.isEmpty()) toast("도면에 기호(블록)가 없어 앙카 자리를 찾을 수 없습니다")
            else {
                toast("이름에 앙카(ANCHOR)나 전산볼트가 든 기호가 없습니다. 자리로 쓸 기호를 골라 주세요")
                pickInkSymbols(all, names)
            }
            return
        }
        val n = chosen.sumOf { it.positions.size / 2 }
        val pts = DoubleArray(n * 2)
        var o = 0
        for (b in chosen) for (v in b.positions) pts[o++] = v.toDouble()
        val rows = plan.build(pts, sp.gridLines)
        val outside = plan.outside(pts, sp.gridLines)
        if (rows.isEmpty()) {
            cad.inkRows = null; updateStrip()
            AlertDialog.Builder(this).setTitle("먹줄 작업")
                .setMessage("고른 기호 ${n}곳이 모두 X/Y 기준선이 있는 도면 범위 밖에 있어 먹줄을 만들 수 없습니다 (기호: ${chosen.joinToString(", ") { it.name }}).\n\n상세도나 단면도에 그려진 기호일 수 있습니다. 도구의 '수량 집계'에서 기호를 누르면 어디에 있는지 하나씩 볼 수 있습니다.")
                .setPositiveButton("기호 선택") { _, _ -> pickInkSymbols(all, names) }.setNegativeButton("닫기", null).show()
            return
        }
        cad.inkRows = rows
        updateStrip()
        val list = ArrayList<Pair<String, () -> Unit>>()
        rows.forEachIndexed { i, r ->
            val title = "${i + 1}) " + plan.title(r) { Fmt.length(it) }
            val go = { cad.startNav(title, FloatArray(r.pts.size) { r.pts[it].toFloat() }, 0.0) }
            list.add(("■ $title  앙카 ${r.count}곳") to go)
            for (m in plan.marks(r, sp.gridLines) { Fmt.length(it) }) list.add(("    $m") to go)
            // every anchor with both distances, X and Y
            plan.labels(r, sp.gridLines) { Fmt.length(it) }.forEachIndexed { j, t ->
                list.add(("      ${j + 1}번  $t") to { cad.zoomToPoint(r.pts[j * 2] + sp.ox, r.pts[j * 2 + 1] + sp.oy) })
            }
        }
        val placed = rows.sumOf { it.count }
        val capped = chosen.any { it.count > it.positions.size / 2 }
        val summary = "앙카 ${placed}곳을 먹줄 ${rows.size}개로 묶었습니다 (기호: ${chosen.joinToString(", ") { it.name }}).\n" +
            "레이저 레벨기를 기준선에 맞춘 뒤 띄움 거리만큼 옮기고, 그 선 위에서 적힌 거리마다 표시합니다. 항목을 누르면 그 줄의 앙카를 하나씩 찾아갑니다." +
            (if (outside > 0) "\n기준선이 있는 도면 범위 밖의 ${outside}곳은 뺐습니다. 상세도나 단면도의 기호일 수 있습니다." else "") +
            (if (capped) "\n같은 기호가 2,000개를 넘어 일부만 포함했습니다." else "")
        listDialog("먹줄 작업표", summary, list, summary + "\n" + list.joinToString("\n") { it.first }, "기호 선택") { pickInkSymbols(all, names) }
    }

    private fun pickInkSymbols(all: List<dev.cadviewer.app.cad.BlockStat>, current: Set<String>) {
        val sorted = all.sortedWith(compareBy({ !dev.cadviewer.app.cad.InkPlan.isAnchor(it.name) }, { !it.highlighted }, { -it.count }))
        val checked = BooleanArray(sorted.size) { sorted[it].name in current }
        val dialog = AlertDialog.Builder(this).setTitle("앙카 자리로 쓸 기호")
            .setMultiChoiceItems(sorted.map { it.name + "  " + it.count + "개" }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("확인") { _, _ ->
                inkNames = sorted.indices.filter { checked[it] }.map { sorted[it].name }.toSet()
                if (inkNames!!.isEmpty()) {
                    inkNames = null; cad.inkRows = null; updateStrip()
                } else showInkLines()
            }
            .setNeutralButton("전체 선택", null)
            .setNegativeButton("취소", null).create()
        dialog.show()
        // select all / clear all without closing the list
        val all = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        fun caption() { all.text = if (checked.all { it }) "전체 해제" else "전체 선택" }
        caption()
        all.setOnClickListener {
            val on = !checked.all { it }
            for (k in checked.indices) {
                checked[k] = on; dialog.listView.setItemChecked(k, on)
            }
            caption()
        }
        dialog.listView.setOnItemClickListener { _, _, k, _ -> checked[k] = dialog.listView.isItemChecked(k); caption() }
    }

    /** Summary of work marks and finished runs on the current view. */
    private fun showWorkStatus() {
        val sp = cad.space ?: return
        val marks = cad.annos.filter { it.space == sp.name && it.type == "mark" }
        val paths = cad.annos.filter { it.space == sp.name && it.type == "donepath" }
        if (marks.isEmpty() && paths.isEmpty()) {
            toast("작업 표시가 없습니다. 그리기의 '작업 표시'와 '완료 구간'으로 남길 수 있습니다"); return
        }
        fun status(a: Anno) = a.text.substringBefore('|').toIntOrNull()?.coerceIn(0, 2) ?: 0
        val total = paths.sumOf { dev.cadviewer.app.cad.Pitch.length(it.pts) }
        val summary = CadView.MARK_NAMES.mapIndexed { i, n -> n + " " + marks.count { status(it) == i } + "곳" }.joinToString(", ") +
            (if (paths.isEmpty()) "" else "\n완료 구간 ${paths.size}개, 합계 " + Fmt.length(total))
        val rows = ArrayList<Pair<String, () -> Unit>>()
        for (a in marks.sortedBy { status(it) }) {
            val memo = a.text.substringAfter('|', "")
            rows.add(("[" + CadView.MARK_NAMES[status(a)] + "] " + memo.ifEmpty { "(메모 없음)" }) to { cad.zoomToPoint(a.pts[0], a.pts[1]); cad.select(a) })
        }
        for (a in paths) rows.add(("[완료 구간] " + Fmt.length(dev.cadviewer.app.cad.Pitch.length(a.pts))) to { cad.zoomToPoint(a.pts[0], a.pts[1]); cad.select(a) })
        listDialog("작업 현황", summary, rows, summary + "\n" + rows.joinToString("\n") { it.first })
    }

    private fun searchText() {
        val sp = cad.space ?: return
        val input = EditText(this).apply { hint = "도면 내 문자 검색"; setSingleLine() }
        val list = ListView(this)
        val status = label("문자 ${sp.texts.size}개", 13f, 0xFF777777.toInt()).apply { pad(4, 4, 4, 4) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(18, 8, 18, 0); addView(input); addView(status); addView(list, lp(MATCH, dp(320))) }
        val dialog = AlertDialog.Builder(this).setTitle("텍스트 검색").setView(box).setNegativeButton("닫기", null).create()
        var results = emptyList<dev.cadviewer.app.cad.TextItem>()
        fun refresh() {
            val q = input.text.toString().trim()
            results = if (q.isEmpty()) emptyList() else sp.texts.filter { it.text.contains(q, true) }.take(500)
            status.text = if (q.isEmpty()) "문자 ${sp.texts.size}개" else "${results.size}개 찾음"
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, results.map { it.text })
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = refresh()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        list.setOnItemClickListener { _, _, pos, _ ->
            cad.zoomToText(results[pos]); dialog.dismiss()
        }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    private fun extractText() {
        val sp = cad.space ?: return
        val layers = drawing!!.layers
        val texts = sp.texts.filter { layers[it.layer].visible }.map { it.lines.joinToString("\n") }.filter { it.isNotBlank() }
        if (texts.isEmpty()) {
            toast("추출할 문자가 없습니다"); return
        }
        val all = texts.joinToString("\n")
        val view = TextView(this).apply { text = all; textSize = 14f; setTextColor(TEXT_DARK); setTextIsSelectable(true); pad(22, 10, 22, 0) }
        AlertDialog.Builder(this).setTitle("텍스트 추출 (${texts.size}개)").setView(ScrollView(this).apply { addView(view) })
            .setPositiveButton("모두 복사") { _, _ ->
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("CAD text", all))
                toast("클립보드에 복사했습니다")
            }.setNegativeButton("닫기", null).show()
    }

    private fun saveSnapshot() {
        if (drawing == null) return
        try {
            val dir = File(Store.docsDir(this), "스냅샷").apply { mkdirs() }
            val out = File(dir, file.nameWithoutExtension + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".png")
            val bmp = cad.snapshot()
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            AlertDialog.Builder(this).setTitle("스냅샷 저장됨").setMessage("스냅샷/${out.name}")
                .setPositiveButton("공유") { _, _ -> shareFile(out) }.setNegativeButton("닫기", null).show()
        } catch (e: Exception) {
            toast("저장하지 못했습니다: ${e.message}")
        }
    }

    private fun switchDrawing() {
        val others = Store.recents.map { File(it.first) }.filter { it.exists() && it != file && it.extension.lowercase() in setOf("dwg", "dxf") }
        if (others.isEmpty()) {
            toast("최근에 연 다른 도면이 없습니다"); return
        }
        AlertDialog.Builder(this).setTitle("최근 도면").setItems(others.map { it.name }.toTypedArray()) { _, i ->
            startActivity(Intent(this, ViewerActivity::class.java).putExtra("path", others[i].absolutePath))
            finish()
        }.setNegativeButton("닫기", null).show()
    }

    private fun showMenu(anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "파일 공유")
        m.menu.add(0, 2, 0, "스냅샷 저장")
        m.menu.add(0, 3, 0, "이 화면의 주석 모두 삭제")
        m.menu.add(0, 5, 0, "이 도면의 주석 모두 삭제")
        m.menu.add(0, 4, 0, "도면 정보")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> shareFile(file)
                2 -> saveSnapshot()
                3 -> AlertDialog.Builder(this).setMessage("현재 화면(${cad.space?.name})의 주석을 모두 삭제할까요?")
                    .setPositiveButton("삭제") { _, _ -> cad.clearAnnos() }.setNegativeButton("취소", null).show()
                5 -> AlertDialog.Builder(this).setMessage("이 도면의 모든 화면에 남긴 주석과 측정 ${cad.annos.size}개를 삭제할까요?")
                    .setPositiveButton("삭제") { _, _ -> cad.clearAllAnnos() }.setNegativeButton("취소", null).show()
                4 -> drawing?.let { d ->
                    val sp = cad.space
                    val info = "파일: ${file.name}\n크기: ${Fmt.size(file.length())}\n형식 버전: ${d.version.ifEmpty { "-" }}\n" +
                        "레이어: ${d.layers.size}개\n객체: ${d.entityCount}개\n레이아웃: ${d.spaces.joinToString { s -> s.name }}\n" +
                        "현재 화면 문자: ${sp?.texts?.size ?: 0}개"
                    AlertDialog.Builder(this).setTitle("도면 정보").setMessage(info).setPositiveButton("확인", null).show()
                }
            }
            true
        }
        m.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            fullscreen -> setFullscreen(false)
            openPanel != null -> closePanel()
            cad.tool != null -> cad.cancelTool()
            cad.navPts != null -> cad.stopNav()
            cad.selected != null -> cad.select(null)
            else -> super.onBackPressed()
        }
    }
}
