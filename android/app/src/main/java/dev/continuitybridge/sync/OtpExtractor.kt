package dev.continuitybridge.sync

/**
 * Pure Kotlin strict 2FA OTP extractor with false-positive guards
 * (ignores currencies, dates, phone numbers, years, order totals, and tracking numbers).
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

    // False-positive guard patterns
    private val CURRENCY_BEFORE_PATTERN = Regex("""(?:[$€£₹¥]|usd|inr|eur|gbp|rs\.?|total|paid|amount|balance|spent|charged|debited|credited)\s*$""", RegexOption.IGNORE_CASE)
    private val PHONE_CONTEXT_PATTERN = Regex("""(?:call|dial|tel|phone|helpline|support|toll[- ]?free)\s*(?:at|:)?\s*\+?$""", RegexOption.IGNORE_CASE)
    private val DATE_CONTEXT_PATTERN = Regex("""\b(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\s+$""", RegexOption.IGNORE_CASE)
    private val ORDER_CONTEXT_PATTERN = Regex("""\b(?:order|invoice|ticket|ref(?:erence)?|txn|transaction|account|card\s+ending(?:\s+in)?|ending\s+in|a/c)\s*(?:#|:|no\.?|number)?\s*(?:xx+|\*+)?$""", RegexOption.IGNORE_CASE)

    fun extract(text: String): String? {
        if (text.isBlank()) return null
        val normalized = text.replace('\u00A0', ' ').trim()

        if (!OTP_KEYWORD_PATTERN.containsMatchIn(normalized)) {
            return null
        }

        KEYWORD_BEFORE_CODE.find(normalized)?.let { match ->
            val candidate = normalizeDigits(match.groupValues[1])
            if (!isBlockedContext(normalized, match.range.first, candidate)) {
                return candidate
            }
        }

        CODE_BEFORE_KEYWORD.find(normalized)?.let { match ->
            val candidate = normalizeDigits(match.groupValues[1])
            if (!isBlockedContext(normalized, match.range.first, candidate)) {
                return candidate
            }
        }

        for (match in STANDALONE_DIGITS.findAll(normalized)) {
            val candidate = normalizeDigits(match.groupValues[1])
            if (isLikelyYear(candidate, normalized, match.range.first)) continue
            if (isBlockedContext(normalized, match.range.first, candidate)) continue
            if (looksLikePhoneNumber(normalized, match.range)) continue
            return candidate
        }

        return null
    }

    private fun normalizeDigits(raw: String): String =
        raw.filter { it.isDigit() }

    private fun isBlockedContext(text: String, matchStart: Int, digits: String): Boolean {
        if (digits.length !in 4..8) return true
        val prefix = text.substring(maxOf(0, matchStart - 28), matchStart)
        if (CURRENCY_BEFORE_PATTERN.containsMatchIn(prefix)) return true
        if (PHONE_CONTEXT_PATTERN.containsMatchIn(prefix)) return true
        if (DATE_CONTEXT_PATTERN.containsMatchIn(prefix)) return true
        if (ORDER_CONTEXT_PATTERN.containsMatchIn(prefix)) return true
        // Reject trailing currency / decimal
        val matchEnd = (matchStart + digits.length).coerceAtMost(text.length)
        val suffix = text.substring(matchEnd, minOf(text.length, matchEnd + 6))
        if (suffix.startsWith(".00") || Regex("""^\s*(?:usd|inr|eur|gbp)\b""", RegexOption.IGNORE_CASE).containsMatchIn(suffix)) {
            return true
        }
        return false
    }

    private fun isLikelyYear(digits: String, text: String, matchStart: Int): Boolean {
        if (digits.length != 4) return false
        val num = digits.toIntOrNull() ?: return false
        if (num !in 1990..2035) return false
        // Allow 4-digit year ONLY if it immediately follows "code:" or "pin:"
        val prefix = text.substring(maxOf(0, matchStart - 12), matchStart).lowercase()
        return !(prefix.contains("code") || prefix.contains("otp") || prefix.contains("pin"))
    }

    private fun looksLikePhoneNumber(text: String, range: IntRange): Boolean {
        val prevChar = text.getOrNull(range.first - 1)
        if (prevChar == '+') return true
        val digits = text.substring(range)
        // 10+ digit spans won't match STANDALONE_DIGITS, check for hyphenated phone tail like 555-0199
        val before = text.substring(maxOf(0, range.first - 5), range.first)
        if (Regex("""\d{3}[-\s]$""").containsMatchIn(before) && digits.length == 4) return true
        val after = text.substring(range.last + 1, minOf(text.length, range.last + 6))
        if (Regex("""^[-\s]\d{4}\b""").containsMatchIn(after) && digits.length == 3) return true
        return false
    }
}
