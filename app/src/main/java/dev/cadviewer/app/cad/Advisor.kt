package dev.cadviewer.app.cad

import java.util.Locale

/**
 * Plain-language explanations of what a tray drawing shows, for people who are new to reading them.
 * Everything here is rule-based: it reads names, labels and counts that are in the drawing. It does not
 * know the designer's reasoning, and says nothing where it has no rule.
 */
object Advisor {
    private fun n(v: Int) = String.format(Locale.US, "%,d", v)

    /** Picks the Korean particle that fits the last character: [withFinal] after a final consonant, else [without]. */
    fun josa(word: String, withFinal: String, without: String): String {
        val c = word.trimEnd('\'', '"', ')', ']', ' ').lastOrNull() ?: return withFinal
        return when {
            c in '가'..'힣' -> if ((c.code - 0xAC00) % 28 != 0) withFinal else without
            c.isDigit() -> if (c in "013678") withFinal else without      // read aloud: 영, 일, 삼, 육, 칠, 팔
            c.uppercaseChar() in "LMNR" -> withFinal
            else -> without
        }
    }

    /** What kind of system a tray or layer name refers to, from the usual abbreviations. */
    fun system(name: String): String? {
        val u = name.uppercase()
        return when {
            Regex("(^|[^A-Z])MV").containsMatchIn(u) || u.contains("고압") -> "고압(MV) 전력"
            Regex("(^|[^A-Z])LV").containsMatchIn(u) || u.contains("저압") -> "저압(LV) 전력"
            u.contains("TEL") || u.contains("통신") -> "통신(TEL)"
            u.contains("CONT") || u.contains("제어") -> "제어(CONT)"
            u.contains("GRDG") || u.contains("접지") -> "접지"
            u.contains("EMCY") || u.contains("비상") -> "비상 전원"
            else -> null
        }
    }

