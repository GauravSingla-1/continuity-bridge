package dev.continuitybridge.sync

/**
 * Pure Kotlin strict 2FA OTP extractor with false-positive guards
 * (ignores currencies, dates, phone numbers, years, postal/PIN/ZIP codes,
 * promo/error/status codes, order confirmations, PR/issue numbers, and masked cards).
 */
object OtpExtractor {

    private val OTP_KEYWORD_PATTERN = Regex(
        pattern = """\b(otp|code|verification|verify|passcode|pin|login|sign[- ]?in|2fa|two[- ]factor|one[- ]time|auth(?:entication)?|security\s+code|confirmation)\b""",
        option = RegexOption.IGNORE_CASE
    )

    // Matches explicit keyword-led codes: "code is 482910", "OTP: 123-456", "G-849201"
    private val KEYWORD_BEFORE_CODE = Regex(
        pattern = """\b(?:otp|code|verification(?:\s+code)?|passcode|pin|login(?:\s+code)?|security\s+code|confirmation(?:\s+code)?|one[- ]time(?:\s+password|\s+code)?)\s*(?:is|:|=|-|#)?\s*(?:G-)?(\d{3}[\s-]\d{3}|\d{4,8})\b""",
        option = RegexOption.IGNORE_CASE
    )

    // Matches Google/Apple-style prefix: "G-849201 is your Google verification code" or "Use 552 198 as your one-time password"
    private val CODE_BEFORE_KEYWORD = Regex(
        pattern = """\b(?:G-)?(\d{3}[\s-]\d{3}|\d{4,8})\s+(?:is|as)\s+(?:your|the)\s+(?:[a-zA-Z0-9]+\s+){0,2}(?:otp|code|verification|passcode|pin|login|one[- ]time|security|2fa|auth)""",
        option = RegexOption.IGNORE_CASE
    )

    // Fallback standalone 4-8 digit candidate (used only when keyword appears elsewhere in message)
    private val STANDALONE_DIGITS = Regex("""(?<![+\d$€£₹¥.,/-])\b(\d{4,8})\b(?![\d.,/%-])""")

