package com.example.creative

import kotlinx.coroutines.flow.Flow

/**
 * Common interface for both video backends so chat routing picks one:
 * a self-hosted Agnes server ([VideoGenerationClient]) or Agnes cloud
 * directly with the user's own key ([DirectAgnesClient]).
 */
interface VideoBackend {
    fun generateAndDownload(
        context: android.content.Context,
        request: CreativeRequest.Video
    ): Flow<CreativeResult>
}
