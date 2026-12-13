package com.example.voice

/**
 * Pure, Android-free speech-to-text transcript cleanup for Surge.
 *
 * The platform recognizer returns raw lowercase streams full of hesitations
 * and mis-heard terms. This object makes the transcription read like the user
 * actually spoke it while deliberately NOT rewriting meaning: it only collapses
 * whitespace, strips genuine filler/correction prefixes, canonicalizes a curated
 * vocabulary of technical terms, restores casing of terms already used in the
 * conversation, and adds sentence-level capitalization + terminal punctuation.
 * Hinglish and Devanagari input flow through untouched.
 */
object TranscriptCleaner {

    private val ANYWHERE_FILLERS = setOf("um", "uh", "er", "erm", "ehm", "umm", "uhh", "hmm", "mhm", "mm")

    private val LEADING_FILLERS = "um|uh|er|erm|ehm|umm|uhh|hmm|mhm|mm|like|so"

    private val MULTI_WORD_FILLERS = listOf("you know what", "you know")

    private val CORRECTION_COMBO = Regex(
        "^(?:no|nope)\\s*,?\\s*(?:actually|wait|sorry|hold on|i mean)\\s*,?\\s*",
        RegexOption.IGNORE_CASE
    )

    private val MARKER_PATTERNS = listOf(
        Regex("^wait\\s*,?\\s*", RegexOption.IGNORE_CASE),
        Regex("^hold on\\s*,?\\s*", RegexOption.IGNORE_CASE),
        Regex("^sorry\\s*,?\\s*", RegexOption.IGNORE_CASE),
        Regex("^actually\\s*,?\\s*", RegexOption.IGNORE_CASE),
        Regex("^i mean\\s*,?\\s*", RegexOption.IGNORE_CASE),
        Regex("^let me rephrase(?: that)?\\s*,?\\s*", RegexOption.IGNORE_CASE),
        Regex("^(?:scratch that|scratch the last one|forget it|forget that|correction)\\s*,?\\s*", RegexOption.IGNORE_CASE),
        Regex("^(?:no|nope)\\s*,?\\s*$", RegexOption.IGNORE_CASE)
    )

    private val QUESTION_STARTERS = setOf(
        "what", "why", "how", "when", "where", "who", "whose", "whom", "which",
        "can", "could", "would", "should", "shall", "will", "do", "does", "did",
        "is", "are", "was", "were", "may", "might", "am"
    )

    private val CONTEXT_STOPWORDS = setOf(
        "the", "this", "that", "these", "those", "there", "and", "or", "but",
        "for", "on", "in", "at", "to", "with", "from", "by", "of", "it", "its",
        "you", "your", "my", "me", "we", "our", "us", "they", "their", "them",
        "i", "a", "an", "as", "is", "are", "was", "were", "be", "been", "being",
        "do", "does", "did", "done", "not", "no", "so", "if", "then", "than",
        "what", "why", "how", "when", "where", "who", "which", "can", "could",
        "would", "should", "will", "have", "has", "had", "get", "gets", "got",
        "use", "uses", "used", "using", "good", "great", "yes", "ok", "okay",
        "hi", "hello", "thanks", "thank", "please", "sure", "let", "lets",
        "one", "two", "three", "another", "any", "each", "some", "all", "much",
        "many", "more", "most", "out", "up", "down", "over", "about", "into",
        "under", "just", "like", "really", "very", "still", "also", "even", "only"
    )