    /** Explains one piece of drawing text, or returns null when no rule applies. */
    fun text(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val u = s.uppercase()
        TrayLabels.parse(s)?.let { t ->
            val kind = if (t.name.uppercase().contains("DUCT")) "덕트" else "케이블 트레이"
            val sys = system(t.name)?.let { "$it 케이블용 " } ?: ""
            return "'${t.name}'${josa(t.name, "은", "는")} ${sys}${kind}입니다. 폭(W)은 ${n(t.width)}, 설치 높이는 바닥 기준(FL) ${n(t.level)}입니다." +
                (if (t.note.isEmpty()) "" else " ${t.note}${josa(t.note, "은", "는")} 공사 구간이나 단계 표시입니다.") +
                " 같은 이름의 형광색 경로를 따라가면 이 트레이가 지나는 길입니다."
        }
        if (Regex("^[XY]\\s*[-_.]?\\s*\\d{1,3}[A-Z']?$").matches(u))
            return "'$s'${josa(s, "은", "는")} 기준선(그리드) 이름입니다. 기둥 열을 나타내며, 현장에서 위치를 말할 때 '$s 에서 얼마'처럼 기준으로 씁니다."
        Regex("(\\d+(?:\\.\\d+)?/\\d+(?:\\.\\d+)?)\\s*KV\\s+([A-Z-]+)\\s+(\\d+)\\s*C\\s*X\\s*(\\d+(?:\\.\\d+)?)\\s*SQ").find(u)?.let { m ->
            return "케이블 규격입니다. 정격 전압 ${m.groupValues[1]}kV, 종류 ${m.groupValues[2]}, ${m.groupValues[3]}심, 도체 단면적 ${m.groupValues[4]}mm²(sq)입니다."
        }
        if (Rods.isRod(s))
            return "전산볼트 표시입니다. 전체에 나사산이 난 긴 볼트로, 천장 앙카에 걸어 트레이나 찬넬을 매답니다. 도구의 '먹줄 작업'으로 자리를 잡고, 자재 목록의 '전산볼트 수량 계산'으로 정척에서 몇 개씩 자를지 볼 수 있습니다."
        if (s.contains("앙카") || s.contains("앵커") || u.contains("ANCHOR"))
            return "앙카(앵커) 작업 표시입니다. 콘크리트에 앙카볼트를 박아 행거나 서포트를 고정하는 자리입니다. '기준 위치' 도구로 기준선에서의 거리를 재서 현장에 표시하면 됩니다."
        if (s.contains("서포트") || u.contains("SUPPORT")) return "서포트(지지대) 관련 표시입니다. 트레이나 덕트를 받치는 구조물의 위치나 고정 방법을 나타냅니다."
        if (s.contains("행거") || u.contains("HANGER")) return "행거 표시입니다. 천장이나 보에서 전산볼트 등으로 트레이를 매다는 지지물입니다."
        if (s.contains("찬넬") || u.contains("CHANNEL")) return "찬넬(채널) 표시입니다. 행거나 서포트의 가로대로 쓰는 형강입니다."
        if (s.contains("브라켓") || u.contains("BRACKET")) return "브라켓 표시입니다. 벽이나 기둥에 붙여 트레이를 받치는 까치발 형태의 지지물입니다."
        if (Regex("FL\\.?\\s*[+-]?\\s*[\\d,]+").containsMatchIn(u)) return "FL은 바닥 마감면(Floor Level)입니다. 뒤의 숫자는 바닥에서의 높이입니다."
        if (Regex("^\\d+단$").matches(s)) return "트레이가 위아래로 겹쳐 설치되는 단 수입니다. '$s'은 ${s.dropLast(1)}개 층으로 쌓는다는 뜻입니다."
        if (u == "UP" || u == "DN" || u == "DOWN") return if (u == "UP") "위층으로 올라가는 구간입니다." else "아래층으로 내려가는 구간입니다."
        if (u.contains("OPENING") || s.contains("오프닝") || s.contains("개구")) return "개구부(오프닝) 표시입니다. 트레이나 덕트가 바닥이나 벽을 통과하도록 뚫어 둔 구멍입니다."
        if (u.contains("SPARE")) return "예비(SPARE)로 남겨 둔 회로나 공간입니다."
        if (Regex("^\\(?[\\d,]+\\s*[Xx×]\\s*[\\d,]+\\)?$").matches(s)) return "크기 표기입니다. 가로×세로 치수를 나타냅니다."
        if (Regex("^[\\d,]+(\\.\\d+)?$").matches(s)) return "치수 값입니다. 건축과 설비 도면은 보통 mm 단위입니다."
        if (Regex("^\\d+(\\.\\d+)?°$").matches(s)) return "각도입니다. 트레이가 꺾이는 각도나 부속의 각도를 나타냅니다."
        return null
    }

