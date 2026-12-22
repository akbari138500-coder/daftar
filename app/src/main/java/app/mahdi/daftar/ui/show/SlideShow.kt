package app.mahdi.daftar.ui.show

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.mahdi.daftar.ui.editor.EditorViewModel
import app.mahdi.daftar.ui.editor.VideoDialog
import app.mahdi.daftar.ui.fa

/**
 * Full-screen presenter. Slides are rendered by the core at screen resolution;
 * the slide's sounds start automatically (as the deck specifies) via Media3,
 * and every media item is also one tap away in the bottom bar.
 */
@Composable
fun SlideShow(vm: EditorViewModel, onExit: () -> Unit) {
    val ctx = LocalContext.current
    var index by remember { mutableIntStateOf(vm.part) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var slide by remember { mutableStateOf<Pair<Int, ImageBitmap>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var renderFailed by remember { mutableStateOf(false) }
    var retryTick by remember { mutableIntStateOf(0) }
    var chrome by remember { mutableStateOf(false) }
    var video by remember { mutableStateOf(false) }
    val playing by vm.media.playing.collectAsState()

    BackHandler(onBack = onExit)

    DisposableEffect(Unit) {
        vm.cancelThumbnails()
        val win = (ctx as Activity).window
        val ctl = WindowCompat.getInsetsController(win, win.decorView)
        ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl.hide(WindowInsetsCompat.Type.systemBars())
        win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            ctl.show(WindowInsetsCompat.Type.systemBars())
            win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            vm.media.stopAll()
        }
    }

    LaunchedEffect(index, size, retryTick) {
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        loading = true
        renderFailed = false
        val docW = vm.docW.coerceAtLeast(1)
        val docH = vm.docH.coerceAtLeast(1)
        val ratio = docW.toFloat() / docH.toFloat()
        val (w, h) = if (size.width.toFloat() / size.height.toFloat() > ratio)
            (size.height * ratio).toInt().coerceIn(64, 2048) to size.height.coerceIn(64, 2048)
        else
            size.width.coerceIn(64, 2048) to (size.width / ratio).toInt().coerceIn(64, 2048)
        val bmp = vm.slideBitmap(index, w, h)
        if (bmp != null) {
            slide = index to bmp.asImageBitmap()
            renderFailed = false
        } else {
            slide = null
            renderFailed = true
        }
        loading = false
        vm.onSlideVisible(index, autoStart = true)
    }

    val goState by rememberUpdatedState<(Int) -> Unit> { d ->
        val last = vm.parts.lastIndex.coerceAtLeast(0)
        val n = (index + d).coerceIn(0, last)
        if (n != index) index = n else if (d > 0) onExit()
    }
    val widthState by rememberUpdatedState(size.width)

    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { size = it }
        .pointerInput(Unit) {
            detectTapGestures(onTap = { p ->
                val w = widthState
                if (w <= 0) return@detectTapGestures
                // RTL book order: tap left = next slide, tap right = previous slide.
                when {
                    p.x < w / 3f -> goState(+1)
                    p.x > w * 2f / 3f -> goState(-1)
                    else -> chrome = !chrome
                }
            })
        }
        .pointerInput(Unit) {
            var total = 0f
            detectHorizontalDragGestures(
                onDragStart = { total = 0f },
                onDragEnd = {
                    // RTL swipe order: swipe right (pull next page from left) = next, swipe left = previous.
                    if (total > 80f) goState(+1) else if (total < -80f) goState(-1)
                }
            ) { _, d -> total += d }
        }) {
        val currentSlide = slide?.takeIf { it.first == index }?.second
        currentSlide?.let { Image(it, null, Modifier.align(Alignment.Center).fillMaxSize(), contentScale = ContentScale.Fit) }
        if (loading && currentSlide == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        } else if (renderFailed) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("رندر این اسلاید ناموفق بود.", color = Color.White)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { retryTick++ }) { Text("تلاش دوباره", color = Color.White) }
                    TextButton(onClick = onExit) { Text("خروج", color = Color.White) }
                }
            }
        }

        val items = vm.slideMedia[index].orEmpty()
        if (chrome || items.isNotEmpty()) Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))
                .padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${fa((index + 1).toString())} / ${fa(vm.parts.size.toString())}", color = Color.White)
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                items.forEach { m ->
                    AssistChip(
                        onClick = {
                            val started = vm.media.toggle(m)
                            if (m.isVideo && started) video = true
                        },
                        label = {
                            Text((if (playing == m) "■ " else if (m.isVideo) "▶ " else "♪ ") + m.title,
                                color = Color.White, maxLines = 1)
                        }
                    )
                }
            }
            if (chrome) TextButton(onClick = onExit) { Text("پایان نمایش", color = Color.White) }
        }
    }
    if (video) VideoDialog(vm) { video = false; vm.media.stopAll() }
}
