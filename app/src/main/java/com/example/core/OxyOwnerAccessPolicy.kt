package com.example.core

import android.content.Context
import androidx.annotation.Keep
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Locale

/**
 * Centralized access policy for owner-only capabilities:
 * - In-app Owner Terminal is strictly limited to SUPER_OWNER_EMAIL signed in via Google.
 * - Server Creation / Host Server is limited to SUPER_OWNER_EMAIL plus any Gmail addresses
 *   explicitly granted in Firestore `/serverAccessGrants/{emailId}` by the super-owner.
 */
object OxyOwnerAccessPolicy {
    const val SUPER_OWNER_EMAIL = "ffonlypro@gmail.com"
    const val COLLECTION_SERVER_ACCESS_GRANTS = "serverAccessGrants"

    private val EMAIL_DOC_REGEX = Regex("^[a-z0-9._%+\\-]+@[a-z0-9.\\-]+\\.[a-z]{2,}$")

    fun normalizeEmail(raw: String?): String = raw.orEmpty().trim().lowercase(Locale.US)

    fun isValidEmail(raw: String?): Boolean {
        val normalized = normalizeEmail(raw)
        return normalized.length in 5..120 && EMAIL_DOC_REGEX.matches(normalized)
    }

    fun isSuperOwner(email: String?, isLocalAccount: Boolean): Boolean {
        if (isLocalAccount) return false
        return normalizeEmail(email) == SUPER_OWNER_EMAIL
    }

    /**
     * Server creation is unrestricted for all users; Owner Terminal remains restricted
     * exclusively to [SUPER_OWNER_EMAIL] via [isSuperOwner].
     */
    fun canCreateOrHostServer(
        email: String? = null,
        isLocalAccount: Boolean = false,
        hasActiveGrant: Boolean = true
    ): Boolean = true
}

@Keep
@IgnoreExtraProperties
data class ServerAccessGrant(
    @DocumentId val id: String = "",
    val email: String = "",
    val grantedBy: String = OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL,
    val note: String = "",
    val active: Boolean = true,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

/**
 * Firestore-backed repository for owner-managed Gmail server creation allowlist.
 * Always targets the named database from `R.string.firestore_database_id`.
 */
class OxyServerAccessRepository(
    private val db: FirebaseFirestore
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun grantsCollection() =
        db.collection(OxyOwnerAccessPolicy.COLLECTION_SERVER_ACCESS_GRANTS)

    private fun requireVerifiedSuperOwnerEmail(): String {
        val user = auth.currentUser
        val email = OxyOwnerAccessPolicy.normalizeEmail(user?.email)
        if (user == null || !user.isEmailVerified || email != OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL) {
            throw IllegalStateException("Only ${OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL} can manage server access grants.")
        }
        return email
    }

    /**
     * Observes whether the currently signed-in verified Google user has an active grant doc.
     * Matches `firestore.rules` `allow get` (self-only lookup; never lists other users).
     */
    fun observeMyServerGrant(email: String?): Flow<Boolean> = flow {
        val normalized = OxyOwnerAccessPolicy.normalizeEmail(email)
        val currentUser = auth.currentUser
        if (currentUser == null || !OxyOwnerAccessPolicy.isValidEmail(normalized)) {
            emit(false)
            return@flow
        }
        if (normalized == OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL) {
            emit(true)
            return@flow
        }
        val path = "${OxyOwnerAccessPolicy.COLLECTION_SERVER_ACCESS_GRANTS}/$normalized"
        emitAll(
            grantsCollection()
                .document(normalized)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) {
                        false
                    } else {
                        val grant = snapshot.toObject(
                            ServerAccessGrant::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                        grant?.active == true
                    }
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError != null) {
                        handleFirestoreError(fsError, OperationType.GET, path)
                        emit(false)
                    } else if (error is CancellationException) {
                        throw error
                    } else {
                        emit(false)
                    }
                }
        )
    }

    /**
     * Observes the full Gmail allowlist. Strictly intended for the super-owner.
     * Matches `firestore.rules` `allow list: if isSuperOwner()`.
     */
    fun observeAllGrants(): Flow<List<ServerAccessGrant>> = flow {
        val currentUser = auth.currentUser
        val email = OxyOwnerAccessPolicy.normalizeEmail(currentUser?.email)
        if (currentUser == null || email != OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL) {
            emit(emptyList())
            return@flow
        }
        val path = OxyOwnerAccessPolicy.COLLECTION_SERVER_ACCESS_GRANTS
        emitAll(
            grantsCollection()
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ServerAccessGrant::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError != null) {
                        handleFirestoreError(fsError, OperationType.LIST, path)
                        emit(emptyList())
                    } else if (error is CancellationException) {
                        throw error
                    } else {
                        emit(emptyList())
                    }
                }
        )
    }

    suspend fun grantServerAccess(targetEmail: String, note: String = ""): Result<String> {
        val normalized = OxyOwnerAccessPolicy.normalizeEmail(targetEmail)
        if (!OxyOwnerAccessPolicy.isValidEmail(normalized)) {
            return Result.failure(IllegalArgumentException("Enter a valid Gmail address."))
        }
        if (normalized == OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL) {
            return Result.failure(IllegalArgumentException("${OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL} already has full owner access."))
        }
        val path = "${OxyOwnerAccessPolicy.COLLECTION_SERVER_ACCESS_GRANTS}/$normalized"
        return try {
            val ownerEmail = requireVerifiedSuperOwnerEmail()
            val cleanNote = note.trim().take(120)
            val docRef = grantsCollection().document(normalized)
            val existing = docRef.get().await()
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "note" to cleanNote,
                        "active" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "email" to normalized,
                        "grantedBy" to ownerEmail,
                        "note" to cleanNote,
                        "active" to true,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(normalized)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun revokeServerAccess(targetEmail: String): Result<String> {
        val normalized = OxyOwnerAccessPolicy.normalizeEmail(targetEmail)
        if (!OxyOwnerAccessPolicy.isValidEmail(normalized)) {
            return Result.failure(IllegalArgumentException("Enter a valid Gmail address."))
        }
        val path = "${OxyOwnerAccessPolicy.COLLECTION_SERVER_ACCESS_GRANTS}/$normalized"
        return try {
            requireVerifiedSuperOwnerEmail()
            grantsCollection().document(normalized).delete().await()
            Result.success(normalized)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
