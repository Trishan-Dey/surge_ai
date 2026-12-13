package com.example.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseConfigTest {

    @Test
    fun bothPlaceholders_missing() {
        val missing = SupabaseConfig.missingKeysFor("MY_SUPABASE_PROJECT_URL", "MY_SUPABASE_ANON_PUBLISHABLE_KEY")
        assertEquals(2, missing.size)
        assertTrue(missing.contains("SUPABASE_URL"))
        assertTrue(missing.contains("SUPABASE_ANON_KEY"))
    }

    @Test
    fun blankValues_missing() {
        val missing = SupabaseConfig.missingKeysFor("", "")
        assertEquals(2, missing.size)
    }

    @Test
    fun emptyOnMissing_oneMissing() {
        val missing = SupabaseConfig.missingKeysFor("https://abc.supabase.co", "")
        assertEquals(listOf("SUPABASE_ANON_KEY"), missing)
    }

    @Test
    fun realLookingValues_configured() {
        val missing = SupabaseConfig.missingKeysFor(
            "https://abcdefghijklmnop.supabase.co",
            "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.place.holder"
        )
        assertTrue("expected configured, got missing: $missing", missing.isEmpty())
    }

    @Test
    fun templateJunk_missing() {
        val missing = SupabaseConfig.missingKeysFor(
            "YOUR_SUPABASE_PROJECT_URL",
            "supabase_anon_key_goes_here"
        )
        assertTrue(missing.contains("SUPABASE_URL"))
    }

    @Test
    fun anonKeyHolder_stillMissing() {
        // Explicitly protecting against the most common mistake: publishing an
        // anon "key" that is still the placeholder string.
        val missing = SupabaseConfig.missingKeysFor(
            "https://abc.supabase.co",
            "MY_SUPABASE_ANON_PUBLISHABLE_KEY"
        )
        assertTrue(missing.contains("SUPABASE_ANON_KEY"))
    }
}