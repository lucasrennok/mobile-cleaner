package com.lucasrennok.cleaner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lucasrennok.cleaner.core.files.CleanupPlan

@Composable
fun CleanupConfirmDialog(
    plan: CleanupPlan,
    onDismiss: () -> Unit,
    onConfirm: (token: String, useShredder: Boolean) -> Unit
) {
    var useShredder by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirmar limpeza") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Arquivos candidatos: ${plan.candidatePaths.size}")
                Text("Espaço estimado: ${plan.estimatedBytes / 1024} KB")
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { useShredder = !useShredder }) {
                    Checkbox(checked = useShredder, onCheckedChange = { useShredder = it })
                    Text("Sobrescrever antes de apagar (shredder)")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
        confirmButton = {
            TextButton(onClick = { onConfirm(plan.confirmationToken, useShredder) }) {
                Text("Limpar", color = MaterialTheme.colorScheme.error)
            }
        }
    )
}
