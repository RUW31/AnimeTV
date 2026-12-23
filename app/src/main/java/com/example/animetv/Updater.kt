package com.example.animetv

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.LayoutInflater
import android.widget.ProgressBar
import android.widget.Toast
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Una versión publicada en GitHub más nueva que la instalada. */
data class AppUpdate(val build: Int, val url: String, val size: Long, val sha256: String)

/**
 * Actualiza la app desde los Releases del repositorio. El número de build de GitHub
 * es también el versionCode, así que basta con compararlos.
 */
object Updater {

    private const val TAG = "Updater"
    private const val REPO = "RUW31/AnimeTV"
    private const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    private const val DOWNLOAD_PREFIX = "https://github.com/$REPO/releases/download/"

    /** Esperando a que el usuario permita instalar apps en Ajustes. */
    private var waitingPermission: AppUpdate? = null

    /** Devuelve la versión nueva, o null si no hay (o no se pudo consultar). */
    suspend fun check(): AppUpdate? = withContext(Dispatchers.IO) {
        if (BuildConfig.VERSION_CODE <= 1) return@withContext null // compilada en la PC, sin número de build
        try {
            val conn = open(API_LATEST)
            val json = try {
                conn.inputStream.bufferedReader().use { JSONObject(it.readText()) }
            } finally {
                conn.disconnect()
            }
            val build = json.str("tag_name").removePrefix("build-").toIntOrNull() ?: 0
            val asset = json.optJSONArray("assets")?.objects().orEmpty()
                .firstOrNull { it.str("name").endsWith(".apk") }
            val url = asset?.str("browser_download_url").orEmpty()
            if (asset == null || build <= BuildConfig.VERSION_CODE || !url.startsWith(DOWNLOAD_PREFIX)) null
            else AppUpdate(build, url, asset.optLong("size"), asset.str("digest").removePrefix("sha256:"))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "No se pudo buscar actualizaciones", e)
            null
        }
    }

    /** Pide permiso si hace falta, descarga el APK y abre el instalador de Android. */
    fun start(activity: FragmentActivity, update: AppUpdate) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            try {
                activity.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                )
                waitingPermission = update
                Toast.makeText(activity, R.string.update_permission, Toast.LENGTH_LONG).show()
                return
            } catch (e: ActivityNotFoundException) {
                // Algunas TV no tienen esa pantalla: el propio instalador pedirá el permiso.
                Log.w(TAG, "Sin pantalla de permisos", e)
            }
        }
        download(activity, update)
    }

    /** Al volver de Ajustes: si ya hay permiso, sigue donde se quedó. */
    fun resume(activity: FragmentActivity) {
        val update = waitingPermission ?: return
        waitingPermission = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity.packageManager.canRequestPackageInstalls()) {
            download(activity, update)
        }
    }

    private fun download(activity: FragmentActivity, update: AppUpdate) {
        val content = LayoutInflater.from(activity).inflate(R.layout.dialog_update, null)
        val bar = content.findViewById<ProgressBar>(R.id.update_progress)
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.update_downloading)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setCanceledOnTouchOutside(false)
        val job = activity.lifecycleScope.launch {
            try {
                val apk = fetch(activity, update) { percent -> bar.post { bar.progress = percent } }
                withContext(Dispatchers.IO) { install(activity, apk) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Falló la actualización", e)
                Toast.makeText(activity, R.string.update_failed, Toast.LENGTH_LONG).show()
            } finally {
                dialog.setOnDismissListener(null)
                dialog.dismiss()
            }
        }
        dialog.setOnDismissListener { job.cancel() }
        if (job.isActive) dialog.show()
    }

    private suspend fun fetch(context: Context, update: AppUpdate, onProgress: (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            val file = File(context.cacheDir, "update.apk")
            val sha = MessageDigest.getInstance("SHA-256")
            val conn = open(update.url)
            var done = 0L
            try {
                conn.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            sha.update(buffer, 0, n)
                            done += n
                            if (update.size > 0) onProgress((done * 100 / update.size).toInt())
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            // Nunca se instala un archivo incompleto o distinto al publicado.
            val hash = sha.digest().joinToString("") { "%02x".format(it) }
            val complete = update.size <= 0 || done == update.size
            val intact = update.sha256.isBlank() || hash.equals(update.sha256, ignoreCase = true)
            if (!complete || !intact) {
                file.delete()
                throw IOException("APK incompleto o alterado ($done de ${update.size} bytes)")
            }
            file
        }

    private fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("animetv", 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val result = PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags)
            session.commit(result.intentSender)
        }
        apk.delete()
    }

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "AnimeTV")
        if (conn.responseCode != HttpURLConnection.HTTP_OK) {
            val code = conn.responseCode
            conn.disconnect()
            throw IOException("HTTP $code en $url")
        }
        return conn
    }

    /** Aviso de versión nueva. "Más tarde" no vuelve a preguntar por esa versión (queda la tarjeta en Explorar). */
    fun ask(activity: Activity, update: AppUpdate, onAccept: () -> Unit) {
        Store.updateAsked = update.build
        AlertDialog.Builder(activity)
            .setTitle(R.string.update_title)
            .setMessage(R.string.update_message)
            .setPositiveButton(R.string.update_now) { _, _ -> onAccept() }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }
}

/** Respuesta del instalador de Android: abre su pantalla de confirmación o avisa si falló. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> {
                Log.w("Updater", "Instalación: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                Toast.makeText(context, R.string.update_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
}
