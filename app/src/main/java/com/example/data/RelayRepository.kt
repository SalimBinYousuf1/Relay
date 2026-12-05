package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Date

class RelayRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun <T> wrapStreamError(
        stream: Flow<T>,
        uid: String,
        operationType: OperationType,
        path: String,
    ): Flow<T> = stream.catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }

    fun observeMyProfile(userId: String): Flow<PublicProfile?> = flow {
        val path = "publicProfiles/$userId"
        emitAll(
            wrapStreamError(
                db.collection("publicProfiles").document(userId)
                    .snapshots()
                    .map { it.toObject(PublicProfile::class.java, ServerTimestampBehavior.ESTIMATE) },
                userId,
                OperationType.GET,
                path,
            )
        )
    }

    fun observeMyAccount(userId: String): Flow<UserAccount?> = flow {
        val path = "users/$userId"
        emitAll(
            wrapStreamError(
                db.collection("users").document(userId)
                    .snapshots()
                    .map { it.toObject(UserAccount::class.java, ServerTimestampBehavior.ESTIMATE) },
                userId,
                OperationType.GET,
                path,
            )
        )
    }

    fun observeDirectory(userId: String): Flow<List<PublicProfile>> = flow {
        val path = "publicProfiles"
        emitAll(
            wrapStreamError(
                db.collection("publicProfiles")
                    .snapshots()
                    .map { snapshot ->
                        snapshot.toObjects(PublicProfile::class.java, ServerTimestampBehavior.ESTIMATE)
                            .sortedBy { it.displayName.lowercase() }
                    },
                userId,
                OperationType.LIST,
                path,
            )
        )
    }

    fun observeChats(userId: String): Flow<List<ChatThread>> = flow {
        val path = "chats"
        emitAll(
            wrapStreamError(
                db.collection("chats")
                    .whereArrayContains("memberUids", userId)
                    .snapshots()
                    .map { snapshot ->
                        snapshot.toObjects(ChatThread::class.java, ServerTimestampBehavior.ESTIMATE)
                            .sortedByDescending { it.lastMessageAt ?: it.createdAt ?: Timestamp(0, 0) }
                    },
                userId,
                OperationType.LIST,
                path,
            )
        )
    }

    fun observeChat(chatId: String, userId: String): Flow<ChatThread?> = flow {
        val path = "chats/$chatId"
        emitAll(
            wrapStreamError(
                db.collection("chats").document(chatId)
                    .snapshots()
                    .map { it.toObject(ChatThread::class.java, ServerTimestampBehavior.ESTIMATE) },
                userId,
                OperationType.GET,
                path,
            )
        )
    }

    fun observeMessages(chatId: String, userId: String): Flow<List<ChatMessage>> = flow {
        val path = "chats/$chatId/messages"
        emitAll(
            wrapStreamError(
                db.collection("chats").document(chatId).collection("messages")
                    .whereArrayContains("memberUids", userId)
                    .snapshots()
                    .map { snapshot ->
                        val now = Timestamp.now()
                        snapshot.toObjects(ChatMessage::class.java, ServerTimestampBehavior.ESTIMATE)
                            .filter { it.expiresAt == null || it.expiresAt.compareTo(now) > 0 }
                            .sortedBy { it.createdAt ?: Timestamp(0, 0) }
                    },
                userId,
                OperationType.LIST,
                path,
            )
        )
    }

    suspend fun ensureUserProvisioned(user: FirebaseUser): Result<Unit> {
        val uid = user.uid
        return try {
            val displayName = (user.displayName?.takeIf { it.isNotBlank() }
                ?: user.email?.substringBefore("@")
                ?: "Relay User").take(50)
            val rawHandle = (user.email?.substringBefore("@") ?: displayName)
                .lowercase()
                .replace(Regex("[^a-z0-9_.]"), "")
                .ifBlank { "user_${uid.take(6).lowercase()}" }
                .take(32)
                .let { if (it.length < 2) "${it}_relay" else it }
            val avatarUrl = user.photoUrl?.toString()?.take(500)

            val profileRef = db.collection("publicProfiles").document(uid)
            val profileSnap = profileRef.get().await()
            if (!profileSnap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to displayName,
                    "handle" to rawHandle,
                    "statusNote" to "Available",
                    "avatarUrl" to avatarUrl,
                    "online" to true,
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).filterValues { it != null }
                profileRef.set(payload).await()
            } else {
                profileRef.update(
                    mapOf(
                        "online" to true,
                        "lastSeenAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }

            val accountRef = db.collection("users").document(uid)
            val accountSnap = accountRef.get().await()
            if (!accountSnap.exists()) {
                val accountPayload = mapOf(
                    "userId" to uid,
                    "email" to (user.email ?: "").take(200),
                    "readReceipts" to true,
                    "themeMode" to "system",
                    "mutedChatIds" to emptyList<String>(),
                    "pinnedChatIds" to emptyList<String>(),
                    "archivedChatIds" to emptyList<String>(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                accountRef.set(accountPayload).await()
            }

            val notesChatId = "notes_$uid"
            val notesRef = db.collection("chats").document(notesChatId)
            val notesSnap = notesRef.get().await()
            if (!notesSnap.exists()) {
                val notesPayload = mapOf(
                    "chatType" to "notes",
                    "title" to "Saved Notes",
                    "description" to "Private space for notes, links, and media across your devices.",
                    "createdBy" to uid,
                    "memberUids" to listOf(uid),
                    "adminUids" to listOf(uid),
                    "memberNames" to mapOf(uid to displayName),
                    "memberAvatars" to (if (avatarUrl != null) mapOf(uid to avatarUrl) else emptyMap()),
                    "lastMessageText" to "Welcome to your private Saved Notes space.",
                    "lastMessageSenderId" to uid,
                    "lastMessageSenderName" to displayName,
                    "lastMessageType" to "system",
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "disappearingHours" to 0L,
                    "typingUids" to emptyList<String>(),
                    "readAtMap" to mapOf(uid to FieldValue.serverTimestamp()),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                notesRef.set(notesPayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "users/$uid")
            Result.failure(e)
        }
    }

    suspend fun setOnlineStatus(online: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.success(Unit)
        val path = "publicProfiles/$uid"
        return try {
            db.collection("publicProfiles").document(uid).update(
                mapOf(
                    "online" to online,
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun openOrCreateDirectChat(
        myProfile: PublicProfile?,
        otherUser: PublicProfile,
    ): Result<String> {
        var path = "chats"
        return try {
            val uid = requireUserId()
            if (otherUser.userId == uid) {
                return openOrCreateNotesChat(myProfile)
            }
            val pair = listOf(uid, otherUser.userId).sorted()
            val chatId = "dm_${pair[0]}_${pair[1]}".take(128)
            path = "chats/$chatId"
            val chatRef = db.collection("chats").document(chatId)
            val snap = chatRef.get().await()
            if (!snap.exists()) {
                val myName = myProfile?.displayName?.takeIf { it.isNotBlank() }
                    ?: auth.currentUser?.displayName?.takeIf { it.isNotBlank() }
                    ?: "Relay User"
                val myAvatar = myProfile?.avatarUrl ?: auth.currentUser?.photoUrl?.toString()
                val avatars = buildMap {
                    if (!myAvatar.isNullOrBlank()) put(uid, myAvatar)
                    if (!otherUser.avatarUrl.isNullOrBlank()) put(otherUser.userId, otherUser.avatarUrl)
                }
                val payload = mapOf(
                    "chatType" to "direct",
                    "title" to "",
                    "createdBy" to uid,
                    "memberUids" to pair,
                    "adminUids" to pair,
                    "memberNames" to mapOf(uid to myName, otherUser.userId to otherUser.displayName),
                    "memberAvatars" to avatars,
                    "lastMessageText" to "Conversation started",
                    "lastMessageSenderId" to uid,
                    "lastMessageSenderName" to myName,
                    "lastMessageType" to "system",
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "disappearingHours" to 0L,
                    "typingUids" to emptyList<String>(),
                    "readAtMap" to mapOf(uid to FieldValue.serverTimestamp()),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                chatRef.set(payload).await()
            }
            Result.success(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun openOrCreateNotesChat(myProfile: PublicProfile?): Result<String> {
        var path = "chats"
        return try {
            val uid = requireUserId()
            val chatId = "notes_$uid"
            path = "chats/$chatId"
            val chatRef = db.collection("chats").document(chatId)
            if (!chatRef.get().await().exists()) {
                val myName = myProfile?.displayName ?: auth.currentUser?.displayName ?: "Me"
                val myAvatar = myProfile?.avatarUrl ?: auth.currentUser?.photoUrl?.toString()
                val payload = mapOf(
                    "chatType" to "notes",
                    "title" to "Saved Notes",
                    "description" to "Private space for notes, links, and media across your devices.",
                    "createdBy" to uid,
                    "memberUids" to listOf(uid),
                    "adminUids" to listOf(uid),
                    "memberNames" to mapOf(uid to myName),
                    "memberAvatars" to (if (!myAvatar.isNullOrBlank()) mapOf(uid to myAvatar) else emptyMap()),
                    "lastMessageText" to "Welcome to your private Saved Notes space.",
                    "lastMessageSenderId" to uid,
                    "lastMessageSenderName" to myName,
                    "lastMessageType" to "system",
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "disappearingHours" to 0L,
                    "typingUids" to emptyList<String>(),
                    "readAtMap" to mapOf(uid to FieldValue.serverTimestamp()),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                chatRef.set(payload).await()
            }
            Result.success(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun createGroupChat(
        title: String,
        description: String,
        myProfile: PublicProfile?,
        selectedMembers: List<PublicProfile>,
    ): Result<String> {
        var path = "chats"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().take(80)
            require(cleanTitle.isNotEmpty()) { "Channel name is required" }
            val cleanDesc = description.trim().take(200)
            val allMemberUids = (listOf(uid) + selectedMembers.map { it.userId }).distinct().take(50)
            val myName = myProfile?.displayName?.takeIf { it.isNotBlank() }
                ?: auth.currentUser?.displayName?.takeIf { it.isNotBlank() }
                ?: "Relay User"
            val myAvatar = myProfile?.avatarUrl ?: auth.currentUser?.photoUrl?.toString()
            val memberNames = buildMap {
                put(uid, myName)
                selectedMembers.forEach { put(it.userId, it.displayName.take(50)) }
            }
            val memberAvatars = buildMap {
                if (!myAvatar.isNullOrBlank()) put(uid, myAvatar)
                selectedMembers.forEach { if (!it.avatarUrl.isNullOrBlank()) put(it.userId, it.avatarUrl) }
            }

            val chatRef = db.collection("chats").document()
            path = chatRef.path
            val payload = mapOf(
                "chatType" to "group",
                "title" to cleanTitle,
                "description" to cleanDesc,
                "createdBy" to uid,
                "memberUids" to allMemberUids,
                "adminUids" to listOf(uid),
                "memberNames" to memberNames,
                "memberAvatars" to memberAvatars,
                "lastMessageText" to "$myName created \"$cleanTitle\"",
                "lastMessageSenderId" to uid,
                "lastMessageSenderName" to myName,
                "lastMessageType" to "system",
                "lastMessageAt" to FieldValue.serverTimestamp(),
                "disappearingHours" to 0L,
                "typingUids" to emptyList<String>(),
                "readAtMap" to mapOf(uid to FieldValue.serverTimestamp()),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            chatRef.set(payload).await()
            Result.success(chatRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendTextOrImageMessage(
        chat: ChatThread,
        senderName: String,
        senderAvatarUrl: String?,
        text: String,
        imageDataUri: String? = null,
        replyTo: ChatMessage? = null,
    ): Result<Unit> {
        val chatId = chat.id
        var path = "chats/$chatId/messages"
        return try {
            val uid = requireUserId()
            val cleanText = text.trim().take(4000)
            require(cleanText.isNotEmpty() || !imageDataUri.isNullOrBlank()) {
                "Message cannot be empty"
            }
            val msgType = if (!imageDataUri.isNullOrBlank()) "image" else "text"
            val msgRef = db.collection("chats").document(chatId).collection("messages").document()
            path = msgRef.path

            val expiresAt = if (chat.disappearingHours > 0L) {
                Timestamp(Date(System.currentTimeMillis() + chat.disappearingHours * 3600_000L))
            } else null

            val replyPreview = replyTo?.let {
                if (it.deleted) "Message unsent"
                else if (it.messageType == "image" && it.text.isBlank()) "Photo"
                else if (it.messageType == "poll") "Poll: ${it.pollQuestion ?: it.text}"
                else it.text.take(180)
            }

            val payload = mapOf(
                "chatId" to chatId,
                "senderId" to uid,
                "senderName" to senderName.take(60).ifBlank { "Relay User" },
                "senderAvatarUrl" to senderAvatarUrl?.take(500),
                "memberUids" to chat.memberUids,
                "messageType" to msgType,
                "text" to cleanText,
                "imageData" to imageDataUri?.take(160_000),
                "replyToId" to replyTo?.id?.take(128),
                "replyToSender" to replyTo?.senderName?.take(60),
                "replyToPreview" to replyPreview?.take(200),
                "reactions" to emptyMap<String, List<String>>(),
                "edited" to false,
                "deleted" to false,
                "expiresAt" to expiresAt,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ).filterValues { it != null }

            msgRef.set(payload).await()

            val previewText = when {
                msgType == "image" && cleanText.isBlank() -> "Photo"
                msgType == "image" -> "Photo: $cleanText"
                else -> cleanText
            }.take(500)

            db.collection("chats").document(chatId).update(
                mapOf(
                    "lastMessageText" to previewText,
                    "lastMessageSenderId" to uid,
                    "lastMessageSenderName" to senderName.take(60).ifBlank { "Relay User" },
                    "lastMessageType" to msgType,
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "readAtMap.$uid" to FieldValue.serverTimestamp(),
                    "typingUids" to chat.typingUids.filter { it != uid },
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendPollMessage(
        chat: ChatThread,
        senderName: String,
        senderAvatarUrl: String?,
        question: String,
        options: List<String>,
    ): Result<Unit> {
        val chatId = chat.id
        var path = "chats/$chatId/messages"
        return try {
            val uid = requireUserId()
            val cleanQuestion = question.trim().take(200)
            val cleanOptions = options.map { it.trim().take(80) }.filter { it.isNotEmpty() }.take(6)
            require(cleanQuestion.isNotEmpty() && cleanOptions.size >= 2) {
                "Poll requires a question and at least 2 options"
            }

            val msgRef = db.collection("chats").document(chatId).collection("messages").document()
            path = msgRef.path

            val expiresAt = if (chat.disappearingHours > 0L) {
                Timestamp(Date(System.currentTimeMillis() + chat.disappearingHours * 3600_000L))
            } else null

            val payload = mapOf(
                "chatId" to chatId,
                "senderId" to uid,
                "senderName" to senderName.take(60).ifBlank { "Relay User" },
                "senderAvatarUrl" to senderAvatarUrl?.take(500),
                "memberUids" to chat.memberUids,
                "messageType" to "poll",
                "text" to cleanQuestion,
                "reactions" to emptyMap<String, List<String>>(),
                "pollQuestion" to cleanQuestion,
                "pollOptions" to cleanOptions,
                "pollVotes" to emptyMap<String, List<String>>(),
                "edited" to false,
                "deleted" to false,
                "expiresAt" to expiresAt,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ).filterValues { it != null }

            msgRef.set(payload).await()

            db.collection("chats").document(chatId).update(
                mapOf(
                    "lastMessageText" to "Poll: $cleanQuestion".take(500),
                    "lastMessageSenderId" to uid,
                    "lastMessageSenderName" to senderName.take(60).ifBlank { "Relay User" },
                    "lastMessageType" to "poll",
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "readAtMap.$uid" to FieldValue.serverTimestamp(),
                    "typingUids" to chat.typingUids.filter { it != uid },
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun editMessage(chatId: String, messageId: String, newText: String): Result<Unit> {
        val path = "chats/$chatId/messages/$messageId"
        return try {
            requireUserId()
            val clean = newText.trim().take(4000)
            require(clean.isNotEmpty()) { "Message text cannot be empty" }
            db.collection("chats").document(chatId).collection("messages").document(messageId)
                .update(
                    mapOf(
                        "text" to clean,
                        "edited" to true,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun unsendMessage(chatId: String, messageId: String): Result<Unit> {
        val path = "chats/$chatId/messages/$messageId"
        return try {
            requireUserId()
            db.collection("chats").document(chatId).collection("messages").document(messageId)
                .update(
                    mapOf(
                        "text" to "",
                        "imageData" to FieldValue.delete(),
                        "deleted" to true,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleReaction(
        chatId: String,
        messageId: String,
        emoji: String,
        currentReactions: Map<String, List<String>>,
    ): Result<Unit> {
        val path = "chats/$chatId/messages/$messageId"
        return try {
            val uid = requireUserId()
            val updated = currentReactions.toMutableMap()
            val existingUsers = updated[emoji]?.toMutableList() ?: mutableListOf()
            if (uid in existingUsers) {
                existingUsers.remove(uid)
            } else {
                existingUsers.add(uid)
            }
            if (existingUsers.isEmpty()) {
                updated.remove(emoji)
            } else {
                updated[emoji] = existingUsers
            }
            db.collection("chats").document(chatId).collection("messages").document(messageId)
                .update(
                    mapOf(
                        "reactions" to updated,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun votePoll(
        chatId: String,
        messageId: String,
        optionIndex: Int,
        currentVotes: Map<String, List<String>>,
    ): Result<Unit> {
        val path = "chats/$chatId/messages/$messageId"
        return try {
            val uid = requireUserId()
            val key = optionIndex.toString()
            val alreadyVotedThis = currentVotes[key]?.contains(uid) == true
            val updated = mutableMapOf<String, List<String>>()
            currentVotes.forEach { (k, voters) ->
                val filtered = voters.filter { it != uid }
                if (filtered.isNotEmpty()) updated[k] = filtered
            }
            if (!alreadyVotedThis) {
                val list = (updated[key] ?: emptyList()) + uid
                updated[key] = list
            }
            db.collection("chats").document(chatId).collection("messages").document(messageId)
                .update(
                    mapOf(
                        "pollVotes" to updated,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun pinMessage(chatId: String, messageId: String?, previewText: String?): Result<Unit> {
        val path = "chats/$chatId"
        return try {
            requireUserId()
            val updates = if (messageId != null && previewText != null) {
                mapOf(
                    "pinnedMessageId" to messageId.take(128),
                    "pinnedMessageText" to previewText.take(300),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            } else {
                mapOf(
                    "pinnedMessageId" to FieldValue.delete(),
                    "pinnedMessageText" to FieldValue.delete(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            }
            db.collection("chats").document(chatId).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun markChatRead(chatId: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.success(Unit)
        val path = "chats/$chatId"
        return try {
            db.collection("chats").document(chatId).update(
                mapOf(
                    "readAtMap.$uid" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun setTyping(chat: ChatThread, typing: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.success(Unit)
        val path = "chats/${chat.id}"
        return try {
            val currentlyTyping = uid in chat.typingUids
            if (currentlyTyping == typing) return Result.success(Unit)
            val nextList = if (typing) {
                (chat.typingUids + uid).distinct().take(50)
            } else {
                chat.typingUids.filter { it != uid }
            }
            db.collection("chats").document(chat.id).update(
                mapOf(
                    "typingUids" to nextList,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateChatSettings(
        chatId: String,
        title: String,
        description: String,
        disappearingHours: Long,
    ): Result<Unit> {
        val path = "chats/$chatId"
        return try {
            requireUserId()
            val safeHours = if (disappearingHours in listOf(0L, 24L, 168L)) disappearingHours else 0L
            db.collection("chats").document(chatId).update(
                mapOf(
                    "title" to title.trim().take(80),
                    "description" to description.trim().take(200),
                    "disappearingHours" to safeHours,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateMyProfile(
        displayName: String,
        handle: String,
        statusNote: String,
    ): Result<Unit> {
        var path = "publicProfiles"
        return try {
            val uid = requireUserId()
            path = "publicProfiles/$uid"
            val cleanName = displayName.trim().take(50)
            val cleanHandle = handle.trim().lowercase().replace(Regex("[^a-z0-9_.]"), "").take(32)
            require(cleanName.isNotEmpty()) { "Display name cannot be empty" }
            require(cleanHandle.length >= 2) { "Handle must be at least 2 characters" }
            db.collection("publicProfiles").document(uid).update(
                mapOf(
                    "displayName" to cleanName,
                    "handle" to cleanHandle,
                    "statusNote" to statusNote.trim().take(100),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateAccountPreferences(
        readReceipts: Boolean? = null,
        themeMode: String? = null,
        mutedChatIds: List<String>? = null,
        pinnedChatIds: List<String>? = null,
        archivedChatIds: List<String>? = null,
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid"
            val updates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (readReceipts != null) updates["readReceipts"] = readReceipts
            if (themeMode != null && themeMode in listOf("system", "light", "dark")) {
                updates["themeMode"] = themeMode
            }
            if (mutedChatIds != null) updates["mutedChatIds"] = mutedChatIds.distinct().take(100)
            if (pinnedChatIds != null) updates["pinnedChatIds"] = pinnedChatIds.distinct().take(50)
            if (archivedChatIds != null) updates["archivedChatIds"] = archivedChatIds.distinct().take(100)

            db.collection("users").document(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }
}
