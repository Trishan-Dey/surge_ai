package com.example.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MathTypesetterTest {

    @Test
    fun `brief example renders without dollars`() {
        val out = MathTypesetter.format("\$x^2 + 2x + 1 = 0\$")
        assertEquals("x² + 2x + 1 = 0", out)
        assertFalse(out.contains("$"))
    }

    @Test
    fun `display equation renders`() {
        assertEquals("E = mc²", MathTypesetter.format("\$\$E = mc^2\$\$"))
    }

    @Test
    fun `fractions compact and parenthesized`() {
        assertEquals("a⁄b", MathTypesetter.format("\\frac{a}{b}"))
        assertEquals("1⁄2", MathTypesetter.format("\\frac{1}{2}"))
        assertEquals("(a + b)⁄(c + d)", MathTypesetter.format("\\frac{a + b}{c + d}"))
        assertEquals("(x + 1)⁄2", MathTypesetter.format("\\frac{x + 1}{2}"))
    }

    @Test
    fun `nested fractions terminate`() {
        assertEquals("(a⁄b)⁄c", MathTypesetter.format("\\frac{\\frac{a}{b}}{c}"))
    }

    @Test
    fun `roots`() {
        assertEquals("√(x + 1)", MathTypesetter.format("\\sqrt{x + 1}"))
        assertEquals("√2", MathTypesetter.format("\\sqrt{2}"))
        assertEquals("∛x", MathTypesetter.format("\\sqrt[3]{x}"))
        assertEquals("⁴√x", MathTypesetter.format("\\sqrt[4]{x}"))
    }

    @Test
    fun `greek and symbols`() {
        assertEquals("α + β = γ", MathTypesetter.format("\\alpha + \\beta = \\gamma"))
        assertEquals("a × b ÷ c ± d", MathTypesetter.format("a \\times b \\div c \\pm d"))
        assertEquals("x ≤ y ≥ z ≠ w ≈ v", MathTypesetter.format("x \\leq y \\geq z \\neq w \\approx v"))
        assertEquals("∑ ∫ ∂ ∞ →", MathTypesetter.format("\\sum \\int \\partial \\infty \\to"))
    }

    @Test
    fun `subscripts`() {
        assertEquals("x₁ + H₂O", MathTypesetter.format("x_1 + H_2O"))
        assertEquals("aᵢ", MathTypesetter.format("a_i"))
    }

    @Test
    fun `text commands keep words`() {
        assertEquals("hello world", MathTypesetter.format("\\text{hello world}"))
    }

    @Test
    fun `delimiters simplify`() {
        assertEquals("(a + b)", MathTypesetter.format("\\left( a + b \\right)"))
    }

    @Test
    fun `matrix renders rows`() {
        val out = MathTypesetter.format("\\begin{bmatrix}a&b\\\\c&d\\end{bmatrix}")
        assertEquals("[\na  b\nc  d\n]", out)
    }

    @Test
    fun `unknown commands degrade gracefully`() {
        val out = MathTypesetter.format("\\foo{x} + 1")
        assertFalse(out.contains("\\"))
        assertFalse(out.contains("{"))
    }

    @Test
    fun `plain text passes through`() {
        assertEquals("hello world", MathTypesetter.format("hello world"))
        assertEquals("", MathTypesetter.format("  "))
    }
}
