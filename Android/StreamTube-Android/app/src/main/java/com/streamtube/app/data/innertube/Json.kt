package com.streamtube.app.data.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** Small helpers for digging through Innertube JSON (a port of the desktop app's json.rs). */
internal object J {
    operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)

    /** A JSON pointer: "/a/b/0/c". */
    fun at(v: JsonElement?, path: String): JsonElement? {
        var cur = v
        for (part in path.split('/')) {
            if (part.isEmpty()) continue
            cur = when (cur) {
                is JsonObject -> cur[part]
                is JsonArray -> part.toIntOrNull()?.let { cur.getOrNull(it) }
                else -> return null
            }
        }
        return cur
    }

    fun str(v: JsonElement?): String? = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
    fun s(v: JsonElement?, path: String): String? = str(at(v, path))
    fun long(v: JsonElement?): Long? = (v as? JsonPrimitive)?.let { it.longOrNull ?: it.content.toLongOrNull() }
    fun double(v: JsonElement?): Double? = (v as? JsonPrimitive)?.doubleOrNull
    fun bool(v: JsonElement?): Boolean? = (v as? JsonPrimitive)?.booleanOrNull
    fun arr(v: JsonElement?): List<JsonElement> = (v as? JsonArray) ?: emptyList()

    /** Text from {simpleText}, {runs:[{text}]}, {content} or a plain string. */
    fun text(v: JsonElement?): String {
        if (v == null || v is JsonNull) return ""
        str(v)?.let { return it }
        str(v["simpleText"])?.let { return it }
        (v["runs"] as? JsonArray)?.let { runs -> return runs.joinToString("") { str(it["text"]).orEmpty() } }
        str(v["content"])?.let { return it }
        return ""
    }

    fun optText(v: JsonElement?): String? = text(v).takeIf { it.isNotEmpty() }

    /** Depth-first search for the first value under [key]. */
    fun find(v: JsonElement?, key: String): JsonElement? = when (v) {
        is JsonObject -> v[key] ?: v.values.firstNotNullOfOrNull { find(it, key) }
        is JsonArray -> v.firstNotNullOfOrNull { find(it, key) }
        else -> null
    }

    /** Every value under [key], not looking inside a match. */
    fun findAll(v: JsonElement?, key: String, out: MutableList<JsonElement> = ArrayList()): MutableList<JsonElement> {
        when (v) {
            is JsonObject -> for ((k, c) in v) if (k == key) out.add(c) else findAll(c, key, out)
            is JsonArray -> v.forEach { findAll(it, key, out) }
            else -> Unit
        }
        return out
    }

    /** Renderers that only ever hold ads or paid promotions. */
    val AD_RENDERERS = setOf(
        "adSlotRenderer", "inFeedAdLayoutRenderer", "adSlotAndLayoutMetadata", "promotedVideoRenderer",
        "compactPromotedVideoRenderer", "promotedSparklesWebRenderer", "promotedSparklesTextSearchRenderer",
        "searchPyvRenderer", "bannerPromoRenderer", "statementBannerRenderer", "brandVideoShelfRenderer",
        "brandVideoSingletonRenderer", "videoMastheadAdV3Renderer", "mastheadAdV4Renderer", "primetimePromoRenderer",
        "playerLegacyDesktopWatchAdsRenderer", "adBreakServiceRenderer", "displayAdRenderer",
        "actionCompanionAdRenderer", "feedAdMetadataViewModel",
    )
    private val AD_MARKERS = setOf("adSlotLoggingData", "adLayoutLoggingData", "adClientParams", "adVideoId", "promotedVideoRenderer")

    fun isAd(v: JsonElement?): Boolean = when (v) {
        is JsonObject -> v.any { (k, c) ->
            k in AD_MARKERS || k in AD_RENDERERS ||
                ((k == "style" || k == "badgeStyle") && str(c).let { it == "BADGE_STYLE_TYPE_AD" || it == "BADGE_STYLE_TYPE_AD_INFO" }) ||
                (k == "iconType" && str(c) == "AD_BADGE") || isAd(c)
        }
        is JsonArray -> v.any { isAd(it) }
        else -> false
    }

    private fun thumbs(v: JsonElement?): List<JsonElement> = arr(v["thumbnails"] ?: v["sources"])

    /** The smallest thumbnail that still fills a phone-wide card, else the largest. */
    fun bestThumb(v: JsonElement?): String? {
        val list = thumbs(v)
        if (list.isEmpty()) return null
        fun w(t: JsonElement) = long(t["width"]) ?: 0
        fun h(t: JsonElement) = long(t["height"]) ?: 0
        val best = list.filter { w(it) >= 600 || h(it) >= 700 }.minByOrNull { w(it) * maxOf(h(it), 1) }
            ?: list.maxByOrNull { w(it) }
        return str(best["url"])?.let(::fixUrl)?.let(::limitAvatar)
    }

    fun smallThumb(v: JsonElement?): String? = str(thumbs(v).firstOrNull()["url"])?.let(::fixUrl)

    /** Avatars come as 900 px; ask for 240 px. */
    fun limitAvatar(u: String): String {
        if (!(u.contains("yt3.ggpht.com") || u.contains("yt3.googleusercontent.com"))) return u
        val i = u.lastIndexOf("=s")
        if (i < 0) return u
        val rest = u.substring(i + 2)
        val digits = rest.takeWhile { it.isDigit() }
        val n = digits.toIntOrNull() ?: return u
        return if (n > 240) u.substring(0, i) + "=s240" + rest.substring(digits.length) else u
    }

    fun fixUrl(u: String): String = if (u.startsWith("//")) "https:$u" else u

    /** "1:02:03" -> 3723. */
    fun parseDuration(s: String?): Long? {
        val t = s?.trim().orEmpty()
        if (t.isEmpty()) return null
        var total = 0L
        for (p in t.split(':')) total = total * 60 + (p.trim().toLongOrNull() ?: return null)
        return total
    }

    /** "1.2M views", "12,345 views", "1,2 млн просмотров", "1.2万回視聴" -> a count, or -1. */
    fun parseCount(s: String?): Long {
        val t = arabicDigits(s?.trim()?.lowercase() ?: return -1)
        if (t.startsWith("no ")) return 0
        // digits with their separators; spaces (also NBSP) group thousands: "1 234 567"
        val m = Regex("""\d[\d.,\u00A0\u202F ]*""").find(t) ?: return -1
        val raw = m.groupValues[0].replace(" ", "").replace("\u00A0", "").replace("\u202F", "")
        val rest = t.substring(m.range.last + 1).trimStart()
        val word = rest.takeWhile { it.isLetter() }
        val mult = countMultiplier(word, rest, dotted = rest.getOrNull(word.length) == '.')
        // with a magnitude word the separators are decimal ("1,2 млн"); without one
        // they group thousands ("27,124", "1.234.567")
        val num = if (mult == null) raw.replace(",", "").replace(".", "").toDoubleOrNull()
        else raw.replace(",", ".").toDoubleOrNull()
        num ?: return -1
        return (num * (mult ?: 1.0)).toLong()
    }

    /**
     * The magnitude word after a count, in the languages YouTube answers in.
     * Longest prefixes first, so "milyon" is not read as "mil". Single letters are
     * ambiguous across languages and need the word that follows: Turkish "B" is
     * bin (a thousand), Indonesian "M" is miliar (a billion).
     */
    private fun countMultiplier(word: String, rest: String, dotted: Boolean): Double? {
        if (word.isEmpty()) return null
        // "mil" alone is a thousand (Spanish/Portuguese "1,2 mil vistas"), but
        // with a dot it is the abbreviated million of Czech/Slovak/Romanian
        // ("1,2 mil. zhlédnutí") — the dot is the only signal that separates them.
        if (dotted && word == "mil") return 1e6
        for ((prefix, mult) in COUNT_WORDS) if (word.startsWith(prefix)) return mult
        return when (word) {
            "k" -> 1e3
            "m" -> if ("ditonton" in rest) 1e9 else 1e6
            "b" -> if ("görüntüleme" in rest || "izlenme" in rest || "gösterim" in rest) 1e3 else 1e9
            else -> null
        }
    }

    private val COUNT_WORDS: List<Pair<String, Double>> = listOf(
        "milliard" to 1e9, "million" to 1e6, "milyar" to 1e9, "milyon" to 1e6,
        "млрд" to 1e9, "млн" to 1e6, "тыс" to 1e3, "тис" to 1e3, "мың" to 1e3,
        "mlrd" to 1e9, "mln" to 1e6, "min" to 1e3,
        "mrd" to 1e9, "mio" to 1e6, "tsd" to 1e3,
        "triệu" to 1e6, "nghìn" to 1e3, "tỷ" to 1e9, "tr" to 1e6,
        "rb" to 1e3, "jt" to 1e6,
        "万" to 1e4, "萬" to 1e4, "亿" to 1e8, "億" to 1e8,
        "만" to 1e4, "억" to 1e8, "천" to 1e3,
        "مليار" to 1e9, "مليون" to 1e6, "ألف" to 1e3,
        "करोड़" to 1e7, "लाख" to 1e5, "हज़ार" to 1e3,
        "mil" to 1e3, "md" to 1e9, "mn" to 1e6, "mr" to 1e9,
        // long forms win over "mil" by length: milliard/miliard/miljard are 1e9,
        // milioane/millió/milion/milión/mill/milj are 1e6
        "milliárd" to 1e9, "miliard" to 1e9, "miljard" to 1e9, "milioane" to 1e6,
        "millió" to 1e6, "milion" to 1e6, "milión" to 1e6,
        "mill" to 1e6, "milj" to 1e6, "mld" to 1e9,
        "tys" to 1e3, "tis" to 1e3, "mii" to 1e3, "bin" to 1e3,
        "mi" to 1e6, "bi" to 1e9, "tn" to 1e3,
    ).sortedByDescending { it.first.length }

    /** Arabic-Indic and Persian digits, and the Arabic decimal/thousands marks. */
    private fun arabicDigits(s: String): String = s.map { c ->
        when (c) {
            in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
            in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
            '\u066B' -> '.'
            '\u066C' -> ','
            else -> c
        }
    }.joinToString("")

    /** "3 days ago" / "5 дней назад" / "Streamed 2 weeks ago" -> an approximate epoch time in ms. */
    fun parseRelativeTime(s: String?, now: Long = System.currentTimeMillis()): Long? {
        val secs = relativeSecs(s ?: return null) ?: return null
        return now - secs * 1000
    }

    /**
     * A port of the desktop app's `relative_secs` (src/api/json.rs): the unit words
     * of the languages YouTube answers in, most specific first, so "minggu" is a
     * week and not minutes, and Ukrainian "годин" hours and not Russian "год" years.
     */
    private fun relativeSecs(s: String): Long? {
        val lower = arabicDigits(s.lowercase())
        // view and subscriber counts also start with a number ("3 M de vues")
        if (COUNT_HINTS.any { it in lower }) return null
        val start = lower.indexOfFirst { it in '0'..'9' }
        if (start < 0) return null
        val rest = lower.substring(start)
        val digits = rest.takeWhile { it in '0'..'9' }
        val n = digits.toLongOrNull() ?: return null
        val after = rest.substring(digits.length)
        // "1.2K" / "3,4 M" are counts, not times
        if (after.startsWith('.') || after.startsWith(',')) return null
        // "5m" (English compact) touches the number; "21 M" on its own is a count
        val attached = after.isNotEmpty() && !after.first().isWhitespace()
        // Romanian puts "de" between the number and the unit ("acum 20 de ore")
        var word = after.trimStart()
        if (word.startsWith("de ")) word = word.substring(3)
        val unit = word.takeWhile { it.isLetter() }
        if (unit.isEmpty() || unit == "k") return null
        if (unit == "m") return when {
            attached -> n * 60
            "il y a" in lower -> n * 30 * 86400 // "il y a 1 m." is a month in French's short form
            else -> null
        }
        if (unit == "ay") return n * 30 * 86400 // Turkish month ("2 ay önce")
        for ((prefixes, secs) in TIME_UNITS) {
            // "s" and "a" only as the whole unit ("5s", "il y a 16 a")
            if (prefixes.any { if (it == "s" || it == "a") unit == it else unit.startsWith(it) }) return n * secs
        }
        return null
    }

    private val COUNT_HINTS = listOf(
        "view", "vue", "aufruf", "visualiz", "vista", "weergave", "watching", "spectat",
        "zuschau", "subscri", "abonn", "visning", "просмотр", "перегляд", "vizion",
        "zhlédnutí", "zhliadnutí", "katselu", "megtekint", "wyświetl",
    )

    private val TIME_UNITS: List<Pair<List<String>, Long>> = listOf(
        listOf("minggu") to 7 * 86400L,
        listOf("hari", "ngày", "gün", "päiv", "nap", "døgn", "zi", "ден", "дн", "dzie", "ημέρ", "يوم", "أيام", "दिन", "วัน", "日", "天", "일") to 86400L,
        listOf("jam", "giờ", "saat", "tunt", "tim", "hod", "ór", "час", "годин", "ώρ", "ساع", "घंट", "ชั", "時間", "小时", "小時", "시간") to 3600L,
        listOf("mo", "mois", "mes", "mês", "monat", "maand", "mies", "mån", "kuuk", "bulan", "tháng", "hónap", "lun", "měs", "месяц", "мес", "міс", "μήν", "شهر", "أشهر", "महीन", "माह", "เดือน", "か月", "ヶ月", "カ月", "个月", "個月", "개월") to 30 * 86400L,
        listOf("min", "menit", "dak", "perc", "phút", "мин", "хвил", "λεπτ", "دق", "मिनट", "นาที", "分", "분") to 60L,
        listOf("sem", "settiman", "woche", "week", "wk", "w", "tydz", "tyg", "veck", "uge", "uke", "viik", "hafta", "tuần", "hét", "týd", "săpt", "недел", "тиж", "εβδ", "أسبوع", "أسابيع", "सप्ताह", "हफ", "สัปดา", "週", "周", "주") to 7 * 86400L,
        listOf("sec", "seg", "sek", "seconde", "secondo", "detik", "san", "giây", "másod", "сек", "δευτ", "ثان", "ثوان", "सेकंड", "วินาที", "秒", "초", "s") to 1L,
        listOf("h", "heure", "stund", "ora", "ore", "uur", "godz") to 3600L,
        // years before days: "jahren"/"jaar"/"jaren" would otherwise match "j"
        listOf("y", "an", "añ", "jahr", "jaar", "jaren", "ann", "rok", "lat", "år", "vuo", "év", "yıl", "tahun", "năm", "let", "год", "лет", "рік", "рок", "έτ", "سن", "वर", "साल", "ปี", "年", "년", "a") to 365 * 86400L,
        listOf("d", "jour", "j", "tag", "giorn", "dag", "dzie") to 86400L,
    )
}
