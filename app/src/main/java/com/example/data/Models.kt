package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class PublicProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val handle: String = "",
    val statusNote: String = "Available",
    val avatarUrl: String? = null,
    val online: Boolean = false,
    @ServerTimestamp val lastSeenAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class UserAccount(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val readReceipts: Boolean = true,
    val themeMode: String = "system",
    val mutedChatIds: List<String> = emptyList(),
    val pinnedChatIds: List<String> = emptyList(),
    val archivedChatIds: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ChatThread(
    @DocumentId val id: String = "",
    val chatType: String = "direct",
    val title: String = "",
    val description: String? = null,
    val createdBy: String = "",
    val memberUids: List<String> = emptyList(),
    val adminUids: List<String> = emptyList(),
    val memberNames: Map<String, String> = emptyMap(),
    val memberAvatars: Map<String, String> = emptyMap(),
    val lastMessageText: String = "",
    val lastMessageSenderId: String = "",
    val lastMessageSenderName: String = "",
    val lastMessageType: String = "text",
    @ServerTimestamp val lastMessageAt: Timestamp? = null,
    val pinnedMessageId: String? = null,
    val pinnedMessageText: String? = null,
    val disappearingHours: Long = 0L,
    val typingUids: List<String> = emptyList(),
    val readAtMap: Map<String, Any?> = emptyMap(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun displayTitle(currentUserId: String): String {
        return when (chatType) {
            "notes" -> title.ifBlank { "Saved Notes" }
            "group" -> title.ifBlank { "Group Channel" }
            else -> {
                val otherUid = otherParticipantId(currentUserId)
                memberNames[otherUid]?.takeIf { it.isNotBlank() } ?: title.ifBlank { "Direct Message" }
            }
        }
    }

    fun otherParticipantId(currentUserId: String): String? =
        memberUids.firstOrNull { it != currentUserId }

    fun displayAvatar(currentUserId: String): String? {
        if (chatType != "direct") return null
        val otherUid = otherParticipantId(currentUserId) ?: return null
        return memberAvatars[otherUid]?.takeIf { it.isNotBlank() }
    }

    fun isUnreadFor(currentUserId: String): Boolean {
        if (lastMessageSenderId.isBlank() || lastMessageSenderId == currentUserId) return false
        val msgTime = lastMessageAt ?: return false
        val myReadTime = readAtMap[currentUserId] as? Timestamp ?: return true
        return msgTime.compareTo(myReadTime) > 0
    }

    fun isLastMessageReadByOther(currentUserId: String): Boolean {
        if (lastMessageSenderId != currentUserId) return false
        val msgTime = lastMessageAt ?: return false
        val others = memberUids.filter { it != currentUserId }
        if (others.isEmpty()) return true
        return others.any { otherId ->
            val otherRead = readAtMap[otherId] as? Timestamp
            otherRead != null && otherRead.compareTo(msgTime) >= 0
        }
    }

    fun typingLabel(currentUserId: String): String? {
        val othersTyping = typingUids.filter { it != currentUserId }
        if (othersTyping.isEmpty()) return null
        return if (chatType == "group") {
            val names = othersTyping.mapNotNull { memberNames[it]?.substringBefore(" ") }
            if (names.isEmpty()) "Someone is typing…"
            else "${names.joinToString(", ")} typing…"
        } else {
            "typing…"
        }
    }
}

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val chatId: String = "",
    val senderId: String = "",
    val senderName: String = "",
    val senderAvatarUrl: String? = null,
    val memberUids: List<String> = emptyList(),
    val messageType: String = "text",
    val text: String = "",
    val imageData: String? = null,
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToPreview: String? = null,
    val reactions: Map<String, List<String>> = emptyMap(),
    val pollQuestion: String? = null,
    val pollOptions: List<String>? = null,
    val pollVotes: Map<String, List<String>> = emptyMap(),
    val edited: Boolean = false,
    val deleted: Boolean = false,
    val expiresAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)
