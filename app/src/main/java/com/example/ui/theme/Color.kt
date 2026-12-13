package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * ---------------------------------------------------------------------
 * Surge colour system.
 *
 * Five permanent foundation colours build every surface in the app. They are
 * identical in all ten accent themes — only [ThemePack.accent] (and the tints
 * derived from it) changes. This is the whole palette; no screen should
 * introduce a sixth foundation colour.
 *
 *   Cloud White        #f0f2f0   primary text and icons
 *   Slate Grey         #5b5b5b   secondary / muted text
 *   Graphite Grey      #3e3f3e   borders and subtle surfaces
 *   Charcoal           #1e1e1e   cards, panels, elevated surfaces
 *   Deep Forest Black  #060c06   main application background
 * ---------------------------------------------------------------------
 */
object SurgePalette {
    val CloudWhite = Color(0xFFF0F2F0)
    val SlateGrey = Color(0xFF5B5B5B)
    val GraphiteGrey = Color(0xFF3E3F3E)
    val Charcoal = Color(0xFF1E1E1E)
    val DeepForestBlack = Color(0xFF060C06)

    /** Destructive red. Deliberately the palette's Crimson accent. */
    val Danger = Color(0xFFD34932)
}

data class ThemePack(
    val id: String,
    val displayName: String,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val border: Color,
    val accent: Color,
    val accentSoft: Color,       // subtle tint — user bubble, selection, highlight backgrounds
    val onAccent: Color,         // text/icon color on top of a solid accent fill
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val danger: Color
)

/**
 * Builds a pack from the permanent foundation colours. Nothing here depends on
 * the accent except the accent itself and the translucent tint derived from it,
 * which is what guarantees the five foundation colours never drift between
 * themes.
 */
private fun surgePack(id: String, displayName: String, accent: Color): ThemePack = ThemePack(
    id = id,
    displayName = displayName,
    background = SurgePalette.DeepForestBlack,
    surface = SurgePalette.Charcoal,
    // Graphite is the "subtle surface" token. Kept slightly translucent so
    // chips and rails read as lifted glass over the forest-black canvas
    // instead of heavy mid-grey blocks.
    surfaceVariant = SurgePalette.GraphiteGrey.copy(alpha = 0.42f),
    border = SurgePalette.GraphiteGrey.copy(alpha = 0.90f),
    accent = accent,
    accentSoft = lerp(SurgePalette.Charcoal, accent, 0.20f),
    onAccent = SurgePalette.DeepForestBlack,
    textPrimary = SurgePalette.CloudWhite,
    // A soft white tier keeps hierarchy without adding a new hue: primary
    // text is solid Cloud White, secondary is the same white at reduced
    // opacity, and muted text is the Slate Grey foundation colour.
    textSecondary = SurgePalette.CloudWhite.copy(alpha = 0.70f),
    textMuted = SurgePalette.SlateGrey,
    danger = SurgePalette.Danger
)

object ThemePacks {
    val Emerald = surgePack("EMERALD", "Emerald", Color(0xFF54C750))
    val Arctic = surgePack("ARCTIC", "Arctic", Color(0xFF90BBC7))
    val Sunset = surgePack("SUNSET", "Sunset", Color(0xFFEAB075))
    val Orchid = surgePack("ORCHID", "Orchid", Color(0xFFF286C9))
    val Amber = surgePack("AMBER", "Amber", Color(0xFFEEB349))
    val Iris = surgePack("IRIS", "Iris", Color(0xFF7974C3))
    val Olive = surgePack("OLIVE", "Olive", Color(0xFF949E42))
    val Teal = surgePack("TEAL", "Teal", Color(0xFF19978B))
    val NeonCyan = surgePack("NEON_CYAN", "Neon Cyan", Color(0xFF6DEAF9))
    val Crimson = surgePack("CRIMSON", "Crimson", Color(0xFFD34932))

    /** The exact ten selectable accent themes, in display order. */
    val all = listOf(
        Emerald, Arctic, Sunset, Orchid, Amber,
        Iris, Olive, Teal, NeonCyan, Crimson
    )

    val default: ThemePack = Emerald

    /**
     * Maps every previously stored accent id/name onto one of the ten current
     * themes, so existing users keep a sensible look instead of silently
     * resetting. Accepts current ids, display names and legacy names.
     */
    fun resolve(idOrLegacyName: String): ThemePack {
        val key = idOrLegacyName.trim().uppercase().replace(' ', '_')
        all.find { it.id == key }?.let { return it }
        all.find { it.displayName.uppercase().replace(' ', '_') == key }?.let { return it }
        return when (key) {
            // Cool blues / cyans.
            "MIDNIGHT", "BLUE", "SKY", "ELECTRIC_BLUE", "OCEAN", "CYAN" -> Arctic
            "NEON", "NEONCYAN" -> NeonCyan
            // Greens.
            "FOREST", "GREEN" -> Emerald
            "TEAL_GREEN" -> Teal
            // Warm.
            "SAND", "ORANGE" -> Sunset
            "GOLD", "YELLOW" -> Amber
            "RED" -> Crimson
            "ROSE", "PINK", "COSMIC", "COSMIC_PURPLE", "LAVENDER", "NEBULA" -> Orchid
            "AURORA", "PURPLE", "INDIGO" -> Iris
            "GRAPHITE", "MINIMAL_BLACK", "GREY", "GRAY" -> Olive
            else -> default
        }
    }
}
