package com.inspira.app.recovery

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrProofreaderTest {
    @Test fun uncertainMassAndCurrencyAreMarkedWithoutRewritingDigitsOrUnits() {
        val raw = "Мука 500р\nСоль 5 p\nВода 220 мл\nРис 100 г\n500 рублей"
        assertEquals(listOf("500р", "5 p"), ambiguousOcrUnits(raw))
    }
    private val proofreader = OcrProofreader(setOf("буквы"), setOf("letters"))

    @Test fun revisesRussianSpellingConcordAndPunctuation() {
        assertEquals(
            "Я думаю, что он учится правильно писать буквы.",
            proofreader.revise("я думаю что он учиться правильно писать букыв"),
        )
        assertEquals("В течение дня нужно учиться.", proofreader.revise("в течении дня нужно учится"))
    }

    @Test fun revisesEnglishSpellingAndAgreement() {
        assertEquals(
            "I think they are learning the new letters.",
            proofreader.revise("i think they is learning teh new letetrs"),
        )
    }

    @Test fun keepsStructureAndProtectedText() {
        val input = "# doctitle\n\nhttps://ex.test/teh @teh #teh `teh` teh_value teh.com ABC12\n\n```\nteh   text\n```"
        assertEquals(input, proofreader.revise(input))
        assertEquals("СДЕЛАТЬ THE", proofreader.revise("ЗДЕЛАТЬ TEH"))
    }

    @Test fun correctsOcrCaseWithoutChangingAcronymsNamesAndCode() {
        val scanner = OcrProofreader(setOf("проверка", "текста", "сегодня", "дождь"), setOf("reading", "example"))
        val input = "проВерка теКста. сеГодня Дождь\nreading exAmple PDF iPhone GitHub OAuth ABC12 `printWord` @MyTag"
        assertEquals(
            "Проверка текста. Сегодня дождь\nreading example PDF iPhone GitHub OAuth ABC12 `printWord` @MyTag",
            scanner.revise(input, ProofreadingOptions(grammar = false, punctuation = false, spacing = false, letterCase = true)),
        )
        assertEquals("начало пРимера", scanner.revise("начало пРимера",
            ProofreadingOptions(grammar = false, punctuation = false, spacing = false)))
    }
}