    private val VOCAB_RULES = listOf(
        vocabRule("C++", "c plus plus", "cplusplus", "c++"),
        vocabRule("C#", "c sharp", "csharp", "c#"),
        vocabRule(".NET", "dot net", ".net", "dotnet"),
        vocabRule("Node.js", "node js", "nodejs"),
        vocabRule("Next.js", "next js", "nextjs"),
        vocabRule("React JS", "react js"),
        vocabRule("Vue.js", "vue js"),
        vocabRule("JSON", "json"),
        vocabRule("API", "api"),
        vocabRule("SQL", "sql"),
        vocabRule("HTML", "html"),
        vocabRule("CSS", "css"),
        vocabRule("HTTP", "http"),
        vocabRule("HTTPS", "https"),
        vocabRule("URL", "url"),
        vocabRule("PDF", "pdf"),
        vocabRule("CSV", "csv"),
        vocabRule("AWS", "aws"),
        vocabRule("S3", "s3"),
        vocabRule("GCP", "gcp"),
        vocabRule("LLM", "llm"),
        vocabRule("LLMs", "llms"),
        vocabRule("RNN", "rnn"),
        vocabRule("CNN", "cnn"),
        vocabRule("GAN", "gan"),
        vocabRule("GitHub", "github"),
        vocabRule("GitLab", "gitlab"),
        vocabRule("Android Studio", "android studio"),
        vocabRule("Kotlin", "kotlin"),
        vocabRule("Java", "java"),
        vocabRule("Python", "python"),
        vocabRule("Ruby", "ruby"),
        vocabRule("Dart", "dart"),
        vocabRule("Flutter", "flutter"),
        vocabRule("TypeScript", "typescript", "type script"),
        vocabRule("JavaScript", "javascript", "java script"),
        vocabRule("Swift", "swift"),
        vocabRule("Rust", "rust"),
        vocabRule("Go", "golang"),
        vocabRule("Kubernetes", "kubernetes", "k8s"),
        vocabRule("Docker", "docker"),
        vocabRule("Terraform", "terraform"),
        vocabRule("TensorFlow", "tensorflow", "tensor flow"),
        vocabRule("PyTorch", "pytorch", "py torch"),
        vocabRule("Keras", "keras"),
        vocabRule("scikit-learn", "scikit learn", "scikit-learn"),
        vocabRule("OpenAI", "openai"),
        vocabRule("ChatGPT", "chatgpt", "chat gpt"),
        vocabRule("GPT-4", "gpt4", "gpt 4"),
        vocabRule("Supabase", "supabase"),
        vocabRule("Firebase", "firebase"),
        vocabRule("Vercel", "vercel"),
        vocabRule("Jupyter", "jupyter", "jupiter"),
        vocabRule("WhatsApp", "whatsapp"),
        vocabRule("YouTube", "youtube"),
        vocabRule("Wikipedia", "wikipedia"),
        vocabRule("PostgreSQL", "postgres", "postgresql"),
        vocabRule("MySQL", "mysql"),
        vocabRule("MongoDB", "mongo", "mongodb", "mongo db"),
        vocabRule("Redis", "redis"),
        vocabRule("SQLite", "sqlite"),
        vocabRule("GraphQL", "graphql", "graph ql"),
        vocabRule("gRPC", "grpc"),
        vocabRule("OAuth", "oauth"),
        vocabRule("JWT", "jwt"),
        vocabRule("iPhone", "iphone"),
        vocabRule("iPad", "ipad"),
        vocabRule("iOS", "ios"),
        vocabRule("Android", "android"),
        vocabRule("macOS", "macos", "mac os"),
        vocabRule("Linux", "linux"),
        vocabRule("Ubuntu", "ubuntu"),
        vocabRule("Windows", "windows"),
        vocabRule("Chrome", "chrome"),
    )
    private fun vocabRule(canonical: String, vararg variants: String): Pair<List<String>, String> =
        if (variants.isEmpty()) listOf(canonical.lowercase()) to canonical
        else variants.toList() to canonical

    private val vocabRegexes: List<Pair<Regex, String>> = buildList {
        for ((variants, canonical) in VOCAB_RULES) {
            for (variant in variants.distinct()) {
                val pattern = "(?<![A-Za-z0-9])" + Regex.escape(variant) + "(?![A-Za-z0-9])"
                add(Regex(pattern, RegexOption.IGNORE_CASE) to canonical)
            }
        }
    }.sortedByDescending { it.first.toString().length }

    fun clean(raw: String, contextTerms: Set<String> = emptySet()): String {
        val collapsed = collapseWhitespace(raw)
        if (collapsed.isEmpty()) return ""
        if (hasDevanagari(collapsed)) return collapsed
        var result = collapsed
        result = stripCorrectionPrefixes(result)
        result = removeFillers(result)
        result = collapseWhitespace(result)
        result = canonicalizeVocabulary(result)
        result = applyContextCasing(result, contextTerms)
        return addCasingAndPunctuation(result)
    }

