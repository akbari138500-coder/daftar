package app.mahdi.daftar.ui.editor

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import app.mahdi.daftar.data.BlankKind
import app.mahdi.daftar.engine.DocKind
import app.mahdi.daftar.engine.Formats
import app.mahdi.daftar.engine.Uno
import app.mahdi.daftar.ui.fa
import app.mahdi.daftar.ui.show.SlideShow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(uri: Uri?, blank: BlankKind?, onClose: () -> Unit) {
    val vm: EditorViewModel = viewModel(key = uri?.toString() ?: blank?.name)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { vm.open(uri, blank) }
    // Coming back to this document (another one may have been opened on top): reclaim core callbacks.
    val readySession = (vm.phase as? EditorViewModel.Phase.Ready)?.session
    LaunchedEffect(readySession) { if (readySession != null) vm.onShown() }

    var input by remember { mutableStateOf<DocInputView?>(null) }
    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var askClose by remember { mutableStateOf(false) }
    var formatPick by remember { mutableStateOf(false) }
    var tableDialog by remember { mutableStateOf(false) }
    var pendingExt by remember { mutableStateOf("") }

    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { target ->
        if (target != null) vm.saveAs(target, pendingExt)
    }
    fun saveAs(ext: String) { pendingExt = ext; createDoc.launch(vm.suggestedName(ext)) }
    LaunchedEffect(vm.pendingSaveAs) { vm.pendingSaveAs?.let { vm.pendingSaveAs = null; formatPick = true } }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) scope.launch {
            val f = withContext(Dispatchers.IO) {
                File(ctx.cacheDir, "img_${System.currentTimeMillis()}").also { out ->
                    ctx.contentResolver.openInputStream(u)?.use { i -> out.outputStream().use { i.copyTo(it) } }
                }
            }
            vm.insertImage(f)
        }
    }

    fun share(ext: String) = scope.launch {
        val f = vm.exportForShare(ext) ?: run { vm.message = "آماده‌سازی فایل ناموفق بود."; return@launch }
        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = Formats.mimeOf(ext); putExtra(Intent.EXTRA_STREAM, u)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "اشتراک‌گذاری"))
    }

    BackHandler {
        when {
            vm.showingSlides -> vm.showingSlides = false
            searching -> searching = false
            vm.editing -> { vm.editing = false; input?.hideKeyboard() }
            vm.isModified -> askClose = true
            else -> onClose()
        }
    }

    when (val ph = vm.phase) {
        EditorViewModel.Phase.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp)); Text("در حال باز کردن…")
            }
        }
        is EditorViewModel.Phase.Failed -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(ph.message, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(16.dp)); Button(onClick = onClose) { Text("بازگشت") }
            }
        }
        is EditorViewModel.Phase.Ready -> {
            if (vm.showingSlides) { SlideShow(vm) { vm.showingSlides = false }; return }
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Column {
                                Text(vm.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium)
                                Text(if (vm.editing) "ویرایش" else "خواندن",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        navigationIcon = { IconButton(onClick = { if (vm.isModified) askClose = true else onClose() }) { Text("→") } },
                        actions = {
                            if (vm.kind == DocKind.PRESENTATION)
                                TextButton(onClick = { vm.showingSlides = true }) { Text("▶ نمایش") }
                            IconButton(onClick = { searching = !searching }) { Text("⌕") }
                            IconButton(onClick = { vm.save() }) { Text("💾") }
                            Box {
                                IconButton(onClick = { menu = true }) { Text("⋮") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text("ذخیره به‌عنوان…") }, { menu = false; formatPick = true })
                                    DropdownMenuItem({ Text("خروجی PDF و اشتراک") }, { menu = false; share("pdf") })
                                    DropdownMenuItem({ Text("اشتراک‌گذاری فایل") }, { menu = false
                                        share(vm.title.substringAfterLast('.', "pdf").lowercase()) })
                                    DropdownMenuItem({ Text(if (vm.editing) "حالت خواندن" else "حالت ویرایش") },
                                        { menu = false; vm.editing = !vm.editing })
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
                    )
                },
                bottomBar = {
                    Column(Modifier.navigationBarsPadding().imePadding()) {
                        if (vm.kind == DocKind.PRESENTATION) SlideStrip(vm)
                        if (vm.kind == DocKind.SPREADSHEET && vm.parts.size > 0) PartTabs(vm)
                        if (vm.editing) FormatBar(vm, onInsertImage = { pickImage.launch("image/*") },
                            onInsertTable = { tableDialog = true })
                    }
                },
                floatingActionButton = {
                    if (!vm.editing) ExtendedFloatingActionButton(onClick = { vm.editing = true; input?.showKeyboard() },
                        text = { Text("ویرایش") }, icon = { Text("✎") })
                }
            ) { pad ->
                Column(Modifier.padding(pad).fillMaxSize()) {
                    if (searching) SearchBar(vm) { searching = false }
                    if (vm.kind == DocKind.SPREADSHEET && vm.editing) FormulaBar(vm)
                    if (vm.kind == DocKind.PRESENTATION) MediaChips(vm)
                    Box(Modifier.weight(1f)) {
                        // The document draws in its own coordinates; the core handles RTL text itself.
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            DocumentCanvas(vm, onUserTap = { if (vm.editing) input?.showKeyboard() })
                        }
                        AndroidView({ DocInputView(it) { op -> vm.send(op) }.also { v -> input = v } },
                            Modifier.size(1.dp))
                        vm.busy?.let { b ->
                            Surface(Modifier.align(Alignment.TopCenter).padding(8.dp), shape = RoundedCornerShape(20.dp),
                                tonalElevation = 4.dp) { Text(b, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                        }
                    }
                }
            }
        }
    }

    if (formatPick) {
        AlertDialog(onDismissRequest = { formatPick = false }, confirmButton = {},
            dismissButton = { TextButton(onClick = { formatPick = false }) { Text("بی‌خیال") } },
            title = { Text("ذخیره با قالب") },
            text = {
                Column {
                    Formats.exportTargets[vm.kind].orEmpty().forEach { ext ->
                        TextButton(onClick = { formatPick = false; saveAs(ext) }, modifier = Modifier.fillMaxWidth()) {
                            Text(ext.uppercase())
                        }
                    }
                }
            })
    }
    if (tableDialog) {
        var rows by remember { mutableStateOf("3") }; var cols by remember { mutableStateOf("3") }
        AlertDialog(onDismissRequest = { tableDialog = false },
            title = { Text("درج جدول") },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(rows, { rows = it }, label = { Text("سطر") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(cols, { cols = it }, label = { Text("ستون") }, modifier = Modifier.weight(1f))
                }
            },
            confirmButton = { TextButton(onClick = {
                tableDialog = false
                vm.uno(".uno:InsertTable", Uno.insertTable(rows.toIntOrNull()?.coerceIn(1, 100) ?: 3,
                    cols.toIntOrNull()?.coerceIn(1, 30) ?: 3))
            }) { Text("درج") } },
            dismissButton = { TextButton(onClick = { tableDialog = false }) { Text("بی‌خیال") } })
    }
    if (askClose) {
        AlertDialog(onDismissRequest = { askClose = false },
            title = { Text("تغییرات ذخیره شود؟") },
            // Wait for the save to finish before leaving: closing the screen destroys the document.
            confirmButton = { TextButton(onClick = { askClose = false
                scope.launch { if (vm.saveNow()) onClose() } }) { Text("ذخیره") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { askClose = false; onClose() }) { Text("ذخیره نکن") }
                    TextButton(onClick = { askClose = false }) { Text("بی‌خیال") }
                }
            })
    }
    vm.message?.let { m ->
        LaunchedEffect(m) { kotlinx.coroutines.delay(2500); vm.message = null }
        Box(Modifier.fillMaxSize().padding(bottom = 120.dp), contentAlignment = Alignment.BottomCenter) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.inverseSurface) {
                Text(m, color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
            }
        }
    }
}

