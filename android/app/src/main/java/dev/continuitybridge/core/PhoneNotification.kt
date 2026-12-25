package dev.continuitybridge.core

import dev.continuitybridge.core.TlvCodec.getString
import java.nio.charset.StandardCharsets

/**
 * Filter tabs synchronized with macOS `PhoneNotification.swift`.
 */
enum class NotificationFilter(val label: String) {
    ALL("All"),
    MESSAGES("Messages"),
    OTP("2FA")
}

/**
 * Visual classification for mirrored phone notifications (Messages=Mint, OTP=Amber, General=Rose).
 */
enum class PhoneNotificationKind {
    MESSAGE,
    OTP,
    GENERAL
}

/**
 * Wire-compatible mirrored Android phone notification model synchronized 1:1 with Swift `PhoneNotification.swift`.
 */
data class PhoneNotification(
    val id: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val subText: String? = null,
    val category: String? = null,
    val timestampMs: Long,
    val isMessage: Boolean = false,
    val isOtp: Boolean = false,
    val otpCode: String? = null,
    val canDismiss: Boolean = true
) {
    val key: String get() = id

    val kind: PhoneNotificationKind
        get() = when {
            isOtp -> PhoneNotificationKind.OTP
            isMessage -> PhoneNotificationKind.MESSAGE
            else -> PhoneNotificationKind.GENERAL
        }

    val formattedOtpCode: String?
        get() {
            val code = otpCode?.takeIf { it.isNotEmpty() } ?: return null
            return if (code.length == 6 && code.all { it.isDigit() }) {
                "${code.substring(0, 3)} ${code.substring(3)}"
            } else {
                code
            }
        }

    val copyableText: String
        get() = when {
            !otpCode.isNullOrEmpty() -> otpCode
            text.isNotEmpty() -> text
            else -> title
        }

    val contentFingerprint: String
        get() = "$id|$title|$text|${subText.orEmpty()}|${otpCode.orEmpty()}|$timestampMs"
}

/**
 * Pure, deterministic notification eligibility filter, sanitizer, classifier, deduplicator, and sorter.
 * Zero Android framework dependencies — runs identically in JVM unit tests and on Android devices.
 */
object PhoneNotificationProcessor {
    const val DEFAULT_MAX_ITEMS = 200
    const val MAX_ID_LENGTH = 256
    const val MAX_PACKAGE_LENGTH = 128
    const val MAX_APP_NAME_LENGTH = 60
    const val MAX_TITLE_LENGTH = 140
    const val MAX_TEXT_LENGTH = 480
    const val MAX_SUBTEXT_LENGTH = 120
    const val MAX_CATEGORY_LENGTH = 48
    const val MAX_OTP_LENGTH = 16

    // Canonical Android Notification flag bitmasks (avoids android.app.Notification dependency in pure JVM tests)
    const val FLAG_ONGOING_EVENT = 0x00000002
    const val FLAG_NO_CLEAR = 0x00000020
    const val FLAG_FOREGROUND_SERVICE = 0x00000040
    const val FLAG_LOCAL_ONLY = 0x00000100
    const val FLAG_GROUP_SUMMARY = 0x00000200

    val BLOCKED_PACKAGES: Set<String> = setOf(
        "dev.continuitybridge",
        "dev.continuitybridge.debug",
        "android",
        "com.android.systemui"
    )

    val NOISY_CATEGORIES: Set<String> = setOf(
        "transport",
        "service",
        "progress",
        "sys",
        "status",
        "navigation",
        "stopwatch",
        "workout"
    )

