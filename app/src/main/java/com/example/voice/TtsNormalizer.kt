package com.example.voice

/**
 * TTS text-normalization layer: converts the *displayed* AI response into the
 * natural spoken text handed to Kokoro's English phonemizer (or to the system
 * engine on the non-English fallback path).
 *
 * The on-screen reply is NEVER touched - this runs only inside the speech
 * pipeline. Pure rules, no Android dependencies, unit-tested.
 */
object TtsNormalizer {

    /**
     * Full normalization for Kokoro: strips formatting, expands markdown,
     * LaTeX-ish math, numbers, dates, times, currencies, units, URLs, acronyms
     * and emojis into pronounceable English words, then removes anything the
     * phonemizer would silently drop.
     */
    fun normalize(text: String): String {
        var s = text
        s = stripEmojis(s)
        s = convertMarkdown(s)
        s = expandLatex(s)
        s = expandUrlsAndEmails(s)
        s = expandDatesAndTimes(s)
        s = expandCurrencies(s)
        s = expandUnitsAndPercent(s)
        s = expandAbbreviations(s)
        s = expandNumbersToWords(s)
        s = spellAcronyms(s)
        s = cleanPunctuation(s)
        return s.trim()
    }

    /**
     * Lighter cleanup for the Android fallback path: formatting and URLs are
     * removed but numbers/symbols are left intact so the platform engine can
     * do its own (better, localized) number and language handling.
     */
    fun cleanForSystemTts(text: String): String {
        var s = text
        s = stripEmojis(s)
        s = convertMarkdown(s)
        s = expandLatex(s)
        s = expandUrlsAndEmails(s)
        s = cleanForSystemSpeech(s)
        return s.trim()
    }

    // --- Emojis -----------------------------------------------------------

    private val emojiWords = mapOf(
        "\uD83D\uDE42" to " smiling ", "\uD83D\uDE00" to " happy face ", "\uD83D\uDE02" to " laughing ",
        "\uD83D\uDE22" to " sad face ", "\uD83D\uDE20" to " angry face ", "\u2764\uFE0F" to " heart ",
        "\uD83D\uDC4D" to " thumbs up ", "\uD83D\uDC4E" to " thumbs down ", "\uD83C\uDF89" to " celebration ",
        "\u2705" to " yes ", "\u274C" to " no ", "\u2757" to " exclamation ", "\uD83E\uDD16" to " robot ",
        "\uD83D\uDC4F" to " applause ", "\uD83E\uDD1D" to " handshake ", "\uD83D\uDCA1" to " idea ",
        "\uD83D\uDCAF" to " one hundred points ", "\uD83D\uDE80" to " rocket "
    )

    fun stripEmojis(text: String): String {
        var s = text
        for ((glyph, word) in emojiWords) s = s.replace(glyph, word)
        // Strip any remaining pictographs / emoji modifiers. \x{...} is used
        // for the supplementary plane: \u1F000 would be read as U+1F00 + "0".
        return s.replace(Regex("[\\x{1F000}-\\x{1FAFF}\\u2600-\\u27BF\\uFE0F\\u200D\\u3030-\\u303F\\uFE00-\\uFE0F]"), " ")
    }

    // --- Markdown / code --------------------------------------------------

    /** Remove markdown syntax, keep the readable text. Fenced/indented code is
     *  read as "code block" plus its word-only content. */
    fun convertMarkdown(text: String): String {
        var s = text
        s = s.replace(Regex("(?s)```.*?```|~~~.*?~~~")) { block -> codeWords(block.value) }
        s = s.replace(Regex("(?m)^( {4,}|\\t+)(.+)$")) { lines ->
            lines.groupValues[2].let { " code block: ${codeWords(it)} " }
        }
        s = s.replace(Regex("`([^`]+)`")) { m -> codeWords(m.groupValues[1]) }
        s = s.replace(Regex("!\\[([^\\]]*)\\]\\([^)]*\\)")) { m -> m.groupValues[1].ifBlank { "image" } }
        s = s.replace(Regex("\\[([^\\]]+)\\]\\([^)]*\\)")) { m -> m.groupValues[1] }
        s = s.replace(Regex("<([^>]+)>")) { m ->
            if (isUrlLike(m.groupValues[1])) expandUrl(m.groupValues[1]) else m.groupValues[1]
        }
        s = s.replace(Regex("(?m)^#{1,6}\\s+"), " ")
        s = s.replace(Regex("(?m)^\\s*>+\\s?"), " ")
        s = s.replace(Regex("(?m)^\\s*[-*+]\\s+"), " ")
        s = s.replace(Regex("(?m)^\\s*\\d{1,3}[.)]\\s+"), " ")
        s = s.replace(Regex("(?m)^-{3,}$|^\\*{3,}$|^_{3,}$"), ". ")
        s = s.replace(Regex("(?m)^\\s*-{2,}\\s*$"), " ")
        s = s.replace(Regex("\\|"), " ")
        s = s.replace(Regex("\\*{1,3}|_{1,3}|~{2,}"), "")
        s = s.replace(Regex("</?[a-zA-Z][^>]*>"), " ")
        return s
    }

