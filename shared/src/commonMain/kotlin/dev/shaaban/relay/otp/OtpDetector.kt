package dev.shaaban.relay.otp

/** Rules are literal by default. Advanced rules use a bounded subset of regular expressions. */
data class OtpPhrase(val text: String, val regex: Boolean = false)

data class OtpRules(
    /** A code must be near one of these phrases. */
    val sensitive: List<OtpPhrase> = listOf(
        "verification code", "security code", "confirmation code", "login code", "passcode", "one time password",
        "one-time password", "OTP", "2FA", "code", "رمز التحقق", "رمز الدخول", "رمز التأكيد", "كود", "رمز",
    ).map(::OtpPhrase),
    /** Messages containing any of these are skipped entirely. */
    val ignored: List<OtpPhrase> = listOf("discount code", "promo code", "coupon code", "كود خصم", "رمز الخصم").map(::OtpPhrase),
    /** Removed from the text before looking for a code. */
    val cleanup: List<OtpPhrase> = listOf(OtpPhrase("<#>")),
    val minLength: Int = 4,
    val maxLength: Int = 8,
    val alphanumeric: Boolean = true,
) {
    companion object {
        val CODE_LENGTH = 4..12
        const val MAX_PHRASES = 64
        const val MAX_PHRASE_LENGTH = 160
    }
}

data class OtpCandidate(val code: String, val phrase: String, val start: Int, val end: Int, val score: Int)

data class OtpDetection(val text: String, val candidates: List<OtpCandidate>, val explanation: String) {
    /** The best-scoring candidate. */
    val code: String? get() = candidates.firstOrNull()?.code
}

private const val MAX_CONTEXT_LENGTH = 256
private const val MAX_INPUT_LENGTH = 4_096
private const val MAX_MATCHES_PER_PHRASE = 32
private const val MAX_CANDIDATES = 8

/** How many characters around a token are checked for a date, price or label it belongs to. */
private const val CHECKED_BEFORE = 24
private const val CHECKED_AFTER = 20

/** A code further than this many characters from every phrase is not considered. */
private const val MAX_PHRASE_DISTANCE = 64

/** Scoring: closer to a phrase is better, specific phrases beat a bare "code", and most codes have six characters. */
private const val BASE_SCORE = 100
private const val SPECIFIC_PHRASE_BONUS = 25
private const val SIX_CHARACTER_BONUS = 3
private val GENERIC_PHRASES = listOf("code", "رمز", "كود")

/** Limits for user regexes. */
private const val MAX_REPETITION = 64

/** Finds the one-time code in a notification. No I/O. Construct once per configuration, then reuse its compiled patterns. */
class OtpDetector(private val rules: OtpRules = OtpRules()) {
    private val sensitive = rules.sensitive.map { it to compile(it) }
    private val ignored = rules.ignored.map { it to compile(it) }
    private val cleanup = rules.cleanup.map(::compile)

    private class PhraseMatch(val phrase: OtpPhrase, val range: IntRange)

    init {
        require(rules.minLength in OtpRules.CODE_LENGTH && rules.maxLength in rules.minLength..OtpRules.CODE_LENGTH.last) {
            "Code length must be between ${OtpRules.CODE_LENGTH.first} and ${OtpRules.CODE_LENGTH.last}"
        }
        require(listOf(rules.sensitive, rules.ignored, rules.cleanup).all { it.size <= OtpRules.MAX_PHRASES }) {
            "Use at most ${OtpRules.MAX_PHRASES} rules per list"
        }
    }

    /** [context] is the notification title: it can supply the phrase, e.g. "Verification code", but its numbers are never codes. */
    fun detect(input: String, context: String = ""): OtpDetection {
        val prefix = context.take(MAX_CONTEXT_LENGTH).takeIf { it.isNotBlank() }?.let { "$it\n" }.orEmpty()
        val text = normalize(prefix + input.take(MAX_INPUT_LENGTH))

        ignored.firstOrNull { [_, regex] -> regex.containsMatchIn(text) }?.let { [phrase, _] ->
            return OtpDetection(text, emptyList(), "Ignored phrase: ${phrase.text}")
        }

        val cleaned = clean(text)
        val phrases = findPhrases(cleaned)
        if (phrases.isEmpty()) return OtpDetection(cleaned, emptyList(), "No sensitive phrase found")

        // Cleanup rules can change the title's length, so the body's start is found after cleaning it the same way.
        val bodyStart = clean(normalize(prefix)).length
        val candidates = tokens.findAll(cleaned)
            .filter { it.range.first >= bodyStart && isStandalone(it, cleaned) }
            .mapNotNull { token -> codeOf(token.value)?.let { code -> score(code, token.range, phrases, cleaned) } }
            .sortedByDescending { it.score }
            .distinctBy { it.code }
            .take(MAX_CANDIDATES)
            .toList()

        val explanation = candidates.firstOrNull()?.let { "Matched near “${it.phrase}”" } ?: "No suitable code near a sensitive phrase"
        return OtpDetection(cleaned, candidates, explanation)
    }