    val MESSAGING_PACKAGES: Set<String> = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.android.mms",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "org.thoughtcrime.securesms",
        "com.slack",
        "com.discord",
        "com.facebook.orca",
        "com.facebook.mlite",
        "com.microsoft.teams",
        "com.google.android.apps.dynamite",
        "jp.naver.line.android",
        "com.viber.voip",
        "com.tencent.mm",
        "com.snapchat.android"
    )

    sealed class UpsertOutcome {
        data class Inserted(val item: PhoneNotification) : UpsertOutcome()
        data class Updated(val item: PhoneNotification) : UpsertOutcome()
        data object Duplicate : UpsertOutcome()
        data object Rejected : UpsertOutcome()
    }

    data class UpsertResult(
        val items: List<PhoneNotification>,
        val outcome: UpsertOutcome
    )

    fun isBlockedPackage(packageName: String, ownPackageName: String = "dev.continuitybridge"): Boolean {
        val normalized = packageName.trim().lowercase()
        if (normalized.isEmpty()) return true
        val own = ownPackageName.trim().lowercase()
        if (normalized == own || normalized.startsWith("dev.continuitybridge")) return true
        return normalized in BLOCKED_PACKAGES
    }

    fun isMessageApp(packageName: String, category: String?): Boolean {
        if (category?.trim()?.lowercase() == "msg") return true
        return packageName.trim().lowercase() in MESSAGING_PACKAGES
    }

    fun shouldMirror(
        packageName: String,
        ownPackageName: String = "dev.continuitybridge",
        flags: Int = 0,
        category: String? = null,
        title: String?,
        text: String?,
        isOngoing: Boolean = false,
        isGroupSummary: Boolean = false,
        hasMediaSession: Boolean = false,
        hasProgress: Boolean = false,
        notificationSyncEnabled: Boolean = true
    ): Boolean {
        if (!notificationSyncEnabled) return false
        if (isBlockedPackage(packageName, ownPackageName)) return false
        if (isGroupSummary || (flags and FLAG_GROUP_SUMMARY) != 0) return false
        if (isOngoing || (flags and FLAG_ONGOING_EVENT) != 0) return false
        if ((flags and FLAG_NO_CLEAR) != 0) return false
        if ((flags and FLAG_FOREGROUND_SERVICE) != 0) return false
        if ((flags and FLAG_LOCAL_ONLY) != 0) return false
        if (hasMediaSession || hasProgress) return false
        val normalizedCat = category?.trim()?.lowercase()
        if (normalizedCat != null && normalizedCat in NOISY_CATEGORIES) return false
        val cleanTitle = sanitizeString(title.orEmpty(), MAX_TITLE_LENGTH)
        val cleanText = sanitizeString(text.orEmpty(), MAX_TEXT_LENGTH)
        return cleanTitle.isNotEmpty() || cleanText.isNotEmpty()
    }

    fun sanitize(
        raw: PhoneNotification,
        ownPackageName: String = "dev.continuitybridge"
    ): PhoneNotification? {
        val cleanId = sanitizeString(raw.id, MAX_ID_LENGTH)
        if (cleanId.isEmpty()) return null

        val cleanPkg = sanitizeString(raw.packageName, MAX_PACKAGE_LENGTH)
        if (isBlockedPackage(cleanPkg, ownPackageName)) return null

        val cleanCategory = raw.category?.let { sanitizeString(it, MAX_CATEGORY_LENGTH) }
            ?.takeIf { it.isNotEmpty() }
        if (cleanCategory?.lowercase() in NOISY_CATEGORIES) return null

        val cleanTitle = sanitizeString(raw.title, MAX_TITLE_LENGTH)
        val cleanText = sanitizeString(raw.text, MAX_TEXT_LENGTH)
        if (cleanTitle.isEmpty() && cleanText.isEmpty()) return null

        val fallbackApp = cleanPkg.substringAfterLast('.').ifEmpty { "App" }
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        val cleanApp = sanitizeString(raw.appName, MAX_APP_NAME_LENGTH).ifEmpty { fallbackApp }
        val cleanSubText = raw.subText?.let { sanitizeString(it, MAX_SUBTEXT_LENGTH) }
            ?.takeIf { it.isNotEmpty() }
        val cleanOtp = raw.otpCode?.let { sanitizeString(it, MAX_OTP_LENGTH) }
            ?.takeIf { it.isNotEmpty() }

        val resolvedIsOtp = raw.isOtp || (cleanOtp != null)
        val resolvedIsMessage = raw.isMessage || isMessageApp(cleanPkg, cleanCategory)

        return PhoneNotification(
            id = cleanId,
            packageName = cleanPkg,
            appName = cleanApp,
            title = cleanTitle,
            text = cleanText,
            subText = cleanSubText,
            category = cleanCategory,
            timestampMs = raw.timestampMs.coerceAtLeast(0L),
            isMessage = resolvedIsMessage,
            isOtp = resolvedIsOtp,
            otpCode = cleanOtp,
            canDismiss = raw.canDismiss
        )
    }

    fun upsert(
        incoming: PhoneNotification,
        list: List<PhoneNotification>,
        maxCount: Int = DEFAULT_MAX_ITEMS
    ): UpsertResult {
        val clean = sanitize(incoming) ?: return UpsertResult(list, UpsertOutcome.Rejected)
        val limit = maxCount.coerceAtLeast(1)
        val idx = list.indexOfFirst { it.id == clean.id }
        if (idx >= 0) {
            val existing = list[idx]
            // Reject stale out-of-order updates (e.g. delayed BLE packet arriving after newer Wi-Fi update).
            if (clean.timestampMs < existing.timestampMs) {
                return UpsertResult(list, UpsertOutcome.Duplicate)
            }
            if (existing.contentFingerprint == clean.contentFingerprint && existing.canDismiss == clean.canDismiss) {
                return UpsertResult(list, UpsertOutcome.Duplicate)
            }
            val next = list.toMutableList()
            next[idx] = clean
            return UpsertResult(sortAndCap(next, limit), UpsertOutcome.Updated(clean))
        }
        val next = ArrayList<PhoneNotification>(list.size + 1)
        next.addAll(list)
        next.add(clean)
        return UpsertResult(sortAndCap(next, limit), UpsertOutcome.Inserted(clean))
    }

    fun reconcileSnapshot(
        snapshot: List<PhoneNotification>,
        excludedIds: Set<String> = emptySet(),
        maxCount: Int = DEFAULT_MAX_ITEMS
    ): List<PhoneNotification> {
        val byId = LinkedHashMap<String, PhoneNotification>()
        for (item in snapshot) {
            val clean = sanitize(item) ?: continue
            if (clean.id in excludedIds) continue
            val existing = byId[clean.id]
            if (existing == null || clean.timestampMs >= existing.timestampMs) {
                byId[clean.id] = clean
            }
        }
        return sortAndCap(byId.values.toList(), maxCount.coerceAtLeast(1))
    }

    fun filter(
        items: List<PhoneNotification>,
        filter: NotificationFilter,
        searchQuery: String = ""
    ): List<PhoneNotification> {
        val query = searchQuery.trim().lowercase()
        return items.filter { item ->
            val matchesTab = when (filter) {
                NotificationFilter.ALL -> true
                NotificationFilter.MESSAGES -> item.isMessage
                NotificationFilter.OTP -> item.isOtp
            }
            if (!matchesTab) return@filter false
            if (query.isEmpty()) return@filter true
            item.appName.lowercase().contains(query) ||
                item.title.lowercase().contains(query) ||
                item.text.lowercase().contains(query) ||
                (item.subText?.lowercase()?.contains(query) == true) ||
                (item.otpCode?.lowercase()?.contains(query) == true)
        }
    }

    fun sortAndCap(items: List<PhoneNotification>, maxCount: Int = DEFAULT_MAX_ITEMS): List<PhoneNotification> {
        val limit = maxCount.coerceAtLeast(1)
        return items.sortedWith(
            compareByDescending<PhoneNotification> { it.timestampMs }.thenBy { it.id }
        ).take(limit)
    }

    fun sanitizeString(raw: String, maxLength: Int): String {
        if (raw.isEmpty() || maxLength <= 0) return ""
        val sb = StringBuilder(minOf(raw.length, maxLength))
        var prevSpace = false
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            val charCount = Character.charCount(cp)
            if (cp == 0x09 || cp == 0x0A || cp == 0x0D || cp == 0x20 || cp == 0x00A0) {
                if (!prevSpace) {
                    sb.append(' ')
                    prevSpace = true
                }
            } else if (cp < 0x20 || cp == 0x7F || (cp in 0x80..0x9F) || isUnsafeBidiOrFormatCodePoint(cp)) {
                // Drop ASCII/C1 control characters and BiDi overrides/isolates safely
            } else {
                sb.appendCodePoint(cp)
                prevSpace = false
            }
            i += charCount
        }
        val trimmed = sb.toString().trim()
        if (trimmed.length <= maxLength) return trimmed
        // Cut safely without splitting UTF-16 surrogate pairs (e.g. emojis)
        var end = maxLength
        if (end > 0 && Character.isHighSurrogate(trimmed[end - 1])) {
            end--
        }
        return trimmed.substring(0, end).trimEnd()
    }

    /** Truncates a string cleanly on Unicode code-point boundaries so encoded UTF-8 byte length <= [maxUtf8Bytes]. */
    fun truncateUtf8(text: String, maxUtf8Bytes: Int): String {
        if (maxUtf8Bytes <= 0 || text.isEmpty()) return ""
        if (text.toByteArray(StandardCharsets.UTF_8).size <= maxUtf8Bytes) return text
        val sb = StringBuilder(minOf(text.length, maxUtf8Bytes))
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val utf8Len = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (bytes + utf8Len > maxUtf8Bytes) break
            sb.appendCodePoint(cp)
            bytes += utf8Len
            i += charCount
        }
        return sb.toString().trimEnd()
    }

    private fun isUnsafeBidiOrFormatCodePoint(cp: Int): Boolean =
        cp == 0xFEFF ||
            cp == 0x061C ||
            cp == 0x200E ||
            cp == 0x200F ||
            (cp in 0x202A..0x202E) ||
            (cp in 0x2066..0x2069)
}

