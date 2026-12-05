package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ChatThread
import com.example.data.PublicProfile
import com.example.data.RelayRepository
import com.example.data.ThemePreferences
import com.example.data.UiState
import com.example.data.UserAccount
import com.example.data.extractReadableError
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class InboxFilter(val label: String) {
    ALL("All"),
    UNREAD("Unread"),
    DIRECT("Direct"),
    GROUPS("Groups"),
    PINNED("Pinned"),
}

class RelayHomeViewModel(
    private val repository: RelayRepository,
    private val themePreferences: ThemePreferences,
    val currentUserId: String,
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedFilter = MutableStateFlow(InboxFilter.ALL)
    val selectedFilter: StateFlow<InboxFilter> = _selectedFilter.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _events = MutableSharedFlow<String>()
    val events = _events.asSharedFlow()

    val myProfile: StateFlow<PublicProfile?> = repository.observeMyProfile(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing profile", firestoreError ?: error)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null,
        )

    val myAccount: StateFlow<UserAccount?> = repository.observeMyAccount(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing account", firestoreError ?: error)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null,
        )

    val chatsState: StateFlow<UiState<List<ChatThread>>> = repository.observeChats(currentUserId)
        .map<List<ChatThread>, UiState<List<ChatThread>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Error observing chats", root)
            emit(UiState.Error(extractReadableError(root, "Failed to load conversations")))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading,
        )

    val directoryState: StateFlow<UiState<List<PublicProfile>>> = repository.observeDirectory(currentUserId)
        .map<List<PublicProfile>, UiState<List<PublicProfile>>> { list ->
            UiState.Success(list.filter { it.userId != currentUserId })
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Error observing directory", root)
            emit(UiState.Error(extractReadableError(root, "Failed to load directory")))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading,
        )

    val filteredChatsState: StateFlow<UiState<List<ChatThread>>> = combine(
        chatsState,
        myAccount,
        _searchQuery,
        _selectedFilter,
    ) { state, account, query, filter ->
        when (state) {
            is UiState.Loading -> UiState.Loading
            is UiState.Error -> state
            is UiState.Success -> {
                val pinnedIds = account?.pinnedChatIds ?: emptyList()
                val archivedIds = account?.archivedChatIds ?: emptyList()
                val q = query.trim().lowercase()
                val filtered = state.data
                    .filter { it.id !in archivedIds }
                    .filter { chat ->
                        when (filter) {
                            InboxFilter.ALL -> true
                            InboxFilter.UNREAD -> chat.isUnreadFor(currentUserId)
                            InboxFilter.DIRECT -> chat.chatType == "direct" || chat.chatType == "notes"
                            InboxFilter.GROUPS -> chat.chatType == "group"
                            InboxFilter.PINNED -> chat.id in pinnedIds
                        }
                    }
                    .filter { chat ->
                        if (q.isEmpty()) true
                        else chat.displayTitle(currentUserId).lowercase().contains(q) ||
                            chat.lastMessageText.lowercase().contains(q)
                    }
                    .sortedWith(
                        compareByDescending<ChatThread> { it.id in pinnedIds }
                            .thenByDescending { it.lastMessageAt?.seconds ?: 0L }
                    )
                UiState.Success(filtered)
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = UiState.Loading,
    )

    init {
        viewModelScope.launch {
            val user = Firebase.auth.currentUser
            if (user != null && user.uid == currentUserId) {
                repository.ensureUserProvisioned(user).onFailure { err ->
                    _events.emit(extractReadableError(err, "Could not sync profile"))
                }
            }
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setFilter(filter: InboxFilter) {
        _selectedFilter.value = filter
    }

    fun openDirectChat(otherUser: PublicProfile, onReady: (String) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.openOrCreateDirectChat(myProfile.value, otherUser)
            _isBusy.value = false
            result.onSuccess { chatId -> onReady(chatId) }
                .onFailure { err -> _events.emit(extractReadableError(err, "Unable to open chat")) }
        }
    }

    fun openNotesChat(onReady: (String) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.openOrCreateNotesChat(myProfile.value)
            _isBusy.value = false
            result.onSuccess { chatId -> onReady(chatId) }
                .onFailure { err -> _events.emit(extractReadableError(err, "Unable to open Saved Notes")) }
        }
    }

    fun createGroup(
        title: String,
        description: String,
        members: List<PublicProfile>,
        onReady: (String) -> Unit,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createGroupChat(title, description, myProfile.value, members)
            _isBusy.value = false
            result.onSuccess { chatId -> onReady(chatId) }
                .onFailure { err -> _events.emit(extractReadableError(err, "Unable to create group")) }
        }
    }

    fun togglePinChat(chatId: String) {
        val current = myAccount.value?.pinnedChatIds ?: emptyList()
        val next = if (chatId in current) current - chatId else current + chatId
        viewModelScope.launch {
            repository.updateAccountPreferences(pinnedChatIds = next)
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to update pin")) }
        }
    }

    fun toggleMuteChat(chatId: String) {
        val current = myAccount.value?.mutedChatIds ?: emptyList()
        val next = if (chatId in current) current - chatId else current + chatId
        viewModelScope.launch {
            repository.updateAccountPreferences(mutedChatIds = next)
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to update mute")) }
        }
    }

    fun updateProfile(displayName: String, handle: String, statusNote: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.updateMyProfile(displayName, handle, statusNote)
            _isBusy.value = false
            result.onSuccess { _events.emit("Profile updated") }
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to update profile")) }
        }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch {
            themePreferences.setThemeMode(mode)
            repository.updateAccountPreferences(themeMode = mode)
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to sync theme")) }
        }
    }

    fun setReadReceipts(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateAccountPreferences(readReceipts = enabled)
                .onFailure { err -> _events.emit(extractReadableError(err, "Failed to update preference")) }
        }
    }

    suspend fun markOfflineBeforeSignOut() {
        repository.setOnlineStatus(false)
    }

    private companion object {
        const val TAG = "RelayHomeVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