/** Slide thumbnails; tap to go to a slide. Rendered once and cached; refreshed after edits. */
@Composable
private fun SlideStrip(vm: EditorViewModel) {
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    val visible by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.map { it.index } } }
    LaunchedEffect(visible, vm.thumbsVersion, vm.parts.size) { vm.requestThumbnails(visible, 220) }
    LazyRow(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(6.dp),
        state = state, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(vm.parts) { i, _ ->
            val img = remember(i, vm.thumbsVersion) { vm.cachedThumbnail(i)?.asImageBitmap() }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.width(110.dp).height(62.dp).clip(RoundedCornerShape(6.dp))
                    .border(if (i == vm.part) 2.dp else 1.dp,
                        if (i == vm.part) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(6.dp))
                    .background(androidx.compose.ui.graphics.Color.White)
                    .clickable { vm.selectPart(i) }) {
                    img?.let { Image(it, null, Modifier.fillMaxSize()) }
                    if (vm.slideMedia[i].orEmpty().isNotEmpty())
                        Text("🔊", Modifier.align(Alignment.TopStart).padding(2.dp))
                }
                Text(fa((i + 1).toString()), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** Sounds/videos on the current slide — one tap plays. */
@Composable
fun MediaChips(vm: EditorViewModel) {
    val items = vm.slideMedia[vm.part].orEmpty()
    if (items.isEmpty()) return
    val playing by vm.media.playing.collectAsState()
    var video by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { m ->
            AssistChip(onClick = { vm.media.toggle(m); if (m.isVideo) video = true },
                label = { Text((if (playing == m) "■ " else if (m.isVideo) "🎬 " else "🔊 ") + m.title, maxLines = 1) })
        }
    }
    if (video) VideoDialog(vm) { video = false; vm.media.stopAll() }
}

@Composable
fun VideoDialog(vm: EditorViewModel, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        AndroidView({ c -> androidx.media3.ui.PlayerView(c).apply { player = vm.media.videoPlayer } },
            Modifier.fillMaxWidth().aspectRatio(16f / 9f))
    }
}
