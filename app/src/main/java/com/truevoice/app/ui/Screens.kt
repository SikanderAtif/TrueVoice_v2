package com.truevoice.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.firebase.auth.userProfileChangeRequest
import com.google.firebase.Firebase
import com.google.firebase.storage.storage
import kotlinx.coroutines.tasks.await
import com.truevoice.app.R
import com.truevoice.app.TrueVoiceApp
import com.truevoice.app.call.CallManager
import com.truevoice.app.call.CallState
import com.truevoice.app.call.Verdict
import com.truevoice.app.data.AuthStage
import com.truevoice.app.data.AvatarStorage
import com.truevoice.app.data.UserHit
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun TrueVoiceRoot(app: TrueVoiceApp) {
    TrueVoiceTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val state by app.callManager.state.collectAsStateWithLifecycle()
            val stage by app.auth.stage.collectAsStateWithLifecycle()
            var onboarded by remember { mutableStateOf(app.store.onboarded) }
            val scope = rememberCoroutineScope()
            val nav = remember((stage as? AuthStage.Ready)?.uid) { HomeNav() }   // fresh for each account
            when {
                state !is CallState.Idle -> CallScreen(app.callManager, state, app.store.analysisEnabled)
                !onboarded -> OnboardingScreen(app) { onboarded = true }
                else -> when (val s = stage) {
                    AuthStage.Loading -> LoadingScreen()
                    AuthStage.SignedOut -> AuthScreen(app.auth)
                    is AuthStage.NeedsVerification -> VerifyEmailScreen(app.auth, s.email)
                    AuthStage.NeedsName -> ChooseNameScreen(app.auth, app.directory)
                    is AuthStage.Error -> AuthErrorScreen(s.message,
                        onRetry = { scope.launch { app.auth.refresh() } },
                        onSignOut = { app.auth.signOut() })
                    is AuthStage.Ready -> HomeScreen(app, s, nav)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- permissions
@Composable
fun rememberMicGate(): (() -> Unit) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) pending?.invoke()
        else Toast.makeText(ctx, "Microphone access is required for calls.", Toast.LENGTH_LONG).show()
        pending = null
    }
    return { action ->
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else { pending = action; launcher.launch(Manifest.permission.RECORD_AUDIO) }
    }
}

// ---------------------------------------------------------------- onboarding / consent
@Composable
fun OnboardingScreen(app: TrueVoiceApp, onDone: () -> Unit) {
    var micGranted by remember { mutableStateOf(false) }
    var phoneGranted by remember { mutableStateOf(false) }

    val perms = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { map ->
        micGranted = map[Manifest.permission.RECORD_AUDIO] == true
        phoneGranted = true
        app.store.saveConsent(true)
        onDone()
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BrandHeader {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp)) {
                LogoTile(64.dp)
                Spacer(Modifier.height(22.dp))
                Text("Welcome to\nTrueVoice", fontSize = 32.sp, fontWeight = FontWeight.Bold, lineHeight = 38.sp, color = Color.White)
                Spacer(Modifier.height(10.dp))
                Text("Let's set up your protection in three easy steps.", color = Color.White, fontSize = 15.sp)
            }
        }
        Column(Modifier.padding(24.dp).navigationBarsPadding()) {
            SectionTitle("System Permissions")
            Spacer(Modifier.height(14.dp))
            PermissionCard(R.drawable.ic_mic, "Microphone Access", "Required to analyze incoming audio for deepfake patterns during calls.")
            Spacer(Modifier.height(12.dp))
            PermissionCard(R.drawable.ic_phone, "Phone Access", "Required to enable automated call forwarding to your secure VoIP number.")
            Spacer(Modifier.height(32.dp))
            Button(
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(16.dp),
                onClick = { launcher.launch(perms) }
            ) { Text("Secure My Network →", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
    }
}

@Composable
fun PermissionCard(iconRes: Int, title: String, desc: String) {
    BrandCard {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Brand.Ice, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(iconRes), contentDescription = null, tint = Brand.Blue, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("Required", fontSize = 12.sp, color = Brand.Blue, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(desc, fontSize = 13.sp, color = Brand.Slate, lineHeight = 18.sp)
            }
        }
    }
}

/** The app logo: white shield on a lighter tile, for use on the blue header. */
@Composable
fun LogoTile(size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(size * 0.28f)), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_shield), contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.62f))
    }
}

