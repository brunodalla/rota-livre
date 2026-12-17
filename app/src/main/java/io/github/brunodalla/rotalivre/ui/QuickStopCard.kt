package io.github.brunodalla.rotalivre.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.brunodalla.rotalivre.AppViewModel
import io.github.brunodalla.rotalivre.data.Stop
import io.github.brunodalla.rotalivre.data.StopStatus

/**
 * Cartão pequeno que abre ao tocar numa parada do mapa: ir agora, já entreguei, editar, excluir.
 * Mostra também as paradas pendentes coladas nela (mesma rua, outro lado), para entregar de uma vez.
 */
@Composable
fun QuickStopCard(vm: AppViewModel, modifier: Modifier = Modifier) {
    val stop = vm.route.stops.firstOrNull { it.id == vm.quickStopId } ?: return
    val nearby = vm.nearbyPending(stop)
    var confirmDelete by remember(stop.id) { mutableStateOf(false) }

    Surface(
        color = Color.White,
        shadowElevation = 14.dp,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.navigationBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NumberBadge(
                    stop.labelsText,
                    color = when (stop.status) {
                        StopStatus.DELIVERED -> Color.Gray
                        StopStatus.SKIPPED -> Orange
                        else -> Green
                    },
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stop.addressLine, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (stop.detailLine.isNotBlank()) Text(stop.detailLine, fontSize = 13.sp, color = Color.DarkGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { vm.quickStopId = null }) { Icon(Icons.Filled.Close, "Fechar") }
            }
            Spacer(Modifier.height(10.dp))

            if (stop.status == StopStatus.PENDING) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.startNavigation(stop.id) }, modifier = Modifier.weight(1f).height(50.dp)) {
                        Icon(Icons.Filled.Navigation, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Ir agora")
                    }
                    Button(
                        onClick = { vm.quickDeliver(listOf(stop.id)) },
                        modifier = Modifier.weight(1f).height(50.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Green),
                    ) {
                        Icon(Icons.Filled.Check, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Já entreguei")
                    }
                }
                if (nearby.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { vm.quickDeliver(listOf(stop.id) + nearby.map { it.id }) },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DarkGreen),
                    ) {
                        Text("Entreguei esta e as do lado: ${nearby.joinToString(", ") { it.mainLabel }}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else {
                OutlinedButton(onClick = { vm.setStatus(stop.id, StopStatus.PENDING); vm.quickStopId = null }, modifier = Modifier.fillMaxWidth()) {
                    Text("Voltar para pendente")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                androidx.compose.material3.TextButton(onClick = { vm.quickStopId = null; vm.editingStopId = stop.id }) {
                    Icon(Icons.Filled.Edit, null, modifier = Modifier.size(16.dp)); Text(" Editar / marcar local")
                }
                androidx.compose.material3.TextButton(onClick = { confirmDelete = true }) {
                    Icon(Icons.Filled.Delete, null, tint = Color(0xFFD32F2F), modifier = Modifier.size(16.dp))
                    Text(" Excluir", color = Color(0xFFD32F2F))
                }
            }
        }
    }

    if (confirmDelete) ConfirmDialog(
        title = "Excluir parada ${stop.labelsText}?",
        text = stop.addressLine,
        confirm = "Excluir",
        onDismiss = { confirmDelete = false },
        onConfirm = { confirmDelete = false; vm.quickStopId = null; vm.deleteStop(stop.id) },
    )
}

/** Fileira de "também aqui" no cartão da navegação: paradas coladas na atual, já marcadas para entregar junto. */
@Composable
fun NearbyChips(nearby: List<Stop>, selected: Set<String>, onToggle: (String) -> Unit) {
    if (nearby.isEmpty()) return
    Column {
        Text("Também aqui (mesma rua / outro lado):", fontSize = 13.sp, color = Color.DarkGray)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            nearby.take(5).forEach { s ->
                androidx.compose.material3.FilterChip(
                    selected = s.id in selected,
                    onClick = { onToggle(s.id) },
                    label = { Text(s.mainLabel, fontWeight = FontWeight.Bold) },
                    leadingIcon = if (s.id in selected) ({ Icon(Icons.Filled.Check, null, modifier = Modifier.size(16.dp)) }) else null,
                )
            }
        }
    }
}
