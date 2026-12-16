package com.streamtube.app

import com.streamtube.app.data.innertube.J
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Feed counts and relative times arrive in the account's language, not always
 * English: "1,2 млн просмотров" must stay 1.2M, not become 12, and "5 дней назад"
 * must still yield a publish time.
 */
class LocaleParseTest {
    @Test fun countsKeepTheirMagnitudeInEveryLanguage() {
        assertEquals(1_200_000L, J.parseCount("1.2M views"))
        assertEquals(27_000L, J.parseCount("27K"))
        assertEquals(27_124L, J.parseCount("27,124"))
        assertEquals(403L, J.parseCount("403"))
        assertEquals(0L, J.parseCount("No views"))
        assertEquals(-1L, J.parseCount("Like"))
        // Russian, Ukrainian, Kazakh
        assertEquals(1_200_000L, J.parseCount("1,2 млн просмотров"))
        assertEquals(12_000L, J.parseCount("12 тыс. просмотров"))
        assertEquals(1_234_567L, J.parseCount("1 234 567 просмотров"))
        assertEquals(2_000_000_000L, J.parseCount("2 млрд просмотров"))
        assertEquals(1_200_000L, J.parseCount("1,2 млн переглядів"))
        assertEquals(1_200L, J.parseCount("1,2 мың қаралым"))
        // European languages
        assertEquals(1_200_000L, J.parseCount("1,2 Mio. Aufrufe"))
        assertEquals(1_200_000L, J.parseCount("1,2 M de vues"))
        assertEquals(1_200_000L, J.parseCount("1.2 M de vistas"))
        assertEquals(1_200_000L, J.parseCount("1,2 mln baxış"))
        // Turkish: "B" is bin (a thousand), "Mn" a million
        assertEquals(1_200_000L, J.parseCount("1,2 Mn görüntüleme"))
        assertEquals(12_000L, J.parseCount("12 B görüntüleme"))
        assertEquals(1_200_000_000L, J.parseCount("1,2 B views"))
        // Vietnamese, Indonesian
        assertEquals(1_200_000L, J.parseCount("1,2 Tr lượt xem"))
        assertEquals(1_200_000L, J.parseCount("1,2 jt x ditonton"))
        assertEquals(1_200_000_000L, J.parseCount("1,2 M x ditonton"))
        // CJK: 万/萬 are ten thousand, 亿/億 a hundred million
        assertEquals(12_000L, J.parseCount("1.2万回視聴"))
        assertEquals(12_000L, J.parseCount("1.2万次观看"))
        assertEquals(120_000_000L, J.parseCount("1.2億回視聴"))
        assertEquals(12_000L, J.parseCount("1.2萬次觀看"))
        // Arabic, with Arabic-Indic digits and the Arabic decimal mark
        assertEquals(1_200_000L, J.parseCount("١٫٢ مليون مشاهدة"))
        assertEquals(12_000L, J.parseCount("12 ألف مشاهدة"))
    }

    @Test fun relativeTimesInOtherLanguages() {
        val now = 1_800_000_000_000L
        assertEquals(now - 5 * 86_400_000L, J.parseRelativeTime("5 дней назад", now))
        assertEquals(now - 2 * 3_600_000L, J.parseRelativeTime("2 часа назад", now))
        assertEquals(now - 3 * 30 * 86_400_000L, J.parseRelativeTime("3 месяца назад", now))
        assertEquals(now - 365 * 86_400_000L, J.parseRelativeTime("1 год назад", now))
        assertEquals(now - 2 * 7 * 86_400_000L, J.parseRelativeTime("2 тижні тому", now))
        assertEquals(now - 3 * 86_400_000L, J.parseRelativeTime("il y a 3 jours", now))
        assertEquals(now - 3 * 86_400_000L, J.parseRelativeTime("vor 3 Tagen", now))
        assertEquals(now - 3 * 86_400_000L, J.parseRelativeTime("hace 3 días", now))
        assertEquals(now - 2 * 30 * 86_400_000L, J.parseRelativeTime("2 ay önce", now))
        assertEquals(now - 3 * 60_000L, J.parseRelativeTime("3 phút trước", now))
        assertEquals(now - 3 * 86_400_000L, J.parseRelativeTime("3天前", now))
        assertEquals(now - 2 * 7 * 86_400_000L, J.parseRelativeTime("Streamed 2 weeks ago", now))
        assertEquals(now - 5 * 60_000L, J.parseRelativeTime("5m", now))
        assertEquals(now - 17 * 365 * 86_400_000L, J.parseRelativeTime("17y ago", now))
    }