/**
 * Pure-Kotlin RFC-8259 UTF-8 JSON codec for `CMD_NOTIFICATION_POSTED`, `CMD_NOTIFICATION_REMOVED`,
 * `CMD_NOTIFICATION_DISMISS`, and `CMD_NOTIFICATION_SNAPSHOT`.
 * Avoids Android's stub `org.json` in local JVM unit tests while staying 100% wire-compatible with Swift `JSONEncoder`/`JSONDecoder`.
 */
object PhoneNotificationCodec {
    /** Strictly below BLE MTU-23 limit (255 chunks × 14 bytes = 3,570 bytes). */
    const val BLE_SAFE_PAYLOAD_MAX_BYTES = 3_400
    const val BLE_SAFE_SNAPSHOT_MAX_BYTES = 3_400
    const val WIFI_SNAPSHOT_MAX_BYTES = 48_000

    fun encodePosted(
        notification: PhoneNotification,
        maxBytes: Int = BLE_SAFE_PAYLOAD_MAX_BYTES
    ): ByteArray? {
        var clean = PhoneNotificationProcessor.sanitize(notification) ?: return null
        val direct = encodeNotificationJson(clean).toByteArray(StandardCharsets.UTF_8)
        if (direct.size <= maxBytes) return direct

        val budgets = intArrayOf(maxOf(256, maxBytes / 2), 600, 280, 120, 48)
        for (textByteCap in budgets) {
            clean = clean.copy(
                appName = PhoneNotificationProcessor.truncateUtf8(clean.appName, 80),
                title = PhoneNotificationProcessor.truncateUtf8(clean.title, 180),
                text = PhoneNotificationProcessor.truncateUtf8(clean.text, textByteCap),
                subText = clean.subText?.let { PhoneNotificationProcessor.truncateUtf8(it, 120) }
            )
            val encoded = encodeNotificationJson(clean).toByteArray(StandardCharsets.UTF_8)
            if (encoded.size <= maxBytes) return encoded
        }
        return null
    }

