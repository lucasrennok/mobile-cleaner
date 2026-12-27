package com.lucasrennok.cleaner.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.apps.RiskLevel
import com.lucasrennok.cleaner.core.files.RemovalMode
import com.lucasrennok.cleaner.core.reports.count
import com.lucasrennok.cleaner.core.reports.size
import com.lucasrennok.cleaner.ui.components.ActionIcon
import com.lucasrennok.cleaner.ui.components.ConfirmDialog
import com.lucasrennok.cleaner.ui.components.FileThumb
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.copyText

/** Confirmação de tudo que apaga: mostra os primeiros itens e deixa escolher como. */
@Composable
fun RemovalDialog(paths: List<String>, initial: RemovalMode, bytes: Long? = null, onDismiss: () -> Unit, onConfirm: (RemovalMode) -> Unit) {
    var mode by remember { mutableStateOf(initial) }
    ConfirmDialog("Apagar ${count(paths.size, "item", "itens")}?", if (mode == RemovalMode.TRASH) "Mover para a lixeira" else "Apagar de vez", onDismiss, { onConfirm(mode) }) {
        if (bytes != null) Text(size(bytes))
        paths.take(5).forEach { path ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileThumb(path, 0, size = 32.dp)
                Text(path.substringAfterLast('/'), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
        if (paths.size > 5) Hint("e mais ${paths.size - 5}")
        RemovalMode.entries.forEach { option ->
            Row(
                Modifier.fillMaxWidth().selectable(mode == option, role = Role.RadioButton) { mode = option }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(mode == option, null, Modifier.padding(end = 10.dp))
                Text(option.label)
            }
        }
        Hint(
            when (mode) {
                RemovalMode.TRASH -> "Dá para restaurar. O espaço só é liberado ao esvaziar a lixeira."
                RemovalMode.DELETE -> "Não dá para desfazer."
                RemovalMode.SHRED -> "Não dá para desfazer. Demora mais, e em memória de celular dificulta a recuperação sem garantir que ela seja impossível."
            }
        )
    }
}

@Composable
fun SecretField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, error: String? = null) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = error != null,
        supportingText = error?.let { { Text(it) } },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        trailingIcon = { ActionIcon(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility, if (visible) "Esconder" else "Mostrar") { visible = !visible } }
    )
}

@Composable
fun CopyRow(name: String, value: String, secret: Boolean = false) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        ActionIcon(R.drawable.ic_copy, "Copiar $name") { context.copyText(name, value, sensitive = secret) }
    }
}

@Composable
fun riskColor(level: RiskLevel) = when (level) {
    RiskLevel.HIGH -> MaterialTheme.colorScheme.error
    RiskLevel.MEDIUM -> MaterialTheme.colorScheme.tertiary
    RiskLevel.LOW -> MaterialTheme.colorScheme.primary
}