// ---------------------------------------------------------------- home / dialer
@Composable
internal fun HomeScreen(app: TrueVoiceApp, me: AuthStage.Ready, nav: HomeNav) {
    val cm = app.callManager
    val ctx = LocalContext.current
    val selectedTab = nav.tab

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<UserHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    val micGate = rememberMicGate()
    val scope = rememberCoroutineScope()

    val friends by remember(me.uid) { app.directory.friendsFlow(me.uid) }.collectAsStateWithLifecycle(emptyList())
    val requests by remember(me.uid) { app.directory.friendRequestsFlow(me.uid) }.collectAsStateWithLifecycle(emptyList())
    val sentReqs by remember(me.uid) { app.directory.sentRequestsFlow(me.uid) }.collectAsStateWithLifecycle(emptySet())
    val conversations by remember(me.uid) { app.messenger.conversations() }.collectAsStateWithLifecycle(emptyList())
    val unread = remember(conversations) { conversations.associate { it.peerUid to it.unread } }

    // Chats with people who are no longer friends still show: look their names up once.
    val otherNames = remember(me.uid) { mutableStateMapOf<String, String>() }
    val strangers = conversations.map { it.peerUid }.filter { uid -> friends.none { it.uid == uid } && uid !in otherNames }.sorted()
    LaunchedEffect(strangers) {
        if (strangers.isEmpty()) return@LaunchedEffect
        delay(1_500)   // the friends list is usually still loading; it restarts this when it arrives
        strangers.forEach { uid ->
            app.directory.nameOf(uid)
            app.directory.cachedName(uid)?.let { otherNames[uid] = it }
        }
    }
    val personFor = { uid: String ->
        friends.firstOrNull { it.uid == uid } ?: UserHit(uid, otherNames[uid] ?: app.directory.cachedName(uid) ?: "TrueVoice user")
    }

    // A message notification was tapped: open that friend's chat once the friends list has loaded.
    val openChatUid by app.openChat.collectAsStateWithLifecycle()
    LaunchedEffect(openChatUid, friends) {
        val uid = openChatUid ?: return@LaunchedEffect
        val friend = friends.firstOrNull { it.uid == uid } ?: return@LaunchedEffect
        nav.openChatFromList(friend)
        app.openChat.value = null
    }

    LaunchedEffect(query) {
        searchError = null
        if (query.length < 2) { results = emptyList(); searching = false; return@LaunchedEffect }
        delay(300)
        searching = true
        runCatching { app.directory.search(query) }
            .onSuccess { hits -> results = hits.filter { it.uid != me.uid } }
            .onFailure { results = emptyList(); searchError = "Search failed. Check your connection." }
        searching = false
    }

    // Chats picked for deletion; one that has disappeared in the meantime no longer counts.
    val picked = nav.selectedChats?.filterTo(mutableSetOf()) { uid -> conversations.any { it.peerUid == uid } }
    var confirmDelete by remember { mutableStateOf(false) }

    val page = nav.top
    val chatPeer = (page as? Page.Chat)?.user
    val viewing = (page as? Page.Profile)?.user
    if (chatPeer != null) {
        val peer = friends.firstOrNull { it.uid == chatPeer.uid } ?: chatPeer   // newest name and photo
        ChatScreen(
            messenger = app.messenger,
            peer = peer,
            isFriend = friends.any { it.uid == chatPeer.uid },
            draft = nav.drafts[chatPeer.uid].orEmpty(),
            onDraftChange = { nav.drafts[chatPeer.uid] = it },
            onCall = { micGate { cm.placeCall(peer.uid, peer.displayName) } },
            onOpenProfile = { nav.open(Page.Profile(peer)) },
            onBack = nav::back
        )
    } else if (viewing != null) {
        val isFriend = friends.any { it.uid == viewing.uid }
        val isPending = sentReqs.contains(viewing.uid)
        OtherUserProfileScreen(
            user = viewing,
            isFriend = isFriend,
            isPending = isPending,
            onBack = nav::back,
            onAddFriend = { scope.launch { runCatching { app.directory.sendFriendRequest(me.uid, me.displayName, viewing.uid) } } },
            onCancelRequest = { scope.launch { runCatching { app.directory.cancelFriendRequest(me.uid, viewing.uid) } } },
            onRemoveFriend = { scope.launch { runCatching { app.directory.removeFriend(me.uid, viewing.uid) } } },
            onCall = { micGate { cm.placeCall(viewing.uid, viewing.displayName) } },
            onMessage = { nav.open(Page.Chat(viewing)) }
        )
    } else Scaffold(
        containerColor = Brand.Mist,
        topBar = {
            BrandHeader {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LogoTile(38.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("TrueVoice", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    TextButton(onClick = { cm.disconnect(); app.store.clearSession(); app.auth.signOut() }) {
                        Text("Logout", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                if (picked != null) SelectionHeader(
                    picked.size, fontSize = 24.sp,
                    onClose = { nav.selectedChats = null },
                    onDelete = { confirmDelete = true },
                    modifier = Modifier.padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 18.dp).heightIn(min = 48.dp)
                ) else Text(
                    when (selectedTab) {
                        TAB_CHATS -> "Chats"
                        TAB_NOTIFICATIONS -> "Notifications"
                        TAB_PROFILE -> "Your profile"
                        else -> "Hi, ${me.displayName}"
                    },
                    Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = if (selectedTab == TAB_HOME) 10.dp else 18.dp)
                        .heightIn(min = 48.dp).wrapContentHeight(),
                    fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (selectedTab == TAB_HOME) TextField(
                    value = query,
                    onValueChange = { query = it.trim().take(20) },
                    placeholder = { Text("Search users by name", color = Brand.Slate) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 22.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                    ),
                    trailingIcon = { if (searching) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                )
            }
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavTab(selectedTab == TAB_HOME, "Home", R.drawable.ic_home) { nav.selectTab(TAB_HOME) }
                NavTab(selectedTab == TAB_CHATS, "Chats", R.drawable.ic_chat, badge = conversations.sumOf { it.unread }) { nav.selectTab(TAB_CHATS) }
                NavTab(selectedTab == TAB_NOTIFICATIONS, "Notifications", R.drawable.ic_notifications, badge = requests.size) { nav.selectTab(TAB_NOTIFICATIONS) }
                NavTab(selectedTab == TAB_PROFILE, "Profile", R.drawable.ic_person) { nav.selectTab(TAB_PROFILE) }
            }
        }
    ) { innerPadding ->
        if (selectedTab == TAB_PROFILE) {
            ProfileTab(app, me, Modifier.padding(innerPadding))
        } else if (selectedTab == TAB_CHATS) {
            ChatsTab(
                conversations, personFor,
                selected = picked,
                onSelectedChange = { nav.selectedChats = it },
                onOpen = { nav.open(Page.Chat(it)) },
                onFindFriends = { nav.selectTab(TAB_HOME) },
                modifier = Modifier.padding(innerPadding)
            )
        } else {
            var isRefreshing by remember { mutableStateOf(false) }
            @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
            androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    isRefreshing = true
                    scope.launch {
                        runCatching { app.directory.syncFriendsProfiles(me.uid) }.onFailure { android.util.Log.e("PTR", "Error syncing", it) }
                        isRefreshing = false
                    }
                },
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            ) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {

                    if (selectedTab == TAB_HOME) {
                        Spacer(Modifier.height(20.dp))
                        searchError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (query.length >= 2 && !searching && results.isEmpty() && searchError == null) {
                            Text("No one found with that name.", fontSize = 14.sp, color = Brand.Slate, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
                        }
                        SectionTitle(if (query.isNotEmpty()) "Search Results" else "Friends")
                        Spacer(Modifier.height(12.dp))

                        if (query.isNotEmpty()) {
                            if (results.isNotEmpty()) {
                                results.forEach { hit ->
                                    SearchUserCard(
                                        name = hit.displayName,
                                        photoUrl = hit.photoUrl,
                                        isFriend = friends.any { it.uid == hit.uid },
                                        isPending = sentReqs.contains(hit.uid),
                                        onClick = { nav.open(Page.Profile(hit)) },
                                        onAddFriend = {
                                            scope.launch {
                                                runCatching { app.directory.sendFriendRequest(me.uid, me.displayName, hit.uid) }
                                            }
                                        },
                                        onCancelRequest = {
                                            scope.launch {
                                                runCatching { app.directory.cancelFriendRequest(me.uid, hit.uid) }
                                            }
                                        }
                                    )
                                }
                            }
                        } else {
                            if (friends.isNotEmpty()) {
                                friends.forEach { friend ->
                                    FriendCard(
                                        name = friend.displayName,
                                        photoUrl = friend.photoUrl,
                                        unread = unread[friend.uid] ?: 0,
                                        onClick = { nav.open(Page.Profile(friend)) }
                                    )
                                }
                            } else {
                                EmptyState(R.drawable.ic_contacts, "No friends yet", "Search for users to add friends and start a secure call.")
                            }
                        }
                    } else {
                        Spacer(Modifier.height(20.dp))
                        SectionTitle("Friend Requests")
                        Spacer(Modifier.height(12.dp))
                        if (requests.isEmpty()) {
                            EmptyState(R.drawable.ic_notifications, "No new friend requests", "When someone adds you, you can accept them here.")
                        } else {
                            requests.forEach { req ->
                                RequestCard(
                                    name = req.name,
                                    onAccept = {
                                        scope.launch {
                                            runCatching { app.directory.acceptFriendRequest(me.uid, me.displayName, me.photoUrl, req.uid, req.name, null) }
                                        }
                                    },
                                    onDecline = {
                                        scope.launch {
                                            runCatching { app.directory.declineFriendRequest(me.uid, req.uid) }
                                        }
                                    }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            } // close PullToRefreshBox
        }
    }

    if (confirmDelete && !picked.isNullOrEmpty()) DeleteDialog(
        title = deleteChatsTitle(picked.size),
        text = "All messages will be permanently deleted from this phone. The other person keeps their copy.",
        onConfirm = {
            app.messenger.deleteChats(picked)
            picked.forEach { com.truevoice.app.notify.MessageNotifier.cancel(ctx, it) }
            confirmDelete = false
            nav.selectedChats = null
        },
        onDismiss = { confirmDelete = false }
    )
}

private fun deleteChatsTitle(n: Int) = if (n == 1) "Delete this chat?" else "Delete $n chats?"

@Composable
private fun RowScope.NavTab(selected: Boolean, label: String, iconRes: Int, badge: Int = 0, onClick: () -> Unit) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = {
            BadgedBox(badge = {
                if (badge > 0) Badge(containerColor = Brand.Danger, contentColor = Color.White) { Text(countLabel(badge)) }
            }) { Icon(painterResource(iconRes), contentDescription = null) }
        },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) },
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = Color.White, indicatorColor = Brand.Blue, selectedTextColor = Brand.Blue,
            unselectedIconColor = Brand.Slate, unselectedTextColor = Brand.Slate
        )
    )
}

@Composable
fun ProfileTab(app: TrueVoiceApp, me: AuthStage.Ready, modifier: Modifier = Modifier) {
    var editName by remember(me.displayName) { mutableStateOf(me.displayName) }
    var photoUri by remember(me.photoUrl) { mutableStateOf<Uri?>(if (me.photoUrl != null) Uri.parse(me.photoUrl) else null) }
    var newPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var success by remember { mutableStateOf(false) }
    var showEmailDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) newPhotoUri = uri
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      BrandCard {
       Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Avatar(me.displayName, newPhotoUri ?: photoUri, 112.dp, Modifier.border(4.dp, Brand.Ice, CircleShape))
            IconButton(
                onClick = { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.size(40.dp).background(Brand.Blue, CircleShape).border(3.dp, Color.White, CircleShape)
            ) {
                Icon(painterResource(R.drawable.ic_edit), contentDescription = "Edit Photo", tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        if (photoUri != null || newPhotoUri != null) {
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = { photoUri = null; newPhotoUri = null }) {
                Icon(painterResource(R.drawable.ic_close), null, tint = Brand.Danger, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Remove Photo", color = Brand.Danger, fontSize = 13.sp)
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(me.displayName, fontWeight = FontWeight.Bold, fontSize = 24.sp)
        Spacer(Modifier.height(20.dp))

        OutlinedTextField(
            value = editName,
            onValueChange = { editName = it.take(20) },
            label = { Text("Display Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        )

        Spacer(Modifier.height(8.dp))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        if (success) { Text("Profile updated!", color = Brand.Success, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }

        Spacer(Modifier.height(16.dp))

        Button(
            modifier = Modifier.height(50.dp).fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            enabled = !isSaving,
            onClick = {
                isSaving = true
                error = null
                success = false
                scope.launch {
                    runCatching {
                        // "Remove Photo" only clears local state, so it must count as a change too;
                        // otherwise Save exits here, nothing is persisted, and the old photo comes back.
                        val removingPhoto = photoUri == null && newPhotoUri == null && me.photoUrl != null
                        if (editName.equals(me.displayName, ignoreCase = true) && newPhotoUri == null && !removingPhoto) {
                            success = true
                            isSaving = false
                            return@launch
                        }

                        var urlToSave = photoUri?.toString()
                        if (newPhotoUri != null) {
                            val bytes = context.contentResolver.openInputStream(newPhotoUri!!)?.use { it.readBytes() }
                                ?: throw Exception("Could not read image")

                            val type = context.contentResolver.getType(newPhotoUri!!) ?: "image/jpeg"
                            urlToSave = AvatarStorage.upload(bytes, type)
                        }
                        // Only wipe if they had a photo originally and now have none
                        val clearPhoto = (photoUri == null && newPhotoUri == null)
                        app.directory.updateProfile(me.uid, editName, urlToSave, clearPhoto)
                        // Also remove the old file from storage; the profile is already cleared, so a failure here is not fatal.
                        if (clearPhoto && me.photoUrl != null) runCatching { AvatarStorage.delete() }
                        val profileUpdates = userProfileChangeRequest {
                            displayName = editName
                            if (clearPhoto) this.photoUri = null else if (urlToSave != null) this.photoUri = Uri.parse(urlToSave)
                        }
                        app.auth.currentUser?.updateProfile(profileUpdates)?.await()
                        app.auth.currentUser?.reload()?.await()
                        app.auth.refresh()
                        photoUri = if (urlToSave != null) Uri.parse(urlToSave) else if (clearPhoto) null else photoUri
                        newPhotoUri = null
                    }.onSuccess {
                        success = true
                    }.onFailure {
                        error = it.message ?: "Failed to update profile. Make sure Firebase Storage is enabled."
                    }
                    isSaving = false
                }
            }
        ) {
            if (isSaving) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
            else Text("Save Changes", fontWeight = FontWeight.Bold, color = Color.White)
        }

        Spacer(Modifier.height(12.dp))

        OutlinedButton(
            modifier = Modifier.height(50.dp).fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            onClick = { showEmailDialog = true }
        ) { Text("Change Email", fontWeight = FontWeight.Bold) }
       }
      }
    }

    if (showEmailDialog) {
        ChangeEmailDialog(app.auth, onDismiss = { showEmailDialog = false })
    }
}

@Composable
fun ChangeEmailDialog(auth: com.truevoice.app.data.AuthRepository, onDismiss: () -> Unit) {
    var newEmail by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var success by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change Email") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (success) {
                    Text("A verification link has been sent to your new email address. Please click it to complete the change, then sign in again.", color = Brand.Success)
                } else {
                    Text("To link a new email, we need to verify your current password.", fontSize = 13.sp, color = Brand.Slate)
                    OutlinedTextField(
                        value = newEmail,
                        onValueChange = { newEmail = it.trim() },
                        label = { Text("New Email") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    PasswordField(password, { password = it }, "Current Password")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                }
            }
        },
        confirmButton = {
            if (success) {
                TextButton(onClick = { onDismiss(); auth.signOut() }) { Text("Sign Out") }
            } else {
                Button(
                    enabled = !busy && newEmail.isNotEmpty() && password.isNotEmpty(),
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            auth.changeEmail(newEmail, password).onSuccess { success = true }.onFailure { error = it.message }
                            busy = false
                        }
                    }
                ) { Text(if (busy) "Sending..." else "Send Verification") }
            }
        },
        dismissButton = {
            if (!success) TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") }
        }
    )
}

/** Shared layout of every person in a list: avatar, name, a line of detail, then actions. */
@Composable
private fun PersonCard(
    name: String, photoUrl: String?, detail: String, detailColor: Color = Brand.Slate,
    onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit
) {
    BrandCard(Modifier.padding(bottom = 10.dp), onClick = onClick) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(name, photoUrl, 50.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(detail, color = detailColor, fontSize = 13.sp, fontWeight = if (detailColor == Brand.Slate) FontWeight.Normal else FontWeight.Bold)
            }
            trailing()
        }
    }
}

/** Round tinted icon button. */
@Composable
private fun TintedIconButton(iconRes: Int, label: String, tint: Color, onClick: () -> Unit) {
    IconButton(onClick = onClick, colors = IconButtonDefaults.iconButtonColors(containerColor = tint.copy(alpha = 0.12f), contentColor = tint)) {
        Icon(painterResource(iconRes), contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun SearchUserCard(name: String, photoUrl: String?, isFriend: Boolean, isPending: Boolean, onClick: () -> Unit, onAddFriend: () -> Unit, onCancelRequest: () -> Unit) {
    val detail = when { isFriend -> "Friend"; isPending -> "Request sent"; else -> "Not friend" }
    PersonCard(name, photoUrl, detail, if (isFriend) Brand.Success else Brand.Slate, onClick) {
        if (!isFriend) {
            if (isPending) TintedIconButton(R.drawable.ic_pending, "Cancel Request", Brand.Slate, onCancelRequest)
            else TintedIconButton(R.drawable.ic_add, "Add Friend", Brand.Blue, onAddFriend)
        }
    }
}

@Composable
fun RequestCard(name: String, onAccept: () -> Unit, onDecline: () -> Unit) {
    PersonCard(name, null, "Wants to be friends") {
        TintedIconButton(R.drawable.ic_check, "Accept", Brand.Success, onAccept)
        Spacer(Modifier.width(8.dp))
        TintedIconButton(R.drawable.ic_close, "Decline", Brand.Danger, onDecline)
    }
}

@Composable
fun FriendCard(name: String, photoUrl: String?, unread: Int = 0, onClick: () -> Unit) {
    val detail = when (unread) { 0 -> "Tap to call or message"; 1 -> "1 new message"; else -> "$unread new messages" }
    PersonCard(name, photoUrl, detail, if (unread > 0) Brand.Blue else Brand.Slate, onClick) {
        if (unread > 0) CountBadge(unread)
    }
}

// ---------------------------------------------------------------- call screen
@Composable
fun CallScreen(cm: CallManager, state: CallState, defaultAnalysis: Boolean) {
    val micGate = rememberMicGate()
    val verdict by cm.analysis.collectAsStateWithLifecycle()
    val muted by cm.muted.collectAsStateWithLifecycle()
    val speaker by cm.speaker.collectAsStateWithLifecycle()
    val peerAnalysing by cm.peerAnalysing.collectAsStateWithLifecycle()
    val peerName by cm.peerName.collectAsStateWithLifecycle()

    CompositionLocalProvider(LocalContentColor provides Color.White) {
    Column(
        Modifier.fillMaxSize().background(Brand.night).systemBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween
    ) {
        when (state) {
            is CallState.Incoming -> {
                Header("Incoming call", peerName)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.peerAnalyses) {
                        Card(colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.14f), contentColor = Color.White)) { Text("$peerName's app analyses call audio live to detect AI-generated voices. Audio is not recorded or stored.", Modifier.padding(16.dp)) }
                    }
                    Text("Analysis checks the other person's voice for AI generation. Your choice below applies to this call only.", fontSize = 13.sp)
                    val withA = { micGate { cm.accept(true) } }
                    val withoutA = { micGate { cm.accept(false) } }
                    if (defaultAnalysis) {
                        CallButton("Answer with analysis", Brand.Success, withA)
                        CallButton("Answer without analysis", Color.White.copy(alpha = 0.16f), withoutA)
                    } else {
                        CallButton("Answer without analysis", Brand.Success, withoutA)
                        CallButton("Answer with analysis", Color.White.copy(alpha = 0.16f), withA)
                    }
                    CallButton("Decline", Brand.Danger) { cm.reject() }
                }
            }
            is CallState.Outgoing -> { Header("Calling…", peerName); HangUp(cm) }
            is CallState.Connecting -> { Header("Connecting…", peerName); HangUp(cm) }
            is CallState.Active -> {
                var secs by remember { mutableLongStateOf(0L) }
                LaunchedEffect(state.startedAt) {
                    while (true) { secs = (SystemClock.elapsedRealtime() - state.startedAt) / 1000; delay(500) }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Header("%02d:%02d".format(secs / 60, secs % 60), peerName)
                    VerdictBanner(verdict)
                    if (peerAnalysing) Text("$peerName's app is also analysing this call for AI-generated voices (live, not stored).", fontSize = 13.sp)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val chip = FilterChipDefaults.filterChipColors(
                            containerColor = Color.White.copy(alpha = 0.16f), labelColor = Color.White,
                            selectedContainerColor = Color.White, selectedLabelColor = Brand.Navy
                        )
                        FilterChip(selected = muted, onClick = { cm.setMuted(!muted) }, label = { Text(if (muted) "Muted" else "Mute") }, colors = chip, border = null)
                        FilterChip(selected = speaker, onClick = { cm.setSpeaker(!speaker) }, label = { Text("Speaker") }, colors = chip, border = null)
                    }
                    HangUp(cm)
                }
            }
            is CallState.Ended -> { Header(state.reason, ""); Spacer(Modifier.height(1.dp)) }
            CallState.Idle -> Unit
        }
    }
    }
}

