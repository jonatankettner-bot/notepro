package com.gever.notepro

/**
 * A small mhchem-like `\ce{...}` for the formula tool (lessons round 7: Notability's LaTeX did not support
 * `\ce{[Co(NH3)6]^3+}`). Turns every `\ce{...}` into plain LaTeX that JLaTeXMath can draw:
 * upright element symbols, subscript counts, charges, coefficients, states and reaction arrows.
 *
 * Supported inside `\ce{}`: `H2O`, `2H2 + O2 -> 2H2O`, `[Co(NH3)6]^3+`, `SO4^2-`, `CrO4^{2-}`, `Na+`, `Cl-`,
 * `NH4+`, `e-`, `NaCl(s)`, `(aq)`, `CuSO4*5H2O` (`*` or `·` = hydrate dot), arrows `->`, `<-`, `<=>`, `<->`,
 * and a labelled arrow `->[Δ]`. Anything else (Greek letters, `\alpha`, numbers) passes through.
 */
object Chem {
    private val GREEK = mapOf('Δ' to "\\Delta ", 'α' to "\\alpha ", 'β' to "\\beta ", 'γ' to "\\gamma ", 'δ' to "\\delta ",
        'λ' to "\\lambda ", 'μ' to "\\mu ", 'π' to "\\pi ", 'σ' to "\\sigma ", 'θ' to "\\theta ", 'ν' to "\\nu ", '°' to "^{\\circ}")

    /** `\ce{}` expanded and typed Greek letters (Δ, α, μ ...) turned into their LaTeX commands. */
    fun expand(latex: String): String {
        val e = expandCe(latex)
        if (e.none { it in GREEK }) return e
        val sb = StringBuilder(); for (c in e) sb.append(GREEK[c] ?: c.toString()); return sb.toString()
    }

    /** Replaces every `\ce{...}` in [latex] (balanced braces) by plain LaTeX. */
    fun expandCe(latex: String): String {
        val out = StringBuilder(); var i = 0
        while (i < latex.length) {
            val k = latex.indexOf("\\ce{", i)
            if (k < 0) { out.append(latex, i, latex.length); break }
            out.append(latex, i, k)
            var depth = 1; var j = k + 4
            while (j < latex.length && depth > 0) { if (latex[j] == '{') depth++ else if (latex[j] == '}') depth--; j++ }
            val inner = latex.substring(k + 4, if (depth == 0) j - 1 else j)
            out.append("{").append(convert(inner)).append("}")
            i = j
        }
        return out.toString()
    }

    private val ARROWS = linkedMapOf("<=>" to "\\rightleftharpoons", "<->" to "\\leftrightarrow", "->" to "\\rightarrow", "<-" to "\\leftarrow")

    /** The inside of one `\ce{}`. */
    fun convert(s: String): String = tokens(s).joinToString(" ") { tok ->
        when {
            tok == "+" -> "+"
            tok in ARROWS -> ARROWS.getValue(tok)
            ARROWS.keys.any { tok.startsWith("$it[") && tok.endsWith("]") } -> {
                val a = ARROWS.keys.first { tok.startsWith("$it[") }
                val label = tok.substring(a.length + 1, tok.length - 1)
                "\\stackrel{\\mathrm{${label}}}{${if (a == "->") "\\longrightarrow" else ARROWS.getValue(a)}}"
            }
            tok.matches(Regex("\\((s|l|g|aq)\\)")) -> "\\,\\mathrm{$tok}"
            else -> species(tok)
        }
    }

    /** Splits at spaces, keeping a labelled arrow like `->[heat up]` in one piece. */
    private fun tokens(s: String): List<String> {
        val out = ArrayList<String>(); val cur = StringBuilder(); var bracket = 0
        for ((n, c) in s.withIndex()) {
            if (c == '[' && n > 0 && (s[n - 1] == '>' || s[n - 1] == '-')) bracket++
            if (c == ']' && bracket > 0) bracket--
            if (c.isWhitespace() && bracket == 0) { if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() } } else cur.append(c)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    /** One species: optional coefficient, then the formula with subscripts and an optional charge. */
    private fun species(t: String): String {
        if (t.startsWith("\\")) return t                       // a LaTeX command (\alpha ...)
        var i = 0
        val coef = StringBuilder()
        while (i < t.length && (t[i].isDigit() || (t[i] == '/' && coef.isNotEmpty()))) { coef.append(t[i]); i++ }
        if (i >= t.length) return t                              // just a number
        if (!(t[i].isLetter() || t[i] == '(' || t[i] == '[')) return t
        val body = StringBuilder()
        var prevAtom = false                                     // last char was a letter / closing bracket: digits = count
        while (i < t.length) {
            val c = t[i]
            when {
                c == '^' -> {                                    // explicit charge: ^3+, ^{2-}, ^-
                    i++
                    val ch = StringBuilder()
                    if (i < t.length && t[i] == '{') { i++; while (i < t.length && t[i] != '}') { ch.append(t[i]); i++ }; i++ }
                    else while (i < t.length && (t[i].isDigit() || t[i] == '+' || t[i] == '-')) { ch.append(t[i]); i++ }
                    body.append("^{").append(ch).append("}"); prevAtom = false; continue
                }
                (c == '+' || c == '-') && i == t.length - 1 && prevAtom || (c == '+' || c == '-') && i == t.length - 1 && body.isNotEmpty() -> {
                    body.append("^{").append(c).append("}")
                }
                c.isDigit() && prevAtom -> {
                    val n = StringBuilder(); while (i < t.length && t[i].isDigit()) { n.append(t[i]); i++ }
                    body.append("_{").append(n).append("}"); continue
                }
                c == '*' || c == '·' -> {                        // hydrate: CuSO4*5H2O
                    body.append("\\cdot ")
                    i++
                    val n = StringBuilder(); while (i < t.length && t[i].isDigit()) { n.append(t[i]); i++ }
                    body.append(n); prevAtom = false; continue
                }
                c.isLetter() || c == ')' || c == ']' -> { body.append(c); prevAtom = true }
                else -> { body.append(c); prevAtom = false }
            }
            i++
        }
        val coefTex = if (coef.isNotEmpty()) "$coef\\," else ""
        return "$coefTex\\mathrm{$body}"
    }
}
