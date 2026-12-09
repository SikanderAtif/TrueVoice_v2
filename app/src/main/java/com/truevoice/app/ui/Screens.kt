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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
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
import com.truevoice.app.net.Net
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.truevoice.app.data.UserHit
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun TrueVoiceRoot(app: TrueVoiceApp) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF0099FF),
            background = Color(0xFFF8F9FA)
        )
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val state by app.callManager.state.collectAsStateWithLifecycle()
            val stage by app.auth.stage.collectAsStateWithLifecycle()
            var onboarded by remember { mutableStateOf(app.store.onboarded) }
            val scope = rememberCoroutineScope()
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
                    is AuthStage.Ready -> HomeScreen(app, s)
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

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(32.dp))
        Box(Modifier.size(80.dp).background(Color(0xFF0099FF), RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_shield), contentDescription = "Logo", tint = Color.White, modifier = Modifier.size(48.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text("Welcome to\nTrueVoice", fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 34.sp, color = Color(0xFF2C3E50))
        Spacer(Modifier.height(32.dp))

        Box(Modifier.fillMaxWidth().background(Color(0xFFE3F2FD), RoundedCornerShape(12.dp)).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_visibility), contentDescription = "Info", tint = Color(0xFF0099FF), modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text("Let's set up your protection in three easy steps.", color = Color(0xFF0077CC), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }

        Spacer(Modifier.height(32.dp))
        Text("System Permissions", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2C3E50), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))

        PermissionCard(R.drawable.ic_mic, "Microphone Access", "Required to analyze incoming audio for deepfake patterns during calls.", true)
        Spacer(Modifier.height(12.dp))
        PermissionCard(R.drawable.ic_phone, "Phone Access", "Required to enable automated call forwarding to your secure VoIP number.", true)

        Spacer(Modifier.height(48.dp))
        Button(
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3E5FC), contentColor = Color(0xFF0077CC)),
            onClick = { launcher.launch(perms) }
        ) { Text("Secure My Network →", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun PermissionCard(iconRes: Int, title: String, desc: String, checked: Boolean) {
    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Color(0xFFE3F2FD), RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
                Icon(painterResource(iconRes), contentDescription = null, tint = Color(0xFF0099FF), modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontWeight = FontWeight.Bold, color = Color(0xFF2C3E50), fontSize = 15.sp)
                }
                Spacer(Modifier.height(2.dp))
                Box(Modifier.background(Color(0xFFF0F0F0), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text("Required", fontSize = 10.sp, color = Color.Gray, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(4.dp))
                Text(desc, fontSize = 12.sp, color = Color.Gray, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(16.dp))
            if (checked) {
                Box(Modifier.size(24.dp).background(Color(0xFF0099FF), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_visibility_off), contentDescription = "Checked", tint = Color.White, modifier = Modifier.size(14.dp))
                }
            } else {
                Box(Modifier.size(24.dp).background(Color(0xFFE0E0E0), RoundedCornerShape(12.dp)))
            }
        }
    }
}

