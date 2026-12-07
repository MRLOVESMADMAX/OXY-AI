package com.example.data

import android.content.Context
import com.example.R
import com.example.core.OperationType
import com.example.core.handleFirestoreError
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
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

class OxyFirestoreRepository(
    private val db: FirebaseFirestore
) : OxyDataRepository {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        }
        return uid
    }

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    // --- CONVERSATIONS ---

    override fun observeConversations(): Flow<List<Conversation>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/conversations"
        emitAll(
            userDoc(uid).collection("conversations")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Conversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareByDescending<Conversation> { it.pinned }
                            .thenByDescending { it.updatedAt?.seconds ?: 0L }
                    )
                }
                .catch { error -> handleStreamError(error, uid, path) }
        )
    }

    override suspend fun createConversation(
        title: String,
        personaId: String,
        lastMessagePreview: String
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().ifBlank { "New Conversation" }.take(160)
            val cleanPersona = personaId.trim().ifBlank { "builtin_oxy_core" }.take(80)
            val cleanPreview = lastMessagePreview.trim().take(300)
            val docRef = userDoc(uid).collection("conversations").document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "title" to cleanTitle,
                "personaId" to cleanPersona,
                "pinned" to false,
                "lastMessagePreview" to cleanPreview,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun updateConversationMeta(
        conversationId: String,
        title: String?,
        personaId: String?,
        pinned: Boolean?,
        lastMessagePreview: String?
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank" }
            val docRef = userDoc(uid).collection("conversations").document(conversationId)
            docPath = docRef.path
            val updates = buildMap<String, Any> {
                title?.trim()?.takeIf { it.isNotBlank() }?.let { put("title", it.take(160)) }
                personaId?.trim()?.takeIf { it.isNotBlank() }?.let { put("personaId", it.take(80)) }
                pinned?.let { put("pinned", it) }
                lastMessagePreview?.let { put("lastMessagePreview", it.trim().take(300)) }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deleteConversation(conversationId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank" }
            val convRef = userDoc(uid).collection("conversations").document(conversationId)
            docPath = convRef.path
            val messagesSnap = convRef.collection("messages").get().await()
            if (!messagesSnap.isEmpty) {
                messagesSnap.documents.chunked(400).forEach { batchDocs ->
                    val batch = db.batch()
                    batchDocs.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
            }
            convRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun clearAllConversations(): Result<Unit> {
        return try {
            val uid = requireUserId()
            val snap = userDoc(uid).collection("conversations").get().await()
            snap.documents.forEach { doc ->
                deleteConversation(doc.id).getOrThrow()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- MESSAGES ---

    override fun observeMessages(conversationId: String): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId()
        require(conversationId.isNotBlank()) { "Conversation ID cannot be blank" }
        val path = "users/$uid/conversations/$conversationId/messages"
        emitAll(
            userDoc(uid)
                .collection("conversations")
                .document(conversationId)
                .collection("messages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error -> handleStreamError(error, uid, path) }
        )
    }

    override suspend fun addMessage(
        conversationId: String,
        role: String,
        content: String,
        toolMode: OxyToolMode,
        engineUsed: String,
        attachmentSummary: String?,
        traceSteps: List<AgentTraceStep>,
        sources: List<CitedSource>
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId/messages"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank()) { "Conversation ID cannot be blank" }
            val safeRole = if (role == "assistant") "assistant" else "user"
            val safeContent = content.trim().ifBlank { "(empty)" }.take(50000)
            val docRef = userDoc(uid)
                .collection("conversations")
                .document(conversationId)
                .collection("messages")
                .document()
            docPath = docRef.path

            val rawPayload = mapOf<String, Any?>(
                "userId" to uid,
                "role" to safeRole,
                "content" to safeContent,
                "toolMode" to toolMode.name.take(40),
                "engineUsed" to engineUsed.take(80),
                "attachmentSummary" to attachmentSummary?.trim()?.takeIf { it.isNotBlank() }?.take(300),
                "traceSteps" to traceSteps.take(20).map { it.toMap() }.takeIf { it.isNotEmpty() },
                "sources" to sources.take(20).map { it.toMap() }.takeIf { it.isNotEmpty() },
                "branches" to if (safeRole == "assistant") {
                    listOf(
                        com.example.data.model.MessageBranch(
                            content = safeContent,
                            engineUsed = engineUsed.take(80),
                            traceSteps = traceSteps.take(20).map { it.toMap() },
                            sources = sources.take(20).map { it.toMap() },
                            createdAtMs = System.currentTimeMillis()
                        ).toMap()
                    )
                } else null,
                "activeBranchIndex" to if (safeRole == "assistant") 0 else null,
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            @Suppress("UNCHECKED_CAST")
            docRef.set(rawPayload as Map<String, Any>).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun updateMessageContent(
        conversationId: String,
        messageId: String,
        newContent: String
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId()
            val clean = newContent.trim().take(50000)
            require(conversationId.isNotBlank() && messageId.isNotBlank() && clean.isNotBlank())
            val docRef = userDoc(uid)
                .collection("conversations")
                .document(conversationId)
                .collection("messages")
                .document(messageId)
            docPath = docRef.path
            val snapshot = docRef.get().await()
            @Suppress("UNCHECKED_CAST")
            val rawBranches = snapshot.get("branches") as? List<Map<String, Any?>>
            if (!rawBranches.isNullOrEmpty()) {
                val activeIdx = ((snapshot.getLong("activeBranchIndex") ?: 0L).toInt())
                    .coerceIn(0, rawBranches.lastIndex)
                val updatedBranches = rawBranches.mapIndexed { idx, branchMap ->
                    if (idx == activeIdx) {
                        branchMap.toMutableMap().apply { put("content", clean) }
                    } else {
                        branchMap
                    }
                }
                docRef.update(mapOf("content" to clean, "branches" to updatedBranches)).await()
            } else {
                docRef.update(mapOf("content" to clean)).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun updateMessageBranches(
        conversationId: String,
        messageId: String,
        branches: List<com.example.data.model.MessageBranch>,
        activeBranchIndex: Int
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId()
            require(conversationId.isNotBlank() && messageId.isNotBlank() && branches.isNotEmpty())
            val cappedBranches = branches.takeLast(10)
            val safeIdx = activeBranchIndex.coerceIn(0, cappedBranches.lastIndex)
            val active = cappedBranches[safeIdx]
            val docRef = userDoc(uid)
                .collection("conversations")
                .document(conversationId)
                .collection("messages")
                .document(messageId)
            docPath = docRef.path
            val payload = buildMap<String, Any> {
                put("content", active.content.take(50000))
                put("engineUsed", active.engineUsed.take(80))
                put("traceSteps", active.traceSteps.take(20))
                put("sources", active.sources.take(20))
                put("branches", cappedBranches.map { it.toMap() })
                put("activeBranchIndex", safeIdx)
            }
            docRef.update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deleteMessages(
        conversationId: String,
        messageIds: List<String>
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/conversations/$conversationId/messages"
        return try {
            val uid = requireUserId()
            if (messageIds.isEmpty()) return Result.success(Unit)
            val col = userDoc(uid).collection("conversations").document(conversationId).collection("messages")
            messageIds.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { msgId -> batch.delete(col.document(msgId)) }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- CUSTOM PERSONAS ---

    override fun observePersonas(): Flow<List<AgentPersona>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/personas"
        emitAll(
            userDoc(uid).collection("personas")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        AgentPersona::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error -> handleStreamError(error, uid, path) }
        )
    }

    override suspend fun savePersona(
        existingId: String?,
        name: String,
        tagline: String,
        systemPrompt: String,
        defaultToolMode: OxyToolMode,
        accentColorKey: AccentColorKey
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/personas"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().take(80)
            val cleanPrompt = systemPrompt.trim().take(4000)
            require(cleanName.isNotBlank()) { "Persona name is required" }
            require(cleanPrompt.isNotBlank()) { "System prompt is required" }
            val cleanTagline = tagline.trim().take(160)

            val collection = userDoc(uid).collection("personas")
            if (existingId.isNullOrBlank()) {
                val docRef = collection.document()
                docPath = docRef.path
                val payload = mapOf(
                    "userId" to uid,
                    "name" to cleanName,
                    "tagline" to cleanTagline,
                    "systemPrompt" to cleanPrompt,
                    "defaultToolMode" to defaultToolMode.name,
                    "accentColorKey" to accentColorKey.name,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
                Result.success(docRef.id)
            } else {
                val docRef = collection.document(existingId)
                docPath = docRef.path
                val updates = mapOf(
                    "name" to cleanName,
                    "tagline" to cleanTagline,
                    "systemPrompt" to cleanPrompt,
                    "defaultToolMode" to defaultToolMode.name,
                    "accentColorKey" to accentColorKey.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updates).await()
                Result.success(existingId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, if (existingId.isNullOrBlank()) OperationType.CREATE else OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deletePersona(personaId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/personas/$personaId"
        return try {
            val uid = requireUserId()
            require(personaId.isNotBlank()) { "Persona ID cannot be blank" }
            val docRef = userDoc(uid).collection("personas").document(personaId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- PROMPT TEMPLATES ---

    override fun observeTemplates(): Flow<List<PromptTemplate>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/templates"
        emitAll(
            userDoc(uid).collection("templates")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PromptTemplate::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error -> handleStreamError(error, uid, path) }
        )
    }

    override suspend fun saveTemplate(
        existingId: String?,
        title: String,
        category: String,
        promptText: String,
        recommendedTool: OxyToolMode
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/templates"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().take(100)
            val cleanCategory = category.trim().ifBlank { "General" }.take(40)
            val cleanPrompt = promptText.trim().take(4000)
            require(cleanTitle.isNotBlank()) { "Template title is required" }
            require(cleanPrompt.isNotBlank()) { "Prompt text is required" }

            val collection = userDoc(uid).collection("templates")
            if (existingId.isNullOrBlank()) {
                val docRef = collection.document()
                docPath = docRef.path
                val payload = mapOf(
                    "userId" to uid,
                    "title" to cleanTitle,
                    "category" to cleanCategory,
                    "promptText" to cleanPrompt,
                    "recommendedTool" to recommendedTool.name,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
                Result.success(docRef.id)
            } else {
                val docRef = collection.document(existingId)
                docPath = docRef.path
                val updates = mapOf(
                    "title" to cleanTitle,
                    "category" to cleanCategory,
                    "promptText" to cleanPrompt,
                    "recommendedTool" to recommendedTool.name
                )
                docRef.update(updates).await()
                Result.success(existingId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, if (existingId.isNullOrBlank()) OperationType.CREATE else OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deleteTemplate(templateId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/templates/$templateId"
        return try {
            val uid = requireUserId()
            require(templateId.isNotBlank()) { "Template ID cannot be blank" }
            val docRef = userDoc(uid).collection("templates").document(templateId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- AGENT MEMORY BANK ---

    override fun observeMemories(): Flow<List<MemoryFact>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/memories"
        emitAll(
            userDoc(uid).collection("memories")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MemoryFact::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error -> handleStreamError(error, uid, path) }
        )
    }

    override suspend fun addMemory(fact: String, category: String): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories"
        return try {
            val uid = requireUserId()
            val cleanFact = fact.trim().take(500)
            val cleanCategory = category.trim().ifBlank { "Preference" }.take(40)
            require(cleanFact.isNotBlank()) { "Memory fact cannot be blank" }
            val docRef = userDoc(uid).collection("memories").document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "fact" to cleanFact,
                "category" to cleanCategory,
                "enabled" to true,
                "createdAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun toggleMemory(memoryId: String, enabled: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories/$memoryId"
        return try {
            val uid = requireUserId()
            require(memoryId.isNotBlank()) { "Memory ID cannot be blank" }
            val docRef = userDoc(uid).collection("memories").document(memoryId)
            docPath = docRef.path
            docRef.update(mapOf("enabled" to enabled)).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deleteMemory(memoryId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories/$memoryId"
        return try {
            val uid = requireUserId()
            require(memoryId.isNotBlank()) { "Memory ID cannot be blank" }
            val docRef = userDoc(uid).collection("memories").document(memoryId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun exportWorkspaceJson(): Result<String> {
        return try {
            val uid = requireUserId()
            val convSnap = userDoc(uid).collection("conversations").get().await()
            val root = JSONObject().apply {
                put("schema", "oxy-4.1-workspace-v1")
                put("exportedAtSec", System.currentTimeMillis() / 1000L)
            }
            val convArr = JSONArray()
            val msgsObj = JSONObject()
            for (cDoc in convSnap.documents) {
                val conv = cDoc.toObject(Conversation::class.java) ?: continue
                convArr.put(JSONObject().apply {
                    put("id", cDoc.id)
                    put("title", conv.title)
                    put("personaId", conv.personaId)
                    put("pinned", conv.pinned)
                    put("lastMessagePreview", conv.lastMessagePreview)
                    put("createdAtSec", conv.createdAt?.seconds ?: 0L)
                    put("updatedAtSec", conv.updatedAt?.seconds ?: 0L)
                })
                val mSnap = cDoc.reference.collection("messages").orderBy("createdAt", Query.Direction.ASCENDING).get().await()
                val mArr = JSONArray()
                for (mDoc in mSnap.documents) {
                    val m = mDoc.toObject(ChatMessage::class.java) ?: continue
                    mArr.put(JSONObject().apply {
                        put("id", mDoc.id)
                        put("role", m.role)
                        put("content", m.content)
                        put("toolMode", m.toolMode)
                        put("engineUsed", m.engineUsed)
                        if (m.attachmentSummary != null) put("attachmentSummary", m.attachmentSummary)
                    })
                }
                msgsObj.put(cDoc.id, mArr)
            }
            root.put("conversations", convArr)
            root.put("messages", msgsObj)
            Result.success(root.toString(2))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun importWorkspaceJson(rawJson: String): Result<Int> {
        return try {
            val root = JSONObject(rawJson)
            var count = 0
            val convArr = root.optJSONArray("conversations") ?: JSONArray()
            val msgsObj = root.optJSONObject("messages")
            for (i in 0 until convArr.length()) {
                val c = convArr.getJSONObject(i)
                val oldId = c.optString("id")
                val newConvId = createConversation(
                    title = c.optString("title", "Imported Chat"),
                    personaId = c.optString("personaId", "builtin_oxy_core"),
                    lastMessagePreview = c.optString("lastMessagePreview")
                ).getOrThrow()
                count++
                val mArr = msgsObj?.optJSONArray(oldId)
                if (mArr != null) {
                    for (j in 0 until mArr.length()) {
                        val m = mArr.getJSONObject(j)
                        addMessage(
                            conversationId = newConvId,
                            role = m.optString("role", "user"),
                            content = m.optString("content"),
                            toolMode = OxyToolMode.safeValueOf(m.optString("toolMode")),
                            engineUsed = m.optString("engineUsed")
                        )
                    }
                }
            }
            Result.success(count)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- CLOUD-SYNCED TOKEN USAGE METRICS (GMAIL / GOOGLE ACCOUNT) ---

    override fun observeCloudTokenUsage(): Flow<TokenUsageSnapshot?> = flow {
        val uid = requireUserId()
        val path = "users/$uid/metrics/token_usage"
        emitAll(
            userDoc(uid)
                .collection("metrics")
                .document("token_usage")
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) {
                        null
                    } else {
                        val rawIn = (snapshot.get("lifetimeInputTokens") as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                        val rawOut = (snapshot.get("lifetimeOutputTokens") as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                        val rawTurns = (snapshot.get("lifetimeTurns") as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                        val daily = snapshot.getString("dailyUsage").orEmpty().take(4000)
                        TokenUsageSnapshot(
                            userId = uid,
                            lifetimeInputTokens = rawIn,
                            lifetimeOutputTokens = rawOut,
                            lifetimeTurns = rawTurns,
                            dailyUsage = daily,
                            updatedAt = snapshot.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        )
                    }
                }
                .catch { error -> handleStreamError(error, uid, path) }
        )
    }

    override suspend fun syncTokenUsageSnapshot(snapshot: TokenUsageSnapshot): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/metrics/token_usage"
        return try {
            val uid = requireUserId()
            val docRef = userDoc(uid).collection("metrics").document("token_usage")
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "lifetimeInputTokens" to snapshot.lifetimeInputTokens.coerceAtLeast(0L),
                "lifetimeOutputTokens" to snapshot.lifetimeOutputTokens.coerceAtLeast(0L),
                "lifetimeTurns" to snapshot.lifetimeTurns.coerceAtLeast(0L),
                "dailyUsage" to snapshot.dailyUsage.take(4000),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun recordCloudTokenUsageDelta(
        inputTokens: Int,
        outputTokens: Int,
        todayDateKey: String
    ): Result<TokenUsageSnapshot?> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/metrics/token_usage"
        val safeIn = inputTokens.coerceAtLeast(0).toLong()
        val safeOut = outputTokens.coerceAtLeast(0).toLong()
        if (safeIn == 0L && safeOut == 0L) return Result.success(null)
        return try {
            val uid = requireUserId()
            val docRef = userDoc(uid).collection("metrics").document("token_usage")
            docPath = docRef.path
            val updatedSnapshot = db.runTransaction { tx ->
                val snap = tx.get(docRef)
                val prevIn = if (snap.exists()) (snap.get("lifetimeInputTokens") as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L else 0L
                val prevOut = if (snap.exists()) (snap.get("lifetimeOutputTokens") as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L else 0L
                val prevTurns = if (snap.exists()) (snap.get("lifetimeTurns") as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L else 0L
                val prevDailyRaw = if (snap.exists()) snap.getString("dailyUsage").orEmpty() else ""

                val dailyMap = OxySettingsRepository.parseDailyUsageString(prevDailyRaw).toMutableMap()
                val prevDay = dailyMap[todayDateKey] ?: (0L to 0L)
                dailyMap[todayDateKey] = (prevDay.first + safeIn) to (prevDay.second + safeOut)
                val nextDailyRaw = OxySettingsRepository.serializeDailyUsageMap(dailyMap, todayDateKey).take(4000)

                val nextIn = prevIn + safeIn
                val nextOut = prevOut + safeOut
                val nextTurns = prevTurns + 1L

                val payload = mapOf(
                    "userId" to uid,
                    "lifetimeInputTokens" to nextIn,
                    "lifetimeOutputTokens" to nextOut,
                    "lifetimeTurns" to nextTurns,
                    "dailyUsage" to nextDailyRaw,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                tx.set(docRef, payload)
                TokenUsageSnapshot(
                    userId = uid,
                    lifetimeInputTokens = nextIn,
                    lifetimeOutputTokens = nextOut,
                    lifetimeTurns = nextTurns,
                    dailyUsage = nextDailyRaw
                )
            }.await()
            Result.success(updatedSnapshot)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    private fun handleStreamError(error: Throwable, uid: String, path: String): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) {
            throw error
        }
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, OperationType.LIST, path)
        }
        throw error
    }
}
