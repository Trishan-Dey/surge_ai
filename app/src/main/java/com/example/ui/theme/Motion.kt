package com.example.ui.theme

import androidx.compose.animation.core.EaseInOutQuad
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.EaseOutBack
import androidx.compose.animation.core.FastOutSlowInEasing

/**
 * ---------------------------------------------------------------------
 * Surge's single motion language.
 *
 * Every duration and easing in the app should come from here instead of each
 * screen inventing its own milliseconds. One shared rhythm is what keeps
 * imperative-looking screens, ambient glows, popovers, and full-screen
 * transitions feeling like the same product; hardcoded `tween(123)`
 * numbers are the opposite of that and are exactly what this file exists
 * to eliminate.
 *
 * Tiers, in order of energy:
 *  - Micro   : tactile response that must feel instant (presses, toggles).
 *  - Fast    : small popovers, collapsible rows, tool trays.
 *  - Standard: the default transition for most panels and surfaces.
 *  - Screen  : whole-destination navigation.
 *  - Entrance: hero choreography (splash, ambient warm-in) — slow and deliberate.
 *  - Ambient : one half-cycle of a continuous breathe/pulse loop.
 *
 * All values are chosen so animations "lean in" quickly and settle gently
 * (FastOutSlowIn for chrome, symmetric EaseInOutQuad for ambient loops),
 * which reads as smooth rather than snappy-or-sluggish.
 * ---------------------------------------------------------------------
 */
object SurgeMotion {
    /** 120 ms — instant, tactile feedback. */
    const val MicroMs = 120

    /** 180 ms — quick utility motion (menus, tool trays, collapsibles). */
    const val FastMs = 180

    /** 220 ms — the standard transition for most panels and surfaces. */
    const val StandardMs = 220

    /** 300 ms — full-destination navigation transitions. */
    const val ScreenMs = 300

    /** 1200 ms — hero/entrance choreography (splash, ambient fade-in). */
    const val EntranceMs = 1200

    /** 1000 ms — one half-cycle of a continuous breathe/pulse loop. */
    const val AmbientMs = 1000

    /** Default easing: fast start, gentle settle — most chrome motion. */
    val EaseStandard: Easing = FastOutSlowInEasing

    /** Symmetric, organic ease for continuous ambient loops. */
    val EaseAmbient: Easing = EaseInOutQuad

    /** Overshoot ease for celebratory pops (splash scale). */
    val EasePop: Easing = EaseOutBack
}