    fun extractContextTerms(texts: List<String>): Set<String> {
        val terms = LinkedHashSet<String>()
        val tokenRegex = Regex("[A-Za-z][A-Za-z0-9+#'._-]*")
        for (text in texts) {
            for (match in tokenRegex.findAll(text)) {
                val word = match.value
                if (word.length !in 3..32) continue
                val lower = word.lowercase()
                if (lower in CONTEXT_STOPWORDS) continue
                if (!word.any { it.isUpperCase() }) continue
                if (!word.any { it.isLowerCase() }) continue
                terms += word
            }
        }
        return terms
    }

    fun collapseWhitespace(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    fun hasDevanagari(text: String): Boolean = text.any { it in '\u0900'..'\u097F' }

    private fun stripCorrectionPrefixes(text: String): String {
        var current = text.trim()
        while (true) {
            val before = current
            val combo = CORRECTION_COMBO.find(current)
            if (combo != null && combo.range.first == 0) {
                current = current.removeRange(combo.range).trim()
            } else {
                for (pattern in MARKER_PATTERNS) {
                    val match = pattern.find(current)
                    if (match != null && match.range.first == 0) {
                        val remaining = current.removeRange(match.range).trim()
                        if (isCorrectionTail(remaining)) {
                            current = remaining
                            break
                        }
                    }
                }
            }
            if (current == before) break
        }
        return current
    }

    private fun isCorrectionTail(text: String): Boolean {
        if (text.isEmpty()) return true
        if (wordCount(text) <= 2) return true
        val combo = CORRECTION_COMBO.find(text)
        if (combo != null && combo.range.first == 0) return true
        for (pattern in MARKER_PATTERNS) {
            val match = pattern.find(text)
            if (match != null && match.range.first == 0) return true
        }
        return false
    }

    private fun wordCount(text: String): Int =
        text.split(Regex("\\s+")).count { it.isNotBlank() }

    private fun removeFillers(text: String): String {
        var result = text
        for (phrase in MULTI_WORD_FILLERS) {
            result = Regex("\\b" + Regex.escape(phrase) + "\\b", RegexOption.IGNORE_CASE).replace(result, " ")
        }
        result = Regex("[A-Za-z]+(?:'[A-Za-z]+)?").replace(result) { m ->
            if (m.value.lowercase() in ANYWHERE_FILLERS) " " else m.value
        }
        val leading = Regex("^[\\s,;:]*\\b(?:$LEADING_FILLERS)\\b[,\\s]+", RegexOption.IGNORE_CASE)
        while (true) {
            val before = result
            result = leading.replaceFirst(result, "")
            if (result == before) break
        }
        result = result.trim()
        if (result.lowercase() in ANYWHERE_FILLERS) return ""
        return result
    }

    private fun canonicalizeVocabulary(text: String): String {
        var result = text
        for ((regex, canonical) in vocabRegexes) {
            result = regex.replace(result, canonical)
        }
        return result
    }

    private fun applyContextCasing(text: String, contextTerms: Set<String>): String {
        if (contextTerms.isEmpty()) return text
        var result = text
        val terms = contextTerms.sortedByDescending { it.length }
        for (term in terms) {
            if (term.length > 32) continue
            if (term != term.lowercase() && term != term.uppercase() && term.any { it.isLetter() }) {
                val pattern = Regex(
                    "(?<![A-Za-z0-9])" + Regex.escape(term) + "(?![A-Za-z0-9])",
                    RegexOption.IGNORE_CASE
                )
                result = pattern.replace(result) { match ->
                    if (match.value.lowercase() == match.value) term else match.value
                }
            }
        }
        return result
    }

    private fun addCasingAndPunctuation(text: String): String {
        var s = text
        s = Regex("\\bi\\b").replace(s) { if (it.value == "i") "I" else it.value }
        val firstLetterIndex = s.indexOfFirst { it.isLetter() }
        if (firstLetterIndex >= 0) {
            val c = s[firstLetterIndex]
            if (c in 'a'..'z') s = s.replaceRange(firstLetterIndex, firstLetterIndex + 1, c.uppercaseChar().toString())
        }
        if (s.isEmpty()) return s
        val last = s.last()
        if (last != '.' && last != '!' && last != '?' && last != '\u2026') {
            val firstWord = s.trim().split(Regex("\\s+")).firstOrNull()
                ?.trim(',', ';', ':', '(', '[')
                ?.lowercase()
                .orEmpty()
            s = s + if (firstWord in QUESTION_STARTERS) "?" else "."
        }
        return s
    }
}