    /** Reduce code content to words: keep alphanumerics, drop operator noise. */
    private fun codeWords(code: String): String {
        val words = Regex("[A-Za-z0-9]+").findAll(code).map { it.value }.toList()
        if (words.isEmpty()) return "code block"
        return "code block: " + words.joinToString(" ")
    }

    private fun isUrlLike(t: String): Boolean =
        t.startsWith("http://", true) || t.startsWith("https://", true) ||
            t.startsWith("www.", true) || (t.contains(".") && !t.contains(" "))

    // --- LaTeX / math -----------------------------------------------------

    fun expandLatex(text: String): String {
        var s = text
        s = s.replace(Regex("\\\\frac\\{([^{}]+)\\}\\{([^{}]+)\\}")) { m ->
            "${latexInner(m.groupValues[1])} over ${latexInner(m.groupValues[2])}"
        }
        s = s.replace(Regex("\\\\sqrt\\[(\\d+)\\]\\{([^{}]+)\\}|\\\\sqrt\\{([^{}]+)\\}")) { m ->
            val n = m.groupValues[1].ifBlank { null }
            val body = if (n != null) m.groupValues[2] else m.groupValues[3]
            when (n) {
                "2" -> "square root of ${latexInner(body)}"
                "3" -> "cube root of ${latexInner(body)}"
                null -> "square root of ${latexInner(body)}"
                else -> "the ${ordinal(n.toLong())} root of ${latexInner(body)}"
            }
        }
        s = s.replace(Regex("\\^\\{([^{}]+)\\}")) { m -> powerOf(latexInner(m.groupValues[1])) }
        s = s.replace(Regex("\\^([a-zA-Z0-9]+)")) { m -> powerOf(m.groupValues[1]) }
        s = s.replace(Regex("_\\{([^{}]+)\\}")) { m -> " sub ${latexInner(m.groupValues[1])} " }
        s = s.replace(Regex("_([a-zA-Z0-9]+)")) { m -> " sub ${m.groupValues[1]} " }
        s = s.replace(
            Regex("\\\\text\\{([^{}]+)\\}|\\\\mathrm\\{([^{}]+)\\}|\\\\operatorname\\{([^{}]+)\\}")
        ) { m ->
            when {
                m.groupValues[1].isNotBlank() -> m.groupValues[1]
                m.groupValues[2].isNotBlank() -> m.groupValues[2]
                else -> m.groupValues[3]
            }
        }
        s = s.replace("\\left(", " ").replace("\\right)", " ")
        s = s.replace("\\left[", " ").replace("\\right]", " ")
        s = s.replace("\\left|", " ").replace("\\right|", " ")
        s = s.replace(Regex("\\\\times|\\\\cdot"), " times ")
        s = s.replace(Regex("\\\\div"), " divided by ")
        s = s.replace(Regex("\\\\pm"), " plus or minus ")
        s = s.replace(Regex("\\\\approx|\\\\approxeq"), " approximately ")
        s = s.replace(Regex("\\\\neq|\\\\ne"), " does not equal ")
        s = s.replace(Regex("\\\\leq|\\\\le"), " less than or equal to ")
        s = s.replace(Regex("\\\\geq|\\\\ge"), " greater than or equal to ")
        s = s.replace(Regex("\\\\lt"), " less than ")
        s = s.replace(Regex("\\\\gt"), " greater than ")
        s = s.replace(Regex("\\\\infty"), " infinity ")
        s = s.replace(Regex("\\\\sum"), " the sum of ")
        s = s.replace(Regex("\\\\int"), " the integral of ")
        s = s.replace(Regex("\\\\prod"), " the product of ")
        s = s.replace(Regex("\\\\partial"), " partial ")
        s = s.replace(Regex("\\\\mod"), " modulo ")
        s = s.replace(Regex("\\\\%"), " percent ")
        s = s.replace(Regex("\\\\([a-zA-Z]+)")) { m ->
            greek[m.groupValues[1]] ?: " ${m.groupValues[1]} "
        }
        s = s.replace(Regex("[{}]"), " ")
        return s
    }

