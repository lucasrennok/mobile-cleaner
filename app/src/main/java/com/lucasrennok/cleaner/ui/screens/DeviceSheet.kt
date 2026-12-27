package com.lucasrennok.cleaner.ui.screens

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.net.DeviceDetails
import com.lucasrennok.cleaner.core.net.LanDevice
import com.lucasrennok.cleaner.ui.components.Hint
import com.lucasrennok.cleaner.ui.components.ItemRow
import com.lucasrennok.cleaner.ui.components.SecondaryButton
import com.lucasrennok.cleaner.ui.components.Working
import com.lucasrennok.cleaner.ui.tryStart

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceSheet(device: LanDevice, details: DeviceDetails?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(device.role ?: details?.names?.firstOrNull() ?: details?.kind ?: device.name ?: "Aparelho", style = MaterialTheme.typography.titleLarge)
            CopyRow("Endereço IP", device.address)
            when {
                device.role == "Este celular" -> {
                    CopyRow("Modelo", "${Build.MANUFACTURER} ${Build.MODEL}")
                    CopyRow("Sistema", "Android ${Build.VERSION.RELEASE}")
                }
                details == null -> Working("Perguntando ao aparelho")
                else -> {
                    details.kind?.let { CopyRow("Parece ser", it) }
                    if (details.names.isNotEmpty()) CopyRow(if (details.names.size == 1) "Nome" else "Nomes", details.names.joinToString("\n"))
                    details.manufacturer?.let { CopyRow("Fabricante", it) }
                    details.model?.let { CopyRow("Modelo", it) }
                    details.serial?.let { CopyRow("Número de série", it) }
                    details.macAddress?.let { CopyRow("Endereço físico (MAC)", it) }
                    details.system?.let { CopyRow("Programa", it) }
                    details.pageTitle?.let { CopyRow("Título da página", it) }
                    details.responseMillis?.let { CopyRow("Tempo de resposta", "$it ms") }
                    details.pageUrl?.let { url -> SecondaryButton("Abrir a página do aparelho", icon = R.drawable.ic_open) { context.tryStart(Intent(Intent.ACTION_VIEW, url.toUri())) } }
                    if (details.ports.isNotEmpty()) {
                        Text("Serviços abertos", style = MaterialTheme.typography.titleMedium)
                        details.ports.forEach { port ->
                            ItemRow(
                                port.service, detail = listOfNotNull("Porta ${port.port}", port.warning).joinToString(". "), detailLines = 4,
                                icon = if (port.warning == null) R.drawable.ic_info else R.drawable.ic_warning,
                                iconTint = if (port.warning == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                    if (!details.hasDetails) Hint("Este aparelho não conta nada sobre si. É comum em celulares, que se escondem por segurança.")
                }
            }
        }
    }
}
