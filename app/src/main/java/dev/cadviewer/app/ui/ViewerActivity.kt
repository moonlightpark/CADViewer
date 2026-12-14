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
        sub.addView(icon("extents", 0xFFB8BCC0.toInt(), 46, 9) { setFullscreen(true) })
        lwButton = icon("lineweight", 0xFFB8BCC0.toInt(), 46, 9) {
            Store.lineweights = !Store.lineweights
            cad.applySettings(); updateLw()
            toast(if (Store.lineweights) "선 굵기 표시" else "선 굵기 숨김")
        }
        sub.addView(lwButton)
        sub.addView(icon("contrast", 0xFFB8BCC0.toInt(), 46, 9) { cycleBackground() })
        sub.addView(icon("rotate", 0xFFB8BCC0.toInt(), 46, 9) { toggleOrientation() })
        hlButton = icon("marker", Store.highlightColor, 46, 9) { toggleHighlight() }
        sub.addView(hlButton)
        sub.addView(View(this), lp(0, 1, 1f))
        sub.addView(icon("pages", 0xFF4FA3E8.toInt(), 46, 8) { switchDrawing() })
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

    private fun updateHl() {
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
        val d = drawing
        if (on && d != null && d.hlLayers + d.hlBlocks + d.hlTexts == 0) reload()
        else {
            cad.applySettings()
            toast(if (on) "형광 강조 켬" else "형광 강조 끔")
        }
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
                        val rc = DwgNative.dwgToDxf(file.absolutePath, out.absolutePath)
                        if (rc != 0 || !out.exists()) {
                            out.delete()
                            throw IllegalStateException("DWG 파일을 읽지 못했습니다 (코드 $rc)")
                        }
                    }
                    src = out
                }
                val d = DxfParser.parse(src, if (Store.highlightOn) Store.highlightList else emptyList()) { isDestroyed }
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
                        toast("형광 강조: 레이어 ${d.hlLayers}개, 블록 ${d.hlBlocks}종, 문자 ${d.hlTexts}개")
                    updateHl()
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

    override fun onToolChanged() = updateStrip()
    override fun onSelection(anno: Anno?) = updateStrip()
    override fun onMessage(msg: String) = toast(msg)
    override fun onAnnosChanged() = Anno.save(Store.annoFile(this, file.absolutePath), cad.annos)
    override fun onLayersChanged() {
        if (openPanel == "layerList") showLayerList()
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
                if (cad.needsFinish) stripButton("완료", 0xFF6FD08C.toInt()) { cad.finishTool() }
                stripButton("닫기") { cad.cancelTool() }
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
            ))
            "measure" -> grid("측정 도구", listOf(
                tool("dist", "거리", "dist"), tool("chain", "연속", "chain"), tool("area", "영역", "area"),
                tool("angle", "각도", "angle"), tool("arclen", "호 길이", "arclen"), tool("radius", "반지름", "radius"),
                tool("coord", "좌표", "coord"), Triple("scale", "스케일") { closePanel(); askScale() },
            ))
            "layer" -> grid("레이어 관리", listOf(
                Triple("layers", "레이어") { showLayerList() },
                tool("hideSel", "선택 항목 숨기기", "pickHide"),
                tool("keepSel", "선택 항목 유지", "pickKeep"),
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
            cad.selected != null -> cad.select(null)
            else -> super.onBackPressed()
        }
    }
}