// ---------------------------------------------------------------- home / dialer
@Composable
fun HomeScreen(app: TrueVoiceApp, me: AuthStage.Ready) {
    val cm = app.callManager
    var selectedTab by remember { mutableIntStateOf(0) }

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<UserHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    val micGate = rememberMicGate()
    val scope = rememberCoroutineScope()

    val friends by remember(me.uid) { app.directory.friendsFlow(me.uid) }.collectAsStateWithLifecycle(emptyList())
    val requests by remember(me.uid) { app.directory.friendRequestsFlow(me.uid) }.collectAsStateWithLifecycle(emptyList())
    val sentReqs by remember(me.uid) { app.directory.sentRequestsFlow(me.uid) }.collectAsStateWithLifecycle(emptySet())
    var viewingUser by remember { mutableStateOf<com.truevoice.app.data.UserHit?>(null) }
    var chatWith by remember { mutableStateOf<com.truevoice.app.data.UserHit?>(null) }
    val unread by remember(me.uid) { app.messenger.unreadCounts() }.collectAsStateWithLifecycle(emptyMap())

    // A message notification was tapped: open that friend's chat once the friends list has loaded.
    val openChatUid by app.openChat.collectAsStateWithLifecycle()
    LaunchedEffect(openChatUid, friends) {
        val uid = openChatUid ?: return@LaunchedEffect
        val friend = friends.firstOrNull { it.uid == uid } ?: return@LaunchedEffect
        viewingUser = friend
        chatWith = friend
        app.openChat.value = null
    }

    val ctx = androidx.compose.ui.platform.LocalContext.current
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

    val viewing = viewingUser
    val chatPeer = chatWith
    if (chatPeer != null) {
        // Back returns to the friend's profile (or the friends list if the chat was opened from there).
        ChatScreen(
            messenger = app.messenger,
            peer = friends.firstOrNull { it.uid == chatPeer.uid } ?: chatPeer,
            isFriend = friends.any { it.uid == chatPeer.uid },
            onBack = { chatWith = null }
        )
    } else if (viewing != null) {
        val isFriend = friends.any { it.uid == viewing.uid }
        val isPending = sentReqs.contains(viewing.uid)
        OtherUserProfileScreen(
            user = viewing,
            isFriend = isFriend,
            isPending = isPending,
            onBack = { viewingUser = null },
            onAddFriend = { scope.launch { runCatching { app.directory.sendFriendRequest(me.uid, me.displayName, viewing.uid) } } },
            onCancelRequest = { scope.launch { runCatching { app.directory.cancelFriendRequest(me.uid, viewing.uid) } } },
            onRemoveFriend = { scope.launch { runCatching { app.directory.removeFriend(me.uid, viewing.uid) } } },
            onCall = { micGate { cm.placeCall(viewing.uid, viewing.displayName) } },
            onMessage = { chatWith = viewing }
        )
    } else Scaffold(
        topBar = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.size(40.dp).background(Color(0xFF0099FF), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_shield), contentDescription = "Logo", tint = Color.White, modifier = Modifier.size(24.dp))
                }
                Text("TrueVoice", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2C3E50))
                TextButton(onClick = { cm.disconnect(); app.store.clearSession(); app.auth.signOut() }) {
                    Text("Logout", color = Color.Red, fontWeight = FontWeight.Bold)
                }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = Color(0xFFF0F4F8)) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(painterResource(R.drawable.ic_home), contentDescription = "Home") },
                    label = { Text("Home", fontWeight = FontWeight.Bold) },
                    colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF0099FF), selectedTextColor = Color(0xFF0099FF), indicatorColor = Color.Transparent)
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = {
                        BadgedBox(badge = { if (requests.isNotEmpty()) Badge { Text(requests.size.toString()) } }) {
                            Icon(painterResource(R.drawable.ic_notifications), contentDescription = "Notifications")
                        }
                    },
                    label = { Text("Notifications") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(painterResource(R.drawable.ic_person), contentDescription = "Profile") },
                    label = { Text("Profile") }
                )
            }
        }
    ) { innerPadding ->
        if (selectedTab == 2) {
            ProfileTab(app, me, Modifier.padding(innerPadding))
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
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {

                    if (selectedTab == 0) {
                        Spacer(Modifier.height(16.dp))
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it.trim().take(20) },
                            placeholder = { Text("Search users by name", color = Color.Gray) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            trailingIcon = { if (searching) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                        )
                        searchError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (query.length >= 2 && !searching && results.isEmpty() && searchError == null) {
                            Text("No one found with that name.", fontSize = 13.sp, color = Color.Gray, modifier = Modifier.padding(top = 8.dp))
                        }

                        Spacer(Modifier.height(32.dp))

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (query.isNotEmpty()) "Search Results" else "Friends", fontWeight = FontWeight.Bold, color = Color(0xFF2C3E50), fontSize = 16.sp)
                        }

                        Spacer(Modifier.height(16.dp))

                        if (query.isNotEmpty()) {
                            if (results.isNotEmpty()) {
                                results.forEach { hit ->
                                    SearchUserCard(
                                        name = hit.displayName,
                                        photoUrl = hit.photoUrl,
                                        isFriend = friends.any { it.uid == hit.uid },
                                        isPending = sentReqs.contains(hit.uid),
                                        onClick = { viewingUser = hit },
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
                                        onClick = { viewingUser = friend }
                                    )
                                }
                            } else {
                                Text("Search for users to add friends and start a secure call.", color = Color.Gray, modifier = Modifier.padding(vertical = 16.dp))
                            }
                        }
                    } else if (selectedTab == 1) {
                        Spacer(Modifier.height(16.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Friend Requests", fontWeight = FontWeight.Bold, color = Color(0xFF2C3E50), fontSize = 16.sp)
                        }
                        Spacer(Modifier.height(16.dp))
                        if (requests.isEmpty()) {
                            Text("No new friend requests.", color = Color.Gray, modifier = Modifier.padding(vertical = 16.dp))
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

    Column(modifier.fillMaxSize().padding(horizontal = 24.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(32.dp))

        Box(contentAlignment = Alignment.BottomEnd) {
            Box(Modifier.size(100.dp).background(Color(0xFFE0E0E0), RoundedCornerShape(50.dp)), contentAlignment = Alignment.Center) {
                if (newPhotoUri != null || photoUri != null) {
                    AsyncImage(
                        model = newPhotoUri ?: photoUri,
                        contentDescription = "Profile Photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().background(Color.Transparent, RoundedCornerShape(50.dp))
                    )
                } else {
                    Icon(painterResource(R.drawable.ic_person), contentDescription = null, tint = Color.White, modifier = Modifier.size(60.dp))
                }
            }
            IconButton(
                onClick = { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.size(32.dp).background(Color.White, RoundedCornerShape(16.dp))
            ) {
                Icon(painterResource(R.drawable.ic_edit), contentDescription = "Edit Photo", tint = Color(0xFF0099FF), modifier = Modifier.size(18.dp))
            }
        }
        if (photoUri != null || newPhotoUri != null) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { photoUri = null; newPhotoUri = null }) {
                Icon(painterResource(R.drawable.ic_close), null, tint = Color.Red, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Remove Photo", color = Color.Red, fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(me.displayName, fontWeight = FontWeight.Bold, fontSize = 24.sp, color = Color(0xFF2C3E50))

        Spacer(Modifier.height(32.dp))

        OutlinedTextField(
            value = editName,
            onValueChange = { editName = it.take(20) },
            label = { Text("Display Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )

        Spacer(Modifier.height(8.dp))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        if (success) { Text("Profile updated!", color = Color(0xFF00C853), fontSize = 13.sp) }

        Spacer(Modifier.height(24.dp))

        Button(
            modifier = Modifier.height(48.dp).fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0099FF)),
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

        Spacer(Modifier.height(16.dp))

        OutlinedButton(
            modifier = Modifier.height(48.dp).fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            onClick = { showEmailDialog = true }
        ) { Text("Change Email", color = Color(0xFF0099FF), fontWeight = FontWeight.Bold) }

        Spacer(Modifier.height(24.dp))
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
                    Text("A verification link has been sent to your new email address. Please click it to complete the change, then sign in again.", color = Color(0xFF00C853))
                } else {
                    Text("To link a new email, we need to verify your current password.", fontSize = 13.sp, color = Color.Gray)
                    OutlinedTextField(
                        value = newEmail,
                        onValueChange = { newEmail = it.trim() },
                        label = { Text("New Email") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Current Password") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchUserCard(name: String, photoUrl: String?, isFriend: Boolean, isPending: Boolean, onClick: () -> Unit, onAddFriend: () -> Unit, onCancelRequest: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Color(0xFFE0E0E0), RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
                if (photoUrl != null) {
                    AsyncImage(model = photoUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().background(Color.Transparent, RoundedCornerShape(24.dp)))
                } else {
                    Icon(painterResource(R.drawable.ic_person), contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.Bold, color = Color(0xFF2C3E50), fontSize = 15.sp)
                Spacer(Modifier.height(4.dp))
                Text(if (isFriend) "Friend" else "Not friend", color = Color.Gray, fontSize = 12.sp)
            }
            if (!isFriend) {
                if (isPending) {
                    IconButton(onClick = onCancelRequest) {
                        Icon(painterResource(R.drawable.ic_pending), contentDescription = "Cancel Request", tint = Color.Gray)
                    }
                } else {
                    IconButton(onClick = onAddFriend) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = "Add Friend", tint = Color(0xFF0099FF))
                    }
                }
            }
        }
    }
}

@Composable
fun RequestCard(name: String, onAccept: () -> Unit, onDecline: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Color(0xFFE0E0E0), RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_person), contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.Bold, color = Color(0xFF2C3E50), fontSize = 15.sp)
                Spacer(Modifier.height(4.dp))
                Text("Wants to be friends", color = Color.Gray, fontSize = 12.sp)
            }
            IconButton(onClick = onAccept) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = "Accept", tint = Color(0xFF00C853))
            }
            IconButton(onClick = onDecline) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Decline", tint = Color(0xFFD50000))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendCard(name: String, photoUrl: String?, unread: Int = 0, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Color(0xFFE0E0E0), RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
                if (photoUrl != null) {
                    AsyncImage(model = photoUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().background(Color.Transparent, RoundedCornerShape(24.dp)))
                } else {
                    Icon(painterResource(R.drawable.ic_person), contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.Bold, color = Color(0xFF2C3E50), fontSize = 15.sp)
                Spacer(Modifier.height(4.dp))
                if (unread > 0) {
                    Text(if (unread == 1) "1 new message" else "$unread new messages", color = Color(0xFF0099FF), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                } else {
                    Text("Tap to call or message", color = Color.Gray, fontSize = 12.sp)
                }
            }
            if (unread > 0) {
                Badge(containerColor = Color(0xFF0099FF)) { Text(if (unread > 99) "99+" else unread.toString(), color = Color.White) }
                Spacer(Modifier.width(12.dp))
            }
            Icon(painterResource(R.drawable.ic_phone), contentDescription = "Call", tint = Color(0xFF0099FF))
        }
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

    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
        when (state) {
            is CallState.Incoming -> {
                Header("Incoming call", peerName)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.peerAnalyses) {
                        Card { Text("$peerName's app analyses call audio live to detect AI-generated voices. Audio is not recorded or stored.", Modifier.padding(16.dp)) }
                    }
                    Text("Analysis checks the other person's voice for AI generation. Your choice below applies to this call only.", fontSize = 13.sp)
                    val withA = { micGate { cm.accept(true) } }
                    val withoutA = { micGate { cm.accept(false) } }
                    if (defaultAnalysis) {
                        Button(modifier = Modifier.fillMaxWidth(), onClick = withA) { Text("Answer with analysis") }
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = withoutA) { Text("Answer without analysis") }
                    } else {
                        Button(modifier = Modifier.fillMaxWidth(), onClick = withoutA) { Text("Answer without analysis") }
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = withA) { Text("Answer with analysis") }
                    }
                    Button(modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3261E)),
                        onClick = { cm.reject() }) { Text("Decline") }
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
                        FilterChip(selected = muted, onClick = { cm.setMuted(!muted) }, label = { Text(if (muted) "Muted" else "Mute") })
                        FilterChip(selected = speaker, onClick = { cm.setSpeaker(!speaker) }, label = { Text("Speaker") })
                    }
                    HangUp(cm)
                }
            }
            is CallState.Ended -> { Header(state.reason, ""); Spacer(Modifier.height(1.dp)) }
            CallState.Idle -> Unit
        }
    }
}