    fun decodePosted(bytes: ByteArray): PhoneNotification? {
        if (bytes.isEmpty()) return null
        val text = bytes.toString(StandardCharsets.UTF_8)
        val obj = runCatching { MiniJsonParser(text).parseValue() as? Map<*, *> }.getOrNull() ?: return null
        return notificationFromMap(obj)?.let { PhoneNotificationProcessor.sanitize(it) }
    }

    fun encodeKey(id: String): ByteArray {
        val clean = PhoneNotificationProcessor.sanitizeString(id, PhoneNotificationProcessor.MAX_ID_LENGTH)
        val sb = StringBuilder(clean.length + 12)
        sb.append("{\"id\":")
        appendJsonString(sb, clean)
        sb.append('}')
        return sb.toString().toByteArray(StandardCharsets.UTF_8)
    }

    /**
     * Defensively decodes JSON `{"id":"..."}`, `{"key":"..."}`, TLV `NOTIFICATION_ID`, or raw UTF-8 key bytes.
     */
    fun decodeKey(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        val text = bytes.toString(StandardCharsets.UTF_8).trim()
        if (text.startsWith("{")) {
            val obj = runCatching { MiniJsonParser(text).parseValue() as? Map<*, *> }.getOrNull()
            val candidate = (obj?.get("id") as? String) ?: (obj?.get("key") as? String)
            if (!candidate.isNullOrBlank()) {
                return PhoneNotificationProcessor.sanitizeString(candidate, PhoneNotificationProcessor.MAX_ID_LENGTH)
                    .takeIf { it.isNotEmpty() }
            }
        }
        val fromTlv = runCatching { TlvCodec.decode(bytes).getString(ProtocolConstants.TlvTag.NOTIFICATION_ID) }.getOrNull()
        if (!fromTlv.isNullOrBlank()) {
            return PhoneNotificationProcessor.sanitizeString(fromTlv, PhoneNotificationProcessor.MAX_ID_LENGTH)
                .takeIf { it.isNotEmpty() }
        }
        if (text.isNotEmpty() && !text.startsWith("{") && !text.startsWith("[")) {
            return PhoneNotificationProcessor.sanitizeString(text, PhoneNotificationProcessor.MAX_ID_LENGTH)
                .takeIf { it.isNotEmpty() }
        }
        return null
    }

