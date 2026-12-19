package io.github.brunodalla.rotalivre

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import io.github.brunodalla.rotalivre.ui.AppRoot
import io.github.brunodalla.rotalivre.ui.RotaTheme

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            if (granted.values.any { it }) vm.startGps()
            else vm.message = "Sem permissão de localização o app não consegue navegar."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            RotaTheme {
                BackHandler(enabled = vm.screen != Screen.LIST) {
                    when (vm.screen) {
                        Screen.NAV -> vm.stopNavigation()
                        Screen.PICK_LOCATION -> vm.cancelPick()
                        else -> vm.screen = Screen.LIST
                    }
                }
                AppRoot(vm)
            }
        }
        askLocation()
        handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun askLocation() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        if (fine == PackageManager.PERMISSION_GRANTED) vm.startGps()
        else permissionLauncher.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        )
    }

    /** Prints compartilhados da galeria ("Compartilhar → Rota Livre"). */
    @Suppress("DEPRECATION")
    private fun handleShare(intent: Intent?) {
        intent ?: return
        // Link de mapa (ex.: "Como chegar" no app do Mercado Livre): pega o ponto exato
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            vm.receiveLocationText(intent.dataString ?: "")
            intent.action = null
            return
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            vm.receiveLocationText(intent.getStringExtra(Intent.EXTRA_TEXT) ?: "")
            intent.action = null
            return
        }
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_STREAM)
            )
            Intent.ACTION_SEND_MULTIPLE ->
                (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)) ?: emptyList()
            else -> emptyList()
        }
        // Segurança: só aceita imagens compartilhadas por outro app (content://), nunca caminhos de arquivo.
        val safe = uris.filter { it.scheme == "content" && it.authority != "${packageName}.files" }
        if (safe.isNotEmpty()) {
            intent.action = null
            vm.importImages(safe)
        }
    }
}