@Composable fun Header(title: String, sub: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 48.dp)) {
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        if (sub.isNotEmpty()) Text(sub, fontSize = 20.sp)
    }
}

@Composable fun HangUp(cm: CallManager) {
    Button(modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3261E)),
        onClick = { cm.hangup() }) { Text("Hang up") }
}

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

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun OtherUserProfileScreen(
    user: com.truevoice.app.data.UserHit,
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
    androidx.compose.material3.Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = {},
                navigationIcon = {
                    androidx.compose.material3.IconButton(onClick = onBack) { androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_back), "Back") }
                }
            )
        }
    ) { innerPadding ->
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().padding(innerPadding).padding(24.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(120.dp).background(androidx.compose.ui.graphics.Color(0xFFE0E0E0), androidx.compose.foundation.shape.RoundedCornerShape(60.dp)), contentAlignment = androidx.compose.ui.Alignment.Center) {
                if (user.photoUrl != null) {
                    coil.compose.AsyncImage(model = user.photoUrl, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Transparent, androidx.compose.foundation.shape.RoundedCornerShape(60.dp)))
                } else {
                    androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_person), null, tint = androidx.compose.ui.graphics.Color.White, modifier = androidx.compose.ui.Modifier.size(70.dp))
                }
            }
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(16.dp))
            androidx.compose.material3.Text(user.displayName, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 24.sp, color = androidx.compose.ui.graphics.Color(0xFF2C3E50))
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(32.dp))

            if (isFriend) {
                androidx.compose.material3.Button(onClick = onRemoveFriend, modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(48.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color(0xFFD50000))) {
                    androidx.compose.material3.Text("Remove Friend")
                }
            } else {
                if (isPending) {
                    androidx.compose.material3.Button(onClick = onCancelRequest, modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(48.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color(0xFF9E9E9E))) {
                        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_pending), contentDescription = null, modifier = androidx.compose.ui.Modifier.size(18.dp))
                            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(8.dp))
                            androidx.compose.material3.Text("Cancel Request")
                        }
                    }
                } else {
                    androidx.compose.material3.Button(onClick = onAddFriend, modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(48.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color(0xFF0099FF))) {
                        androidx.compose.material3.Text("Add Friend")
                    }
                }
            }
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(12.dp))
            androidx.compose.material3.Button(onClick = onCall, modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(48.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color(0xFF00C853))) {
                androidx.compose.material3.Text("Call")
            }
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(12.dp))
            androidx.compose.material3.OutlinedButton(onClick = onMessage, enabled = isFriend, modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(48.dp)) {
                androidx.compose.material3.Text("Message")
            }
        }
    }
}