package dev.shaaban.relay

import dev.shaaban.relay.otp.OtpDetector
import dev.shaaban.relay.otp.OtpPhrase
import dev.shaaban.relay.otp.OtpRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OtpDetectorTest {
    private val detector = OtpDetector()

    @Test fun extractsCodesBeforeAndAfterPhrasesAndKeepsZeroes() {
        listOf(
            "Your verification code is 012345. Do not share it." to "012345",
            "876543 is your OTP." to "876543",
            "Security code: A1B2C3" to "A1B2C3",
            "Your OTP is 123-456" to "123456",
            "Your code: 12 34 56" to "123456",
            "Your OTP is 1 2 3 4 5 6" to "123456",
            "G-012345 is your Google verification code" to "012345",
            "Your login code is AB12-CD34" to "AB12CD34",
        ).forEach { (message, code) -> assertEquals(code, detector.detect(message).code, message) }
    }

    @Test fun understandsArabicAndPersianDigitsAndBidiMarks() {
        assertEquals("012345", detector.detect("رمز التحقق الخاص بك هو \u200f٠١٢٣٤٥\u200e").code)
        assertEquals("987654", detector.detect("كود الدخول: ۹۸۷۶۵۴").code)
    }

    @Test fun usesTitleContextWithoutExtractingSenderNumbers() {
        assertEquals("123456", detector.detect("123456", "Verification code").code)
        assertEquals("654321", detector.detect("OTP: 654321", "Contact code 123456").code)
        assertNull(detector.detect("An ordinary message", "Verification code 123456").code)
    }

    @Test fun avoidsOrdinaryNumbersDatesAmountsIdentifiersAndPromotionCodes() {
        listOf(
            "Your order number is 123456", "Your discount code is 123456",
            "Barcode 123456", "Your code is USD 123456", "Your code is 123456 EGP",
            "OTP details: call +12345678", "Verification code info: https://example.com/123456",
            "Code will expire on 2026-10-25", "Your code is account ending 123456",
            "Your code is 1234567890123456", "Your code is 1234-5678-9012-3456",
            "Your code is 12/123456", "Your code is 12:123456",
        ).forEach { assertNull(detector.detect(it).code, it) }
    }

    @Test fun ignoresNearbyCardSuffixesAndUsesActualCode() {
        assertEquals("654321", detector.detect("Your verification code is 654321. Card ending 9876.").code)
        assertEquals("123456", detector.detect("Amount EGP 1200. Your OTP is 123456.").code)
    }

    @Test fun closeCompetingCodesTakeTheBestScoringOne() {
        val result = detector.detect("Your OTP codes: 123456 or 654321")
        assertEquals("123456", result.code)
        assertEquals(listOf("123456", "654321"), result.candidates.map { it.code })
    }

    @Test fun configurableRulesAndLengthsAreApplied() {
        assertNull(OtpDetector(OtpRules(alphanumeric = false)).detect("OTP: A1B2C3").code)
        assertNull(OtpDetector(OtpRules(minLength = 6)).detect("OTP: 1234").code)
        assertNull(OtpDetector(OtpRules(sensitive = emptyList())).detect("OTP: 123456").code)
        val custom = OtpDetector(OtpRules(sensitive = listOf(OtpPhrase("access token")), cleanup = listOf(OtpPhrase("IGNOREME"))))
        assertEquals("123456", custom.detect("Your access token is IGNOREME 123456").code)
        val regex = OtpDetector(OtpRules(sensitive = listOf(OtpPhrase("verify|access", true))))
        assertEquals("123456", regex.detect("Access: 123456").code)
    }

    @Test fun userRegexesAreValidatedAndInputIsBounded() {
        assertTrue(OtpDetector.validate(OtpPhrase("(a+)+", true)) != null)
        assertTrue(OtpDetector.validate(OtpPhrase("a?a?a?", true)) != null)
        assertTrue(OtpDetector.validate(OtpPhrase("a{100000}", true)) != null)
        assertTrue(OtpDetector.validate(OtpPhrase("[", true)) != null)
        assertTrue(OtpDetector.validate(OtpPhrase("", false)) != null)
        assertNull(OtpDetector.validate(OtpPhrase("verif[a-z]{0,12}|OTP", true)))
        assertNull(detector.detect("x".repeat(4096) + " OTP:123456").code)
    }
}
