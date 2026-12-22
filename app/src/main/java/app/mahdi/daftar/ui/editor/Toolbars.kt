package app.mahdi.daftar.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mahdi.daftar.engine.DocKind
import app.mahdi.daftar.engine.Uno
import kotlinx.coroutines.launch

/** A toolbar action. [state] is the UNO command whose callback state lights it up. */
data class Tool(val label: String, val cmd: String, val state: String? = cmd, val bold: Boolean = false,
                val italic: Boolean = false, val underline: Boolean = false,
                val description: String = label, val onClick: (() -> Unit)? = null)

private val textTools = listOf(
    Tool("B", ".uno:Bold", bold = true, description = "ضخیم"),
    Tool("I", ".uno:Italic", italic = true, description = "مورب"),
    Tool("U", ".uno:Underline", underline = true, description = "زیرخط"),
    Tool("S̶", ".uno:Strikeout", description = "خط‌خورده"),
    Tool("⇥", ".uno:RightPara", description = "راست‌چین"),
    Tool("≡", ".uno:CenterPara", description = "وسط‌چین"),
    Tool("⇤", ".uno:LeftPara", description = "چپ‌چین"),
    Tool("☰", ".uno:JustifyPara", description = "هم‌تراز"),
    Tool("•", ".uno:DefaultBullet", description = "فهرست نشانه‌دار"),
    Tool("۱.", ".uno:DefaultNumbering", description = "فهرست شماره‌دار"),
    Tool("→|", ".uno:IncrementIndent", null, description = "افزایش تورفتگی"),
    Tool("|←", ".uno:DecrementIndent", null, description = "کاهش تورفتگی"),
    Tool("ب↔", ".uno:ParaRightToLeft", description = "راست‌به‌چپ"),
    Tool("A↔", ".uno:ParaLeftToRight", description = "چپ‌به‌راست"),
)

@Composable
fun FormatBar(vm: EditorViewModel, onInsertImage: () -> Unit, onInsertTable: () -> Unit) {
    val states by (vm.states ?: return).collectAsState()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val size = states[".uno:FontHeight"]?.toFloatOrNull() ?: 12f
    val tools = when (vm.kind) {
        DocKind.SPREADSHEET -> listOf(
            Tool("B", ".uno:Bold", bold = true, description = "ضخیم"),
            Tool("I", ".uno:Italic", italic = true, description = "مورب"),
            Tool("U", ".uno:Underline", underline = true, description = "زیرخط"),
            Tool("Σ", ".uno:AutoSum", null, description = "جمع خودکار"),
            Tool("٪", ".uno:NumberFormatPercent", description = "درصد"),
            Tool("¤", ".uno:NumberFormatCurrency", description = "ارز"),
            Tool("۰٫۰", ".uno:NumberFormatDecimal", description = "اعشاری"),
            Tool("تاریخ", ".uno:NumberFormatDate", description = "تاریخ"),
            Tool("⇥", ".uno:AlignRight", description = "راست‌چین"),
            Tool("≡", ".uno:AlignHorizontalCenter", description = "وسط‌چین"),
            Tool("⇤", ".uno:AlignLeft", description = "چپ‌چین"),
            Tool("⊞", ".uno:ToggleMergeCells", description = "ادغام سلول‌ها"),
            Tool("+سطر", ".uno:InsertRowsAfter", null, description = "درج سطر"),
            Tool("+ستون", ".uno:InsertColumnsAfter", null, description = "درج ستون"),
            Tool("−سطر", ".uno:DeleteRows", null, description = "حذف سطر"),
            Tool("−ستون", ".uno:DeleteColumns", null, description = "حذف ستون"),
            Tool("A→Z", ".uno:SortAscending", null, description = "مرتب‌سازی صعودی"),
            Tool("Z→A", ".uno:SortDescending", null, description = "مرتب‌سازی نزولی"),
            Tool("▽", ".uno:DataFilterAutoFilter", description = "فیلتر"),
            Tool("قفل", ".uno:FreezePanes", description = "تثبیت سطر و ستون"),
        )
        DocKind.PRESENTATION -> textTools.take(10) + listOf(
            Tool("+اسلاید", ".uno:InsertPage", null, description = "اسلاید تازه"),
            Tool("+⧉", ".uno:DuplicatePage", null, description = "تکثیر اسلاید"),
            Tool("−اسلاید", ".uno:DeletePage", null, description = "حذف اسلاید"),
            Tool("▭", ".uno:Text", null, description = "جعبه متن"),
        )
        else -> textTools + listOf(Tool("⤓صفحه", ".uno:InsertPagebreak", null, description = "شکست صفحه"))
    }
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToolChip("↶", false, description = "واگرد") { vm.uno(".uno:Undo") }
            ToolChip("↷", false, description = "ازنو") { vm.uno(".uno:Redo") }
            Divider()
            ToolChip("−", false, description = "کاهش اندازه قلم") { vm.uno(".uno:FontHeight", Uno.fontSize((size - 1).coerceAtLeast(6f))) }
            Text(app.mahdi.daftar.ui.fa(size.toInt().toString()), style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 4.dp))
            ToolChip("+", false, description = "افزایش اندازه قلم") { vm.uno(".uno:FontHeight", Uno.fontSize((size + 1).coerceAtMost(96f))) }
            Divider()
            tools.forEach { t ->
                val raw = t.state?.let { states[it] }
                val active = raw.equals("true", ignoreCase = true) || raw == "1"
                ToolChip(t.label, active, t.bold, t.italic, t.underline, t.description) {
                    t.onClick?.invoke() ?: vm.uno(t.cmd)
                }
            }
            Divider()
            if (vm.kind != DocKind.SPREADSHEET) ToolChip("تصویر", false, description = "درج تصویر", onClick = onInsertImage)
            if (vm.kind == DocKind.TEXT) ToolChip("جدول", false, description = "درج جدول", onClick = onInsertTable)
            ToolChip("برش", false, description = "برش") {
                scope.launch {
                    val txt = vm.copySelection()
                    if (txt.isNotEmpty()) clipboard.setText(AnnotatedString(txt))
                    vm.uno(".uno:Cut")
                }
            }
            ToolChip("کپی", false, description = "کپی") {
                scope.launch {
                    val txt = vm.copySelection()
                    if (txt.isNotEmpty()) clipboard.setText(AnnotatedString(txt))
                    vm.uno(".uno:Copy")
                }
            }
            ToolChip("چسباندن", false, description = "چسباندن") {
                val clip = clipboard.getText()?.text
                if (!clip.isNullOrEmpty()) vm.paste(clip) else vm.uno(".uno:Paste")
            }
        }
    }
}

@Composable
private fun Divider() = Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(24.dp)
    .background(MaterialTheme.colorScheme.outlineVariant))

@Composable
fun ToolChip(label: String, active: Boolean, bold: Boolean = false, italic: Boolean = false,
             underline: Boolean = false, description: String = label, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(8.dp),
        color = if (active) c.primaryContainer else c.surface,
        border = BorderStroke(1.dp, if (active) c.primary else c.outlineVariant),
        modifier = Modifier.heightIn(min = 40.dp).widthIn(min = 40.dp)
            .semantics { contentDescription = description }) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(label, fontSize = 15.sp, color = if (active) c.primary else c.onSurface,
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
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            modifier = Modifier.weight(1f),
            textStyle = MaterialTheme.typography.bodyMedium,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { vm.commitFormula(text) })
        )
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
