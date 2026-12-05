package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ChatMessage
import com.example.data.ChatThread
import com.example.data.ImageAttachmentHelper
import com.example.data.PublicProfile
import com.example.data.RelayRepository
import com.example.data.UiState
import com.example.data.extractReadableError
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ChatRoomViewModel(
    private val repository: RelayRepository,
    val currentUserId: String,
    val chatId: String,
) : ViewModel() {

    val chatState: StateFlow<UiState<ChatThread?>> = repository.observeChat(chatId, currentUserId)
        .map<ChatThread?, UiState<ChatThread?>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Error observing chat $chatId", root)
            emit(UiState.Error(extractReadableError(root, "Failed to load conversation")))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading,
        )

    val messagesState: StateFlow<UiState<List<ChatMessage>>> =
        repository.observeMessages(chatId, currentUserId)
            .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing messages $chatId", root)
                emit(UiState.Error(extractReadableError(root, "Failed to load messages")))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading,
            )

    private val _composerText = MutableStateFlow("")
    val composerText: StateFlow<String> = _composerText.asStateFlow()

    private val _replyingTo = MutableStateFlow<ChatMessage?>(null)
    val replyingTo: StateFlow<ChatMessage?> = _replyingTo.asStateFlow()

    private val _editingMessage = MutableStateFlow<ChatMessage?>(null)
    val editingMessage: StateFlow<ChatMessage?> = _editingMessage.asStateFlow()

    private val _pendingImageDataUri = MutableStateFlow<String?>(null)
    val pendingImageDataUri: StateFlow<String?> = _pendingImageDataUri.asStateFlow()

    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    private val _events = MutableSharedFlow<String>()
    val events = _events.asSharedFlow()

    private var typingStopJob: Job? = null

    init {
        viewModelScope.launch {
            repository.markChatRead(chatId)
        }
    }

    fun markReadIfNeeded() {
        val chat = (chatState.value as? UiState.Success)?.data ?: return
        if (chat.isUnreadFor(currentUserId)) {
            viewModelScope.launch {
                repository.markChatRead(chatId)
            }
        }
    }

    fun onComposerTextChanged(next: String) {
        _composerText.value = next
        val chat = (chatState.value as? UiState.Success)?.data ?: return
        if (chat.chatType == "notes") return

        typingStopJob?.cancel()
        if (next.isNotBlank() && _editingMessage.value == null) {
            viewModelScope.launch { repository.setTyping(chat, true) }
            typingStopJob = viewModelScope.launch {
                delay(2400L)
                repository.setTyping(chat, false)
            }
        } else {
            viewModelScope.launch { repository.setTyping(chat, false) }
        }
    }

    fun startReply(message: ChatMessage) {
        _editingMessage.value = null
        _replyingTo.value = message
    }

    fun cancelReply() {
        _replyingTo.value = null
    }

    fun startEditing(message: ChatMessage) {
        _replyingTo.value = null
        _pendingImageDataUri.value = null
        _editingMessage.value = message
        _composerText.value = message.text
    }

    fun cancelEditing() {
        _editingMessage.value = null
        _composerText.value = ""
    }

    fun attachImage(context: Context, uri: Uri) {
        viewModelScope.launch {
            _isSending.value = true
            val encoded = ImageAttachmentHelper.encodeUriToDataUri(context, uri)
            _isSending.value = false
            encoded.onSuccess { dataUri ->
                _pendingImageDataUri.value = dataUri
            }.onFailure { err ->
                _events.emit(err.localizedMessage ?: "Failed to process image")
            }
        }
    }

    fun clearPendingImage() {
        _pendingImageDataUri.value = null
    }

    fun sendOrSaveEdit(myProfile: PublicProfile?) {
        val editing = _editingMessage.value
        val text = _composerText.value
        if (editing != null) {
            if (text.isBlank()) return
            viewModelScope.launch {
                _isSending.value = true
                val res = repository.editMessage(chatId, editing.id, text)
                _isSending.value = false
                res.onSuccess {
                    _editingMessage.value = null
                    _composerText.value = ""
                }.onFailure { err ->
                    _events.emit(extractReadableError(err, "Failed to edit message"))
                }
            }
            return
        }

        val chat = (chatState.value as? UiState.Success)?.data ?: return
        val image = _pendingImageDataUri.value
        if (text.isBlank() && image.isNullOrBlank()) return

        val senderName = myProfile?.displayName?.takeIf { it.isNotBlank() }
            ?: chat.memberNames[currentUserId]
            ?: "Relay User"
        val senderAvatar = myProfile?.avatarUrl

        typingStopJob?.cancel()
        viewModelScope.launch {
            _isSending.value = true
            val res = repository.sendTextOrImageMessage(
                chat = chat,
                senderName = senderName,
                senderAvatarUrl = senderAvatar,
                text = text,
                imageDataUri = image,
                replyTo = _replyingTo.value,
            )
            _isSending.value = false
            res.onSuccess {
                _composerText.value = ""
                _replyingTo.value = null
                _pendingImageDataUri.value = null
            }.onFailure { err ->
                _events.emit(extractReadableError(err, "Failed to send message"))
            }
        }
    }

    fun sendPoll(myProfile: PublicProfile?, question: String, options: List<String>) {
        val chat = (chatState.value as? UiState.Success)?.data ?: return
        val senderName = myProfile?.displayName?.takeIf { it.isNotBlank() }
            ?: chat.memberNames[currentUserId]
            ?: "Relay User"
        viewModelScope.launch {
            _isSending.value = true
            val res = repository.sendPollMessage(
                chat = chat,
                senderName = senderName,
                senderAvatarUrl = myProfile?.avatarUrl,
                question = question,
                options = options,
            )
            _isSending.value = false
            res.onFailure { err ->
                _events.emit(extractReadableError(err, "Failed to send poll"))
            }
        }
    }

    fun toggleReaction(message: ChatMessage, emoji: String) {
        viewModelScope.launch {
            repository.toggleReaction(chatId, message.id, emoji, message.reactions)
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to react")) }
        }
    }

    fun votePoll(message: ChatMessage, optionIndex: Int) {
        viewModelScope.launch {
            repository.votePoll(chatId, message.id, optionIndex, message.pollVotes)
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to submit vote")) }
        }
    }

    fun unsendMessage(message: ChatMessage) {
        viewModelScope.launch {
            repository.unsendMessage(chatId, message.id)
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to unsend message")) }
        }
    }

    fun togglePinMessage(message: ChatMessage) {
        val chat = (chatState.value as? UiState.Success)?.data ?: return
        val isAlreadyPinned = chat.pinnedMessageId == message.id
        viewModelScope.launch {
            val preview = if (isAlreadyPinned) null else when {
                message.deleted -> "Message unsent"
                message.messageType == "poll" -> "Poll: ${message.pollQuestion ?: message.text}"
                message.messageType == "image" && message.text.isBlank() -> "Photo"
                else -> message.text.take(280)
            }
            repository.pinMessage(chatId, if (isAlreadyPinned) null else message.id, preview)
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to update pin")) }
        }
    }

    fun clearPinnedMessage() {
        viewModelScope.launch {
            repository.pinMessage(chatId, null, null)
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to unpin")) }
        }
    }

    fun updateChatSettings(title: String, description: String, disappearingHours: Long) {
        viewModelScope.launch {
            repository.updateChatSettings(chatId, title, description, disappearingHours)
                .onSuccess { _events.emit("Conversation settings updated") }
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to update settings")) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        typingStopJob?.cancel()
        val chat = (chatState.value as? UiState.Success)?.data
        if (chat != null && currentUserId in chat.typingUids) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                repository.setTyping(chat, false)
            }
        }
    }

    private companion object {
        const val TAG = "ChatRoomVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
