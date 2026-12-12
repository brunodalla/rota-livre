package io.github.brunodalla.rotalivre.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.brunodalla.rotalivre.AppViewModel
import io.github.brunodalla.rotalivre.data.GeoPrecision
import io.github.brunodalla.rotalivre.data.Stop
import io.github.brunodalla.rotalivre.data.StopStatus

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun AddressFields(
    label: String, onLabel: (String) -> Unit,
    street: String, onStreet: (String) -> Unit,
    number: String, onNumber: (String) -> Unit,
    complement: String, onComplement: (String) -> Unit,
    cep: String, onCep: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(label, onLabel, label = { Text("Nº do pacote (ex.: 21 ou 21, 21.1)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(street, onStreet, label = { Text("Rua") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(number, onNumber, label = { Text("Número") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(
                cep, onCep, label = { Text("CEP") }, singleLine = true, modifier = Modifier.weight(1.3f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
        OutlinedTextField(complement, onComplement, label = { Text("Bairro / condomínio") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun AddStopDialog(onDismiss: () -> Unit, onAdd: (String, String, String, String, String) -> Unit) {
    var label by remember { mutableStateOf("") }
    var street by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var complement by remember { mutableStateOf("") }
    var cep by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adicionar parada") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AddressFields(label, { label = it }, street, { street = it }, number, { number = it }, complement, { complement = it }, cep, { cep = it })
            }
        },
        confirmButton = {
            TextButton(enabled = street.isNotBlank(), onClick = { onAdd(label, street, number, complement, cep) }) { Text("Adicionar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
fun EditStopDialog(vm: AppViewModel, stop: Stop) {
    var label by remember(stop.id) { mutableStateOf(stop.labels.joinToString(", ")) }
    var street by remember(stop.id) { mutableStateOf(stop.street) }
    var number by remember(stop.id) { mutableStateOf(stop.number) }
    var complement by remember(stop.id) { mutableStateOf(stop.complement) }
    var cep by remember(stop.id) { mutableStateOf(stop.cep) }
    var confirmDelete by remember(stop.id) { mutableStateOf(false) }

    fun edited(): Stop = stop.copy(
        labels = label.split(",").map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf("-") },
        street = street.trim(), number = number.trim(), complement = complement.trim(), cep = cep.filter(Char::isDigit),
    )
    val addressChanged = street.trim() != stop.street || number.trim() != stop.number || cep.filter(Char::isDigit) != stop.cep

    AlertDialog(
        onDismissRequest = { vm.editingStopId = null },
        title = { Text("Parada ${stop.labelsText}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AddressFields(label, { label = it }, street, { street = it }, number, { number = it }, complement, { complement = it }, cep, { cep = it })
                val status = when (stop.precision) {
                    GeoPrecision.EXACT -> "Local no mapa: encontrado pelo número."
                    GeoPrecision.APPROX -> "Local no mapa: aproximado (meio da rua ou CEP). Vale conferir."
                    GeoPrecision.MANUAL -> "Local no mapa: marcado por você."
                    GeoPrecision.NONE -> "Local no mapa: não encontrado."
                }
                val src = if (stop.source.isNotBlank() && stop.precision != GeoPrecision.NONE) " (fonte: ${stop.source})" else ""
                Text(status + src, color = if (stop.precision == GeoPrecision.EXACT || stop.precision == GeoPrecision.MANUAL) Color.DarkGray else Amber)
                OutlinedButton(onClick = { vm.saveEdit(edited(), regeocode = false); vm.beginPickLocation(stop.id) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Marcar o local no mapa")
                }
                if (stop.hasLocation && stop.status == StopStatus.PENDING) {
                    OutlinedButton(onClick = { vm.editingStopId = null; vm.startNavigation(stop.id) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Navegar até esta parada agora")
                    }
                }
                if (stop.status != StopStatus.PENDING) {
                    OutlinedButton(onClick = { vm.setStatus(stop.id, StopStatus.PENDING); vm.editingStopId = null }, modifier = Modifier.fillMaxWidth()) {
                        Text("Voltar para pendente")
                    }
                } else {
                    OutlinedButton(onClick = { vm.setStatus(stop.id, StopStatus.DELIVERED); vm.editingStopId = null }, modifier = Modifier.fillMaxWidth()) {
                        Text("Marcar como entregue")
                    }
                }
                TextButton(onClick = { confirmDelete = true }) { Text("Excluir parada", color = Color(0xFFD32F2F)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.saveEdit(edited(), regeocode = addressChanged) }) {
                Text(if (addressChanged) "Salvar e localizar" else "Salvar")
            }
        },
        dismissButton = { TextButton(onClick = { vm.editingStopId = null }) { Text("Fechar") } },
    )

    if (confirmDelete) ConfirmDialog(
        title = "Excluir parada ${stop.labelsText}?",
        text = stop.addressLine,
        confirm = "Excluir",
        onDismiss = { confirmDelete = false },
        onConfirm = { confirmDelete = false; vm.deleteStop(stop.id) },
    )
}
