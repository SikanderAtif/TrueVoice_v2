package com.truevoice.app.ui

import android.util.Patterns
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.truevoice.app.R
import com.truevoice.app.data.AuthRepository
import com.truevoice.app.data.AuthStage
import com.truevoice.app.data.NameTakenException
import com.truevoice.app.data.UserDirectory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MIN_PASSWORD = 8

/** Password input with an eye toggle to show/hide what's typed. */
@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    isError: Boolean = false,
    supportingText: String? = null,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(value, onValueChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    painterResource(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                    contentDescription = if (visible) "Hide password" else "Show password"
                )
            }
        },
        isError = isError,
        supportingText = supportingText?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth())
}

// ---------------------------------------------------------------- sign in / create account
@Composable
fun AuthScreen(auth: AuthRepository) {
    var signUp by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val notice by auth.notice.collectAsState()

    val emailOk = Patterns.EMAIL_ADDRESS.matcher(email).matches()
    val formOk = emailOk && if (signUp) pass.length >= MIN_PASSWORD && pass == confirm else pass.isNotEmpty()

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Spacer(Modifier.height(48.dp))
            Text(if (signUp) "Create account" else "Sign in", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            if (signUp) Text("You'll verify your email, then pick a unique display name that people use to find and call you.")
            notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            OutlinedTextField(email, { email = it.trim(); error = null }, label = { Text("Email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
            PasswordField(pass, { pass = it; error = null }, "Password",
                supportingText = if (signUp) "At least $MIN_PASSWORD characters" else null)
            if (signUp) {
                val mismatch = confirm.isNotEmpty() && confirm != pass
                PasswordField(confirm, { confirm = it; error = null }, "Confirm password",
                    isError = mismatch, supportingText = if (mismatch) "Passwords don't match" else null)
            }

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            info?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            Button(enabled = !busy && formOk, modifier = Modifier.fillMaxWidth(), onClick = {
                busy = true; error = null; info = null
                scope.launch {
                    (if (signUp) auth.signUp(email, pass) else auth.signIn(email, pass))
                        .onFailure { error = it.message }
                    busy = false
                }
            }) { Text(when { busy && signUp -> "Creating account…"; busy -> "Signing in…"; signUp -> "Create account"; else -> "Sign in" }) }

            if (!signUp) TextButton(enabled = !busy, onClick = {
                if (!emailOk) { error = "Enter your email above first."; return@TextButton }
                busy = true; error = null
                scope.launch {
                    auth.sendPasswordReset(email)
                        .onSuccess { info = "If an account exists for $email, a password-reset link is on its way." }
                        .onFailure { error = it.message }
                    busy = false
                }
            }) { Text("Forgot password?") }

            TextButton(enabled = !busy, onClick = { signUp = !signUp; error = null; info = null; confirm = "" }) {
                Text(if (signUp) "Already have an account? Sign in" else "New to TrueVoice? Create an account")
            }
        }
        
        if (busy) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.3f))
                    .pointerInput(Unit) { detectTapGestures { } },
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

// ---------------------------------------------------------------- email verification
@Composable
fun VerifyEmailScreen(auth: AuthRepository, email: String) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var cooldown by remember { mutableIntStateOf(60) }   // an email was just sent on sign-up
    val scope = rememberCoroutineScope()

    // Coming back from the email app -> check automatically.
    LifecycleResumeEffect(Unit) {
        scope.launch { auth.refresh() }
        onPauseOrDispose { }
    }
    LaunchedEffect(cooldown) { if (cooldown > 0) { delay(1_000); cooldown-- } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Spacer(Modifier.height(48.dp))
        Text("Verify your email", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("We sent a verification link to $email. Open it (on this phone or any device), then come back here.")
        Text("Can't find it? Check your spam or junk folder.", fontSize = 13.sp)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        info?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

        Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            busy = true; error = null; info = null
            scope.launch {
                if (auth.refresh() is AuthStage.NeedsVerification) error = "Not verified yet. Tap the link in the email first."
                busy = false
            }
        }) { Text(if (busy) "Checking…" else "I've verified my email") }

        OutlinedButton(enabled = !busy && cooldown == 0, modifier = Modifier.fillMaxWidth(), onClick = {
            busy = true; error = null; info = null
            scope.launch {
                auth.resendVerification()
                    .onSuccess { info = "Sent another link to $email."; cooldown = 60 }
                    .onFailure { error = it.message }
                busy = false
            }
        }) { Text(if (cooldown > 0) "Resend email (${cooldown}s)" else "Resend email") }

        TextButton(onClick = { auth.signOut() }) { Text("Use a different account") }
    }
}

// ---------------------------------------------------------------- unique display name
private sealed interface NameStatus {
    data object Empty : NameStatus
    data class Invalid(val msg: String) : NameStatus
    data object Checking : NameStatus
    data object Available : NameStatus
    data object Taken : NameStatus
    data object Offline : NameStatus
}

@Composable
fun ChooseNameScreen(auth: AuthRepository, directory: UserDirectory) {
    var name by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf<NameStatus>(NameStatus.Empty) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Live, debounced availability check (the real guarantee is the Firestore transaction + rules).
    LaunchedEffect(name) {
        if (name.isEmpty()) { status = NameStatus.Empty; return@LaunchedEffect }
        UserDirectory.validate(name)?.let { status = NameStatus.Invalid(it); return@LaunchedEffect }
        status = NameStatus.Checking
        delay(400)
        status = runCatching { if (directory.isAvailable(name)) NameStatus.Available else NameStatus.Taken }
            .getOrDefault(NameStatus.Offline)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Spacer(Modifier.height(48.dp))
        Text("Choose a display name", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("This is how people find and call you. It must be unique. 3–20 characters: letters, numbers, _ and .")

        OutlinedTextField(name, { name = it.trim().take(20); error = null }, label = { Text("Display name") }, singleLine = true,
            isError = status is NameStatus.Invalid || status is NameStatus.Taken,
            supportingText = {
                when (val s = status) {
                    NameStatus.Empty -> Unit
                    is NameStatus.Invalid -> Text(s.msg)
                    NameStatus.Checking -> Text("Checking…")
                    NameStatus.Available -> Text("✓ Available", color = MaterialTheme.colorScheme.primary)
                    NameStatus.Taken -> Text("Already taken")
                    NameStatus.Offline -> Text("Couldn't check right now")
                }
            },
            modifier = Modifier.fillMaxWidth())

        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Button(enabled = !busy && (status == NameStatus.Available || status == NameStatus.Offline),
            modifier = Modifier.fillMaxWidth(), onClick = {
                busy = true; error = null
                scope.launch {
                    auth.claimName(name).onFailure {
                        error = it.message
                        if (it.cause is NameTakenException) status = NameStatus.Taken
                    }
                    busy = false
                }
            }) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Continue")
        }
        TextButton(onClick = { auth.signOut() }) { Text("Sign out") }
    }
}

// ---------------------------------------------------------------- misc
@Composable
fun LoadingScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
fun AuthErrorScreen(message: String, onRetry: () -> Unit, onSignOut: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Couldn't load your account", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(message, Modifier.padding(vertical = 12.dp))
        Button(onClick = onRetry) { Text("Retry") }
        TextButton(onClick = onSignOut) { Text("Sign out") }
    }
}
