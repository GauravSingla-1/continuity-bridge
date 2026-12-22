package dev.continuitybridge

import dev.continuitybridge.sync.OtpExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtpExtractorTest {

    @Test
    fun extractsStandardOtpFormats() {
        assertEquals("482910", OtpExtractor.extract("Your verification code is 482910."))
        assertEquals("849201", OtpExtractor.extract("G-849201 is your Google verification code."))
        assertEquals("123456", OtpExtractor.extract("OTP: 123-456 for login. Do not share."))
        assertEquals("9941", OtpExtractor.extract("Your bank login PIN is 9941"))
        assertEquals("73829104", OtpExtractor.extract("Your 2FA authentication code: 73829104"))
        assertEquals("552198", OtpExtractor.extract("Use 552 198 as your one-time password"))
        assertEquals("604321", OtpExtractor.extract("GitHub security code: 604321"))
        assertEquals("314159", OtpExtractor.extract("Your confirmation code #314159 expires in 5 min"))
    }

    @Test
    fun rejectsNonOtpNotificationsAndFalsePositives() {
        assertNull(OtpExtractor.extract("Mom: Are we still meeting at 7?"))
        assertNull(OtpExtractor.extract("You paid \$1299.00 at Apple Store."))
        assertNull(OtpExtractor.extract("INR 4500 debited from A/C XX1234."))
        assertNull(OtpExtractor.extract("Your order #482910 has shipped!"))
        assertNull(OtpExtractor.extract("Call support at +1 555-0199 for verification."))
        assertNull(OtpExtractor.extract("Invoice 981234 due on Dec 31, 2026."))
        assertNull(OtpExtractor.extract("Security alert: login from Chrome on macOS in 2026."))
        assertNull(OtpExtractor.extract("Verification successful! Enjoy your account."))
        assertNull(OtpExtractor.extract("Your balance is Rs. 25000 after deposit."))
    }

    @Test
    fun handlesCurrencyAlongsideRealOtp() {
        assertEquals(
            "773412",
            OtpExtractor.extract("OTP is 773412 for transaction of INR 2499.00 at Amazon.")
        )
        assertEquals(
            "9182",
            OtpExtractor.extract("Use code 9182 to approve \$49.99 charge.")
        )
    }

    @Test
    fun ignoresEmptyAndWhitespace() {
        assertNull(OtpExtractor.extract(""))
        assertNull(OtpExtractor.extract("   \n\t  "))
    }
}
