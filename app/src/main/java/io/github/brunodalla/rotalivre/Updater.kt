package io.github.brunodalla.rotalivre

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.brunodalla.rotalivre.geo.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException

data class UpdateInfo(val version: String, val apkUrl: String, val notes: String, val sha256: String)

/**
 * Procura versão nova na página de versões do GitHub, baixa o APK e abre o instalador do Android.
 */
class Updater(private val context: Context) {

    val currentVersion: String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "0"

    suspend fun check(): UpdateInfo? {
        val json = JSONObject(Http.get("https://api.github.com/repos/$REPO/releases/latest"))
        val version = json.optString("tag_name").removePrefix("v")
        val assets = json.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
        if (!isNewer(version, currentVersion)) return null
        val url = apk.getString("browser_download_url")
        // Só aceita arquivo da página de versões DESTE repositório, por HTTPS.
        if (!url.startsWith("https://github.com/$REPO/releases/download/")) {
            throw SecurityException("endereço de download inesperado")
        }
        val body = json.optString("body")
        val sha = Regex("""SHA-256:\s*`?([0-9a-fA-F]{64})`?""").find(body)?.groupValues?.get(1)?.lowercase()
            ?: throw SecurityException("a versão não informa o código de verificação (SHA-256)")
        return UpdateInfo(version, url, body, sha)
    }

    suspend fun download(info: UpdateInfo, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "RotaLivre-${info.version}.apk")
        val req = Request.Builder().url(info.apkUrl).header("User-Agent", Http.USER_AGENT).build()
        Http.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("download vazio")
            val total = body.contentLength()
            body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val pct = (read * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                        }
                    }
                }
            }
        }
        verify(file, info)
        file
    }

    /**
     * Antes de instalar, confere três coisas. Se qualquer uma falhar, o arquivo é apagado:
     * 1. o código SHA-256 do arquivo bate com o publicado na página da versão;
     * 2. é o mesmo app (mesmo nome de pacote);
     * 3. foi assinado com a MESMA chave do app que já está instalado.
     * A chave de assinatura é secreta: um arquivo feito por outra pessoa não passa no item 3.
     */
    @Suppress("DEPRECATION")
    private fun verify(file: File, info: UpdateInfo) {
        fun fail(msg: String): Nothing { file.delete(); throw SecurityException(msg) }

        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != info.sha256) fail("o arquivo baixado não confere com o publicado")

        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
        else android.content.pm.PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: fail("arquivo não é um app válido")
        if (archive.packageName != context.packageName) fail("o arquivo é de outro app")

        val installed = pm.getPackageInfo(context.packageName, flags)
        if (signerHashes(archive) != signerHashes(installed) || signerHashes(installed).isEmpty()) {
            fail("o arquivo não foi assinado pela chave oficial do Rota Livre")
        }
    }

    @Suppress("DEPRECATION")
    private fun signerHashes(info: android.content.pm.PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo ?: return emptySet()
            if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else {
            info.signatures
        } ?: return emptySet()
        return sigs.map { sig ->
            java.security.MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    /** O Android exige que você permita, uma vez, que o Rota Livre instale atualizações. */
    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun install(file: File) {
        // O instalador do Android sempre mostra a tela de confirmação: nada instala sem você tocar em "Atualizar".
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    companion object {
        const val REPO = "brunodalla/rota-livre"

        /** "0.1.7" é mais nova que "0.1.5"? */
        fun isNewer(remote: String, local: String): Boolean {
            val r = remote.split('.').map { it.toIntOrNull() ?: 0 }
            val l = local.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(r.size, l.size)) {
                val a = r.getOrElse(i) { 0 }
                val b = l.getOrElse(i) { 0 }
                if (a != b) return a > b
            }
            return false
        }
    }
}
