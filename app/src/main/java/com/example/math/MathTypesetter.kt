package com.example.math

/**
 * Native LaTeX-to-readable-text math typesetter for Surge chat.
 *
 * Model output arrives as `$...$` / `$$...$$` LaTeX. There is no maintained,
 * lightweight Android-native math engine that fits a streaming chat bubble
 * (WebView + MathJax is heavy, slow, breaks streaming/copy/themes), so this
 * converts the common subset into properly styled Unicode mathematics:
 *
 *   $x^2 + 2x + 1 = 0$      ->  x² + 2x + 1 = 0
 *   $\frac{a}{b}$            ->  a⁄b
 *   $\sqrt{x}$, $\sqrt[3]{x}$ ->  √(x), ∛(x)
 *   $\alpha + \beta$         ->  α + β
 *   $\begin{matrix}a&b\\c&d\end{matrix}$ -> bracketed rows
 *
 * Deliberately display-only and total: unknown commands degrade to their
 * inner text rather than leaking backslashes, and braces never survive.
 * Speech output is handled separately by the TTS normalizer.
 *
 * Pure Kotlin, no Android dependencies, unit-tested.
 */
object MathTypesetter {

    /** Full display formatting: matrices, fractions, roots, symbols, scripts. */
    fun format(input: String): String {
        var s = input.trim()
        if (s.isEmpty()) return s
        s = stripDelimiters(s)
        s = formatMatrices(s)
        s = expandFractions(s)
        s = expandRoots(s)
        s = expandTextCommands(s)
        s = expandDelimiters(s)
        s = expandSymbols(s)
        s = expandScripts(s)
        s = dropUnknownCommands(s)
        s = s.replace(Regex("[{}]"), "")
        // Collapse horizontal whitespace but preserve newlines (matrices are
        // multi-line); cell gaps are exactly two spaces and must survive.
        s = s.replace("\t", " ").replace(Regex(" {3,}"), "  ")
        s = s.split("\n").joinToString("\n") { it.trim() }
        return s.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** Remove wrapping $/$$/\(...\)/\[...\] delimiters if present. */
    fun stripDelimiters(s: String): String {
        var t = s.trim()
        if (t.startsWith("$$") && t.endsWith("$$") && t.length >= 4) {
            t = t.substring(2, t.length - 2)
        } else if (t.startsWith("$") && t.endsWith("$") && t.length >= 2) {
            t = t.substring(1, t.length - 1)
        } else if (t.startsWith("\\(") && t.endsWith("\\)")) {
            t = t.substring(2, t.length - 2)
        } else if (t.startsWith("\\[") && t.endsWith("\\]")) {
            t = t.substring(2, t.length - 2)
        }
        return t.trim()
    }

    // --- Matrices -----------------------------------------------------------

    private val matrixEnv = Regex("\\\\begin\\{(matrix|pmatrix|bmatrix|vmatrix|Vmatrix)\\}(.*?)\\\\end\\{\\1\\}", RegexOption.DOT_MATCHES_ALL)

    fun formatMatrices(s: String): String =
        matrixEnv.replace(s) { m ->
            val env = m.groupValues[1]
            val body = m.groupValues[2]
            val rows = body.split(Regex("\\\\\\\\")).map { row ->
                row.split("&").map { it.trim() }.filter { it.isNotEmpty() }.joinToString("  ")
            }.filter { it.isNotBlank() }
            val inner = rows.joinToString("\n")
            when (env) {
                "pmatrix" -> "(\n$inner\n)"
                "bmatrix" -> "[\n$inner\n]"
                "vmatrix" -> "|\n$inner\n|"
                "Vmatrix" -> "‖\n$inner\n‖"
                else -> inner
            }
        }

    // --- Fractions / roots (balanced-brace aware) ---------------------------

    /** Find the brace group starting at [open] (index of '{'); returns content + index after '}'. */
    private fun readGroup(s: String, open: Int): Pair<String, Int>? {
        if (open >= s.length || s[open] != '{') return null
        var depth = 0
        var i = open
        while (i < s.length) {
            when (s[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return Pair(s.substring(open + 1, i), i + 1)
                }
            }
            i++
        }
        return null // unbalanced: caller leaves text untouched
    }

    /** \frac{A}{B} -> A⁄B (parenthesized when an operand contains an operator). */
    fun expandFractions(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s.startsWith("\\frac", i) || s.startsWith("\\dfrac", i) || s.startsWith("\\tfrac", i)) {
                val cmdEnd = if (s.startsWith("\\dfrac", i)) i + 6 else if (s.startsWith("\\tfrac", i)) i + 6 else i + 5
                val num = readGroup(s, cmdEnd)
                val den = if (num != null) readGroup(s, num.second) else null
                if (num != null && den != null) {
                    out.append(fracText(format(num.first), format(den.first)))
                    i = den.second
                    continue
                }
            }
            out.append(s[i])
            i++
        }
        return out.toString()
    }

    private fun fracText(num: String, den: String): String {
        // U+2044 is the fraction slash this typesetter emits; a nested
        // fraction operand needs parens to stay unambiguous.
        fun needsParens(t: String) =
            (t.any { it in "+−-*/=<>≤≥≈≠±×÷^_ 	⁄" } || t.any { it == '\u2044' }) &&
                !(t.startsWith("(") && t.endsWith(")"))
        val n = num.trim()
        val d = den.trim()
        if (n.isEmpty() || d.isEmpty()) return "$n⁄$d"
        // Simple common cases stay compact: 1/2, a/b, x/y.
        if (n.length == 1 && d.length == 1) return "$n⁄$d"
        val nn = if (needsParens(n)) "($n)" else n
        val dd = if (needsParens(d)) "($d)" else d
        return "$nn⁄$dd"
    }

    /** \sqrt{x} -> √(x); \sqrt[n]{x} -> nth-root form (∛ for cubes). */
    fun expandRoots(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s.startsWith("\\sqrt", i)) {
                var j = i + 5
                var index: String? = null
                if (j < s.length && s[j] == '[') {
                    val close = s.indexOf(']', j)
                    if (close > 0) {
                        index = s.substring(j + 1, close).trim()
                        j = close + 1
                    }
                }
                val body = readGroup(s, j)
                if (body != null) {
                    val inner = format(body.first).trim()
                    val wrapped = if (inner.length == 1) inner else "($inner)"
                    out.append(
                        when (index) {
                            null, "" -> "√$wrapped"
                            "2" -> "√$wrapped"
                            "3" -> "∛$wrapped"
                            else -> "ⁿ√$wrapped".replace("ⁿ", rootIndexWord(index))
                        }
                    )
                    i = body.second
                    continue
                }
            }
            out.append(s[i])
            i++
        }
        return out.toString()
    }

    private fun rootIndexWord(index: String): String {
        val n = index.toLongOrNull()
        return if (n != null) toSuperscript(index) else "^($index)"
    }

    // --- Text commands / delimiters / symbols --------------------------------

    private val textCmd = Regex("\\\\(text|mathrm|operatorname|mathbf|mathit|mathrm)\\{([^{}]*)\\}")

    fun expandTextCommands(s: String): String {
        var t = s
        repeat(3) { t = textCmd.replace(t) { it.groupValues[2] } }
        return t
    }

    fun expandDelimiters(s: String): String {
        var t = s
        t = t.replace(Regex("\\\\left\\s*([(){}\\[\\]|.|/])"), "$1")
        t = t.replace(Regex("\\\\right\\s*([(){}\\[\\]|.|/])"), "$1")
        t = t.replace("\\left.", "").replace("\\right.", "")
        t = t.replace("\\{", "{").replace("\\}", "}")
        t = t.replace("\\|", "|").replace("\\/", "/")
        t = t.replace("( ", "(").replace(" )", ")")
        return t
    }

    private val symbols: Map<String, String> = mapOf(
        "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓",
        "approx" to "≈", "approxeq" to "≊", "neq" to "≠", "ne" to "≠",
        "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥",
        "lt" to "<", "gt" to ">", "ll" to "≪", "gg" to "≫",
        "infty" to "∞", "sum" to "∑", "prod" to "∏", "int" to "∫",
        "partial" to "∂", "nabla" to "∇", "ldots" to "…", "cdots" to "⋯",
        "vdots" to "⋮", "ddots" to "⋱",
        "to" to "→", "rightarrow" to "→", "leftarrow" to "←",
        "Rightarrow" to "⇒", "Leftarrow" to "⇐", "leftrightarrow" to "↔",
        "circ" to "∘", "degree" to "°", "customprime" to "′",
        "prime" to "′", "forall" to "∀", "exists" to "∃", "in" to "∈",
        "notin" to "∉", "subset" to "⊂", "cup" to "∪", "cap" to "∩",
        "sqrt" to "√", "surd" to "√",
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ",
        "epsilon" to "ε", "varepsilon" to "ɛ", "zeta" to "ζ", "eta" to "η",
        "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ",
        "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π",
        "varpi" to "ϖ", "rho" to "ρ", "varrho" to "ϱ", "sigma" to "σ",
        "varsigma" to "ς", "tau" to "τ", "upsilon" to "υ", "phi" to "φ",
        "varphi" to "ϕ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ",
        "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ",
        "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω"
    )

    fun expandSymbols(s: String): String =
        s.replace(Regex("\\\\([a-zA-Z]+)")) { m ->
            symbols[m.groupValues[1]] ?: " ${m.groupValues[1]} "
        }

    // --- Superscripts / subscripts -------------------------------------------

    private val superMap: Map<Char, String> = buildMap {
        "0123456789".forEachIndexed { i, c -> put(c, "⁰¹²³⁴⁵⁶⁷⁸⁹"[i].toString()) }
        mapOf(
            'a' to "ᵃ", 'b' to "ᵇ", 'c' to "ᶜ", 'd' to "ᵈ", 'e' to "ᵉ",
            'f' to "ᶠ", 'g' to "ᵍ", 'h' to "ʰ", 'i' to "ⁱ", 'j' to "ʲ",
            'k' to "ᵏ", 'l' to "ˡ", 'm' to "ᵐ", 'n' to "ⁿ", 'o' to "ᵒ",
            'p' to "ᵖ", 'r' to "ʳ", 's' to "ˢ", 't' to "ᵗ", 'u' to "ᵘ",
            'v' to "ᵛ", 'w' to "ʷ", 'x' to "ˣ", 'y' to "ʸ", 'z' to "ᶻ",
            'A' to "ᴬ", 'B' to "ᴮ", 'D' to "ᴰ", 'E' to "ᴱ", 'G' to "ᴳ",
            'H' to "ᴴ", 'I' to "ᴵ", 'J' to "ᴶ", 'K' to "ᴷ", 'L' to "ᴸ",
            'M' to "ᴹ", 'N' to "ᴺ", 'O' to "ᴼ", 'P' to "ᴾ", 'R' to "ᴿ",
            'T' to "ᵀ", 'U' to "ᵁ", 'W' to "ᵂ",
            '-' to "⁻", '+' to "⁺", '(' to "⁽", ')' to "⁾", '=' to "⁼"
        ).forEach { (k, v) -> put(k, v) }
    }

    private val subMap: Map<Char, String> = buildMap {
        "0123456789".forEachIndexed { i, c -> put(c, "₀₁₂₃₄₅₆₇₈₉"[i].toString()) }
        mapOf(
            'a' to "ₐ", 'e' to "ₑ", 'o' to "ₒ", 'x' to "ₓ", 'h' to "ₕ",
            'k' to "ₖ", 'l' to "ₗ", 'm' to "ₘ", 'n' to "ₙ", 'p' to "ₚ",
            's' to "ₛ", 't' to "ₜ", 'i' to "ᵢ", 'j' to "ⱼ", 'r' to "ᵣ",
            'u' to "ᵤ", 'v' to "ᵥ",
            '-' to "₋", '+' to "₊", '(' to "₍", ')' to "₎", '=' to "₌"
        ).forEach { (k, v) -> put(k, v) }
    }

    fun toSuperscript(s: String): String {
        val out = StringBuilder()
        for (c in s) {
            val mapped = superMap[c]
            if (mapped != null) out.append(mapped) else return "^($s)"
        }
        return out.toString()
    }

    fun toSubscript(s: String): String {
        val out = StringBuilder()
        for (c in s) {
            val mapped = subMap[c]
            if (mapped != null) out.append(mapped) else return "_($s)"
        }
        return out.toString()
    }

    fun expandScripts(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if ((c == '^' || c == '_') && i + 1 < s.length) {
                if (s[i + 1] == '{') {
                    val g = readGroup(s, i + 1)
                    if (g != null) {
                        // Recurse first so nested fractions/symbols resolve.
                        val inner = format(g.first)
                        out.append(if (c == '^') toSuperscript(inner) else toSubscript(inner))
                        i = g.second
                        continue
                    }
                } else {
                    val mapped = if (c == '^') superMap[s[i + 1]] else subMap[s[i + 1]]
                    if (mapped != null) {
                        out.append(mapped)
                        i += 2
                        continue
                    }
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    // --- Fallback ------------------------------------------------------------

    /** Unknown \commands degrade to their bare name — backslashes never reach the screen. */
    fun dropUnknownCommands(s: String): String =
        s.replace(Regex("\\\\([a-zA-Z]+)"), "$1")
}
