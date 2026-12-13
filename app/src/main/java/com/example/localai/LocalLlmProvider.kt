package com.example.localai

import kotlinx.coroutines.flow.Flow

/**
 * Local/offline text provider that plugs into Surge's existing provider
 * abstraction. The user selects "Local AI" like any cloud provider;
 * routing never silently falls back to the cloud.
 */
interface LocalLlmProvider {
    val isAvailable: Boolean
    suspend fun generate(prompt: String, system: String? = null): String
    fun stream(prompt: String, system: String? = null): Flow<String>
    suspend fun stop()
}

data class LocalModelInfo(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val installed: Boolean,
    val active: Boolean,
    val path: String? = null
)

enum class LocalModelState { IDLE, LOADING, READY, ERROR, NOT_INSTALLED }
