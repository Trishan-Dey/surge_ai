package com.example.ui

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier

/**
 * Surge's single source of truth for system safe-area insetting.
 *
 * Under edge-to-edge (set by [enableEdgeToEdge] in MainActivity) content draws
 * behind the Android status bar and the gesture/3-button navigation bar. This
 * reserves the status-bar inset at the top and the navigation-bar inset at the
 * bottom for every full-screen surface, so nothing important is ever hidden
 * behind the system bars on either navigation mode.
 */
fun Modifier.surgeSafeArea(): Modifier =
    statusBarsPadding().navigationBarsPadding()