    private fun powerOf(exp: String): String = when (exp) {
        "2" -> " squared "
        "3" -> " cubed "
        else -> {
            val n = exp.toLongOrNull()
            if (n != null) " to the power of ${numberToWords(n)} " else " to the power of $exp "
        }
    }

    private fun latexInner(x: String): String =
        if (x.startsWith("\\")) (greek[x.removePrefix("\\")] ?: x.removePrefix("\\")) else x

    private val greek = mapOf(
        "alpha" to "alpha", "beta" to "beta", "gamma" to "gamma", "delta" to "delta",
        "epsilon" to "epsilon", "zeta" to "zeta", "eta" to "eta", "theta" to "theta",
        "iota" to "iota", "kappa" to "kappa", "lambda" to "lambda", "mu" to "mu",
        "nu" to "nu", "xi" to "xi", "pi" to "pi", "rho" to "rho", "sigma" to "sigma",
        "tau" to "tau", "phi" to "phi", "chi" to "chi", "psi" to "psi", "omega" to "omega",
        "Gamma" to "capital gamma", "Delta" to "capital delta", "Theta" to "capital theta",
        "Lambda" to "capital lambda", "Pi" to "capital pi", "Sigma" to "capital sigma",
        "Phi" to "capital phi", "Omega" to "capital omega"
    )

    // --- URLs / emails ----------------------------------------------------

    fun expandUrlsAndEmails(text: String): String {
        var s = text
        s = s.replace(Regex("\\b[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}\\b")) { m ->
            expandEmail(m.value)
        }
        s = s.replace(Regex("(?i)\\b(?:https?://|www\\.)[^\\s()<>]+[^\\s.,;:()<>]")) { m ->
            expandUrl(m.value)
        }
        return s
    }

    private fun expandEmail(email: String): String {
        val at = email.indexOf('@')
        if (at <= 0) return "email"
        val local = email.substring(0, at)
        return "${local.split('.', '_', '-').joinToString(" ")} at ${expandDomain(email.substring(at + 1))}"
    }

    private fun expandUrl(url: String): String {
        var u = url
        u = u.replaceFirst(Regex("^(?:[a-zA-Z][a-zA-Z0-9+.-]*://|www\\.)"), "")
        u = u.substringBefore('?').substringBefore('#')
        val slashParts = u.split('/')
        val host = expandDomain(slashParts.first())
        val path = slashParts.drop(1).filter { it.isNotBlank() }
        return if (path.isEmpty()) host else "$host ${path.joinToString(" ")}"
    }

    private fun expandDomain(host: String): String =
        host.split('.').filter { it.isNotBlank() }.joinToString(" dot ")

    // --- Dates and times --------------------------------------------------

    fun expandDatesAndTimes(text: String): String {
        var s = text
        s = s.replace(Regex("\\b(\\d{4})-(\\d{1,2})-(\\d{1,2})\\b")) { m ->
            val (y, mo, d) = m.destructured
            "${longMonth[mo.toIntOrNull()] ?: ""} ${ordinal(d.toLong())}, ${yearWordsFrom(y)}"
        }
        s = s.replace(
            Regex("\\b(January|February|March|April|May|June|July|August|September|October|November|December|" +
                "Jan\\.?|Feb\\.?|Mar\\.?|Apr\\.?|May|Jun\\.?|Jul\\.?|Aug\\.?|Sept?\\.?|Oct\\.?|Nov\\.?|Dec\\.?)\\s+" +
                "(\\d{1,2})(?:st|nd|rd|th)?(?:,)?\\s+(\\d{4})\\b")
        ) { m ->
            "${month(m.groupValues[1])} ${ordinal(m.groupValues[2].toLong())}, ${yearWordsFrom(m.groupValues[3])}"
        }
        s = s.replace(
            Regex("\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(January|February|March|April|May|June|July|August|September|" +
                "October|November|December)\\s+(\\d{4})\\b")
        ) { m ->
            "${month(m.groupValues[2])} ${ordinal(m.groupValues[1].toLong())}, ${yearWordsFrom(m.groupValues[3])}"
        }
        s = s.replace(
            Regex("\\b(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?:\\s*(a\\.?m\\.?|p\\.?m\\.?))?\\b", RegexOption.IGNORE_CASE)
        ) { m ->
            expandTime(
                m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toIntOrNull(),
                m.groupValues[4]
            )
        }
        s = s.replace(Regex("\\b(\\d{1,2}):(\\d{2})\\s*hours\\b")) { m ->
            timeWithMeridiem(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt() < 12)
        }
        return s
    }