    /** Explains what a layer most likely holds, from its name. */
    fun layer(fullName: String): String {
        val name = fullName.substringAfterLast("\$0\$").substringAfterLast('|').trim()
        val u = name.uppercase()
        val what = when {
            u.contains("TRAY") || name.contains("트레이") -> (system(name)?.let { "$it 케이블 " } ?: "케이블 ") + "트레이"
            u.contains("BUS-DUCT") || u.contains("BUSDUCT") -> "버스덕트(대전류용 모선 덕트)"
            u.contains("DUCT") || name.contains("덕트") -> (system(name)?.let { "$it " } ?: "") + "덕트"
            u.contains("HANGER") || name.contains("행거") -> "행거(매다는 지지물)"
            u.contains("SUPPORT") || name.contains("서포트") -> "서포트(지지대)"
            Rods.isRod(name) -> "전산볼트"
            u.contains("BOLT") || name.contains("볼트") -> "볼트"
            u.contains("OPENING") || name.contains("오프닝") -> "바닥이나 벽의 개구부"
            u.contains("PNL") || u.contains("PANEL") -> "분전반과 패널"
            u.contains("EQUIP") -> "장비"
            u.contains("PIPE") -> "배관"
            u.contains("CCTV") -> "CCTV 설비"
            u.contains("GRID") || u.contains("AXIS") -> "기준선(그리드)"
            u.contains("DIM") -> "치수선"
            u.contains("HATCH") -> "해치(면을 채운 무늬)"
            u.contains("TEXT") -> "문자"
            u == "DEFPOINTS" -> "치수 기준점(출력되지 않는 보조 레이어)"
            u.contains("WALL") -> "벽"
            u.contains("COLUMN") || u == "COL" -> "기둥"
            u.contains("DOOR") -> "문"
            u.contains("WINDOW") -> "창"
            u.contains("STAIR") -> "계단"
            u.contains("FURN") -> "가구"
            u.contains("ARCH") || u.startsWith("A-") || u.contains("BACK") -> "건축 배경"
            u == "0" -> "기본 레이어"
            else -> null
        }
        return if (what != null) "레이어 '$name': $what${josa(what, "을", "를")} 그린 레이어입니다." else "레이어 '$name'에 속한 객체입니다. 이름만으로는 용도를 알 수 없습니다."
    }

    fun block(name: String, count: Int): String {
        val hint = text(name)?.substringBefore('.')?.let { "$it. " } ?: ""
        return "기호 '$name'입니다. ${hint}이 화면에 ${n(count)}개 있습니다. 도구의 '수량 집계'에서 하나씩 찾아갈 수 있습니다."
    }

    /** A short orientation to the current view: what it contains and how to read it. */
    fun summary(d: Drawing, sp: Space): String {
        val out = ArrayList<String>()
        val trays = TrayLabels.find(sp.texts)
        if (trays.isNotEmpty()) {
            val levels = trays.map { it.level }
            val bySystem = trays.groupBy { system(it.name) ?: "기타" }.entries.sortedByDescending { it.value.size }
            out.add("트레이와 덕트 표기가 ${trays.size}종 있습니다.\n" + bySystem.joinToString("\n") { "  - ${it.key} ${it.value.size}종" } +
                "\n설치 높이는 FL ${n(levels.min())}~${n(levels.max())}입니다.")
        } else {
            val trayLayers = d.layers.count { it.highlight }
            if (trayLayers > 0) out.add("트레이 설치와 관련된 레이어가 ${trayLayers}개 있습니다. 형광색으로 표시된 부분입니다.")
        }
        val g = sp.gridLines
        if (g.isNotEmpty()) {
            fun range(f: Char): String? {
                val names = g.filter { it.name[0] == f }.map { it.name }.distinct()
                val nums = names.mapNotNull { Regex("\\d+").find(it)?.value?.toIntOrNull() }
                return if (nums.isEmpty()) null else "$f${nums.min()}~$f${nums.max()}"
            }
            out.add("기준선은 " + listOfNotNull(range('X'), range('Y')).joinToString(", ") + "입니다.\n분홍과 하늘색 점선이며, 위치는 이 기준선에서의 거리로 말합니다.")
        }
        val symbols = sp.blockStats.values.filter { it.highlighted }.sortedByDescending { it.count }.take(4)
        if (symbols.isNotEmpty()) out.add("지지물 기호\n" + symbols.joinToString("\n") { "  - ${it.name} ${n(it.count)}개" })
        if (hasChannelWork(d, sp)) out.add("찬넬이나 그네 표기가 있습니다.\n아래 조립피팅 자재 구성도를 누르면 크게 볼 수 있습니다.")
        out.add("읽는 순서\n① 기준선으로 위치를 잡습니다.\n② 형광색 트레이 경로를 따라갑니다.\n③ 표기에서 폭(W)과 높이(FL)를 확인합니다.\n④ 앙카와 행거 위치를 봅니다.")
        out.add("궁금한 선이나 글자를 탭하면 설명이 나옵니다.")
        return out.joinToString("\n\n")
    }

