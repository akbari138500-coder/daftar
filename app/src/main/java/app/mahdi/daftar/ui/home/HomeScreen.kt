package app.mahdi.daftar.ui.home

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mahdi.daftar.DaftarApp
import app.mahdi.daftar.data.BlankKind
import app.mahdi.daftar.data.RecentDoc
import app.mahdi.daftar.engine.Formats
import app.mahdi.daftar.ui.KindColors
import app.mahdi.daftar.ui.fa
import kotlinx.coroutines.launch

private enum class Filter(val label: String) { ALL("همه"), WORD("سند"), SHEET("کاربرگ"), SLIDES("ارائه") }

private fun colorOf(ext: String) = when (ext.lowercase()) {
    "doc", "docx", "docm", "odt", "rtf", "txt", "dotx" -> KindColors.Word
    "xls", "xlsx", "xlsm", "xlsb", "ods", "csv" -> KindColors.Sheet
    "ppt", "pptx", "pptm", "pps", "ppsx", "ppsm", "potx", "potm", "odp" -> KindColors.Slides
    else -> KindColors.Other
}
private fun filterOf(ext: String) = when (colorOf(ext)) {
    KindColors.Word -> Filter.WORD; KindColors.Sheet -> Filter.SHEET; KindColors.Slides -> Filter.SLIDES; else -> Filter.ALL
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(onOpen: (Uri) -> Unit, onNew: (BlankKind) -> Unit, onSettings: () -> Unit,
               engineError: String? = null, engineLoading: String? = null,
               onRetry: () -> Unit = {}, onReport: () -> Unit = {}) {
    val app = LocalContext.current.applicationContext as DaftarApp
    val recents by app.recents.recents.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf(Filter.ALL) }
    var query by remember { mutableStateOf("") }
    var actionsFor by remember { mutableStateOf<RecentDoc?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(onOpen) }

    val shown = recents.filter { (filter == Filter.ALL || filterOf(it.ext) == filter) &&
        (query.isBlank() || it.name.contains(query, ignoreCase = true)) }
        .sortedWith(compareByDescending<RecentDoc> { it.pinned }.thenByDescending { it.openedAt })

    Scaffold(floatingActionButton = {
        ExtendedFloatingActionButton(onClick = { pick.launch(Formats.openMimes) },
            text = { Text("باز کردن فایل") }, icon = { Text("+") })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(20.dp, 12.dp, 20.dp, 96.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("دفتر", style = MaterialTheme.typography.displayLarge)
                        Text("سند، کاربرگ و ارائه — آفلاین، بدون تبلیغ", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onSettings) { Text("تنظیمات") }
                }
                if (engineLoading != null) {
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(engineLoading, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (engineError != null) {
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Column(Modifier.padding(14.dp)) {
                            Text(engineError, style = MaterialTheme.typography.bodyMedium)
                            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onRetry) { Text("تلاش دوباره") }
                                OutlinedButton(onClick = onReport) { Text("ارسال گزارش") }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    NewTile("سند تازه", "Word", KindColors.Word, Modifier.weight(1f)) { onNew(BlankKind.TEXT) }
                    NewTile("کاربرگ تازه", "Excel", KindColors.Sheet, Modifier.weight(1f)) { onNew(BlankKind.SHEET) }
                    NewTile("ارائه تازه", "PowerPoint", KindColors.Slides, Modifier.weight(1f)) { onNew(BlankKind.SLIDES) }
                }
                Spacer(Modifier.height(24.dp))
                Text("اخیر", style = MaterialTheme.typography.titleLarge)
                HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("جستجو در نام فایل‌ها") },
                    trailingIcon = {
                        if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("✕") }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Filter.entries.forEach { f -> FilterChip(filter == f, { filter = f }, { Text(f.label) }) }
                }
            }
            if (shown.isEmpty()) item {
                Text("هنوز فایلی باز نکرده‌ای. «باز کردن فایل» را بزن یا از هر برنامه‌ای فایل را با دفتر باز کن.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 24.dp))
            }
            items(shown, key = { it.uri }) { d ->
                Row(Modifier.fillMaxWidth()
                    .combinedClickable(onClick = { onOpen(Uri.parse(d.uri)) }, onLongClick = { actionsFor = d })
                    .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).background(colorOf(d.ext), RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center) {
                        Text(d.ext.uppercase().take(4), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(fa(DateUtils.getRelativeTimeSpanString(d.openedAt).toString()),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (d.pinned) Text("★", color = MaterialTheme.colorScheme.primary)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    actionsFor?.let { d ->
        AlertDialog(onDismissRequest = { actionsFor = null }, title = { Text(d.name, maxLines = 2) },
            confirmButton = { TextButton(onClick = { scope.launch { app.recents.togglePin(d.uri) }; actionsFor = null }) {
                Text(if (d.pinned) "برداشتن سنجاق" else "سنجاق کردن") } },
            dismissButton = {
                TextButton(onClick = {
                    scope.launch {
                        app.recents.remove(d.uri)
                        app.documents.deleteLocalCopy(d.uri)
                    }
                    actionsFor = null
                }) { Text("حذف از فهرست") }
            })
    }
}

@Composable
private fun NewTile(title: String, sub: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = modifier.height(110.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(28.dp).background(color, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
                Text("+", color = Color.White, fontWeight = FontWeight.Bold)
            }
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SettingsScreen(theme: String, onTheme: (String) -> Unit, onReport: () -> Unit = {}, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("→") }
            Text("تنظیمات", style = MaterialTheme.typography.headlineLarge)
        }
        Text("پوسته", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("light" to "روشن", "dark" to "تیره", "system" to "مثل گوشی").forEach { (k, l) ->
                FilterChip(theme == k, { onTheme(k) }, { Text(l) })
            }
        }
        Text("درباره", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
        Text("دفتر بر پایه موتور LibreOffice (مجوز MPL-2.0) ساخته شده و همه پردازش روی خود گوشی انجام می‌شود. " +
            "پخش صدا و ویدیوی ارائه‌ها با AndroidX Media3 (Apache-2.0). قلم‌ها: وزیرمتن و امیری (SIL OFL).",
            style = MaterialTheme.typography.bodyMedium)
        Text("عیب‌یابی", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
        Text("اگر برنامه بسته شد یا فایلی باز نشد، گزارش (بدون محتوای سندها و نام فایل‌ها) را بفرست تا مشکل پیدا شود.",
            style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = onReport, modifier = Modifier.padding(top = 8.dp)) { Text("ارسال گزارش خطا") }
    }
}