    private fun expandTime(hRaw: Int, min: Int, sec: Int?, ampm: String?): String {
        val pm = when {
            !ampm.isNullOrBlank() -> ampm.startsWith("p", ignoreCase = true)
            hRaw >= 12 -> true
            else -> false
        }
        val hour12 = if (hRaw == 0) 12 else if (hRaw > 12) hRaw - 12 else hRaw
        val prefix = if (min == 0 && ampm.isNullOrBlank()) {
            when (hRaw) { 0 -> "midnight"; 12 -> "noon"; else -> numberToWords(hour12.toLong()) }
        } else numberToWords(hour12.toLong())
        val minuteText = if (min == 0) "o'clock" else if (min < 10) "oh ${numberToWords(min.toLong())}" else numberToWords(min.toLong())
        val meridiem = when {
            !ampm.isNullOrBlank() -> if (pm) " p m" else " a m"
            hRaw >= 12 -> " p m"
            else -> " a m"
        }
        val secText = if (sec != null && sec > 0) " and ${numberToWords(sec.toLong())} seconds" else ""
        return (prefix + " " + minuteText + meridiem + secText).trim()
    }

    private fun timeWithMeridiem(hRaw: Int, min: Int, am: Boolean): String {
        val hour12 = if (hRaw == 0) 12 else if (hRaw > 12) hRaw - 12 else hRaw
        val name = when (hRaw) { 0 -> "midnight"; 12 -> "noon"; else -> numberToWords(hour12.toLong()) }
        val minuteText = if (min == 0) "o'clock" else if (min < 10) "oh ${numberToWords(min.toLong())}" else numberToWords(min.toLong())
        return "$name $minuteText ${if (am) "a m" else "p m"}".trim()
    }

    private fun month(name: String): String {
        val n = name.lowercase()
        return when {
            n.startsWith("jan") -> "January"; n.startsWith("feb") -> "February"
            n.startsWith("mar") -> "March"; n.startsWith("apr") -> "April"
            n.startsWith("may") -> "May"; n.startsWith("jun") -> "June"
            n.startsWith("jul") -> "July"; n.startsWith("aug") -> "August"
            n.startsWith("sep") -> "September"; n.startsWith("oct") -> "October"
            n.startsWith("nov") -> "November"; n.startsWith("dec") -> "December"
            else -> name
        }
    }

    private val longMonth = mapOf(
        1 to "January", 2 to "February", 3 to "March", 4 to "April", 5 to "May", 6 to "June",
        7 to "July", 8 to "August", 9 to "September", 10 to "October", 11 to "November", 12 to "December"
    )

    private fun yearWordsFrom(y: String): String {
        val n = y.toIntOrNull() ?: return y.mapNotNull { if (it.isDigit()) numberToWords(it.toString().toLong()) else null }.joinToString(" ")
        return if (n in 2001..2099) {
            val yy = n % 100
            val tail = when {
                yy == 0 -> "hundred"
                yy < 10 -> "oh ${numberToWords(yy.toLong())}"
                else -> numberToWords(yy.toLong())
            }
            "twenty $tail"
        } else numberToWords(n.toLong())
    }

    // --- Currencies -------------------------------------------------------

    fun expandCurrencies(text: String): String {
        var s = text
        s = s.replace(Regex("(\\$|€|£|₹|¥)\\s*(\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?|\\.\\d+)")) { m ->
            val sym = m.groupValues[1]
            val raw = m.groupValues[2].replace(",", "")
            val whole = raw.substringBefore('.').toLongOrNull() ?: 0L
            val centsRaw = raw.substringAfter('.', "")
            val cents = centsRaw.take(2).toLongOrNull() ?: 0L
            when {
                whole == 0L && centsRaw.isNotEmpty() && cents > 0 ->
                    "${numberToWords(cents)} ${centName(sym)}"
                centsRaw.isNotEmpty() && cents > 0 ->
                    "${numberToWords(whole)} ${baseCurrency(sym)} and ${numberToWords(cents)} ${centName(sym)}"
                whole == 1L -> "one ${unitCurrency(sym)}"
                else -> "${numberToWords(whole)} ${baseCurrency(sym)}"
            }
        }
        return s
    }