    // False-positive guard patterns evaluated strictly against the digit group's exact range
    private val CURRENCY_BEFORE_PATTERN = Regex(
        """(?:[$€£₹¥]|usd|inr|eur|gbp|rs\.?|total|paid|amount|balance|spent|charged|debited|credited)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val PHONE_CONTEXT_PATTERN = Regex(
        """(?:call|dial|tel|phone|helpline|support|toll[- ]?free)\s*(?:at|:)?\s*\+?$""",
        RegexOption.IGNORE_CASE
    )
    private val DATE_CONTEXT_PATTERN = Regex(
        """\b(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\s+$""",
        RegexOption.IGNORE_CASE
    )
    private val ORDER_CONTEXT_PATTERN = Regex(
        """\b(?:order|booking|flight|shipment|delivery|invoice|ticket|ref(?:erence)?|txn|transaction|account|card(?:\s+ending(?:\s+in)?)?|ending(?:\s+in)?|a/c(?:\s+ending(?:\s+in)?)?)\s*(?:confirmation\s*)?(?:#|:|no\.?|number)?\s*(?:xx+|\*+)?$""",
        RegexOption.IGNORE_CASE
    )
    private val NON_OTP_CODE_LABEL_PATTERN = Regex(
        """\b(?:pin\s*code|pincode|zip\s*code|postal\s*code|area\s*code|country\s*code|promo\s*code|coupon\s*code|discount\s*code|referral\s*code|voucher\s*code|invite\s*code|gift\s*code|error\s*code|status\s*code|http\s*code|exit\s*code|reason\s*code|response\s*code|tracking\s*(?:code|number))\s*(?:is|:|=|-|#)?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val PR_OR_ISSUE_PATTERN = Regex(
        """\b(?:pr|pull\s+request|issue|bug|commit|ticket|build|release)\s*#\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val MASKED_CARD_PREFIX_PATTERN = Regex(
        """(?:\*{2,}|[xX]{2,})\s*$"""
    )

    fun extract(text: String): String? {
        if (text.isBlank()) return null
        val normalized = text.replace('\u00A0', ' ').trim()

        if (!OTP_KEYWORD_PATTERN.containsMatchIn(normalized)) {
            return null
        }

        for (match in KEYWORD_BEFORE_CODE.findAll(normalized)) {
            val digitGroup = match.groups[1] ?: continue
            val candidate = normalizeDigits(digitGroup.value)
            if (!isBlockedContext(normalized, digitGroup.range, candidate)) {
                return candidate
            }
        }

        for (match in CODE_BEFORE_KEYWORD.findAll(normalized)) {
            val digitGroup = match.groups[1] ?: continue
            val candidate = normalizeDigits(digitGroup.value)
            if (!isBlockedContext(normalized, digitGroup.range, candidate)) {
                return candidate
            }
        }

        for (match in STANDALONE_DIGITS.findAll(normalized)) {
            val digitGroup = match.groups[1] ?: continue
            val candidate = normalizeDigits(digitGroup.value)
            if (isLikelyYear(candidate, normalized, digitGroup.range.first)) continue
            if (isBlockedContext(normalized, digitGroup.range, candidate)) continue
            if (looksLikePhoneNumber(normalized, digitGroup.range)) continue
            return candidate
        }

        return null
    }

    private fun normalizeDigits(raw: String): String =
        raw.filter { it.isDigit() }

    private fun isBlockedContext(text: String, digitRange: IntRange, digits: String): Boolean {
        if (digits.length !in 4..8) return true
        val digitStart = digitRange.first
        val digitEndExclusive = (digitRange.last + 1).coerceAtMost(text.length)

        val prefix = text.substring(maxOf(0, digitStart - 36), digitStart)
        if (CURRENCY_BEFORE_PATTERN.containsMatchIn(prefix)) return true
        if (PHONE_CONTEXT_PATTERN.containsMatchIn(prefix)) return true
        if (DATE_CONTEXT_PATTERN.containsMatchIn(prefix)) return true
        if (ORDER_CONTEXT_PATTERN.containsMatchIn(prefix)) return true
        if (NON_OTP_CODE_LABEL_PATTERN.containsMatchIn(prefix)) return true
        if (PR_OR_ISSUE_PATTERN.containsMatchIn(prefix)) return true
        if (MASKED_CARD_PREFIX_PATTERN.containsMatchIn(prefix)) return true

        val suffix = text.substring(digitEndExclusive, minOf(text.length, digitEndExclusive + 8))
        if (suffix.startsWith(".00") || Regex("""^\s*(?:usd|inr|eur|gbp)\b""", RegexOption.IGNORE_CASE).containsMatchIn(suffix)) {
            return true
        }
        return false
    }

    private fun isLikelyYear(digits: String, text: String, digitStart: Int): Boolean {
        if (digits.length != 4) return false
        val num = digits.toIntOrNull() ?: return false
        if (num !in 1990..2035) return false
        val prefix = text.substring(maxOf(0, digitStart - 16), digitStart).lowercase()
        val hasExplicitOtpLabel = Regex("""\b(?:otp|pin|verification\s+code|login\s+code|security\s+code)\s*(?:is|:|=|-|#)?\s*$""")
            .containsMatchIn(prefix)
        return !hasExplicitOtpLabel
    }

    private fun looksLikePhoneNumber(text: String, range: IntRange): Boolean {
        val prevChar = text.getOrNull(range.first - 1)
        if (prevChar == '+') return true
        val digits = text.substring(range)
        val before = text.substring(maxOf(0, range.first - 5), range.first)
        if (Regex("""\d{3}[-\s]$""").containsMatchIn(before) && digits.length == 4) return true
        val after = text.substring(range.last + 1, minOf(text.length, range.last + 6))
        if (Regex("""^[-\s]\d{4}\b""").containsMatchIn(after) && digits.length == 3) return true
        return false
    }
}
