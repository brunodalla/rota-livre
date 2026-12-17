package io.github.brunodalla.rotalivre.ui

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.RoundaboutRight
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.UTurnRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.brunodalla.rotalivre.AppViewModel
import io.github.brunodalla.rotalivre.data.StopStatus
import io.github.brunodalla.rotalivre.nav.NavEngine

@Composable
fun NavScreen(vm: AppViewModel) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val bars = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView) }
        bars?.isAppearanceLightStatusBars = false // ícones brancos sobre a faixa verde
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            bars?.isAppearanceLightStatusBars = true
        }
    }
    var recenter by remember { mutableIntStateOf(0) }
    val stop = vm.navStop
    val u = vm.navUpdate
    val nearby = stop?.let { vm.nearbyPending(it) } ?: emptyList()
    var selectedNearby by remember(stop?.id, nearby.size) { mutableStateOf(nearby.map { it.id }.toSet()) }

    Box(Modifier.fillMaxSize()) {
        RouteMap(
            modifier = Modifier.fillMaxSize(),
            stops = vm.route.stops,
            nextStopId = vm.navStopId,
            routeShape = vm.navRoute?.shape,
            following = true,
            followLocation = vm.location,
            progress = u?.let { it.segIndex to it.snapped },
            tilt3d = vm.settings.tilt3d,
            onStopClick = { id -> vm.quickStopId = id },
            recenterKey = recenter,
        )

        // Faixa de manobra
        Surface(color = DarkGreen, modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
            Row(Modifier.statusBarsPadding().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                val m = u?.maneuver
                Icon(maneuverIcon(m?.type ?: 8), null, tint = Color.White, modifier = Modifier.size(52.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    if (u != null && m != null) {
                        Text(NavEngine.formatDistance(u.distanceToManeuverM), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Text(m.instruction, color = Color.White, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    } else {
                        Text(vm.navError ?: "Calculando rota…", color = Color.White, fontSize = 18.sp)
                    }
                }
                IconButton(onClick = { vm.stopNavigation() }) { Icon(Icons.Filled.Close, "Sair", tint = Color.White) }
            }
        }

        FloatingActionButton(
            onClick = { recenter++ },
            containerColor = Color.White,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
        ) { Icon(Icons.Filled.MyLocation, "Centralizar") }

        // Cartão da parada
        if (stop != null) {
            val arrived = u?.arrived == true
            Surface(
                color = if (arrived) Color(0xFFFFF7C2) else Color.White,
                shadowElevation = 12.dp,
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter),
            ) {
                Column(Modifier.navigationBarsPadding().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NumberBadge(stop.labels.joinToString(" · "), big = true, color = if (arrived) Color(0xFFE53935) else Green)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stop.addressLine, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (stop.detailLine.isNotBlank()) Text(stop.detailLine, fontSize = 14.sp, color = Color.DarkGray, maxLines = 2)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    val remainingStops = vm.route.stops.count { it.status == StopStatus.PENDING }
                    val info = buildString {
                        if (arrived) append("Você chegou · ")
                        else if (u != null) {
                            append(NavEngine.formatDistance(u.remainingM))
                            append(" · ")
                            append("${(u.remainingS / 60).toInt().coerceAtLeast(1)} min · ")
                        }
                        append("faltam $remainingStops paradas")
                        if (stop.units > 1) append(" · ${stop.units} pacotes aqui")
                    }
                    Text(info, fontSize = 14.sp, color = Color.DarkGray)
                    if (nearby.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        NearbyChips(nearby, selectedNearby) { id ->
                            selectedNearby = if (id in selectedNearby) selectedNearby - id else selectedNearby + id
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { vm.skipCurrent() }, modifier = Modifier.height(56.dp)) {
                            Icon(Icons.Filled.SkipNext, null)
                            Text("Pular")
                        }
                        Button(
                            onClick = { vm.markDelivered(selectedNearby) },
                            modifier = Modifier.weight(1f).height(56.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Green),
                        ) {
                            Icon(Icons.Filled.Check, null)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (selectedNearby.isEmpty()) "Entregue → próxima" else "Entregue (${selectedNearby.size + 1}) → próxima",
                                fontSize = 17.sp,
                            )
                        }
                    }
                }
            }
        }
        if (vm.quickStopId != null) {
            QuickStopCard(vm, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** Ícone da manobra conforme o tipo do Valhalla. */
fun maneuverIcon(type: Int): ImageVector = when (type) {
    9, 20, 23 -> Icons.Filled.TurnSlightRight
    10, 18 -> Icons.Filled.TurnRight
    11 -> Icons.Filled.TurnSharpRight
    12 -> Icons.Filled.UTurnRight
    13 -> Icons.Filled.UTurnLeft
    14 -> Icons.Filled.TurnSharpLeft
    15, 19 -> Icons.Filled.TurnLeft
    16, 21, 24 -> Icons.Filled.TurnSlightLeft
    26, 27 -> Icons.Filled.RoundaboutRight
    4, 5, 6 -> Icons.Filled.Flag
    1, 2, 3 -> Icons.Filled.ArrowUpward
    else -> Icons.Filled.Straight
}

@Composable
fun BusyOverlay(text: String) {
    Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(14.dp), color = Color.White) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(14.dp))
                Text(text, fontSize = 16.sp)
            }
        }
    }
}
