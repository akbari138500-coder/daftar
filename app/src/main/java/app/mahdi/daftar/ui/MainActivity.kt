package app.mahdi.daftar.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.mahdi.daftar.DaftarApp
import app.mahdi.daftar.data.BlankKind
import app.mahdi.daftar.engine.OfficeEngine
import app.mahdi.daftar.engine.EngineException
import app.mahdi.daftar.ui.editor.EditorScreen
import app.mahdi.daftar.ui.home.HomeScreen
import app.mahdi.daftar.ui.home.SettingsScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val engineState = mutableStateOf<String?>("starting")   // null = ready, else status/error
    private val incoming = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            engineState.value = try { OfficeEngine.start(this@MainActivity); null }
                catch (e: EngineException) { e.faMessage }
        }
        incoming.value = uriFrom(intent)
        val app = application as DaftarApp
        setContent {
            val theme by app.recents.theme.collectAsState(initial = "system")
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                DaftarTheme(theme) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        val nav = rememberNavController()
                        val status = engineState.value
                        LaunchedEffect(incoming.value, status) {
                            val u = incoming.value
                            if (u != null && status == null) { incoming.value = null; nav.openDoc(u) }
                        }
                        NavHost(nav, startDestination = "home", modifier = Modifier.systemBarsPadding()) {
                            composable("home") {
                                HomeScreen(onOpen = { nav.openDoc(it) },
                                    onNew = { nav.navigate("new/${it.name}") },
                                    onSettings = { nav.navigate("settings") })
                            }
                            composable("doc?u={u}", arguments = listOf(navArgument("u") { type = NavType.StringType; defaultValue = "" })) { e ->
                                EngineGate(status) {
                                    EditorScreen(Uri.parse(e.arguments?.getString("u")), null) { nav.popBackStack() }
                                }
                            }
                            composable("new/{k}") { e ->
                                EngineGate(status) {
                                    EditorScreen(null, BlankKind.valueOf(e.arguments?.getString("k") ?: "TEXT")) { nav.popBackStack() }
                                }
                            }
                            composable("settings") {
                                val scope = rememberCoroutineScope()
                                SettingsScreen(theme, { t -> scope.launch { app.recents.setTheme(t) } }) { nav.popBackStack() }
                            }
                        }
                        PasswordPrompt()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        uriFrom(intent)?.let { incoming.value = it }
    }

    private fun uriFrom(i: Intent?): Uri? = when (i?.action) {
        Intent.ACTION_VIEW, Intent.ACTION_EDIT -> i.data
        Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
        else -> null
    }
}

private fun NavHostController.openDoc(u: Uri) = navigate("doc?u=" + Uri.encode(u.toString()))

@Composable
private fun EngineGate(status: String?, content: @Composable () -> Unit) {
    when (status) {
        null -> content()
        "starting" -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(); Spacer(Modifier.height(12.dp))
                Text("آماده‌سازی موتور اسناد…")
            }
        }
        else -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Text(status) }
    }
}

/** Password dialog for protected files; answers the core's blocking request. */
@Composable
private fun PasswordPrompt() {
    val req by OfficeEngine.passwordRequests.collectAsState()
    val r = req ?: return
    var pwd by remember(r) { mutableStateOf("") }
    AlertDialog(onDismissRequest = { r.answer.complete(null) },
        title = { Text(if (r.toModify) "رمز ویرایش" else "این فایل رمز دارد") },
        text = {
            Column {
                Text(r.fileName, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(pwd, { pwd = it }, singleLine = true, label = { Text("رمز") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            }
        },
        confirmButton = { TextButton(onClick = { r.answer.complete(pwd) }) { Text("باز کن") } },
        dismissButton = { TextButton(onClick = { r.answer.complete(null) }) { Text("بی‌خیال") } })
}
