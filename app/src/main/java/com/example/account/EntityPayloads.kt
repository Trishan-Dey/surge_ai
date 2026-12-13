package com.example.account

import com.example.data.ChatMessage
import com.example.data.Conversation
import com.example.data.LibraryFile
import com.example.data.LongTermMemory
import com.example.data.SavedResponse
import org.json.JSONObject

/**
 * Maps app entities <-> opaque JSON payloads for sync. Kept as plain functions
 * so each entity's wire format is centralized. org.json (Android SDK) is used
 * here at the platform layer; the pure merge engine never touches JSON.
 */
object EntityPayloads {

    fun encodeConversation(c: Conversation): String = JSONObject()
        .put("title", c.title)
        .put("creationDate", c.creationDate)
        .put("lastModifiedDate", c.lastModifiedDate)
        .put("isPinned", c.isPinned)
        .put("isFavorite", c.isFavorite)
        .put("isArchived", c.isArchived)
        .put("aiProvider", c.aiProvider)
        .put("modelUsed", c.modelUsed)
        .put("messageCount", c.messageCount)
        .put("folderName", c.folderName)
        .put("workspace", c.workspace)
        .toString()

    fun decodeConversation(id: Int, json: String): Conversation {
        val o = JSONObject(json)
        return Conversation(
            id = id,
            title = o.optString("title", ""),
            creationDate = o.optLong("creationDate", System.currentTimeMillis()),
            lastModifiedDate = o.optLong("lastModifiedDate", System.currentTimeMillis()),
            isPinned = o.optBoolean("isPinned"),
            isFavorite = o.optBoolean("isFavorite"),
            isArchived = o.optBoolean("isArchived"),
            aiProvider = o.optString("aiProvider", "Google Gemini"),
            modelUsed = o.optString("modelUsed", "gemini-3.5-flash"),
            messageCount = o.optInt("messageCount", 0),
            folderName = o.optString("folderName", "General"),
            workspace = o.optString("workspace", "Cybertronics")
        )
    }

    fun encodeMessage(m: ChatMessage): String = JSONObject()
        .put("conversationId", m.conversationId)
        .put("role", m.role)
        .put("text", m.text)
        .put("timestamp", m.timestamp)
        .put("isOnlineModel", m.isOnlineModel)
        .put("filePath", m.filePath)
        .put("imagePath", m.imagePath)
        .put("sources", m.sources)
        .put("isBookmarked", m.isBookmarked)
        .toString()

    fun decodeMessage(id: Int, json: String): ChatMessage {
        val o = JSONObject(json)
        return ChatMessage(
            id = id,
            conversationId = o.optInt("conversationId", 0),
            role = o.optString("role", "user"),
            text = o.optString("text", ""),
            timestamp = o.optLong("timestamp", System.currentTimeMillis()),
            isOnlineModel = o.optBoolean("isOnlineModel", true),
            filePath = o.optString("filePath", null),
            imagePath = o.optString("imagePath", null),
            sources = o.optString("sources", null),
            isBookmarked = o.optBoolean("isBookmarked")
        )
    }

    fun encodeMemory(m: LongTermMemory): String = JSONObject()
        .put("content", m.content)
        .put("timestamp", m.timestamp)
        .put("sourceConversationId", m.sourceConversationId)
        .put("category", m.category)
        .toString()

    fun decodeMemory(id: Int, json: String): LongTermMemory {
        val o = JSONObject(json)
        return LongTermMemory(
            id = id,
            content = o.optString("content", ""),
            timestamp = o.optLong("timestamp", System.currentTimeMillis()),
            sourceConversationId = if (o.isNull("sourceConversationId") && !o.has("sourceConversationId")) null else o.optInt("sourceConversationId"),
            category = o.optString("category", "General").ifBlank { "General" }
        )
    }

    fun encodeSavedResponse(r: SavedResponse): String = JSONObject()
        .put("workspace", r.workspace)
        .put("title", r.title)
        .put("text", r.text)
        .put("provider", r.provider)
        .put("timestamp", r.timestamp)
        .put("modelUsed", r.modelUsed)
        .toString()

    fun decodeSavedResponse(id: Int, json: String): SavedResponse {
        val o = JSONObject(json)
        return SavedResponse(
            id = id,
            workspace = o.optString("workspace", "Cybertronics"),
            title = o.optString("title", ""),
            text = o.optString("text", ""),
            provider = o.optString("provider", ""),
            timestamp = o.optLong("timestamp", System.currentTimeMillis()),
            modelUsed = o.optString("modelUsed", "gemini-3.5-flash")
        )
    }

    fun encodeLibraryFile(f: LibraryFile): String = JSONObject()
        .put("conversationId", f.conversationId)
        .put("fileName", f.fileName)
        .put("mimeType", f.mimeType)
        .put("fileSizeKb", f.fileSizeKb)
        .put("timestamp", f.timestamp)
        .toString()

    fun decodeLibraryFile(id: Int, json: String): LibraryFile {
        val o = JSONObject(json)
        return LibraryFile(
            id = id,
            conversationId = o.optInt("conversationId", 0),
            fileName = o.optString("fileName", ""),
            mimeType = o.optString("mimeType", ""),
            fileSizeKb = o.optDouble("fileSizeKb", 0.0),
            timestamp = o.optLong("timestamp", System.currentTimeMillis())
        )
    }
}
