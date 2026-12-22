package app.mahdi.daftar.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset as IO
import androidx.compose.ui.unit.dp
import app.mahdi.daftar.engine.DocKind
import app.mahdi.daftar.engine.TwipRect
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Tiled document view. Presentations/drawings render as a single seamless slide bitmap at
 * normal zoom (zero tile seams, zero half-white slides); zoomed-in slides, Writer, and Calc
 * use 256 px tiles with overscan bleed and exact contiguous pixel bounds clipped to the page.
 *
 * Coordinates: document = twips; screen px = twips * scale - offset.
 */
@Composable
fun DocumentCanvas(vm: EditorViewModel, onUserTap: () -> Unit, onCursorMoved: () -> Unit = {}, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    var vp by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    val paper = Color.White
    val accent = MaterialTheme.colorScheme.primary
    val bg = MaterialTheme.colorScheme.surfaceVariant
    val isSlideKind = vm.kind == DocKind.PRESENTATION || vm.kind == DocKind.DRAWING

    // Base scale: fit width for pages/slides, real 100% size for spreadsheets.
    val base by remember(vm.docW, vm.docH, vp, vm.kind, density.density) {
        derivedStateOf {
            if (vp.width == 0 || vp.height == 0 || vm.docW <= 0 || vm.docH <= 0) 0.05 else when (vm.kind) {
                DocKind.SPREADSHEET -> density.density * 160.0 / 1440.0 * 0.8
                DocKind.PRESENTATION, DocKind.DRAWING ->
                    minOf(vp.width * 0.96 / vm.docW, vp.height * 0.96 / vm.docH).coerceAtLeast(0.001)
                else -> (vp.width * 0.97 / vm.docW).coerceAtLeast(0.001)
            }
        }
    }
    // Read through a function: gesture lambdas outlive this composition.
    fun sc() = (base * zoom).coerceAtLeast(0.001)

    fun clampOffset(o: Offset): Offset {
        if (vp.width == 0 || vp.height == 0) return o
        val dw = vm.docW * sc(); val dh = vm.docH * sc()
        val x = if (dw <= vp.width) ((dw - vp.width) / 2).toFloat() else o.x.coerceIn(0f, (dw - vp.width).toFloat())
        val y = if (dh <= vp.height) ((dh - vp.height) / 2).toFloat() else o.y.coerceIn(0f, (dh - vp.height).toFloat())
        return Offset(x, y)
    }
    // Only reset zoom/scroll when switching part or document kind, not on every docW edit growth.
    LaunchedEffect(vm.part, vm.kind) { zoom = 1f; off = clampOffset(Offset.Zero) }
    // Re-clamp when viewport resizes (rotation / keyboard opening).
    LaunchedEffect(vp, vm.docW, vm.docH) { if (vp.width > 0 && vp.height > 0) off = clampOffset(off) }

    // Keep a crisp full-slide image ready for seamless presentation/drawing display and zoom backdrop.
    LaunchedEffect(vm.part, vm.docW, vm.docH, vp, vm.kind, vm.tilesVersion) {
        if (!isSlideKind || vp.width <= 0 || vp.height <= 0 || vm.docW <= 0 || vm.docH <= 0) return@LaunchedEffect
        val fitW = (vm.docW * base).roundToInt().coerceIn(64, 2048)
        val fitH = (vm.docH * base).roundToInt().coerceIn(64, 2048)
        vm.requestFullSlide(vm.part, fitW, fitH)
    }

    fun toTwips(p: Offset) = Pair(((p.x + off.x) / sc()).toLong(), ((p.y + off.y) / sc()).toLong())
    fun toPx(r: TwipRect) = Pair(Offset((r.x * sc() - off.x).toFloat(), (r.y * sc() - off.y).toFloat()),
        Size((r.w * sc()).toFloat(), (r.h * sc()).toFloat()))

    val onUserTapState by rememberUpdatedState(onUserTap)
    val onCursorMovedState by rememberUpdatedState(onCursorMoved)

    Box(modifier.fillMaxSize().background(bg).onSizeChanged { vp = it }
        .pointerInput(vm.part) {
            detectTransformGestures { centroid, pan, gZoom, _ ->
                val old = sc()
                zoom = (zoom * gZoom).coerceIn(if (vm.kind == DocKind.SPREADSHEET) 0.3f else 0.5f, 8f)
                val k = (sc() / old).toFloat()
                off = clampOffset((off + centroid) * k - centroid - pan)
            }
        }
        .pointerInput(vm.part, vm.editing) {
            detectTapGestures(
                onTap = { p ->
                    onCursorMovedState()
                    onUserTapState()
                    val (x, y) = toTwips(p); vm.tap(x, y, 1)
                },
                onDoubleTap = { p ->
                    onCursorMovedState()
                    val (x, y) = toTwips(p); vm.tap(x, y, 2)
                },
                onLongPress = { p ->
                    onCursorMovedState()
                    val (x, y) = toTwips(p); vm.tap(x, y, 2)
                }
            )
        }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            vm.tilesVersion   // state read in draw → redraw when tiles land
            val slideImg = vm.fullSlide?.takeIf { it.first == vm.part }?.second
            if (vp.width == 0 || vp.height == 0) return@Canvas
            // page
            val (pageOff, pageSize) = toPx(TwipRect(0, 0, vm.docW, vm.docH))
            drawRect(Color.Black.copy(alpha = 0.10f), pageOff + Offset(0f, 3.dp.toPx()), pageSize)
            drawRect(paper, pageOff, pageSize)

            clipRect(
                left = pageOff.x,
                top = pageOff.y,
                right = pageOff.x + pageSize.width,
                bottom = pageOff.y + pageSize.height
            ) {
                // Draw seamless full-slide image as the sole layer at normal zoom, and as a backdrop while zoomed tiles load.
                if (isSlideKind && slideImg != null) {
                    drawImage(
                        image = slideImg,
                        dstOffset = IO(pageOff.x.roundToInt(), pageOff.y.roundToInt()),
                        dstSize = IntSize(pageSize.width.roundToInt().coerceAtLeast(1), pageSize.height.roundToInt().coerceAtLeast(1))
                    )
                }

                val useTiles = !isSlideKind || zoom > 1.5f
                if (useTiles) {
                    val level = EditorViewModel.levelFor(sc()).coerceIn(-8, 12)
                    vm.visibleLevel = level
                    val tw = EditorViewModel.tileTwips(level).toDouble()
                    val tilePx = (tw * sc()).toFloat()
                    if (tilePx >= 1f && tw >= 1.0) {
                        val maxCol = (((vm.docW - 1).coerceAtLeast(0)) / tw).toInt()
                        val maxRow = (((vm.docH - 1).coerceAtLeast(0)) / tw).toInt()
                        val c0 = floor(off.x / tilePx).toInt().coerceAtLeast(0)
                        val r0 = floor(off.y / tilePx).toInt().coerceAtLeast(0)
                        val c1 = minOf(((off.x + size.width) / tilePx).toInt(), maxCol)
                        val r1 = minOf(((off.y + size.height) / tilePx).toInt(), maxRow)
                        for (r in r0..r1) for (c in c0..c1) {
                            val key = TileKey(vm.part, level, c, r)
                            val entry = vm.tileEntry(key)
                            vm.requestTile(key)              // no-op for fresh tiles; re-renders stale ones
                            if (entry == null) continue
                            val x0 = (c * tw * sc() - off.x).roundToInt()
                            val y0 = (r * tw * sc() - off.y).roundToInt()
                            val x1 = ((c + 1) * tw * sc() - off.x).roundToInt()
                            val y1 = ((r + 1) * tw * sc() - off.y).roundToInt()
                            drawImage(
                                image = entry.image,
                                srcOffset = IO(entry.srcX, entry.srcY),
                                srcSize = IntSize(EditorViewModel.TILE_PX, EditorViewModel.TILE_PX),
                                dstOffset = IO(x0, y0),
                                dstSize = IntSize((x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1))
                            )
                        }
                    }
                }
            }
            // selection, cursor, cell cursor
            vm.selection.forEach { val (o, s) = toPx(it); drawRect(accent.copy(alpha = 0.22f), o, s) }
            vm.cellCursor?.let { val (o, s) = toPx(it); drawRect(accent, o, s, style = Stroke(2.dp.toPx())) }
            if (vm.editing && vm.cursorVisible) vm.cursor?.let {
                val (o, s) = toPx(it)
                drawRect(accent, o, Size(maxOf(2.dp.toPx(), s.width), s.height))
            }
        }
        // Selection handles (draggable): RTL paragraphs use right edge for start, left edge for end.
        if (vm.selection.isNotEmpty()) {
            val isRtl = vm.isParaRtl
            val first = vm.selection.first(); val last = vm.selection.last()
            val (firstOff, firstSize) = toPx(first)
            val (lastOff, lastSize) = toPx(last)
            val startAt = firstOff + Offset(if (isRtl) firstSize.width else 0f, firstSize.height)
            val endAt = lastOff + Offset(if (isRtl) 0f else lastSize.width, lastSize.height)
            Handle(startAt, onMove = { p ->
                onCursorMovedState()
                val (x, y) = toTwips(p); vm.moveHandle(true, x, y) })
            Handle(endAt, onMove = { p ->
                onCursorMovedState()
                val (x, y) = toTwips(p); vm.moveHandle(false, x, y) })
        }
    }
}

@Composable
private fun Handle(at: Offset, onMove: (Offset) -> Unit) {
    val d = LocalDensity.current
    val touchHalf = with(d) { 24.dp.toPx() }
    val knobR = with(d) { 10.dp.toPx() }
    var pos by remember { mutableStateOf(at) }
    var dragging by remember { mutableStateOf(false) }
    val onMoveState by rememberUpdatedState(onMove)
    LaunchedEffect(at, dragging) { if (!dragging) pos = at }
    Box(Modifier
        .offset { IntOffset((pos.x - touchHalf).roundToInt(), (pos.y - touchHalf + knobR).roundToInt()) }
        .size(48.dp)
        .pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { dragging = true },
                onDragEnd = { dragging = false },
                onDragCancel = { dragging = false }
            ) { change, drag ->
                change.consume()
                pos += drag
                onMoveState(Offset(pos.x, pos.y - knobR))
            }
        },
        contentAlignment = androidx.compose.ui.Alignment.Center) {
        Box(Modifier.size(20.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
    }
}
