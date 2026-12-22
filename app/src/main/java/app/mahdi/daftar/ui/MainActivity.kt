package app.mahdi.daftar.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.mahdi.daftar.DaftarApp
import app.mahdi.daftar.data.BlankKind
import app.mahdi.daftar.CrashReporter
import app.mahdi.daftar.engine.EngineState
import app.mahdi.daftar.engine.OfficeEngine
import app.mahdi.daftar.ui.editor.EditorScreen
import app.mahdi.daftar.ui.home.HomeScreen
import app.mahdi.daftar.ui.home.SettingsScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val incoming = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (!OfficeEngine.isStarted && OfficeEngine.previousInitCrashed(this) && CrashReporter.lastExitWasCrash(this)) {
            // Previous launch died inside native init: don't crash-loop. The user can retry or send a report.
            crashedBefore.value = true
        } else startEngine()
        incoming.value = uriFrom(intent)
        val app = application as DaftarApp
        setContent {
            val theme by app.recents.theme.collectAsState(initial = "system")
            val systemDark = isSystemInDarkTheme()
            val isDark = when (theme) { "dark" -> true; "light" -> false; else -> systemDark }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !isDark
                    isAppearanceLightNavigationBars = !isDark
                }
            }
            val engine by OfficeEngine.state.collectAsState()
            val status: EngineState = if (crashedBefore.value) EngineState.Failed(
                "راه‌اندازی موتور دفعه قبل وسط کار متوقف شد (برنامه بسته شد). «تلاش دوباره» را بزن؛ اگر باز هم بسته شد، «ارسال گزارش» را بفرست.")
                else engine
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                DaftarTheme(theme) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        val nav = rememberNavController()
                        LaunchedEffect(incoming.value, status) {
                            val u = incoming.value
                            if (u != null && status is EngineState.Ready) { incoming.value = null; nav.openDoc(u) }
                        }
                        val waitingForIncoming = incoming.value != null && status is EngineState.Starting
                        NavHost(nav, startDestination = "home", modifier = Modifier.systemBarsPadding()) {
                            composable("home") {
                                HomeScreen(
                                    onOpen = { nav.openDoc(it) },
                                    onNew = { nav.navigate("new/${it.name}") },
                                    onSettings = { nav.navigate("settings") },
                                    engineError = (status as? EngineState.Failed)?.message,
                                    engineLoading = if (waitingForIncoming) (status as EngineState.Starting).step else null,
                                    onRetry = { startEngine() },
                                    onReport = { shareReport() }
                                )
                            }
                            composable("doc?u={u}", arguments = listOf(navArgument("u") { type = NavType.StringType; defaultValue = "" })) { e ->
                                EngineGate(status, onRetry = { startEngine() }, onReport = { shareReport() }) {
                                    EditorScreen(Uri.parse(e.arguments?.getString("u").orEmpty()), null) { nav.popBackStack() }
                                }
                            }
                            composable("new/{k}") { e ->
                                EngineGate(status, onRetry = { startEngine() }, onReport = { shareReport() }) {
                                    val kind = runCatching { BlankKind.valueOf(e.arguments?.getString("k") ?: "TEXT") }.getOrDefault(BlankKind.TEXT)
                                    EditorScreen(null, kind) { nav.popBackStack() }
                                }
                            }
                            composable("settings") {
                                val scope = rememberCoroutineScope()
                                SettingsScreen(theme, { t -> scope.launch { app.recents.setTheme(t) } },
                                    onReport = { shareReport() }) { nav.popBackStack() }
                            }
                        }
                        PasswordPrompt()
                    }
                }
            }
        }
    }

    private val crashedBefore = mutableStateOf(false)

    fun startEngine() {
        crashedBefore.value = false
        OfficeEngine.clearInitMarker(this)
        // App-wide scope: rotating or leaving the screen must not cancel a half-done native init.
        (application as DaftarApp).appScope.launch {
            try { OfficeEngine.start(this@MainActivity) }
            catch (e: CancellationException) { throw e }
            catch (_: Throwable) { /* state flow already carries the failure */ }
        }
    }

    private fun shareReport() {
        lifecycleScope.launch {
            val f = withContext(Dispatchers.IO) { runCatching { CrashReporter.buildReport(this@MainActivity) }.getOrNull() }
            if (f != null) {
                runCatching { startActivity(CrashReporter.shareIntent(this@MainActivity, f)) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        uriFrom(intent)?.let { incoming.value = it }
    }

    private fun uriFrom(i: Intent?): Uri? = when (i?.action) {
        Intent.ACTION_VIEW, Intent.ACTION_EDIT -> i.data ?: i.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        Intent.ACTION_SEND -> {
            val stream = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            stream ?: i.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        }
        else -> null
    }
}

private fun NavHostController.openDoc(u: Uri) = navigate("doc?u=" + Uri.encode(u.toString())) { launchSingleTop = true }

@Composable
private fun EngineGate(status: EngineState, onRetry: () -> Unit, onReport: () -> Unit, content: @Composable () -> Unit) {
    when (status) {
        EngineState.Ready -> content()
        is EngineState.Failed -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(status.message, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRetry) { Text("تلاش دوباره") }
                    OutlinedButton(onClick = onReport) { Text("ارسال گزارش") }
                }
            }
        }
        is EngineState.Starting, EngineState.Idle -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val p = (status as? EngineState.Starting)?.progress
                if (p != null) CircularProgressIndicator(progress = { p }) else CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text((status as? EngineState.Starting)?.step ?: "آماده‌سازی موتور اسناد…")
            }
        }
    }
}

/** Password dialog for protected files; answers the core's blocking request. */
@Composable
private fun PasswordPrompt() {
    val req by OfficeEngine.passwordRequests.collectAsState()
    val r = req ?: return
    var pwd by remember(r) { mutableStateOf("") }
    var visible by remember(r) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { r.answer.complete(null) },
        title = { Text(if (r.toModify) "رمز ویرایش" else "این فایل رمز دارد") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(r.fileName, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = pwd,
                    onValueChange = { pwd = it },
                    singleLine = true,
                    label = { Text("رمز") },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { r.answer.complete(pwd) }),
                    trailingIcon = {
                        TextButton(onClick = { visible = !visible }) {
                            Text(if (visible) "مخفی" else "نمایش")
                        }
                    }
                )
            }
        },
        confirmButton = { TextButton(onClick = { r.answer.complete(pwd) }) { Text("باز کن") } },
        dismissButton = { TextButton(onClick = { r.answer.complete(null) }) { Text("بی‌خیال") } }
    )
}