    private fun unitCurrency(sym: String): String = when (sym) {
        "$" -> "dollar"; "€" -> "euro"; "£" -> "pound"; "₹" -> "rupee"; "¥" -> "yen"; else -> "currency"
    }

    private fun baseCurrency(sym: String): String = when (sym) {
        "$" -> "dollars"; "€" -> "euros"; "£" -> "pounds"; "₹" -> "rupees"; "¥" -> "yen"; else -> "currency"
    }

    private fun centName(sym: String): String = when (sym) {
        "$" -> "cents"; "€" -> "cents"; "£" -> "pence"; "₹" -> "paise"; else -> "cents"
    }

    // --- Units and percent ------------------------------------------------

    fun expandUnitsAndPercent(text: String): String {
        var s = text
        s = s.replace(Regex("(\\d+(?:\\.\\d+)?)\\s*%")) { m ->
            "${decimalWords(m.groupValues[1])} percent"
        }
        s = s.replace(
            Regex(
                "\\b(\\d+(?:\\.\\d+)?)\\s*" +
                    "(km\\/h|mph|kbps|Mbps|°C|oC|°F|°|GB|MB|KB|TB|GHz|MHz|km|cm|mm|kg|mg|ms|min\\.?|hr|h|sec|s)\\b",
                RegexOption.IGNORE_CASE
            )
        ) { m -> "${decimalWords(m.groupValues[1])} ${unitWords(m.groupValues[2])}" }
        return s
    }

    private fun unitWords(u: String): String = when (u.lowercase()) {
        "km/h" -> "kilometers per hour"; "mph" -> "miles per hour"
        "kbps" -> "kilobits per second"; "mbps" -> "megabits per second"
        "°c" -> "degrees celsius"; "oc" -> "degrees celsius"; "°f" -> "degrees fahrenheit"
        "°" -> "degrees"; "gb" -> "gigabytes"; "mb" -> "megabytes"; "kb" -> "kilobytes"
        "tb" -> "terabytes"; "ghz" -> "gigahertz"; "mhz" -> "megahertz"
        "km" -> "kilometers"; "cm" -> "centimeters"; "mm" -> "millimeters"
        "kg" -> "kilograms"; "mg" -> "milligrams"; "ms" -> "milliseconds"
        "min", "min." -> "minutes"; "hr", "h" -> "hours"; "sec", "s" -> "seconds"
        else -> u
    }

    // --- Abbreviations ----------------------------------------------------

    fun expandAbbreviations(text: String): String {
        var s = " " + text.replace(Regex("\\s+"), " ") + " "
        // Connectivity spellings expand before acronym spelling so
        // "Wi-Fi" never becomes "W i F i".
        s = s.replace(Regex("(?i)\\bwi-?fi\\b"), " wifi ")
        val replaces = listOf(
            "e\\.g\\." to "for example", "i\\.e\\." to "that is", "etc\\." to "et cetera",
            "vs\\." to "versus", "Mr\\." to "mister", "Mrs\\." to "missus",
            "Ms\\." to "miss", "Dr\\." to "doctor", "Prof\\." to "professor",
            "St\\." to "saint", "Sr\\." to "senior", "Jr\\." to "junior",
            "approx\\." to "approximately", "Fig\\." to "figure",
            "Inc\\." to "incorporated", "Ltd\\." to "limited",
            "dept\\." to "department"
        )
        for ((rx, words) in replaces) {
            s = s.replace(Regex("\\b$rx(?![\\w\\.])"), " $words ")
        }
        return s.trim()
    }

    // --- Acronyms ---------------------------------------------------------

    private val KNOWN_SPOKEN_WORDS = setOf(
        "NASA", "NATO", "UNESCO", "SCUBA", "LASER", "RADAR", "OK"
    )

    /** Spell out ALL-CAPS acronyms like FBI -> F B I. Words with a curated
     * lexicon pronunciation (API, GPT, URL, AI, ...) are lowercased instead
     * so [PronunciationLexicon] produces their natural spoken form rather
     * than letter-by-letter spelling. */
    fun spellAcronyms(text: String): String {
        return text.replace(Regex("\\b([A-Z]{2,8})\\b")) { m ->
            val word = m.groupValues[1]
            if (word in KNOWN_SPOKEN_WORDS) word
            else if (word.lowercase() in PronunciationLexicon.entries) word.lowercase()
            else word.toCharArray().joinToString(" ")
        }
    }

    // --- Numbers ----------------------------------------------------------

