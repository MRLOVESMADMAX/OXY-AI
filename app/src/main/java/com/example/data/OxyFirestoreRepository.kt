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
            // Delete child messages in chunks to avoid orphaned subcollection records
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
