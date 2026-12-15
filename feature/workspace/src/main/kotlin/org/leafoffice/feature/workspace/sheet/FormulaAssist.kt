package org.leafoffice.feature.workspace.sheet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.theme.LeafSpacing

internal val formulaRefPalette = listOf(
    Color(0xFF1E88E5),
    Color(0xFFD81B60),
    Color(0xFF8E24AA),
    Color(0xFFFB8C00),
    Color(0xFF00897B),
    Color(0xFF5E35B1),
)

internal fun activeFunctionPrefix(formula: String, cursor: Int): String? {
    if (!formula.startsWith("=")) return null
    val c = cursor.coerceIn(0, formula.length)
    var i = c - 1
    while (i >= 1 && (formula[i].isLetterOrDigit() || formula[i] == '.')) i--
    if (i < 0) return null
    val ch = formula[i]
    if (ch != '=' && ch != '(' && ch != ',' && ch != '+' && ch != '-' && ch != '*' && ch != '/') return null
    val token = formula.substring(i + 1, c)
    if (token.isEmpty()) return if (ch == '=') "" else null
    if (!token.first().isLetter()) return null
    return token
}

internal fun activeSignatureCall(formula: String, cursor: Int): Pair<FnInfo, Int>? {
    if (!formula.startsWith("=")) return null
    val c = cursor.coerceIn(0, formula.length)
    var depth = 0
    var commas = 0
    var inQuotes = false
    for (i in c - 1 downTo 1) {
        val ch = formula[i]
        if (ch == '"') {
            inQuotes = !inQuotes
            continue
        }
        if (inQuotes) continue
        when (ch) {
            ')' -> depth++
            ',' -> if (depth == 0) commas++
            '(' -> {
                if (depth == 0) {
                    var nameStart = i - 1
                    while (nameStart >= 1 && (formula[nameStart].isLetterOrDigit() || formula[nameStart] == '.')) nameStart--
                    val name = formula.substring(nameStart + 1, i)
                    val fn = findFn(name) ?: return null
                    return fn to commas
                }
                depth--
            }
        }
    }
    return null
}

internal fun insertFunctionCompletion(formula: String, cursor: Int, fnName: String): Pair<String, Int> {
    val c = cursor.coerceIn(0, formula.length)
    var i = c - 1
    while (i >= 1 && (formula[i].isLetterOrDigit() || formula[i] == '.')) i--
    val start = i + 1
    val inserted = "$fnName("
    val next = formula.substring(0, start) + inserted + formula.substring(c)
    return next to (start + inserted.length)
}

@Composable
internal fun FormulaAutocompletePopup(
    matches: List<FnInfo>,
    onSelect: (FnInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (matches.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth().padding(horizontal = LeafSpacing.s),
    ) {
        Column {
            matches.forEachIndexed { idx, fn ->
                if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(fn) }
                        .padding(horizontal = LeafSpacing.m, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        fn.name,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "(${fn.args.joinToString(", ")})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun FormulaSignatureHintChip(
    fn: FnInfo,
    activeArgIndex: Int,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier.padding(horizontal = LeafSpacing.s, vertical = 2.dp),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(fn.name) }
                    append("(")
                    fn.args.forEachIndexed { idx, arg ->
                        if (idx > 0) append(", ")
                        if (idx == activeArgIndex) {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)) {
                                append(arg)
                            }
                        } else {
                            append(arg)
                        }
                    }
                    append(")")
                },
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                fn.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun FunctionBrowserDialog(
    onSelect: (FnInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }
    val categories = remember { listOf("All") + formulaCatalog.map { it.category }.distinct() }
    val filtered = remember(query, selectedCategory) {
        val q = query.trim().lowercase()
        formulaCatalog.filter { fn ->
            (selectedCategory == "All" || fn.category == selectedCategory) &&
                (q.isEmpty() || fn.name.lowercase().contains(q) || fn.summary.lowercase().contains(q))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Insert function") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search functions...") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(LeafSpacing.xs))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(categories) { cat ->
                        FilterChip(
                            selected = cat == selectedCategory,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) },
                        )
                    }
                }
                Spacer(Modifier.height(LeafSpacing.xs))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(filtered, key = { it.name }) { fn ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(fn) }
                                .padding(vertical = 8.dp),
                        ) {
                            Text(
                                "${fn.name}(${fn.args.joinToString(", ")})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                fn.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
