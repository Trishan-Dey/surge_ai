package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression tests for the automatic image-generation routing regex
 * ([matchImageGenerationPrompt]). These guard the "type 'create a picture of
 * X' in normal chat" feature so future edits to the trigger phrase list or
 * regex cannot silently break routing.
 */
class ImageGenerationPromptTest {

    @Test
    fun `matches picture request and extracts description`() {
        val result = matchImageGenerationPrompt("create a picture of a futuristic city")
        assertEquals("a futuristic city", result)
    }

    @Test
    fun `supports all documented trigger verbs`() {
        val verbs = listOf("generate", "create", "make", "draw", "paint", "design")
        verbs.forEach { verb ->
            val result = matchImageGenerationPrompt("$verb an image of a red fox")
            assertEquals("a red fox", result)
        }
    }

    @Test
    fun `supports alternative nouns for the target`() {
        val nouns = listOf("picture", "photo", "painting", "drawing", "illustration")
        nouns.forEach { noun ->
            val result = matchImageGenerationPrompt("make a $noun of a mountain")
            assertNotNull("expected match for noun '$noun'", result)
        }
    }

    @Test
    fun `is case insensitive and tolerates leading whitespace`() {
        val result = matchImageGenerationPrompt("  MAKE A PICTURE of a cat")
        assertEquals("a cat", result)
    }

    @Test
    fun `supports optional leading please`() {
        val result = matchImageGenerationPrompt("please draw a picture of a dog")
        assertEquals("a dog", result)
    }

    @Test
    fun `returns full trimmed text when description is empty`() {
        val result = matchImageGenerationPrompt("make a picture")
        assertEquals("make a picture", result)
    }

    @Test
    fun `does not match a plain question`() {
        assertNull(matchImageGenerationPrompt("what is the capital of France?"))
    }

    @Test
    fun `does not match a statement without a trigger verb`() {
        assertNull(matchImageGenerationPrompt("tell me about the ocean"))
    }

    @Test
    fun `does not match a trigger verb in the middle of a sentence`() {
        assertNull(matchImageGenerationPrompt("I would like you to create a report"))
    }

    @Test
    fun `does not match the word create used for non-image purposes`() {
        assertNull(matchImageGenerationPrompt("create a shopping list"))
    }

    @Test
    fun `does not match empty or blank input`() {
        assertNull(matchImageGenerationPrompt(""))
        assertNull(matchImageGenerationPrompt("   "))
    }
}
