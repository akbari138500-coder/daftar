package app.mahdi.daftar.ui.show

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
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
    var slide by remember { mutableStateOf<ImageBitmap?>(null) }
    var chrome by remember { mutableStateOf(false) }
    var video by remember { mutableStateOf(false) }
    val playing by vm.media.playing.collectAsState()

    DisposableEffect(Unit) {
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

    LaunchedEffect(index, size) {
        if (size.width == 0) return@LaunchedEffect
        val ratio = vm.docW.toFloat() / vm.docH
        val (w, h) = if (size.width.toFloat() / size.height > ratio)
            (size.height * ratio).toInt() to size.height else size.width to (size.width / ratio).toInt()
        slide = vm.slideBitmap(index, w, h)?.asImageBitmap()
        vm.onSlideVisible(index, autoStart = true)
    }

    fun go(d: Int) {
        val n = (index + d).coerceIn(0, vm.parts.lastIndex)
        if (n != index) index = n else if (d > 0) onExit()
    }

    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { size = it }
        .pointerInput(Unit) {
            detectTapGestures(onTap = { p -> if (p.x < size.width / 3f) go(+1) else if (p.x > size.width * 2 / 3f) go(-1) else chrome = !chrome })
        }
        .pointerInput(Unit) {
            var total = 0f
            detectHorizontalDragGestures(onDragStart = { total = 0f },
                onDragEnd = { if (total < -80) go(+1) else if (total > 80) go(-1) }) { _, d -> total += d }
        }) {
        slide?.let { Image(it, null, Modifier.align(Alignment.Center).fillMaxSize(), contentScale = ContentScale.Fit) }

        val items = vm.slideMedia[index].orEmpty()
        if (chrome || items.isNotEmpty()) Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))
                .padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${fa((index + 1).toString())} / ${fa(vm.parts.size.toString())}", color = Color.White)
            items.forEach { m ->
                AssistChip(onClick = { vm.media.toggle(m); if (m.isVideo) video = true },
                    label = { Text((if (playing == m) "■ " else if (m.isVideo) "🎬 " else "🔊 ") + m.title,
                        color = Color.White, maxLines = 1) })
            }
            Spacer(Modifier.weight(1f))
            if (chrome) TextButton(onClick = onExit) { Text("پایان نمایش", color = Color.White) }
        }
    }
    if (video) VideoDialog(vm) { video = false; vm.media.stopAll() }
}
