package io.github.brunodalla.rotalivre.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.brunodalla.rotalivre.AppViewModel
import io.github.brunodalla.rotalivre.Screen
import io.github.brunodalla.rotalivre.data.GeoPrecision
import io.github.brunodalla.rotalivre.data.Stop
import io.github.brunodalla.rotalivre.data.StopStatus

@Composable
fun ListScreen(vm: AppViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        vm.importImages(uris)
    }
    fun pickImages() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    var showAdd by remember { mutableStateOf(false) }
    var showClear by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Color(0xFFF2F2F2))) {
        TopBar(vm, onAdd = { showAdd = true }, onClear = { showClear = true })

        if (vm.route.stops.isEmpty()) {
            EmptyState(onImport = { pickImages() }, onAdd = { showAdd = true })
        } else {
            LazyColumn(Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
                itemsIndexed(vm.route.stops, key = { _, s -> s.id }) { index, stop ->
                    StopRow(
                        seq = index + 1,
                        stop = stop,
                        showSeq = vm.route.optimized,
                        onClick = { vm.editingStopId = stop.id },
                        onUp = { vm.moveStop(stop.id, -1) },
                        onDown = { vm.moveStop(stop.id, +1) },
                    )
                }
            }
            BottomActions(vm, onImport = { pickImages() })
        }
    }

    if (showAdd) AddStopDialog(onDismiss = { showAdd = false }) { label, street, number, complement, cep ->
        showAdd = false
        vm.addManual(label, street, number, complement, cep)
    }
    if (showClear) ConfirmDialog(
        title = "Começar rota nova?",
        text = "Apaga todas as paradas desta rota.",
        confirm = "Apagar",
        onDismiss = { showClear = false },
        onConfirm = { showClear = false; vm.clearRoute() },
    )
    vm.editingStopId?.let { id ->
        vm.route.stops.firstOrNull { it.id == id }?.let { stop -> EditStopDialog(vm, stop) }
    }
}

@Composable
private fun TopBar(vm: AppViewModel, onAdd: () -> Unit, onClear: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Surface(color = Yellow) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Rota Livre", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Ink)
                if (vm.route.stops.isNotEmpty()) {
                    Text(
                        "${vm.deliveredCount} de ${vm.route.stops.size} paradas entregues · ${vm.route.stops.sumOf { it.units }} pacotes",
                        fontSize = 13.sp, color = Ink,
                    )
                }
            }
            if (vm.route.stops.isNotEmpty()) {
                IconButton(onClick = { vm.screen = Screen.MAP }) { Icon(Icons.Filled.Map, "Ver no mapa", tint = Ink) }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Menu", tint = Ink) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Adicionar endereço à mão") }, onClick = { menu = false; onAdd() })
                    DropdownMenuItem(text = { Text("Localizar endereços de novo") }, onClick = { menu = false; vm.geocodeMissing(force = true) })
                    DropdownMenuItem(text = { Text("Desmarcar entregas") }, onClick = { menu = false; vm.resetStatuses() })
                    DropdownMenuItem(text = { Text("Rota nova (apagar tudo)") }, onClick = { menu = false; onClear() })
                    DropdownMenuItem(text = { Text("Configurações") }, onClick = { menu = false; vm.screen = Screen.SETTINGS })
                }
            }
        }
    }
}

@Composable
private fun EmptyState(onImport: () -> Unit, onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Monte sua rota em 3 passos", fontWeight = FontWeight.Bold, fontSize = 22.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Text(
            "1. No Envios Extra, abra a lista de paradas e tire um print com rolagem (ou vários prints).\n\n" +
                "2. Toque em \"Importar prints\" e escolha as imagens. O app lê os endereços sozinho.\n\n" +
                "3. O app monta a melhor rota sozinho a partir de onde você está. É só tocar em \"Iniciar\".",
            fontSize = 16.sp,
        )
        Spacer(Modifier.height(28.dp))
        Button(onClick = onImport, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Icon(Icons.Filled.AddPhotoAlternate, null)
            Spacer(Modifier.width(8.dp))
            Text("Importar prints", fontSize = 18.sp)
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("Digitar um endereço") }
        Spacer(Modifier.height(12.dp))
        Text("Dica: na galeria, você também pode selecionar os prints e tocar em Compartilhar → Rota Livre.", fontSize = 13.sp, color = Color.Gray, textAlign = TextAlign.Center)
    }
}

@Composable
fun NumberBadge(text: String, color: Color = Green, big: Boolean = false) {
    Box(
        Modifier
            .background(color, RoundedCornerShape(6.dp))
            .padding(horizontal = if (big) 14.dp else 8.dp, vertical = if (big) 8.dp else 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (big) 34.sp else 16.sp)
    }
}

@Composable
private fun StopRow(seq: Int, stop: Stop, showSeq: Boolean, onClick: () -> Unit, onUp: () -> Unit, onDown: () -> Unit) {
    val done = stop.status == StopStatus.DELIVERED
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (done) Color(0xFFE8E8E8) else Color.White,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(56.dp)) {
                NumberBadge(
                    stop.labels.joinToString("\n"),
                    color = when (stop.status) {
                        StopStatus.DELIVERED -> Color.Gray
                        StopStatus.SKIPPED -> Orange
                        else -> Green
                    },
                )
                if (showSeq) Text("${seq}ª", fontSize = 11.sp, color = Color.Gray)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(stop.addressLine, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (stop.detailLine.isNotBlank()) Text(stop.detailLine, fontSize = 13.sp, color = Color.DarkGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when {
                        done -> { Icon(Icons.Filled.CheckCircle, null, tint = Green, modifier = Modifier.size(14.dp)); Text(" Entregue", fontSize = 12.sp, color = Green) }
                        stop.status == StopStatus.SKIPPED -> Text("Pulada (toque para voltar)", fontSize = 12.sp, color = Orange)
                        stop.precision == GeoPrecision.NONE && stop.lat == null -> {
                            Icon(Icons.Filled.Warning, null, tint = Color(0xFFD32F2F), modifier = Modifier.size(14.dp))
                            Text(" Não achei no mapa — toque para marcar", fontSize = 12.sp, color = Color(0xFFD32F2F))
                        }
                        stop.precision == GeoPrecision.APPROX -> {
                            Icon(Icons.Filled.Warning, null, tint = Amber, modifier = Modifier.size(14.dp))
                            Text(" Local aproximado", fontSize = 12.sp, color = Amber)
                        }
                        stop.units > 1 -> Text("${stop.units} pacotes", fontSize = 12.sp, color = Color.DarkGray)
                    }
                }
            }
            Column {
                IconButton(onClick = onUp, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.KeyboardArrowUp, "Subir") }
                IconButton(onClick = onDown, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.KeyboardArrowDown, "Descer") }
            }
        }
    }
}

@Composable
private fun BottomActions(vm: AppViewModel, onImport: () -> Unit) {
    Surface(shadowElevation = 8.dp, color = Color.White) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onImport, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.AddPhotoAlternate, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Mais prints")
                }
                OutlinedButton(onClick = { vm.optimize() }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.AutoFixHigh, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (vm.route.optimized) "Otimizar de novo" else "Otimizar")
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { vm.startNavigation() },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green),
            ) {
                Icon(Icons.Filled.Navigation, null)
                Spacer(Modifier.width(8.dp))
                Text(if (vm.deliveredCount > 0) "Continuar entregas" else "Iniciar entregas", fontSize = 18.sp)
            }
        }
    }
}