    private val CHANNEL_WORDS = listOf("찬넬", "채널", "CHANNEL", "그네", "TRAPEZE")

    /** Assembly fittings used when setting vertical channels and trapeze (그네) hangers; shown with the chart image. */
    val CHANNEL_FITTINGS = listOf(
        "11  5HOLE 1방향  89×55×6T",
        "12  5HOLE 1방향 (좌)  106×49×6T",
        "13  5HOLE 직각 1방향 (우)  106×49×6T",
        "14  6HOLE 직각 2방향 (좌)  106×49×6T",
        "15  7HOLE 1방향 (좌)  106×55×6T",
        "16  7HOLE 1방향 (우)  106×55×6T",
        "17  8HOLE 양방향  106×49×6T",
        "18  9HOLE 직각 3방향  106×49×6T",
    )

    /** True when a name or text is about channel or trapeze work. */
    fun isChannelWork(name: String?): Boolean {
        if (name == null) return false
        val u = name.uppercase()
        return CHANNEL_WORDS.any { u.contains(it) }
    }

    fun hasChannelWork(d: Drawing, sp: Space): Boolean =
        d.layers.any { isChannelWork(it.name) } || sp.blockStats.keys.any { isChannelWork(it) } || sp.texts.any { t -> t.lines.any { isChannelWork(it) } }

    fun channelChart(): String = "수직 찬넬과 그네 작업에 쓰는 조립피팅입니다.\n구멍은 모두 HEX BOLT 1/2\"용입니다.\n" +
        CHANNEL_FITTINGS.joinToString("\n") { "  - $it" } + "\n아래 그림을 누르면 크게 볼 수 있습니다."

    /**
     * Lays an explanation out for the guide card: one sentence per line, with a blank line between
     * paragraphs. Text that already has blank lines (the overview) is left as it is.
     */
    fun wrap(text: String): String {
        if (text.contains("\n\n")) return text
        return text.split('\n').filter { it.isNotBlank() }
            .joinToString("\n\n") { it.trim().replace(Regex("(?<=[^\\d\\s]\\.)\\s+(?=\\S)"), "\n") }
    }
}

/** One stock bar and the pieces cut from it. */
class CutBar(val pieces: ArrayList<Double>, var rest: Double)

/** Result of planning cuts of one material: whole bars used as they are, plus bars that are cut. */
class CutResult(val stock: Double, val total: Double, val fullBars: Int, val cutBars: List<CutBar>) {
    val bars: Int get() = fullBars + cutBars.size
    val waste: Double get() = cutBars.sumOf { it.rest }
}

/** Works out how to cut straight runs from stock lengths. */
object CutPlan {
    /**
     * Each run is laid with whole stock bars first; the remainders are the pieces to cut. Those are packed
     * into bars longest-first (first-fit decreasing), so offcuts are reused where a shorter piece fits.
     * The saw cut width is ignored.
     */
    fun plan(runs: List<Double>, stock: Double): CutResult {
        var full = 0
        val pieces = ArrayList<Double>()
        val eps = stock * 1e-9
        for (r in runs) {
            if (!(r > 0) || !(stock > 0)) continue
            val k = Math.floor((r + eps) / stock).toInt()
            full += k
            val rem = r - k * stock
            if (rem > eps) pieces.add(rem)
        }
        val bars = ArrayList<CutBar>()
        for (p in pieces.sortedDescending()) {
            val b = bars.firstOrNull { it.rest + eps >= p }
            if (b != null) {
                b.pieces.add(p); b.rest -= p
            } else bars.add(CutBar(arrayListOf(p), stock - p))
        }
        for (b in bars) if (b.rest < eps) b.rest = 0.0
        return CutResult(stock, runs.filter { it > 0 }.sum(), full, bars)
    }
}