    /**
     * Packs newest valid notifications into a UTF-8 JSON array strictly bounded by [maxBytes]
     * (shrinking multi-byte Unicode outliers via [encodePosted] so BLE snapshots never return empty when valid items exist).
     */
    fun encodeSnapshot(
        notifications: List<PhoneNotification>,
        maxBytes: Int = WIFI_SNAPSHOT_MAX_BYTES,
        maxItems: Int = 50
    ): ByteArray {
        val cleanList = PhoneNotificationProcessor.reconcileSnapshot(notifications, maxCount = maxItems)
        if (maxBytes < 2) return "[]".toByteArray(StandardCharsets.UTF_8)
        val out = java.io.ByteArrayOutputStream()
        out.write('['.code)
        var count = 0
        for (item in cleanList) {
            val overhead = (if (count > 0) 1 else 0) + 1 // optional comma + closing ']'
            val remaining = maxBytes - out.size() - overhead
            if (remaining < 64) break
            val perItemBudget = minOf(remaining, BLE_SAFE_PAYLOAD_MAX_BYTES)
            val itemBytes = encodePosted(item, maxBytes = perItemBudget) ?: continue
            if (out.size() + overhead + itemBytes.size > maxBytes) continue
            if (count > 0) out.write(','.code)
            out.write(itemBytes)
            count++
        }
        out.write(']'.code)
        return out.toByteArray()
    }