    fun expandNumbersToWords(text: String): String {
        var s = text
        s = s.replace(Regex("\\b(\\d{1,3}(?:,\\d{3})+)(?:st|nd|rd|th)\\b")) { m ->
            ordinal(m.groupValues[1].replace(",", "").toLong())
        }
        s = s.replace(Regex("\\b(\\d+)(?:st|nd|rd|th)\\b")) { m ->
            ordinal(m.groupValues[1].toLong())
        }
        s = s.replace(Regex("(?<![\\w])([-+]?)(\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?(?![\\w])")) { m ->
            decimalWords(m.value)
        }
        return s
    }

    private fun decimalWords(raw: String): String {
        val negative = raw.startsWith("-")
        val body = raw.trimStart('+', '-')
        val intPart = body.substringBefore('.')
        val frac = body.substringAfter('.', "")
        val intText = numberToWords(intPart.replace(",", "").toLongOrNull() ?: 0L)
        val sign = if (negative) "negative " else ""
        if (frac.isBlank()) return "$sign$intText"
        val fracDigits = if (frac.length > 6) frac.take(6) else frac
        val fracText = fracDigits.map { digitName(it) }.joinToString(" ")
        return "$sign$intText point $fracText"
    }

    private fun digitName(c: Char): String = numberToWords(c.toString().toLong())

    /** English cardinal-to-words for [-1e12, 1e12). */
    fun numberToWords(n: Long): String {
        if (n == 0L) return "zero"
        if (n < 0) return "negative ${numberToWords(-n)}"
        val under20 = arrayOf(
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
            "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen",
            "eighteen", "nineteen"
        )
        val tens = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
        fun two(x: Long): String = when {
            x < 20 -> under20[x.toInt()]
            x % 10 == 0L -> tens[(x / 10).toInt()]
            else -> "${tens[(x / 10).toInt()]}-${under20[(x % 10).toInt()]}"
        }
        fun three(x: Long): String = when {
            x < 100 -> two(x)
            x % 100 == 0L -> "${under20[(x / 100).toInt()]} hundred"
            else -> "${under20[(x / 100).toInt()]} hundred ${two(x % 100)}"
        }
        val units = listOf(1_000_000_000_000L to "trillion", 1_000_000_000L to "billion", 1_000_000L to "million", 1000L to "thousand")
        val parts = mutableListOf<String>()
        var rem = n
        for ((value, name) in units) {
            if (rem >= value) {
                parts.add("${three(rem / value)} $name")
                rem %= value
            }
        }
        parts.add(three(rem))
        return parts.joinToString(" ")
    }

    /** ordinalDigit(22) -> "twenty second". */
    fun ordinal(n: Long): String {
        val words = numberToWords(n).split(" ")
        return (words.dropLast(1) + ordinalWordForBase(words.last())).joinToString(" ")
    }

    private fun ordinalWordForBase(last: String): String = when {
        last == "one" -> "first"
        last == "two" -> "second"
        last == "three" -> "third"
        last.endsWith("y") -> "${last.dropLast(1)}ieth"
        last == "five" -> "fifth"
        last == "eight" -> "eighth"
        last == "nine" -> "ninth"
        last == "twelve" -> "twelfth"
        last == "zero" -> "zeroth"
        else -> "${last}th"
    }

    /** Best-effort spelling of a digit code like "4.2" for spoken output. */
    fun plainDigits(s: String): String {
        val n = s.toLongOrNull()
        return if (n != null) numberToWords(n) else s.map { digitName(it) }.joinToString(" ")
    }

    // --- Final cleanup ----------------------------------------------------

    private fun cleanSpeech(text: String, keepSymbols: Boolean): String {
        var s = text
        s = s.replace("‘", "'").replace("’", "'")
        s = s.replace("“", "").replace("”", "").replace("\"", "")
        if (!keepSymbols) s = s.replace(Regex("[0-9]"), " ")
        val keep = if (keepSymbols) Regex("[^A-Za-z0-9 .,!?;:'$€£₹¥%-]")
        else Regex("[^A-Za-z .,!?;:'-]")
        s = s.replace(keep, " ")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    /** Full cleanup for the spoken/Kokoro path: digits are read as words
     *  earlier and stripped here so no raw numeral reaches the phonemizer. */
    fun cleanPunctuation(text: String): String = cleanSpeech(text, keepSymbols = false)

    /** Soft cleanup leaving numerals, currency signs and percent intact for
     *  the platform engine (Google-class readers handle those natively). */
    fun cleanForSystemSpeech(text: String): String = cleanSpeech(text, keepSymbols = true)
}