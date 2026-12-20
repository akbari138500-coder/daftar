package app.mahdi.daftar.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mahdi.daftar.engine.DocKind
import app.mahdi.daftar.engine.Uno

/** A toolbar action. [state] is the UNO command whose callback state lights it up. */
data class Tool(val label: String, val cmd: String, val state: String? = cmd, val bold: Boolean = false,
                val italic: Boolean = false, val underline: Boolean = false, val onClick: (() -> Unit)? = null)

private val textTools = listOf(
    Tool("B", ".uno:Bold", bold = true), Tool("I", ".uno:Italic", italic = true),
    Tool("U", ".uno:Underline", underline = true), Tool("S̶", ".uno:Strikeout"),
    Tool("⇥", ".uno:RightPara"), Tool("≡", ".uno:CenterPara"), Tool("⇤", ".uno:LeftPara"),
    Tool("☰", ".uno:JustifyPara"), Tool("•", ".uno:DefaultBullet"), Tool("۱.", ".uno:DefaultNumbering"),
    Tool("→|", ".uno:IncrementIndent", null), Tool("|←", ".uno:DecrementIndent", null),
    Tool("ب↔", ".uno:ParaRightToLeft"), Tool("A↔", ".uno:ParaLeftToRight"),
)

@Composable
fun FormatBar(vm: EditorViewModel, onInsertImage: () -> Unit, onInsertTable: () -> Unit) {
    val states by (vm.states ?: return).collectAsState()
    val size = states[".uno:FontHeight"]?.toFloatOrNull() ?: 12f
    val tools = when (vm.kind) {
        DocKind.SPREADSHEET -> listOf(
            Tool("B", ".uno:Bold", bold = true), Tool("I", ".uno:Italic", italic = true),
            Tool("U", ".uno:Underline", underline = true),
            Tool("Σ", ".uno:AutoSum", null), Tool("٪", ".uno:NumberFormatPercent"),
            Tool("¤", ".uno:NumberFormatCurrency"), Tool("۰٫۰", ".uno:NumberFormatDecimal"),
            Tool("📅", ".uno:NumberFormatDate"), Tool("⇥", ".uno:AlignRight"), Tool("≡", ".uno:AlignHorizontalCenter"),
            Tool("⇤", ".uno:AlignLeft"), Tool("⊞", ".uno:ToggleMergeCells"),
            Tool("+سطر", ".uno:InsertRowsAfter", null), Tool("+ستون", ".uno:InsertColumnsAfter", null),
            Tool("−سطر", ".uno:DeleteRows", null), Tool("−ستون", ".uno:DeleteColumns", null),
            Tool("A→Z", ".uno:SortAscending", null), Tool("Z→A", ".uno:SortDescending", null),
            Tool("▽", ".uno:DataFilterAutoFilter"), Tool("❄", ".uno:FreezePanes"),
        )
        DocKind.PRESENTATION -> textTools.take(10) + listOf(
            Tool("+اسلاید", ".uno:InsertPage", null), Tool("⧉", ".uno:DuplicatePage", null),
            Tool("−اسلاید", ".uno:DeletePage", null), Tool("▭", ".uno:Text", null),
        )
        else -> textTools + listOf(Tool("⤓صفحه", ".uno:InsertPagebreak", null))
    }
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToolChip("↶", false) { vm.uno(".uno:Undo") }
            ToolChip("↷", false) { vm.uno(".uno:Redo") }
            Divider()
            ToolChip("−", false) { vm.uno(".uno:FontHeight", Uno.fontSize((size - 1).coerceAtLeast(6f))) }
            Text(app.mahdi.daftar.ui.fa(size.toInt().toString()), style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 4.dp))
            ToolChip("+", false) { vm.uno(".uno:FontHeight", Uno.fontSize((size + 1).coerceAtMost(96f))) }
            Divider()
            tools.forEach { t ->
                ToolChip(t.label, t.state?.let { states[it] == "true" } == true, t.bold, t.italic, t.underline) {
                    t.onClick?.invoke() ?: vm.uno(t.cmd)
                }
            }
            Divider()
            if (vm.kind != DocKind.SPREADSHEET) ToolChip("🖼", false, onClick = onInsertImage)
            if (vm.kind == DocKind.TEXT) ToolChip("▦", false, onClick = onInsertTable)
            ToolChip("✂", false) { vm.uno(".uno:Cut") }
            ToolChip("⧉", false) { vm.uno(".uno:Copy") }
            ToolChip("📋", false) { vm.uno(".uno:Paste") }
        }
    }
}

@Composable
private fun Divider() = Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(24.dp)
    .background(MaterialTheme.colorScheme.outlineVariant))

@Composable
fun ToolChip(label: String, active: Boolean, bold: Boolean = false, italic: Boolean = false,
             underline: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(8.dp),
        color = if (active) c.primaryContainer else c.surface,
        border = BorderStroke(1.dp, if (active) c.primary else c.outlineVariant),
        modifier = Modifier.heightIn(min = 40.dp).widthIn(min = 40.dp)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(label, fontSize = 16.sp, color = if (active) c.primary else c.onSurface,
                fontWeight = if (bold || active) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
                textDecoration = if (underline) TextDecoration.Underline else null)
        }
    }
}

/** Calc: cell content / formula, editable. */
@Composable
fun FormulaBar(vm: EditorViewModel) {
    var text by remember(vm.formula) { mutableStateOf(vm.formula) }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("ƒx", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(end = 8.dp))
        OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.weight(1f),
            textStyle = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { vm.commitFormula(text) }) { Text("✓") }
    }
}

/** Sheets / slides as tabs (sheets) — slides get the thumbnail strip instead. */
@Composable
fun PartTabs(vm: EditorViewModel) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
        .horizontalScroll(rememberScrollState()).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        vm.parts.forEachIndexed { i, name ->
            FilterChip(selected = i == vm.part, onClick = { vm.selectPart(i) }, label = { Text(name) })
        }
        AssistChip(onClick = {
            vm.uno(".uno:Insert", Uno.args("Name" to "برگه${app.mahdi.daftar.ui.fa((vm.parts.size + 1).toString())}",
                "Index" to vm.parts.size + 1))
        }, label = { Text("+ برگه") })
    }
}

/** Find / replace. */
@Composable
fun SearchBar(vm: EditorViewModel, onClose: () -> Unit) {
    var find by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    var showReplace by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(find, { find = it }, singleLine = true, placeholder = { Text("جستجو") },
                modifier = Modifier.weight(1f))
            TextButton(onClick = { if (find.isNotEmpty()) vm.search(find, true) }) { Text("▲") }
            TextButton(onClick = { if (find.isNotEmpty()) vm.search(find, false) }) { Text("▼") }
            TextButton(onClick = { showReplace = !showReplace }) { Text("⇄") }
            TextButton(onClick = onClose) { Text("✕") }
        }
        if (showReplace) Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(replace, { replace = it }, singleLine = true, placeholder = { Text("جایگزین با") },
                modifier = Modifier.weight(1f))
            TextButton(onClick = { if (find.isNotEmpty()) vm.replaceAll(find, replace) }) { Text("جایگزینی همه") }
        }
    }
}