    @Test fun countsAreNotTimes() {
        val now = 1_800_000_000_000L
        assertNull(J.parseRelativeTime("1,2 млн просмотров", now))
        assertNull(J.parseRelativeTime("3 M de vues", now))
        assertNull(J.parseRelativeTime("1.2M views", now))
        assertNull(J.parseRelativeTime("21 M", now))
        assertNull(J.parseRelativeTime("No views", now))
        assertNull(J.parseRelativeTime("1,2 mil. zhlédnutí", now))
        assertNull(J.parseRelativeTime("12 millió megtekintés", now))
        assertNull(J.parseRelativeTime("1,2 milj. katselukertaa", now))
    }

    @Test fun milIsThousandInSpanishButDottedMillionInCzech() {
        // es/pt: bare "mil" is a thousand
        assertEquals(1_200L, J.parseCount("1,2 mil vistas"))
        assertEquals(1_200L, J.parseCount("1,2 mil visualizações"))
        // cs/sk/ro: "mil." with a dot is the abbreviated million
        assertEquals(1_200_000L, J.parseCount("1,2 mil. zhlédnutí"))
        assertEquals(1_200_000L, J.parseCount("1,2 mil. zhliadnutí"))
        assertEquals(1_200_000L, J.parseCount("1,2 mil. vizualizări"))
        assertEquals(1_200_000_000L, J.parseCount("1,2 mld. vizualizări"))
        assertEquals(12_000L, J.parseCount("12 tis. zhlédnutí"))
        // ro full forms and thousands
        assertEquals(1_200_000L, J.parseCount("1,2 milioane de vizualizări"))
        assertEquals(1_200_000_000L, J.parseCount("1,2 miliarde de vizualizări"))
        assertEquals(1_200L, J.parseCount("1,2 mii de vizualizări"))
    }

    @Test fun longMagnitudeFormsBeatTheMilPrefix() {
        // no/fi/hu: "mill."/"milj."/"millió" are millions, not "mil" thousands
        assertEquals(1_200_000L, J.parseCount("1,2 mill. visninger"))
        assertEquals(1_200_000L, J.parseCount("1,2 milj. katselukertaa"))
        assertEquals(1_200_000L, J.parseCount("1,2 millió megtekintés"))
        assertEquals(1_200_000_000L, J.parseCount("1,2 milliárd megtekintés"))
        assertEquals(1_200_000_000L, J.parseCount("1,2 mrd. katselukertaa"))
        // pt: "mi" million, "bi" billion
        assertEquals(1_200_000L, J.parseCount("1,2 mi de visualizações"))
        assertEquals(1_200_000_000L, J.parseCount("1,2 bi de visualizações"))
        // nl miljard, pl tys./mln, sv tn/mn, tr bin
        assertEquals(1_200_000_000L, J.parseCount("1,2 miljard weergaven"))
        assertEquals(1_200L, J.parseCount("1,2 tys. wyświetleń"))
        assertEquals(1_200_000L, J.parseCount("1,2 mln wyświetleń"))
        assertEquals(1_200L, J.parseCount("1,2 tn visningar"))
        assertEquals(1_200_000L, J.parseCount("1,2 mn visningar"))
        assertEquals(1_200L, J.parseCount("1,2 bin görüntüleme"))
    }

    @Test fun yearsAreNotDaysInGermanOrDutch() {
        val now = 1_800_000_000_000L
        assertEquals(now - 3 * 365 * 86_400_000L, J.parseRelativeTime("vor 3 Jahren", now))
        assertEquals(now - 3 * 365 * 86_400_000L, J.parseRelativeTime("vor 3 Jahre", now))
        assertEquals(now - 3 * 365 * 86_400_000L, J.parseRelativeTime("3 jaar geleden", now))
        assertEquals(now - 3 * 365 * 86_400_000L, J.parseRelativeTime("3 jaren geleden", now))
        // days still work in the same languages, and French short "j" stays a day
        assertEquals(now - 3 * 86_400_000L, J.parseRelativeTime("vor 3 Tagen", now))
        assertEquals(now - 3 * 86_400_000L, J.parseRelativeTime("3 dagen geleden", now))
        assertEquals(now - 3 * 86_400_000L, J.parseRelativeTime("il y a 3 j", now))
    }
}
