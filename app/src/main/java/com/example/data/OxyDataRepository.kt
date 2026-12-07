package com.example.data

import android.content.Context
import android.util.Log
import com.example.data.model.AccentColorKey
import com.example.data.model.AgentPersona
import com.example.data.model.AgentTraceStep
import com.example.data.model.ChatMessage
import com.example.data.model.CitedSource
import com.example.data.model.Conversation
import com.example.data.model.MemoryFact
import com.example.data.model.OxyToolMode
import com.example.data.model.PromptTemplate
import com.example.data.model.TokenUsageSnapshot
import com.google.firebase.Timestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Date
import java.util.UUID

interface OxyDataRepository {
    fun observeConversations(): Flow<List<Conversation>>
    suspend fun createConversation(
        title: String,
        personaId: String,
        lastMessagePreview: String = ""
    ): Result<String>

    suspend fun updateConversationMeta(
        conversationId: String,
        title: String? = null,
        personaId: String? = null,
        pinned: Boolean? = null,
        lastMessagePreview: String? = null
    ): Result<Unit>

    suspend fun deleteConversation(conversationId: String): Result<Unit>
    suspend fun clearAllConversations(): Result<Unit>

    fun observeMessages(conversationId: String): Flow<List<ChatMessage>>
    suspend fun addMessage(
        conversationId: String,
        role: String,
        content: String,
        toolMode: OxyToolMode,
        engineUsed: String,
        attachmentSummary: String? = null,
        traceSteps: List<AgentTraceStep> = emptyList(),
        sources: List<CitedSource> = emptyList()
    ): Result<String>

    suspend fun updateMessageContent(
        conversationId: String,
        messageId: String,
        newContent: String
    ): Result<Unit>

    suspend fun updateMessageBranches(
        conversationId: String,
        messageId: String,
        branches: List<com.example.data.model.MessageBranch>,
        activeBranchIndex: Int
    ): Result<Unit>

    suspend fun deleteMessages(
        conversationId: String,
        messageIds: List<String>
    ): Result<Unit>

    fun observePersonas(): Flow<List<AgentPersona>>
    suspend fun savePersona(
        existingId: String?,
        name: String,
        tagline: String,
        systemPrompt: String,
        defaultToolMode: OxyToolMode,
        accentColorKey: AccentColorKey
    ): Result<String>

    suspend fun deletePersona(personaId: String): Result<Unit>

    fun observeTemplates(): Flow<List<PromptTemplate>>
    suspend fun saveTemplate(
        existingId: String?,
        title: String,
        category: String,
        promptText: String,
        recommendedTool: OxyToolMode
    ): Result<String>

    suspend fun deleteTemplate(templateId: String): Result<Unit>

    fun observeMemories(): Flow<List<MemoryFact>>
    suspend fun addMemory(fact: String, category: String): Result<String>
    suspend fun toggleMemory(memoryId: String, enabled: Boolean): Result<Unit>
    suspend fun deleteMemory(memoryId: String): Result<Unit>

    suspend fun exportWorkspaceJson(): Result<String>
    suspend fun importWorkspaceJson(rawJson: String): Result<Int>

    // Cloud-synced token usage counters (Gmail / Google account)
    fun observeCloudTokenUsage(): Flow<TokenUsageSnapshot?> = flowOf(null)
    suspend fun syncTokenUsageSnapshot(snapshot: TokenUsageSnapshot): Result<Unit> = Result.success(Unit)
    suspend fun recordCloudTokenUsageDelta(
        inputTokens: Int,
        outputTokens: Int,
        todayDateKey: String
    ): Result<TokenUsageSnapshot?> = Result.success(null)
}

/**
 * Pure on-device repository used when running OXY 4.1 in Guest Mode without login.
 * Makes zero Firestore calls and persists guest data locally in app-private storage.
 */