    /** Applies the cleanup rules and removes links, whose numbers are never codes. */
    private fun clean(text: String): String = url.replace(cleanup.fold(text) { result, rule -> rule.replace(result, " ") }, " ")

    private fun findPhrases(text: String): List<PhraseMatch> = sensitive.flatMap { [phrase, regex] ->
        regex.findAll(text).take(MAX_MATCHES_PER_PHRASE).map { PhraseMatch(phrase, it.range) }.toList()
    }

    /** The code in a token, without a Google "G-" prefix or separators; null if it can't be a code under the [rules]. */
    private fun codeOf(token: String): String? {
        if (token.startsWith('-') || token.endsWith('-')) return null
        val code = (if (googleCode.matches(token)) token.drop(2) else token).filter { it != ' ' && it != '-' }
        val valid = code.length in rules.minLength..rules.maxLength &&
            code.any(Char::isDigit) &&
            (rules.alphanumeric || code.none(Char::isLetter))
        return code.takeIf { valid }
    }

    /** False for a number that is part of something else: a date, decimal, time, path, phone number, price or labelled number. */
    private fun isStandalone(token: MatchResult, text: String): Boolean {
        val before = text.take(token.range.first).takeLast(CHECKED_BEFORE)
        val after = text.drop(token.range.last + 1).take(CHECKED_AFTER)
        val previous = before.lastOrNull()
        val digitBeforePrevious = before.dropLast(1).lastOrNull()?.isDigit() == true
        val next = after.firstOrNull()
        val digitAfterNext = after.getOrNull(1)?.isDigit() == true

        return when {
            date.matches(token.value) -> false
            previous in listOf('+', '/', '.') -> false // "+20…", "12/…", "1.…"
            previous in listOf(',', ':') && digitBeforePrevious -> false // "1,234", "12:30"
            next in listOf('/', '.') && digitAfterNext -> false // "…/12", "….5"
            currencyBefore.containsMatchIn(before) || currencyAfter.containsMatchIn(after) -> false
            nonCodeLabel.containsMatchIn(before) -> false
            else -> true
        }
    }

    /** Scores [code] by its closest phrase; null when no phrase is near enough. */
    private fun score(code: String, token: IntRange, phrases: List<PhraseMatch>, text: String): OtpCandidate? =
        phrases.mapNotNull { match ->
            val phrase = match.range
            // Don't borrow the digits in a phrase such as "2FA" as a code.
            if (token.first <= phrase.last && token.last >= phrase.first) return@mapNotNull null

            val between = if (phrase.last < token.first) text.substring(phrase.last + 1, token.first) else text.substring(token.last + 1, phrase.first)
            if (between.length > MAX_PHRASE_DISTANCE) return@mapNotNull null
            // The code and its phrase must be in the same part of the message.
            if (between.count { it == '\n' } > 1 || ';' in between) return@mapNotNull null

            val specific = match.phrase.text.lowercase() !in GENERIC_PHRASES
            val score = BASE_SCORE - between.length +
                (if (specific) SPECIFIC_PHRASE_BONUS else 0) +
                (if (code.length == 6) SIX_CHARACTER_BONUS else 0)
            OtpCandidate(code, match.phrase.text, token.first, token.last + 1, score)
        }.maxByOrNull { it.score }

