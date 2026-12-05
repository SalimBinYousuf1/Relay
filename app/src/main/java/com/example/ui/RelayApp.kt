package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.data.RelayRepository
import com.example.data.ThemePreferences
import com.example.data.UiState
import com.example.data.attemptAutoSignIn
import com.example.data.signOut
import com.example.ui.components.RelayEmptyState
import com.example.ui.components.RelayHairlineDivider
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ChatRoomScreen
import com.example.ui.screens.ChatsListScreen
import com.example.ui.screens.PeopleScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.theme.RelayTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

const val ROUTE_HOME = "home"
const val ROUTE_CHAT = "chat/{chatId}"

private enum class HomeTab {
    CHATS, PEOPLE, PROFILE
}

@Composable
fun RelayApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val themePreferences = remember(context) { ThemePreferences(context.applicationContext) }
    val themeMode by themePreferences.themeModeFlow.collectAsStateWithLifecycle(initialValue = "system")

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    LaunchedEffect(Unit) {
        if (Firebase.auth.currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = { currentUser = Firebase.auth.currentUser },
                onUnauthenticated = {},
                scope = scope,
            )
        }
    }

    RelayTheme(themeMode = themeMode) {
        val user = currentUser
        if (user == null) {
            AuthScreen(
                onAuthSuccess = { currentUser = Firebase.auth.currentUser },
            )
        } else {
            key(user.uid) {
                RelayAuthenticatedRoot(
                    currentUserId = user.uid,
                    localThemeMode = themeMode,
                    onSignOut = { cleanup ->
                        signOut(
                            credentialManager = credentialManager,
                            scope = scope,
                            beforeSignOut = cleanup,
                            onSignOutComplete = { currentUser = null },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun RelayAuthenticatedRoot(
    currentUserId: String,
    localThemeMode: String,
    onSignOut: (beforeSignOut: suspend () -> Unit) -> Unit,
) {
    val homeViewModel: RelayHomeViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                RelayHomeViewModel(
                    repository = RelayRepository(db),
                    themePreferences = ThemePreferences(app),
                    currentUserId = currentUserId,
                )
            }
        },
    )

    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val presenceRepo = remember(currentUserId, context) {
        val db = FirebaseFirestore.getInstance(context.applicationContext.getString(R.string.firestore_database_id))
        RelayRepository(db)
    }

    DisposableEffect(lifecycleOwner, currentUserId) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launchSetOnline(presenceRepo, true)
                }
                Lifecycle.Event.ON_STOP -> {
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launchSetOnline(presenceRepo, false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val myProfile by homeViewModel.myProfile.collectAsStateWithLifecycle()
    val myAccount by homeViewModel.myAccount.collectAsStateWithLifecycle()
    val chatsState by homeViewModel.filteredChatsState.collectAsStateWithLifecycle()
    val allChatsState by homeViewModel.chatsState.collectAsStateWithLifecycle()
    val directoryState by homeViewModel.directoryState.collectAsStateWithLifecycle()
    val searchQuery by homeViewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedFilter by homeViewModel.selectedFilter.collectAsStateWithLifecycle()

    val unreadCount = remember(allChatsState, currentUserId) {
        val list = (allChatsState as? UiState.Success)?.data ?: emptyList()
        list.count { it.isUnreadFor(currentUserId) }
    }
    val directoryList = (directoryState as? UiState.Success)?.data ?: emptyList()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        homeViewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    var activeTab by rememberSaveable { mutableStateOf(HomeTab.CHATS) }
    var selectedSplitChatId by rememberSaveable { mutableStateOf<String?>(null) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 840.dp

        if (isExpanded) {
            // Adaptive Tablet / Foldable Layout: NavigationRail + List-Detail Split Pane
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                containerColor = MaterialTheme.colorScheme.background,
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight(),
                    ) {
                        HomeTab.entries.forEach { tab ->
                            val selected = tab == activeTab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = {
                                    TabIcon(tab = tab, selected = selected, unreadCount = unreadCount)
                                },
                                label = { Text(tabLabel(tab)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                ),
                                modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}"),
                            )
                        }
                    }
                    VerticalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    when (activeTab) {
                        HomeTab.CHATS -> {
                            Row(modifier = Modifier.fillMaxSize()) {
                                ChatsListScreen(
                                    chatsState = chatsState,
                                    directoryState = directoryState,
                                    myAccount = myAccount,
                                    currentUserId = currentUserId,
                                    selectedChatId = selectedSplitChatId,
                                    searchQuery = searchQuery,
                                    selectedFilter = selectedFilter,
                                    onSearchQueryChange = homeViewModel::setSearchQuery,
                                    onFilterChange = homeViewModel::setFilter,
                                    onOpenChat = { chatId -> selectedSplitChatId = chatId },
                                    onStartDirectChat = { person ->
                                        homeViewModel.openDirectChat(person) { chatId ->
                                            selectedSplitChatId = chatId
                                        }
                                    },
                                    onOpenNotesChat = {
                                        homeViewModel.openNotesChat { chatId ->
                                            selectedSplitChatId = chatId
                                        }
                                    },
                                    onCreateGroup = { title, desc, members ->
                                        homeViewModel.createGroup(title, desc, members) { chatId ->
                                            selectedSplitChatId = chatId
                                        }
                                    },
                                    onTogglePin = homeViewModel::togglePinChat,
                                    onToggleMute = homeViewModel::toggleMuteChat,
                                    modifier = Modifier
                                        .width(360.dp)
                                        .fillMaxHeight(),
                                )
                                VerticalDivider(
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .background(MaterialTheme.colorScheme.background),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val chatId = selectedSplitChatId
                                    if (chatId == null) {
                                        RelayEmptyState(
                                            icon = Icons.Rounded.Forum,
                                            title = "Select a conversation",
                                            body = "Choose a thread on the left or start a new message.",
                                        )
                                    } else {
                                        val chatVm: ChatRoomViewModel = viewModel(
                                            key = "${currentUserId}_$chatId",
                                            factory = viewModelFactory {
                                                initializer {
                                                    val app = checkNotNull(this[APPLICATION_KEY])
                                                    val db = FirebaseFirestore.getInstance(
                                                        app.getString(R.string.firestore_database_id)
                                                    )
                                                    ChatRoomViewModel(RelayRepository(db), currentUserId, chatId)
                                                }
                                            },
                                        )
                                        ChatRoomScreen(
                                            viewModel = chatVm,
                                            myProfile = myProfile,
                                            directory = directoryList,
                                            showReadReceipts = myAccount?.readReceipts ?: true,
                                            showBackButton = false,
                                            onBack = { selectedSplitChatId = null },
                                        )
                                    }
                                }
                            }
                        }
                        HomeTab.PEOPLE -> PeopleScreen(
                            directoryState = directoryState,
                            myProfile = myProfile,
                            onStartDirectChat = { person ->
                                homeViewModel.openDirectChat(person) { chatId ->
                                    selectedSplitChatId = chatId
                                    activeTab = HomeTab.CHATS
                                }
                            },
                            onOpenSavedNotes = {
                                homeViewModel.openNotesChat { chatId ->
                                    selectedSplitChatId = chatId
                                    activeTab = HomeTab.CHATS
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        HomeTab.PROFILE -> ProfileScreen(
                            myProfile = myProfile,
                            myAccount = myAccount,
                            themeMode = localThemeMode,
                            onUpdateProfile = homeViewModel::updateProfile,
                            onThemeModeChange = homeViewModel::setThemeMode,
                            onReadReceiptsChange = homeViewModel::setReadReceipts,
                            onSignOutClick = { onSignOut { homeViewModel.markOfflineBeforeSignOut() } },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        } else {
            // Compact Phone Layout: Navigation Compose + Bottom NavigationBar
            val navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = ROUTE_HOME,
                modifier = Modifier.fillMaxSize(),
            ) {
                composable(ROUTE_HOME) {
                    Scaffold(
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        containerColor = MaterialTheme.colorScheme.background,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        bottomBar = {
                            Box {
                                RelayHairlineDivider(modifier = Modifier.align(Alignment.TopCenter))
                                NavigationBar(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                    tonalElevation = 0.dp,
                                    windowInsets = WindowInsets.navigationBars,
                                ) {
                                    HomeTab.entries.forEach { tab ->
                                        val selected = tab == activeTab
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { activeTab = tab },
                                            icon = {
                                                TabIcon(
                                                    tab = tab,
                                                    selected = selected,
                                                    unreadCount = unreadCount,
                                                )
                                            },
                                            label = { Text(tabLabel(tab)) },
                                            colors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            ),
                                            modifier = Modifier.testTag("bottom_tab_${tab.name.lowercase()}"),
                                        )
                                    }
                                }
                            }
                        },
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .statusBarsPadding(),
                        ) {
                            when (activeTab) {
                                HomeTab.CHATS -> ChatsListScreen(
                                    chatsState = chatsState,
                                    directoryState = directoryState,
                                    myAccount = myAccount,
                                    currentUserId = currentUserId,
                                    selectedChatId = null,
                                    searchQuery = searchQuery,
                                    selectedFilter = selectedFilter,
                                    onSearchQueryChange = homeViewModel::setSearchQuery,
                                    onFilterChange = homeViewModel::setFilter,
                                    onOpenChat = { chatId ->
                                        navController.navigate("chat/$chatId")
                                    },
                                    onStartDirectChat = { person ->
                                        homeViewModel.openDirectChat(person) { chatId ->
                                            navController.navigate("chat/$chatId")
                                        }
                                    },
                                    onOpenNotesChat = {
                                        homeViewModel.openNotesChat { chatId ->
                                            navController.navigate("chat/$chatId")
                                        }
                                    },
                                    onCreateGroup = { title, desc, members ->
                                        homeViewModel.createGroup(title, desc, members) { chatId ->
                                            navController.navigate("chat/$chatId")
                                        }
                                    },
                                    onTogglePin = homeViewModel::togglePinChat,
                                    onToggleMute = homeViewModel::toggleMuteChat,
                                )
                                HomeTab.PEOPLE -> PeopleScreen(
                                    directoryState = directoryState,
                                    myProfile = myProfile,
                                    onStartDirectChat = { person ->
                                        homeViewModel.openDirectChat(person) { chatId ->
                                            navController.navigate("chat/$chatId")
                                        }
                                    },
                                    onOpenSavedNotes = {
                                        homeViewModel.openNotesChat { chatId ->
                                            navController.navigate("chat/$chatId")
                                        }
                                    },
                                )
                                HomeTab.PROFILE -> ProfileScreen(
                                    myProfile = myProfile,
                                    myAccount = myAccount,
                                    themeMode = localThemeMode,
                                    onUpdateProfile = homeViewModel::updateProfile,
                                    onThemeModeChange = homeViewModel::setThemeMode,
                                    onReadReceiptsChange = homeViewModel::setReadReceipts,
                                    onSignOutClick = {
                                        onSignOut { homeViewModel.markOfflineBeforeSignOut() }
                                    },
                                )
                            }
                        }
                    }
                }

                composable(
                    route = ROUTE_CHAT,
                    arguments = listOf(navArgument("chatId") { type = NavType.StringType }),
                ) { backStackEntry ->
                    val chatId = backStackEntry.arguments?.getString("chatId").orEmpty()
                    val chatVm: ChatRoomViewModel = viewModel(
                        key = "${currentUserId}_$chatId",
                        factory = viewModelFactory {
                            initializer {
                                val app = checkNotNull(this[APPLICATION_KEY])
                                val db = FirebaseFirestore.getInstance(
                                    app.getString(R.string.firestore_database_id)
                                )
                                ChatRoomViewModel(RelayRepository(db), currentUserId, chatId)
                            }
                        },
                    )
                    ChatRoomScreen(
                        viewModel = chatVm,
                        myProfile = myProfile,
                        directory = directoryList,
                        showReadReceipts = myAccount?.readReceipts ?: true,
                        showBackButton = true,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchSetOnline(
    repository: RelayRepository,
    online: Boolean,
) {
    this.launch {
        repository.setOnlineStatus(online)
    }
}

@Composable
private fun TabIcon(tab: HomeTab, selected: Boolean, unreadCount: Int) {
    val icon = when (tab) {
        HomeTab.CHATS -> if (selected) Icons.Rounded.Forum else Icons.Outlined.Forum
        HomeTab.PEOPLE -> if (selected) Icons.Rounded.People else Icons.Outlined.People
        HomeTab.PROFILE -> if (selected) Icons.Rounded.Person else Icons.Outlined.Person
    }
    val label = tabLabel(tab)
    if (tab == HomeTab.CHATS && unreadCount > 0) {
        BadgedBox(
            badge = {
                Badge(containerColor = MaterialTheme.colorScheme.primary) {
                    Text(
                        text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = label)
        }
    } else {
        Icon(imageVector = icon, contentDescription = label)
    }
}

@Composable
private fun tabLabel(tab: HomeTab): String = when (tab) {
    HomeTab.CHATS -> stringResource(R.string.nav_chats)
    HomeTab.PEOPLE -> stringResource(R.string.nav_people)
    HomeTab.PROFILE -> stringResource(R.string.nav_profile)
}