@Composable fun Header(title: String, sub: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 40.dp)) {
        if (sub.isNotEmpty()) {
            Box(Modifier.size(148.dp).background(Color.White.copy(alpha = 0.10f), CircleShape), contentAlignment = Alignment.Center) {
                Avatar(sub, null, 112.dp, Modifier.border(3.dp, Color.White, CircleShape))
            }
            Spacer(Modifier.height(20.dp))
            Text(sub, fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(title, fontSize = 18.sp)
        } else Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable private fun CallButton(label: String, color: Color, onClick: () -> Unit) {
    Button(
        modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(27.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White), onClick = onClick
    ) { Text(label, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
}

@Composable fun HangUp(cm: CallManager) = CallButton("Hang up", Brand.Danger) { cm.hangup() }

@Composable fun VerdictBanner(v: Verdict) {
    val (bg, text) = when (v) {
        is Verdict.Suspicious -> Color(0xFFB3261E) to "⚠ Possible AI-generated voice (${(v.score * 100).toInt()}%).\nDo not share codes, passwords or money."
        is Verdict.Clear -> Color(0xFF1B6B3A) to "No AI-generated voice detected"
        Verdict.Starting -> Color(0xFF455A64) to "Starting voice analysis…"
        Verdict.Unavailable -> Color(0xFF9A5B00) to "Voice analysis unavailable — this call is NOT being checked"
        is Verdict.Off -> Color(0xFF455A64) to "Voice analysis off: ${v.reason}"
    }
    Box(Modifier.fillMaxWidth().background(bg, RoundedCornerShape(14.dp)).padding(18.dp)) {
        Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

@Composable
internal fun OtherUserProfileScreen(
    user: UserHit,
    isFriend: Boolean,
    isPending: Boolean,
    onBack: () -> Unit,
    onAddFriend: () -> Unit,
    onCancelRequest: () -> Unit,
    onRemoveFriend: () -> Unit,
    onCall: () -> Unit,
    onMessage: () -> Unit
) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(Brand.Mist).verticalScroll(rememberScrollState())) {
        BrandHeader {
            IconButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp, top = 8.dp)) {
                Icon(painterResource(R.drawable.ic_back), "Back", tint = Color.White)
            }
            Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(user.displayName, user.photoUrl, 124.dp, Modifier.border(4.dp, Color.White, CircleShape))
                Spacer(Modifier.height(14.dp))
                Text(user.displayName, fontWeight = FontWeight.Bold, fontSize = 26.sp, color = Color.White, textAlign = TextAlign.Center)
            }
        }
        Column(Modifier.padding(20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val shape = RoundedCornerShape(16.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onCall, modifier = Modifier.weight(1f).height(54.dp), shape = shape,
                    colors = ButtonDefaults.buttonColors(containerColor = Brand.Success)) { IconLabel(R.drawable.ic_phone, "Call") }
                Button(onClick = onMessage, enabled = isFriend, modifier = Modifier.weight(1f).height(54.dp), shape = shape) { IconLabel(R.drawable.ic_chat, "Message") }
            }
            if (isFriend) {
                OutlinedButton(onClick = onRemoveFriend, modifier = Modifier.fillMaxWidth().height(50.dp), shape = shape,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Brand.Danger)) { Text("Remove Friend", fontWeight = FontWeight.Bold) }
            } else {
                Text("Add ${user.displayName} as a friend to send messages.", color = Brand.Slate, fontSize = 14.sp)
                if (isPending) {
                    OutlinedButton(onClick = onCancelRequest, modifier = Modifier.fillMaxWidth().height(50.dp), shape = shape) { IconLabel(R.drawable.ic_pending, "Cancel Request") }
                } else {
                    Button(onClick = onAddFriend, modifier = Modifier.fillMaxWidth().height(50.dp), shape = shape) { IconLabel(R.drawable.ic_add, "Add Friend") }
                }
            }
        }
    }
}

@Composable
private fun IconLabel(iconRes: Int, label: String) {
    Icon(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(label, fontWeight = FontWeight.Bold)
}