    companion object {
        /** Possible codes: G-123456, AB12-CD34, digits split by spaces or dashes, or 4–12 letters and digits. */
        private val tokens = Regex(
            "(?<![\\p{L}\\p{N}_-])(?:G-[0-9]{6}|[A-Za-z0-9]{2,6}-[A-Za-z0-9]{2,6}|(?:[0-9][ -]){3,11}[0-9]|[0-9]{2,4}(?:[ -][0-9]{2,4}){1,2}|[A-Za-z0-9]{4,12})(?![\\p{L}\\p{N}_-])",
            RegexOption.IGNORE_CASE,
        )
        private val googleCode = Regex("G-[0-9]{6}", RegexOption.IGNORE_CASE)
        private val date = Regex("[0-9]{4}-[0-9]{1,2}-[0-9]{1,2}|[0-9]{1,2}-[0-9]{1,2}-[0-9]{2,4}")
        private val url = Regex("https?://\\S+|www\\.\\S+", RegexOption.IGNORE_CASE)
        private val currencyBefore = Regex("(?:[$€£]|USD|EUR|GBP|EGP|amount|balance|مبلغ|رصيد)\\s*[:=]?\\s*$", RegexOption.IGNORE_CASE)
        private val currencyAfter = Regex("^\\s*(?:[$€£]|USD\\b|EUR\\b|GBP\\b|EGP\\b|جنيه|ريال)", RegexOption.IGNORE_CASE)
        private val nonCodeLabel = Regex(
            "(?:order|reference|account|card|phone|invoice|طلب|حساب|بطاقة)\\s*(?:number|no\\.?|ending|ends? in|رقم)?\\s*[:#-]?\\s*$",
            RegexOption.IGNORE_CASE,
        )

        /** Groups, back-references and unbounded repetition, which could make a user regex take exponential time. */
        private val unsafeRegex = Regex("(?<!\\\\)[()*+]|\\\\[1-9]|\\{\\d*,\\}")
        private val repetition = Regex("(?<!\\\\)[?{]")
        private val repetitionBounds = Regex("\\{(\\d+)(?:,(\\d+))?\\}")

        /** Arabic and Persian digits become ASCII; invisible direction marks are removed. */
        fun normalize(text: String): String = buildString(text.length) {
            text.forEach { char ->
                when (char) {
                    in '\u0660'..'\u0669' -> append('0' + (char - '\u0660'))
                    in '\u06f0'..'\u06f9' -> append('0' + (char - '\u06f0'))
                    in '\u202a'..'\u202e', in '\u2066'..'\u2069', in listOf('\u200b', '\u200e', '\u200f', '\ufeff') -> Unit
                    '\u00a0', '\u202f' -> append(' ')
                    else -> append(char)
                }
            }
        }

        /** Returns why [phrase] can't be used, or null if it is valid. */
        fun validate(phrase: OtpPhrase): String? = try {
            compile(phrase)
            null
        } catch (e: IllegalArgumentException) {
            e.message ?: "Invalid rule"
        }

        private fun compile(phrase: OtpPhrase): Regex {
            require(phrase.text.isNotBlank() && phrase.text.length <= OtpRules.MAX_PHRASE_LENGTH) {
                "Rules must contain 1–${OtpRules.MAX_PHRASE_LENGTH} characters"
            }
            val text = normalize(phrase.text)
            return if (phrase.regex) compileRegex(text) else compileLiteral(text)
        }

        /** Classes, alternatives, anchors and one ? or bounded {n,m} work; anything that could backtrack without limit doesn't. */
        private fun compileRegex(pattern: String): Regex {
            require(!unsafeRegex.containsMatchIn(pattern)) {
                "Regex supports classes, alternatives, ? and bounded {n,m}; groups, * and + are unsupported"
            }
            require(repetition.findAll(pattern).count() <= 1) { "Use at most one optional or bounded repetition per rule" }
            repetitionBounds.findAll(pattern).forEach { bound ->
                val min = bound.groupValues[1]
                val max = bound.groupValues[2].ifEmpty { min }
                require(min.toIntOrNull() in 0..MAX_REPETITION && max.toIntOrNull() in 0..MAX_REPETITION) {
                    "Regex repetition bounds must be between 0 and $MAX_REPETITION"
                }
            }
            return Regex(pattern, RegexOption.IGNORE_CASE).also { require(!it.containsMatchIn("")) { "A rule cannot match empty text" } }
        }

        /** Unicode word boundaries avoid matching “code” inside “barcode”, without breaking Arabic. */
        private fun compileLiteral(text: String): Regex {
            val left = if (text.first().isLetterOrDigit()) "(?<![\\p{L}\\p{N}_])" else ""
            val right = if (text.last().isLetterOrDigit()) "(?![\\p{L}\\p{N}_])" else ""
            return Regex(left + Regex.escape(text) + right, RegexOption.IGNORE_CASE)
        }
    }
}
