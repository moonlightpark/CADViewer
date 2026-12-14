package dev.cadviewer.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import dev.cadviewer.app.data.Fmt
import dev.cadviewer.app.data.Store
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream

class HomeActivity : Activity() {
    private val exts = setOf("dwg", "dxf", "pdf", "zip")
    private val MY_FILES = "com.sec.android.app.myfiles"
    private var tab = 1
    private var page = 0
    private lateinit var root: File
    private lateinit var dir: File
    private var items: List<File> = emptyList()

    private lateinit var filesPage: LinearLayout
    private lateinit var infoPage: ScrollView
    private lateinit var tabViews: List<TextView>
    private lateinit var pathText: TextView
    private lateinit var emptyText: TextView
    private lateinit var listView: ListView
    private lateinit var navFiles: LinearLayout
    private lateinit var navInfo: LinearLayout
    private lateinit var titleBar: TextView
    private lateinit var tabBar: LinearLayout
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    private val dark = 0xFF1C1D1F.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Store.ensureSample(this)
        resolveRoot()

        val rootView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setBackgroundColor(Color.WHITE) }

        // segmented tabs / title
        val head = FrameLayout(this)
        tabBar = LinearLayout(this).apply { background = rounded(Color.WHITE, dp(5f), 0xFF555555.toInt(), dp(1)); pad(1, 1, 1, 1) }
        tabViews = listOf("최근 열람", "즐겨찾기", "모든 파일").mapIndexed { i, s ->
            label(s, 17f, TEXT_DARK).apply {
                // equal-width tabs on one line; the text shrinks instead of wrapping when the system font is enlarged
                gravity = Gravity.CENTER; pad(4, 7, 4, 7); maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(10, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                setOnClickListener { tab = i; if (i == 2) dir = root; refresh() }
                tabBar.addView(this, lp(0, dp(38), 1f))
            }
        }
        head.addView(tabBar, FrameLayout.LayoutParams(dp(300), WRAP, Gravity.CENTER))
        titleBar = label("내 정보", 19f, TEXT_DARK).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        head.addView(titleBar, FrameLayout.LayoutParams(MATCH, MATCH))
        rootView.addView(head, lp(MATCH, dp(62)))

        val body = FrameLayout(this)
        filesPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(dark) }
        val pathBar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0xFF4A4D50.toInt()); pad(10, 0, 6, 0) }
        pathText = label("/ >", 15f, Color.WHITE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.START }
        pathBar.addView(pathText, lp(0, WRAP, 1f))
        val up = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = ripple(false); pad(6, 0, 6, 0)
            addView(icon("up", Color.WHITE, 30, 4))
            addView(label("뒤로", 17f, Color.WHITE))
            setOnClickListener { goUp() }
        }
        pathBar.addView(up, lp(WRAP, MATCH))
        filesPage.addView(pathBar, lp(MATCH, dp(46)))
        val listFrame = FrameLayout(this)
        listView = ListView(this).apply { divider = android.graphics.drawable.ColorDrawable(0xFF8A8A8A.toInt()); dividerHeight = dp(1); setBackgroundColor(dark) }
        // room below the last row so the floating buttons never cover its menu button
        listView.setPadding(0, 0, 0, dp(170)); listView.clipToPadding = false
        listFrame.addView(listView, FrameLayout.LayoutParams(MATCH, MATCH))
        emptyText = label("", 15f, 0xFF9A9DA0.toInt()).apply { gravity = Gravity.CENTER; pad(30, 0, 30, 0) }
        listFrame.addView(emptyText, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
        fun fab(iconName: String, bottomDp: Int, action: () -> Unit) = icon(iconName, Color.WHITE, 56, 14, action).apply {
            background = rounded(0xFF2F9BF0.toInt(), dp(28f)); elevation = dp(4f)
            listFrame.addView(this, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(22), dp(bottomDp)) })
        }
        fab("plus", 100) { pickFile() }
        fab("search", 28) { searchFiles() }
        filesPage.addView(listFrame, lp(MATCH, 0, 1f))
        body.addView(filesPage, FrameLayout.LayoutParams(MATCH, MATCH))
        infoPage = ScrollView(this).apply { setBackgroundColor(dark); visibility = View.GONE }
        body.addView(infoPage, FrameLayout.LayoutParams(MATCH, MATCH))
        rootView.addView(body, lp(MATCH, 0, 1f))

        // bottom navigation
        val nav = LinearLayout(this).apply { setBackgroundColor(Color.WHITE) }
        navFiles = iconButton("file", "로컬 파일 도면", BLUE, 34, 12.5f) { page = 0; refresh() }
        navInfo = iconButton("person", "내 정보", 0xFF777777.toInt(), 34, 12.5f) { page = 1; refresh() }
        nav.addView(navFiles, lp(0, MATCH, 1f))
        nav.addView(navInfo, lp(0, MATCH, 1f))
        rootView.addView(nav, lp(MATCH, dp(74)))
        setContentView(rootView)

        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, pos, _ -> open(items[pos]) }
        // long-press opens the same menu as the … button, anchored to the row
        listView.setOnItemLongClickListener { _, view, pos, _ -> fileMenu(view, items[pos]); true }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        val old = root
        resolveRoot()
        if (old != root) dir = root
        refresh()
    }

    private fun hasAllFiles() = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    private fun resolveRoot() {
        root = if (hasAllFiles()) Environment.getExternalStorageDirectory() else Store.docsDir(this)
        if (!::dir.isInitialized || !dir.absolutePath.startsWith(root.absolutePath)) dir = root
    }

    // ------------------------------------------------------------------ list

    private fun refresh() {
        filesPage.visibility = if (page == 0) View.VISIBLE else View.GONE
        infoPage.visibility = if (page == 1) View.VISIBLE else View.GONE
        tabBar.visibility = if (page == 0) View.VISIBLE else View.GONE
        titleBar.visibility = if (page == 1) View.VISIBLE else View.GONE
        fun tint(b: LinearLayout, on: Boolean) {
            val c = if (on) BLUE else 0xFF777777.toInt()
            (b.getChildAt(0) as android.widget.ImageView).setImageDrawable(Icons.get(if (b === navFiles) "file" else "person", c))
            (b.getChildAt(1) as TextView).setTextColor(c)
        }
        tint(navFiles, page == 0); tint(navInfo, page == 1)
        if (page == 1) {
            buildInfo(); return
        }
        tabViews.forEachIndexed { i, v ->
            v.background = if (i == tab) rounded(0xFF6B6B6B.toInt(), dp(3f)) else null
            v.setTextColor(if (i == tab) Color.WHITE else TEXT_DARK)
        }
        items = when (tab) {
            0 -> Store.recents.map { File(it.first) }.filter { it.exists() }
            1 -> Store.favorites.map { File(it) }.filter { it.exists() }
            else -> (dir.listFiles() ?: emptyArray()).filter { !it.name.startsWith(".") && (it.isDirectory || it.extension.lowercase() in exts) }
                .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        }
        pathText.text = if (tab == 2) "/ > " + dir.absolutePath.removePrefix(root.absolutePath).trim('/').replace("/", " > ") else "/ >"
        emptyText.text = when {
            items.isNotEmpty() -> ""
            tab == 0 -> "최근에 연 도면이 없습니다"
            tab == 1 -> "즐겨찾기한 도면이 없습니다\n목록의 ☆ 를 눌러 추가하세요"
            else -> "이 폴더에 도면(DWG, DXF, PDF)이 없습니다\n+ 버튼으로 파일을 가져올 수 있습니다"
        }
        adapter.notifyDataSetChanged()
    }

    private fun goUp() {
        if (tab == 2 && dir != root) {
            dir = dir.parentFile ?: root; refresh()
        }
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
            val f = items[pos]
            val ctx = this@HomeActivity
            val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; pad(2, 0, 4, 0); minimumHeight = dp(84) }
            val fav = f.absolutePath in Store.favorites
            if (f.isDirectory) row.addView(View(ctx), lp(dp(44), 1))
            else row.addView(icon(if (fav) "star" else "starOutline", if (fav) 0xFFF5C518.toInt() else 0xFF777777.toInt(), 44, 8) {
                Store.toggleFavorite(f.absolutePath); refresh()
            })
            val ext = f.extension.lowercase()
            val color = when {
                f.isDirectory -> 0xFFF2C14E.toInt()
                ext == "dwg" -> 0xFFE08A3C.toInt()
                ext == "dxf" -> 0xFF4FA3E8.toInt()
                ext == "pdf" -> 0xFFE05555.toInt()
                else -> 0xFFB8BCC0.toInt()
            }
            val badge = FrameLayout(ctx)
            badge.addView(icon(if (f.isDirectory) "folder" else "file", color, 44, 2))
            if (!f.isDirectory) badge.addView(label(ext.uppercase(), 8.5f, color, true).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { bottomMargin = dp(7) })
            row.addView(badge, lp(dp(44), dp(44)))
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; pad(10, 8, 4, 8) }
            col.addView(label(f.name, 18f, Color.WHITE).marquee())
            val meta = LinearLayout(ctx).apply { pad(0, 10, 0, 0) }
            meta.addView(label(dateFmt.format(Date(f.lastModified())), 13.5f, Color.WHITE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(0, WRAP, 1f))
            if (!f.isDirectory) meta.addView(label(Fmt.size(f.length()), 13.5f, Color.WHITE))
            col.addView(meta)
            row.addView(col, lp(0, WRAP, 1f))
            val more = icon("more", Color.WHITE, 48, 7)
            more.background = ripple()
            more.setOnClickListener { fileMenu(it, f) }
            row.addView(more)
            return row
        }
    }

    // ------------------------------------------------------------------ opening

    private fun open(f: File) {
        when {
            f.isDirectory -> {
                tab = 2
                if (!f.absolutePath.startsWith(root.absolutePath)) root = f
                dir = f; refresh()
            }
            f.extension.equals("pdf", true) -> {
                Store.addRecent(f.absolutePath)
                startActivity(Intent(this, PdfActivity::class.java).putExtra("path", f.absolutePath))
            }
            f.extension.lowercase() in setOf("dwg", "dxf") ->
                startActivity(Intent(this, ViewerActivity::class.java).putExtra("path", f.absolutePath))
            f.extension.equals("zip", true) -> unzip(f)
            else -> toast("지원하지 않는 파일 형식입니다")
        }
    }

    private fun unzip(zip: File) {
        toast("압축을 푸는 중…")
        Thread {
            val out = File(File(Store.docsDir(this), "압축 해제"), zip.nameWithoutExtension)
            var count = 0
            val error = try {
                out.mkdirs()
                val base = out.canonicalPath + File.separator
                ZipInputStream(zip.inputStream().buffered()).use { zis ->
                    while (true) {
                        val e = zis.nextEntry ?: break
                        val target = File(out, e.name)
                        if (!target.canonicalPath.startsWith(base)) continue
                        if (e.isDirectory) target.mkdirs() else {
                            target.parentFile?.mkdirs()
                            target.outputStream().use { zis.copyTo(it) }
                            count++
                        }
                    }
                }
                null
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            runOnUiThread {
                if (error != null) toast("압축을 풀지 못했습니다: $error")
                else {
                    toast("파일 ${count}개를 풀었습니다")
                    root = Store.docsDir(this); tab = 2; dir = out; refresh()
                }
            }
        }.start()
    }

    private fun handleIntent(intent: Intent?) {
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        intent.action = Intent.ACTION_MAIN
        importAndOpen(uri)
    }

    private fun importAndOpen(uri: Uri) {
        toast("파일을 가져오는 중…")
        Thread {
            val f = Store.importUri(this, uri)
            runOnUiThread {
                if (f == null) toast("파일을 가져오지 못했습니다")
                else if (f.extension.lowercase() !in exts) {
                    toast("지원하지 않는 파일 형식입니다: ${f.name}")
                    if (f.parentFile?.name == "받은 파일") f.delete()
                } else {
                    // Record the file as soon as it has been copied in. Recording it only once the drawing had
                    // finished loading meant a slow or failed open left no trace of the imported file.
                    if (!f.isDirectory && !f.extension.equals("zip", true)) Store.addRecent(f.absolutePath)
                    page = 0; tab = 0
                    refresh()
                    open(f)
                }
            }
        }.start()
    }

    /**
     * Opens a file chooser. On Samsung phones this is the "My Files" app, the file manager people already
     * use there; elsewhere it is the system document picker, started at the top of internal storage.
     */
    private fun pickFile() {
        try {
            startActivityForResult(
                Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").setPackage(MY_FILES), 7)
            return
        } catch (_: Exception) {
            // My Files is not installed (or refused the request): fall through to the system picker
        }
        try {
            val root = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:")
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, root), 7)
        } catch (e: Exception) {
            toast("파일 선택기를 열 수 없습니다")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 7 && resultCode == RESULT_OK) data?.data?.let { importAndOpen(it) }
    }

    // ------------------------------------------------------------------ file actions

    private fun fileMenu(anchor: View, f: File) {
        val m = PopupMenu(this, anchor)
        val fav = f.absolutePath in Store.favorites
        // list-only removal comes first and says plainly that the file itself stays
        if (tab == 0) m.menu.add(0, 4, 0, "목록에서 지우기 (파일은 그대로)")
        if (tab == 1) m.menu.add(0, 1, 0, "즐겨찾기에서 지우기 (파일은 그대로)")
        if (!f.isDirectory) {
            if (tab != 1) m.menu.add(0, 1, 0, if (fav) "즐겨찾기 해제" else "즐겨찾기 추가")
            m.menu.add(0, 2, 0, "공유")
        }
        m.menu.add(0, 3, 0, "이름 바꾸기")
        m.menu.add(0, 5, 0, "파일 삭제")
        m.menu.add(0, 6, 0, "정보")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> { Store.toggleFavorite(f.absolutePath); refresh() }
                2 -> shareFile(f)
                3 -> rename(f)
                4 -> { Store.removeRecent(f.absolutePath); toast("목록에서 지웠습니다. 파일은 그대로 있습니다"); refresh() }
                5 -> AlertDialog.Builder(this).setTitle("파일 삭제").setMessage("'${f.name}' 파일을 기기에서 삭제할까요? 되돌릴 수 없습니다.")
                    .setPositiveButton("삭제") { _, _ ->
                        if (f.deleteRecursively()) Store.forget(f.absolutePath) else toast("삭제하지 못했습니다")
                        refresh()
                    }.setNegativeButton("취소", null).show()
                6 -> AlertDialog.Builder(this).setTitle(f.name)
                    .setMessage("위치: ${f.parent}\n크기: ${if (f.isDirectory) "-" else Fmt.size(f.length())}\n수정: ${dateFmt.format(Date(f.lastModified()))}")
                    .setPositiveButton("확인", null).show()
            }
            true
        }
        m.show()
    }

    private fun rename(f: File) {
        val input = EditText(this).apply { setText(f.name); setSingleLine(); setSelection(0, f.nameWithoutExtension.length) }
        AlertDialog.Builder(this).setTitle("이름 바꾸기").setView(FrameLayout(this).apply { pad(20, 8, 20, 0); addView(input) })
            .setPositiveButton("확인") { _, _ ->
                val name = input.text.toString().trim()
                val target = File(f.parentFile, name)
                if (name.isEmpty() || name.contains('/') || target.exists() || !f.renameTo(target)) toast("이름을 바꾸지 못했습니다")
                else Store.renamed(f.absolutePath, target.absolutePath)
                refresh()
            }.setNegativeButton("취소", null).show()
    }

    private fun searchFiles() {
        val input = EditText(this).apply { hint = "파일 이름"; setSingleLine() }
        val list = ListView(this)
        val status = label("도면 파일 이름으로 검색합니다", 13f, 0xFF777777.toInt()).apply { pad(4, 4, 4, 4) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(18, 8, 18, 0); addView(input); addView(status); addView(list, lp(MATCH, dp(340))) }
        val dialog = AlertDialog.Builder(this).setTitle("파일 검색").setView(box).setPositiveButton("검색", null).setNegativeButton("닫기", null).create()
        var results = emptyList<File>()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val q = input.text.toString().trim().lowercase()
                if (q.isEmpty()) return@setOnClickListener
                status.text = "검색 중…"
                Thread {
                    val found = ArrayList<File>()
                    fun walk(d: File, depth: Int) {
                        if (depth > 7 || found.size >= 300) return
                        for (c in d.listFiles() ?: return) {
                            if (c.name.startsWith(".")) continue
                            if (c.isDirectory) {
                                if (!(c.name == "Android" && depth == 0)) walk(c, depth + 1)
                            } else if (c.extension.lowercase() in exts && c.name.lowercase().contains(q)) found.add(c)
                        }
                    }
                    walk(root, 0)
                    if (root != Store.docsDir(this)) walk(Store.docsDir(this), 1)
                    runOnUiThread {
                        results = found
                        status.text = "${found.size}개 찾음"
                        list.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_2, android.R.id.text1, found.map { it.name })
                    }
                }.start()
            }
        }
        list.setOnItemClickListener { _, _, pos, _ -> dialog.dismiss(); open(results[pos]) }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    // ------------------------------------------------------------------ info page

    private fun buildInfo() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(0, 10, 0, 20) }
        val quick = LinearLayout(this).apply { setBackgroundColor(0xFF242527.toInt()); pad(0, 10, 0, 10) }
        fun q(ic: String, cap: String, act: () -> Unit) = quick.addView(iconButton(ic, cap, Color.WHITE, 38, 13f, act), lp(0, dp(86), 1f))
        q("plus", "파일 가져오기") { pickFile() }
        q("storage", "저장소 접근") { requestAllFiles() }
        q("broom", "기록 지우기") { clearTraces() }
        q("help", "도움말") { help() }
        q("info", "정보") { about() }
        col.addView(quick, lp(MATCH, WRAP))
        col.addView(label(if (hasAllFiles()) "전체 저장소 접근이 허용되어 있습니다" else "‘저장소 접근’을 허용하면 기기의 모든 폴더에서 도면을 찾아볼 수 있습니다",
            14f, 0xFFE0B83C.toInt(), true).apply { gravity = Gravity.CENTER; pad(16, 18, 16, 14) })
        val features = listOf(
            Triple("dist", "거리·연속 측정", "끝점에 자동 스냅하여 길이를 측정"),
            Triple("area", "면적과 둘레 측정", "꼭짓점을 찍어 다각형의 면적과 둘레를 측정"),
            Triple("arclen", "호 길이·반지름 측정", "호나 원을 탭 한 번으로 측정"),
            Triple("angle", "각도·좌표", "세 점의 각도와 임의 점의 좌표 확인"),
            Triple("draw", "주석 그리기", "선, 클라우드, 지시선, 사각형, 타원, 스케치, 텍스트, 시퀀스"),
            Triple("layers", "레이어 관리", "레이어 켜기/끄기, 선택한 객체의 레이어 숨기기·유지"),
            Triple("layout", "모델/레이아웃", "모델 공간과 배치(레이아웃) 전환"),
            Triple("searchText", "텍스트 검색·추출", "도면 안의 문자를 찾아 이동하거나 복사"),
            Triple("camera", "스냅샷·공유", "현재 화면을 이미지로 저장하고 공유"),
        )
        for ((ic, title, desc) in features) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0xFF2A2B2D.toInt()); pad(8, 10, 12, 10) }
            row.addView(icon(ic, 0xFFE0B83C.toInt(), 46, 6))
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; pad(8, 0, 0, 0) }
            t.addView(label(title, 18f, Color.WHITE))
            t.addView(label(desc, 14f, 0xFFD0D0D0.toInt()))
            row.addView(t, lp(0, WRAP, 1f))
            col.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(6); marginStart = dp(6); marginEnd = dp(6) })
        }
        infoPage.removeAllViews()
        infoPage.addView(col)
    }

    /** Lets the user erase what using the app has left behind, item by item. */
    private fun clearTraces() {
        val anno = Store.annoDir(this)
        val snaps = Store.snapshotDir(this)
        val imported = Store.importedDirs(this)
        val cache = Store.cacheFiles(this)
        val importedCount = imported.sumOf { Store.fileCount(it) - if (it.isDirectory) 0 else 1 }
        val items = arrayOf(
            "최근 열람 목록 (${Store.recents.size}개)",
            "모든 도면의 주석과 측정 (도면 ${anno.listFiles()?.size ?: 0}개)",
            "스냅샷 이미지 (${snaps.listFiles()?.size ?: 0}개, ${Fmt.size(Store.dirSize(snaps))})",
            "DWG 변환 캐시 (${Fmt.size(cache.sumOf { it.length() })})",
            "즐겨찾기 목록 (${Store.favorites.size}개)",
            "받은 파일과 압축 해제한 파일 (${importedCount}개, ${Fmt.size(imported.sumOf { Store.dirSize(it) })})",
            "설정 초기화 (색상, 배경, 단위, 스케일)",
        )
        val checked = booleanArrayOf(true, true, true, true, false, false, false)
        AlertDialog.Builder(this).setTitle("사용 기록 지우기")
            .setMultiChoiceItems(items, checked) { _, which, on -> checked[which] = on }
            .setNegativeButton("취소", null)
            .setPositiveButton("지우기") { _, _ ->
                if (checked.none { it }) return@setPositiveButton
                val names = items.filterIndexed { i, _ -> checked[i] }.joinToString("\n") { "• " + it.substringBefore(" (") }
                AlertDialog.Builder(this).setTitle("정말 지울까요?").setMessage("$names\n\n지운 내용은 되돌릴 수 없습니다.")
                    .setNegativeButton("취소", null)
                    .setPositiveButton("지우기") { _, _ ->
                        if (checked[0]) Store.clearRecents()
                        if (checked[1]) anno.listFiles()?.forEach { it.delete() }
                        if (checked[2]) Store.wipe(snaps)
                        if (checked[3]) cache.forEach { it.delete() }
                        if (checked[4]) Store.clearFavorites()
                        if (checked[5]) imported.forEach { Store.wipe(it) }
                        if (checked[6]) Store.resetSettings()
                        toast("선택한 기록을 지웠습니다")
                        refresh()
                    }.show()
            }.show()
    }

    private fun requestAllFiles() {
        if (Build.VERSION.SDK_INT < 30) {
            requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE), 1); return
        }
        if (hasAllFiles()) {
            toast("이미 허용되어 있습니다"); return
        }
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    private fun help() {
        AlertDialog.Builder(this).setTitle("도움말").setMessage(
            "• 도면 열기: 목록에서 파일을 누르거나 + 버튼으로 가져옵니다. 다른 앱에서 DWG/DXF/PDF를 ‘연결 프로그램’으로 열 수도 있습니다.\n\n" +
                "• 이동/확대: 한 손가락으로 이동, 두 손가락으로 확대·축소, 두 번 탭하면 확대됩니다. 왼쪽 위 버튼은 전체 보기입니다.\n\n" +
                "• 측정: 측정 → 도구 선택 후 점을 탭합니다. 가까운 끝점에 자동으로 스냅됩니다. 연속·영역은 ‘완료’를 눌러 마칩니다.\n\n" +
                "• 주석: 그리기 도구로 표시를 남기면 파일별로 자동 저장됩니다. 주석을 탭하면 삭제할 수 있습니다.\n\n" +
                "• 정밀 지정: 측정이나 그리기 도구에서 화면을 길게 누른 채 끌면 확대경이 나타나고, 손을 떼면 그 점이 지정됩니다.\n\n" +
                "• 배경: 도면 위쪽의 반원 버튼을 누르면 검정, 흰색, 회색으로 바로 바뀝니다.\n\n" +
                "• 기록 지우기: 내 정보 → 기록 지우기에서 최근 열람, 주석, 스냅샷, 변환 캐시 등을 골라 지웁니다.\n\n" +
                "• 단위: 설정 → 표시 & 정밀도에서 도면 단위와 표시 단위를 고릅니다. 측정 → 스케일에서 축척(1:N)을 지정합니다."
        ).setPositiveButton("확인", null).show()
    }

    private fun about() {
        val v = packageManager.getPackageInfo(packageName, 0).versionName
        AlertDialog.Builder(this).setTitle("CAD 뷰어 $v").setMessage(
            "DWG · DXF · PDF 도면 뷰어\n\n지원 형식\n• DXF (ASCII)\n• DWG (LibreDWG로 변환하여 표시)\n• PDF\n• ZIP (압축 해제)\n\n" +
                "오픈소스 고지\n이 앱은 GNU LibreDWG(GPLv3)를 포함합니다."
        ).setPositiveButton("확인", null).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (page == 1) {
            page = 0; refresh()
        } else if (tab == 2 && dir != root) goUp()
        else super.onBackPressed()
    }
}