class OxyLocalGuestRepository(
    context: Context,
    storeFileName: String = "oxy_guest_store.json"
) : OxyDataRepository {
    private val storageFile = File(context.applicationContext.filesDir, storeFileName)
    private val mutex = Mutex()

    private val conversationsFlow = MutableStateFlow<List<Conversation>>(emptyList())
    private val messagesByConvFlow = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
    private val personasFlow = MutableStateFlow<List<AgentPersona>>(emptyList())
    private val templatesFlow = MutableStateFlow<List<PromptTemplate>>(emptyList())
    private val memoriesFlow = MutableStateFlow<List<MemoryFact>>(emptyList())

    init {
        loadFromDisk()
    }

    override fun observeConversations(): Flow<List<Conversation>> =
        conversationsFlow.map { list ->
            list.sortedWith(
                compareByDescending<Conversation> { it.pinned }
                    .thenByDescending { it.updatedAt?.seconds ?: 0L }
            )
        }

    override suspend fun createConversation(
        title: String,
        personaId: String,
        lastMessagePreview: String
    ): Result<String> = mutex.withLock {
        val now = Timestamp(Date())
        val id = "guest_conv_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val conv = Conversation(
            id = id,
            userId = "guest",
            title = title.trim().ifBlank { "New Conversation" }.take(160),
            personaId = personaId.trim().ifBlank { "builtin_oxy_core" }.take(80),
            pinned = false,
            lastMessagePreview = lastMessagePreview.trim().take(300),
            createdAt = now,
            updatedAt = now
        )
        conversationsFlow.value = listOf(conv) + conversationsFlow.value
        persistToDisk()
        Result.success(id)
    }

    override suspend fun updateConversationMeta(
        conversationId: String,
        title: String?,
        personaId: String?,
        pinned: Boolean?,
        lastMessagePreview: String?
    ): Result<Unit> = mutex.withLock {
        val now = Timestamp(Date())
        conversationsFlow.value = conversationsFlow.value.map { conv ->
            if (conv.id == conversationId) {
                conv.copy(
                    title = title?.trim()?.takeIf { it.isNotBlank() }?.take(160) ?: conv.title,
                    personaId = personaId?.trim()?.takeIf { it.isNotBlank() }?.take(80) ?: conv.personaId,
                    pinned = pinned ?: conv.pinned,
                    lastMessagePreview = lastMessagePreview?.trim()?.take(300) ?: conv.lastMessagePreview,
                    updatedAt = now
                )
            } else conv
        }
        persistToDisk()
        Result.success(Unit)
    }

    override suspend fun deleteConversation(conversationId: String): Result<Unit> = mutex.withLock {
        conversationsFlow.value = conversationsFlow.value.filterNot { it.id == conversationId }
        messagesByConvFlow.value = messagesByConvFlow.value - conversationId
        persistToDisk()
        Result.success(Unit)
    }

    override suspend fun clearAllConversations(): Result<Unit> = mutex.withLock {
        conversationsFlow.value = emptyList()
        messagesByConvFlow.value = emptyMap()
        persistToDisk()
        Result.success(Unit)
    }

    override fun observeMessages(conversationId: String): Flow<List<ChatMessage>> =
        messagesByConvFlow.map { it[conversationId].orEmpty() }

    override suspend fun addMessage(
        conversationId: String,
        role: String,
        content: String,
        toolMode: OxyToolMode,
        engineUsed: String,
        attachmentSummary: String?,
        traceSteps: List<AgentTraceStep>,
        sources: List<CitedSource>
    ): Result<String> = mutex.withLock {
        val now = Timestamp(Date())
        val id = "guest_msg_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val msg = ChatMessage(
            id = id,
            userId = "guest",
            role = if (role == "assistant") "assistant" else "user",
            content = content.trim().ifBlank { "(empty)" }.take(50000),
            toolMode = toolMode.name,
            engineUsed = engineUsed.take(80),
            attachmentSummary = attachmentSummary?.trim()?.takeIf { it.isNotBlank() }?.take(300),
            traceSteps = traceSteps.take(20).map { it.toMap() },
            sources = sources.take(20).map { it.toMap() },
            branches = if (role == "assistant") {
                listOf(
                    com.example.data.model.MessageBranch(
                        content = content.trim().ifBlank { "(empty)" }.take(50000),
                        engineUsed = engineUsed.take(80),
                        traceSteps = traceSteps.take(20).map { it.toMap() },
                        sources = sources.take(20).map { it.toMap() },
                        createdAtMs = System.currentTimeMillis()
                    ).toMap()
                )
            } else {
                emptyList()
            },
            activeBranchIndex = 0,
            createdAt = now
        )
        val currentList = messagesByConvFlow.value[conversationId].orEmpty()
        messagesByConvFlow.value = messagesByConvFlow.value + (conversationId to (currentList + msg))
        persistToDisk()
        Result.success(id)
    }

    override suspend fun updateMessageContent(
        conversationId: String,
        messageId: String,
        newContent: String
    ): Result<Unit> = mutex.withLock {
        val clean = newContent.trim().take(50000)
        if (clean.isBlank()) return@withLock Result.failure(IllegalArgumentException("Message content cannot be blank"))
        val currentList = messagesByConvFlow.value[conversationId].orEmpty()
        val updated = currentList.map { msg ->
            if (msg.id == messageId) {
                val existingBranches = msg.parsedBranches().toMutableList()
                val updatedBranches = if (existingBranches.isNotEmpty()) {
                    val idx = msg.activeBranchIndex.coerceIn(0, existingBranches.lastIndex)
                    existingBranches[idx] = existingBranches[idx].copy(content = clean)
                    existingBranches.map { it.toMap() }
                } else {
                    msg.branches
                }
                msg.copy(content = clean, branches = updatedBranches)
            } else msg
        }
        messagesByConvFlow.value = messagesByConvFlow.value + (conversationId to updated)
        persistToDisk()
        Result.success(Unit)
    }

    override suspend fun updateMessageBranches(
        conversationId: String,
        messageId: String,
        branches: List<com.example.data.model.MessageBranch>,
        activeBranchIndex: Int
    ): Result<Unit> = mutex.withLock {
        if (branches.isEmpty()) return@withLock Result.failure(IllegalArgumentException("Branches cannot be empty"))
        val safeIdx = activeBranchIndex.coerceIn(0, branches.lastIndex)
        val active = branches[safeIdx]
        val currentList = messagesByConvFlow.value[conversationId].orEmpty()
        val updated = currentList.map { msg ->
            if (msg.id == messageId) {
                msg.copy(
                    content = active.content,
                    engineUsed = active.engineUsed,
                    traceSteps = active.traceSteps,
                    sources = active.sources,
                    branches = branches.map { it.toMap() },
                    activeBranchIndex = safeIdx
                )
            } else msg
        }
        messagesByConvFlow.value = messagesByConvFlow.value + (conversationId to updated)
        persistToDisk()
        Result.success(Unit)
    }

    override suspend fun deleteMessages(
        conversationId: String,
        messageIds: List<String>
    ): Result<Unit> = mutex.withLock {
        if (messageIds.isEmpty()) return@withLock Result.success(Unit)
        val toDelete = messageIds.toSet()
        val currentList = messagesByConvFlow.value[conversationId].orEmpty()
        messagesByConvFlow.value = messagesByConvFlow.value + (conversationId to currentList.filterNot { it.id in toDelete })
        persistToDisk()
        Result.success(Unit)
    }

    override fun observePersonas(): Flow<List<AgentPersona>> = personasFlow

    override suspend fun savePersona(
        existingId: String?,
        name: String,
        tagline: String,
        systemPrompt: String,
        defaultToolMode: OxyToolMode,
        accentColorKey: AccentColorKey
    ): Result<String> = mutex.withLock {
        val cleanName = name.trim().take(80)
        val cleanPrompt = systemPrompt.trim().take(4000)
        if (cleanName.isBlank() || cleanPrompt.isBlank()) {
            return@withLock Result.failure(IllegalArgumentException("Name and system prompt are required"))
        }
        val now = Timestamp(Date())
        if (existingId.isNullOrBlank()) {
            val id = "guest_persona_${UUID.randomUUID().toString().replace("-", "").take(10)}"
            val persona = AgentPersona(
                id = id,
                userId = "guest",
                name = cleanName,
                tagline = tagline.trim().take(160),
                systemPrompt = cleanPrompt,
                defaultToolMode = defaultToolMode.name,
                accentColorKey = accentColorKey.name,
                builtIn = false,
                createdAt = now,
                updatedAt = now
            )
            personasFlow.value = listOf(persona) + personasFlow.value
            persistToDisk()
            Result.success(id)
        } else {
            personasFlow.value = personasFlow.value.map { p ->
                if (p.id == existingId) {
                    p.copy(
                        name = cleanName,
                        tagline = tagline.trim().take(160),
                        systemPrompt = cleanPrompt,
                        defaultToolMode = defaultToolMode.name,
                        accentColorKey = accentColorKey.name,
                        updatedAt = now
                    )
                } else p
            }
            persistToDisk()
            Result.success(existingId)
        }
    }

    override suspend fun deletePersona(personaId: String): Result<Unit> = mutex.withLock {
        personasFlow.value = personasFlow.value.filterNot { it.id == personaId }
        persistToDisk()
        Result.success(Unit)
    }

    override fun observeTemplates(): Flow<List<PromptTemplate>> = templatesFlow

    override suspend fun saveTemplate(
        existingId: String?,
        title: String,
        category: String,
        promptText: String,
        recommendedTool: OxyToolMode
    ): Result<String> = mutex.withLock {
        val cleanTitle = title.trim().take(100)
        val cleanPrompt = promptText.trim().take(4000)
        if (cleanTitle.isBlank() || cleanPrompt.isBlank()) {
            return@withLock Result.failure(IllegalArgumentException("Title and prompt text are required"))
        }
        val now = Timestamp(Date())
        if (existingId.isNullOrBlank()) {
            val id = "guest_tpl_${UUID.randomUUID().toString().replace("-", "").take(10)}"
            val tpl = PromptTemplate(
                id = id,
                userId = "guest",
                title = cleanTitle,
                category = category.trim().ifBlank { "General" }.take(40),
                promptText = cleanPrompt,
                recommendedTool = recommendedTool.name,
                builtIn = false,
                createdAt = now
            )
            templatesFlow.value = listOf(tpl) + templatesFlow.value
            persistToDisk()
            Result.success(id)
        } else {
            templatesFlow.value = templatesFlow.value.map { t ->
                if (t.id == existingId) {
                    t.copy(
                        title = cleanTitle,
                        category = category.trim().ifBlank { "General" }.take(40),
                        promptText = cleanPrompt,
                        recommendedTool = recommendedTool.name
                    )
                } else t
            }
            persistToDisk()
            Result.success(existingId)
        }
    }

    override suspend fun deleteTemplate(templateId: String): Result<Unit> = mutex.withLock {
        templatesFlow.value = templatesFlow.value.filterNot { it.id == templateId }
        persistToDisk()
        Result.success(Unit)
    }

    override fun observeMemories(): Flow<List<MemoryFact>> = memoriesFlow

    override suspend fun addMemory(fact: String, category: String): Result<String> = mutex.withLock {
        val cleanFact = fact.trim().take(500)
        if (cleanFact.isBlank()) {
            return@withLock Result.failure(IllegalArgumentException("Memory fact cannot be blank"))
        }
        val id = "guest_mem_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val mem = MemoryFact(
            id = id,
            userId = "guest",
            fact = cleanFact,
            category = category.trim().ifBlank { "Preference" }.take(40),
            enabled = true,
            createdAt = Timestamp(Date())
        )
        memoriesFlow.value = listOf(mem) + memoriesFlow.value
        persistToDisk()
        Result.success(id)
    }

    override suspend fun toggleMemory(memoryId: String, enabled: Boolean): Result<Unit> = mutex.withLock {
        memoriesFlow.value = memoriesFlow.value.map { mem ->
            if (mem.id == memoryId) mem.copy(enabled = enabled) else mem
        }
        persistToDisk()
        Result.success(Unit)
    }

    override suspend fun deleteMemory(memoryId: String): Result<Unit> = mutex.withLock {
        memoriesFlow.value = memoriesFlow.value.filterNot { it.id == memoryId }
        persistToDisk()
        Result.success(Unit)
    }

    override suspend fun exportWorkspaceJson(): Result<String> = mutex.withLock {
        runCatching { buildWorkspaceJson().toString(2) }
    }

    override suspend fun importWorkspaceJson(rawJson: String): Result<Int> = mutex.withLock {
        runCatching {
            val root = JSONObject(rawJson)
            var importedCount = 0

            val convArr = root.optJSONArray("conversations")
            val msgsObj = root.optJSONObject("messages")
            val existingConvIds = conversationsFlow.value.map { it.id }.toMutableSet()
            val newConvs = conversationsFlow.value.toMutableList()
            val newMsgs = messagesByConvFlow.value.toMutableMap()

            if (convArr != null) {
                for (i in 0 until convArr.length()) {
                    val o = convArr.getJSONObject(i)
                    val id = o.optString("id").ifBlank { "imp_${UUID.randomUUID().toString().take(8)}" }
                    if (id !in existingConvIds) {
                        existingConvIds.add(id)
                        newConvs.add(
                            Conversation(
                                id = id,
                                userId = "guest",
                                title = o.optString("title", "Imported Chat"),
                                personaId = o.optString("personaId", "builtin_oxy_core"),
                                pinned = o.optBoolean("pinned", false),
                                lastMessagePreview = o.optString("lastMessagePreview"),
                                createdAt = Timestamp(o.optLong("createdAtSec", System.currentTimeMillis() / 1000L), 0),
                                updatedAt = Timestamp(o.optLong("updatedAtSec", System.currentTimeMillis() / 1000L), 0)
                            )
                        )
                        importedCount++
                        val mArr = msgsObj?.optJSONArray(id)
                        if (mArr != null) {
                            newMsgs[id] = parseMessagesArray(mArr)
                        }
                    }
                }
            }
            conversationsFlow.value = newConvs
            messagesByConvFlow.value = newMsgs

            val existingPersonaIds = personasFlow.value.map { it.id }.toMutableSet()
            val newPersonas = personasFlow.value.toMutableList()
            val pArr = root.optJSONArray("personas")
            if (pArr != null) {
                for (i in 0 until pArr.length()) {
                    val o = pArr.getJSONObject(i)
                    val id = o.optString("id")
                    if (id.isNotBlank() && id !in existingPersonaIds && o.optString("name").isNotBlank()) {
                        existingPersonaIds.add(id)
                        newPersonas.add(
                            AgentPersona(
                                id = id,
                                userId = "guest",
                                name = o.optString("name"),
                                tagline = o.optString("tagline"),
                                systemPrompt = o.optString("systemPrompt"),
                                defaultToolMode = o.optString("defaultToolMode", OxyToolMode.AUTO.name),
                                accentColorKey = o.optString("accentColorKey", AccentColorKey.CYAN.name),
                                builtIn = false,
                                updatedAt = Timestamp(o.optLong("updatedAtSec", 0L), 0)
                            )
                        )
                        importedCount++
                    }
                }
            }
            personasFlow.value = newPersonas

            val existingMemFacts = memoriesFlow.value.map { it.fact }.toMutableSet()
            val newMems = memoriesFlow.value.toMutableList()
            val mArr = root.optJSONArray("memories")
            if (mArr != null) {
                for (i in 0 until mArr.length()) {
                    val o = mArr.getJSONObject(i)
                    val fact = o.optString("fact")
                    if (fact.isNotBlank() && fact !in existingMemFacts) {
                        existingMemFacts.add(fact)
                        newMems.add(
                            MemoryFact(
                                id = o.optString("id").ifBlank { "imp_mem_${UUID.randomUUID().toString().take(8)}" },
                                userId = "guest",
                                fact = fact,
                                category = o.optString("category", "Preference"),
                                enabled = o.optBoolean("enabled", true)
                            )
                        )
                        importedCount++
                    }
                }
            }
            memoriesFlow.value = newMems

            persistToDisk()
            importedCount
        }
    }

    private fun buildWorkspaceJson(): JSONObject {
        val root = JSONObject()
        root.put("schema", "oxy-4.1-workspace-v1")
        root.put("exportedAtSec", System.currentTimeMillis() / 1000L)
        root.put("conversations", JSONArray().apply {
            conversationsFlow.value.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id)
                    put("title", c.title)
                    put("personaId", c.personaId)
                    put("pinned", c.pinned)
                    put("lastMessagePreview", c.lastMessagePreview)
                    put("createdAtSec", c.createdAt?.seconds ?: 0L)
                    put("updatedAtSec", c.updatedAt?.seconds ?: 0L)
                })
            }
        })

        val msgsObj = JSONObject()
        messagesByConvFlow.value.forEach { (convId, msgs) ->
            msgsObj.put(convId, JSONArray().apply {
                msgs.forEach { m ->
                    put(JSONObject().apply {
                        put("id", m.id)
                        put("role", m.role)
                        put("content", m.content)
                        put("toolMode", m.toolMode)
                        put("engineUsed", m.engineUsed)
                        if (m.attachmentSummary != null) put("attachmentSummary", m.attachmentSummary)
                        put("traceSteps", JSONArray().apply {
                            m.parsedTraceSteps().forEach { s ->
                                put(JSONObject().apply {
                                    put("title", s.title)
                                    put("detail", s.detail)
                                    put("status", s.status.name)
                                    put("durationMs", s.durationMs)
                                })
                            }
                        })
                        put("sources", JSONArray().apply {
                            m.parsedSources().forEach { s ->
                                put(JSONObject().apply {
                                    put("title", s.title)
                                    put("url", s.url)
                                })
                            }
                        })
                        if (m.branches.isNotEmpty()) {
                            put("activeBranchIndex", m.activeBranchIndex)
                            put("branches", JSONArray().apply {
                                m.parsedBranches().forEach { b ->
                                    put(JSONObject().apply {
                                        put("content", b.content)
                                        put("engineUsed", b.engineUsed)
                                        put("createdAtMs", b.createdAtMs)
                                    })
                                }
                            })
                        }
                        put("createdAtSec", m.createdAt?.seconds ?: 0L)
                    })
                }
            })
        }
        root.put("messages", msgsObj)

        root.put("personas", JSONArray().apply {
            personasFlow.value.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("tagline", p.tagline)
                    put("systemPrompt", p.systemPrompt)
                    put("defaultToolMode", p.defaultToolMode)
                    put("accentColorKey", p.accentColorKey)
                    put("updatedAtSec", p.updatedAt?.seconds ?: 0L)
                })
            }
        })

        root.put("templates", JSONArray().apply {
            templatesFlow.value.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id)
                    put("title", t.title)
                    put("category", t.category)
                    put("promptText", t.promptText)
                    put("recommendedTool", t.recommendedTool)
                })
            }
        })

        root.put("memories", JSONArray().apply {
            memoriesFlow.value.forEach { mem ->
                put(JSONObject().apply {
                    put("id", mem.id)
                    put("fact", mem.fact)
                    put("category", mem.category)
                    put("enabled", mem.enabled)
                })
            }
        })
        return root
    }

    private fun parseMessagesArray(arr: JSONArray): List<ChatMessage> {
        val list = mutableListOf<ChatMessage>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val steps = mutableListOf<Map<String, Any?>>()
            val stepArr = o.optJSONArray("traceSteps")
            if (stepArr != null) {
                for (j in 0 until stepArr.length()) {
                    val s = stepArr.getJSONObject(j)
                    steps.add(
                        mapOf(
                            "title" to s.optString("title"),
                            "detail" to s.optString("detail"),
                            "status" to s.optString("status", "DONE"),
                            "durationMs" to s.optLong("durationMs", 0L)
                        )
                    )
                }
            }
            val srcs = mutableListOf<Map<String, Any?>>()
            val srcArr = o.optJSONArray("sources")
            if (srcArr != null) {
                for (j in 0 until srcArr.length()) {
                    val s = srcArr.getJSONObject(j)
                    srcs.add(mapOf("title" to s.optString("title"), "url" to s.optString("url")))
                }
            }
            val parsedBranches = mutableListOf<Map<String, Any?>>()
            val brArr = o.optJSONArray("branches")
            if (brArr != null) {
                for (j in 0 until brArr.length()) {
                    val b = brArr.getJSONObject(j)
                    parsedBranches.add(
                        mapOf(
                            "content" to b.optString("content"),
                            "engineUsed" to b.optString("engineUsed"),
                            "createdAtMs" to b.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
            list.add(
                ChatMessage(
                    id = o.optString("id"),
                    userId = "guest",
                    role = o.optString("role", "user"),
                    content = o.optString("content"),
                    toolMode = o.optString("toolMode", OxyToolMode.AUTO.name),
                    engineUsed = o.optString("engineUsed"),
                    attachmentSummary = o.optString("attachmentSummary").takeIf { it.isNotBlank() },
                    traceSteps = steps,
                    sources = srcs,
                    branches = parsedBranches,
                    activeBranchIndex = o.optInt("activeBranchIndex", 0),
                    createdAt = Timestamp(o.optLong("createdAtSec", 0L), 0)
                )
            )
        }
        return list
    }

    private suspend fun persistToDisk() = withContext(Dispatchers.IO) {
        runCatching {
            storageFile.writeText(buildWorkspaceJson().toString())
        }.onFailure { e ->
            Log.w("OxyGuestStore", "Failed to save guest state locally", e)
        }
    }

    private fun loadFromDisk() {
        if (!storageFile.exists()) return
        runCatching {
            val root = JSONObject(storageFile.readText())

            val convs = mutableListOf<Conversation>()
            val convArr = root.optJSONArray("conversations")
            if (convArr != null) {
                for (i in 0 until convArr.length()) {
                    val o = convArr.getJSONObject(i)
                    convs.add(
                        Conversation(
                            id = o.optString("id"),
                            userId = "guest",
                            title = o.optString("title", "Conversation"),
                            personaId = o.optString("personaId", "builtin_oxy_core"),
                            pinned = o.optBoolean("pinned", false),
                            lastMessagePreview = o.optString("lastMessagePreview"),
                            createdAt = Timestamp(o.optLong("createdAtSec", 0L), 0),
                            updatedAt = Timestamp(o.optLong("updatedAtSec", 0L), 0)
                        )
                    )
                }
            }
            conversationsFlow.value = convs

            val msgMap = mutableMapOf<String, List<ChatMessage>>()
            val msgsObj = root.optJSONObject("messages")
            if (msgsObj != null) {
                val keys = msgsObj.keys()
                while (keys.hasNext()) {
                    val convId = keys.next()
                    val arr = msgsObj.optJSONArray(convId) ?: continue
                    msgMap[convId] = parseMessagesArray(arr)
                }
            }
            messagesByConvFlow.value = msgMap

            val personas = mutableListOf<AgentPersona>()
            val pArr = root.optJSONArray("personas")
            if (pArr != null) {
                for (i in 0 until pArr.length()) {
                    val o = pArr.getJSONObject(i)
                    personas.add(
                        AgentPersona(
                            id = o.optString("id"),
                            userId = "guest",
                            name = o.optString("name"),
                            tagline = o.optString("tagline"),
                            systemPrompt = o.optString("systemPrompt"),
                            defaultToolMode = o.optString("defaultToolMode", OxyToolMode.AUTO.name),
                            accentColorKey = o.optString("accentColorKey", AccentColorKey.CYAN.name),
                            builtIn = false,
                            updatedAt = Timestamp(o.optLong("updatedAtSec", 0L), 0)
                        )
                    )
                }
            }
            personasFlow.value = personas

            val templates = mutableListOf<PromptTemplate>()
            val tArr = root.optJSONArray("templates")
            if (tArr != null) {
                for (i in 0 until tArr.length()) {
                    val o = tArr.getJSONObject(i)
                    templates.add(
                        PromptTemplate(
                            id = o.optString("id"),
                            userId = "guest",
                            title = o.optString("title"),
                            category = o.optString("category", "General"),
                            promptText = o.optString("promptText"),
                            recommendedTool = o.optString("recommendedTool", OxyToolMode.AUTO.name),
                            builtIn = false
                        )
                    )
                }
            }
            templatesFlow.value = templates

            val memories = mutableListOf<MemoryFact>()
            val mArr = root.optJSONArray("memories")
            if (mArr != null) {
                for (i in 0 until mArr.length()) {
                    val o = mArr.getJSONObject(i)
                    memories.add(
                        MemoryFact(
                            id = o.optString("id"),
                            userId = "guest",
                            fact = o.optString("fact"),
                            category = o.optString("category", "Preference"),
                            enabled = o.optBoolean("enabled", true)
                        )
                    )
                }
            }
            memoriesFlow.value = memories
        }.onFailure { e ->
            Log.w("OxyGuestStore", "Failed to read guest store; starting fresh", e)
        }
    }
}
