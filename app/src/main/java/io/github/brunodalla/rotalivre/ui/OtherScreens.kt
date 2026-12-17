package io.github.brunodalla.rotalivre.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.brunodalla.rotalivre.AppViewModel
import io.github.brunodalla.rotalivre.Screen
import io.github.brunodalla.rotalivre.data.Settings
import io.github.brunodalla.rotalivre.geo.LatLon

@Composable
fun AppRoot(vm: AppViewModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            snackbar.showSnackbar(it, withDismissAction = true)
            vm.message = null
        }
    }
    Box(Modifier.fillMaxSize()) {
        when (vm.screen) {
            Screen.LIST -> ListScreen(vm)
            Screen.MAP -> MapScreen(vm)
            Screen.NAV -> NavScreen(vm)
            Screen.SETTINGS -> SettingsScreen(vm)
            Screen.PICK_LOCATION -> PickLocationScreen(vm)
        }
        if (vm.screen != Screen.LIST) {
            vm.editingStopId?.let { id -> vm.route.stops.firstOrNull { it.id == id }?.let { EditStopDialog(vm, it) } }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 140.dp))
        vm.updateInfo?.let { info ->
            if (vm.screen != Screen.NAV) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { vm.updateInfo = null },
                    title = { Text("Versão nova: ${info.version}") },
                    text = { Text("Você está na ${vm.appVersion}. Quer baixar e instalar agora? Sua rota não se perde.") },
                    confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.startUpdate() }) { Text("Atualizar") } },
                    dismissButton = { androidx.compose.material3.TextButton(onClick = { vm.updateInfo = null }) { Text("Depois") } },
                )
            }
        }
        vm.busy?.let { BusyOverlay(it) }
    }
}

@Composable
private fun SimpleTopBar(title: String, onBack: () -> Unit) {
    Surface(color = Yellow) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Ink) }
            Text(title, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = Ink)
        }
    }
}

@Composable
fun MapScreen(vm: AppViewModel) {
    Column(Modifier.fillMaxSize()) {
        SimpleTopBar("Paradas no mapa") { vm.screen = Screen.LIST }
        Box(Modifier.weight(1f)) {
            RouteMap(
                modifier = Modifier.fillMaxSize(),
                stops = vm.route.stops,
                nextStopId = null,
                routeShape = null,
                following = false,
                onStopClick = { id -> vm.quickStopId = id },
            )
            if (vm.quickStopId != null) QuickStopCard(vm, Modifier.align(Alignment.BottomCenter))
        }
        Text(
            "Verde: localizada · Amarelo: aproximada · Cinza: entregue. Toque numa parada para editar.",
            fontSize = 12.sp, color = Color.DarkGray, modifier = Modifier.navigationBarsPadding().padding(10.dp),
        )
    }
}

@Composable
fun PickLocationScreen(vm: AppViewModel) {
    val stop = vm.route.stops.firstOrNull { it.id == vm.pickingStopId }
    var picked by remember { mutableStateOf(stop?.let { s -> if (s.lat != null && s.lon != null) LatLon(s.lat, s.lon) else null }) }
    Column(Modifier.fillMaxSize()) {
        SimpleTopBar("Marcar parada ${stop?.labelsText ?: ""}") { vm.cancelPick() }
        Text(
            "Toque no mapa no lugar certo da entrega${stop?.let { ": ${it.addressLine}" } ?: ""}.",
            modifier = Modifier.padding(10.dp), fontSize = 14.sp,
        )
        Box(Modifier.weight(1f)) {
            RouteMap(
                modifier = Modifier.fillMaxSize(),
                stops = vm.route.stops.filter { it.id != vm.pickingStopId },
                nextStopId = null,
                routeShape = null,
                following = false,
                pickedPoint = picked,
                onMapClick = { picked = it },
            )
        }
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.cancelPick() }, modifier = Modifier.weight(1f)) { Text("Cancelar") }
            Button(onClick = { picked?.let { vm.confirmPickedLocation(it) } }, enabled = picked != null, modifier = Modifier.weight(1f)) {
                Text("Confirmar local")
            }
        }
    }
}

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val s = vm.settings
    var token by remember { mutableStateOf(s.mapboxToken) }
    var valhalla by remember { mutableStateOf(s.valhallaUrl) }
    var city by remember { mutableStateOf(s.defaultCity) }
    var uf by remember { mutableStateOf(s.defaultUf) }
    var voice by remember { mutableStateOf(s.voice) }
    var autoUpdate by remember { mutableStateOf(s.autoUpdate) }
    var tilt3d by remember { mutableStateOf(s.tilt3d) }

    Column(Modifier.fillMaxSize()) {
        SimpleTopBar("Configurações") { vm.screen = Screen.LIST }
        Column(Modifier.imePadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Voz nas manobras", Modifier.weight(1f), fontSize = 16.sp)
                Switch(checked = voice, onCheckedChange = { voice = it })
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Mapa inclinado (3D) na navegação", fontSize = 16.sp)
                    Text("Desligado: mapa visto de cima", fontSize = 12.sp, color = Color.DarkGray)
                }
                Switch(checked = tilt3d, onCheckedChange = { tilt3d = it })
            }

            Text("Cidade padrão (usada quando o CEP não resolve)", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(city, { city = it }, label = { Text("Cidade") }, singleLine = true, modifier = Modifier.weight(2f))
                OutlinedTextField(uf, { uf = it.uppercase().take(2) }, label = { Text("UF") }, singleLine = true, modifier = Modifier.weight(1f))
            }

            Text("Chave do Mapbox (opcional)", fontWeight = FontWeight.SemiBold)
            Text(
                "Sem chave, o app usa o OpenStreetMap, que é grátis mas às vezes não conhece o número da casa. " +
                    "Com uma chave pública do Mapbox (conta grátis em mapbox.com, começa com pk.), os endereços ficam mais precisos. " +
                    "A chave fica só no seu celular.",
                fontSize = 13.sp, color = Color.DarkGray,
            )
            OutlinedTextField(token, { token = it }, label = { Text("pk.…") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Text("Servidor de rotas (Valhalla)", fontWeight = FontWeight.SemiBold)
            Text("Padrão: servidor público e gratuito do OpenStreetMap. Só mude se souber o que está fazendo.", fontSize = 13.sp, color = Color.DarkGray)
            OutlinedTextField(valhalla, { valhalla = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { valhalla = Settings.DEFAULT_VALHALLA }) { Text("Voltar ao padrão") }

            Text("Atualizações", fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Procurar versão nova ao abrir o app", Modifier.weight(1f), fontSize = 16.sp)
                Switch(checked = autoUpdate, onCheckedChange = { autoUpdate = it })
            }
            OutlinedButton(onClick = { vm.checkForUpdates(manual = true) }, modifier = Modifier.fillMaxWidth()) {
                Text("Verificar atualizações agora")
            }
            Text("Versão instalada: ${vm.appVersion}", fontSize = 13.sp, color = Color.DarkGray)

            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { vm.saveSettings(Settings(token, valhalla, voice, city, uf, autoUpdate, tilt3d)) },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Salvar") }

            Text(
                "Rota Livre é gratuito e de código aberto: github.com/brunodalla/rota-livre\n" +
                    "Mapas © OpenStreetMap · OpenFreeMap · Rotas: Valhalla",
                fontSize = 12.sp, color = Color.Gray,
            )
        }
    }
}