    fun decodeSnapshot(bytes: ByteArray): List<PhoneNotification> {
        if (bytes.isEmpty()) return emptyList()
        val text = bytes.toString(StandardCharsets.UTF_8)
        val arr = runCatching { MiniJsonParser(text).parseValue() as? List<*> }.getOrNull() ?: return emptyList()
        val parsed = arr.mapNotNull { entry ->
            (entry as? Map<*, *>)?.let(::notificationFromMap)
        }
        return PhoneNotificationProcessor.reconcileSnapshot(parsed)
    }

    private fun notificationFromMap(map: Map<*, *>): PhoneNotification? {
        val id = (map["id"] as? String) ?: (map["key"] as? String) ?: return null
        val pkg = (map["packageName"] as? String).orEmpty()
        val app = (map["appName"] as? String).orEmpty()
        val title = (map["title"] as? String).orEmpty()
        val text = (map["text"] as? String).orEmpty()
        val subText = map["subText"] as? String
        val category = map["category"] as? String
        val ts = (map["timestampMs"] as? Number)?.toLong() ?: 0L
        val isMessage = (map["isMessage"] as? Boolean) ?: false
        val isOtp = (map["isOtp"] as? Boolean) ?: false
        val otpCode = map["otpCode"] as? String
        val canDismiss = (map["canDismiss"] as? Boolean) ?: true
        return PhoneNotification(
            id = id,
            packageName = pkg,
            appName = app,
            title = title,
            text = text,
            subText = subText,
            category = category,
            timestampMs = ts,
            isMessage = isMessage,
            isOtp = isOtp,
            otpCode = otpCode,
            canDismiss = canDismiss
        )
    }

    private fun encodeNotificationJson(n: PhoneNotification): String {
        val sb = StringBuilder(256)
        sb.append('{')
        appendField(sb, "id", n.id, first = true)
        appendField(sb, "packageName", n.packageName)
        appendField(sb, "appName", n.appName)
        appendField(sb, "title", n.title)
        appendField(sb, "text", n.text)
        if (n.subText != null) appendField(sb, "subText", n.subText)
        if (n.category != null) appendField(sb, "category", n.category)
        sb.append(",\"timestampMs\":").append(n.timestampMs)
        sb.append(",\"isMessage\":").append(n.isMessage)
        sb.append(",\"isOtp\":").append(n.isOtp)
        if (n.otpCode != null) appendField(sb, "otpCode", n.otpCode)
        sb.append(",\"canDismiss\":").append(n.canDismiss)
        sb.append('}')
        return sb.toString()
    }

    private fun appendField(sb: StringBuilder, key: String, value: String, first: Boolean = false) {
        if (!first) sb.append(',')
        appendJsonString(sb, key)
        sb.append(':')
        appendJsonString(sb, value)
    }

    private fun appendJsonString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u%04x".format(ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    /** Minimal strict RFC-8259 JSON parser (handles objects, arrays, strings + UTF-16 escapes, numbers, booleans, null). */
    private class MiniJsonParser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected EOF")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> expectLiteral("true", true)
                'f' -> expectLiteral("false", false)
                'n' -> expectLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '${src[pos]}' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWs()
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated object")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
            throw IllegalArgumentException("Unterminated object")
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                list.add(parseValue())
                skipWs()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated array")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
            throw IllegalArgumentException("Unterminated array")
        }

        private fun parseString(): String {
            if (pos >= src.length || src[pos] != '"') throw IllegalArgumentException("Expected '\"' at $pos")
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Short unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun <T> expectLiteral(literal: String, value: T): T {
            if (!src.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected '$literal' at $pos")
            }
            pos += literal.length
            return value
        }

        private fun skipWs() {
            while (pos < src.length && (src[pos] == ' ' || src[pos] == '\n' || src[pos] == '\r' || src[pos] == '\t')) {
                pos++
            }
        }
    }
}
