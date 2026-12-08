package com.cumbialab

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import androidx.core.content.FileProvider
import java.io.File

/** Puente que la página llama como window.AndroidMidi para guardar o compartir el .mid que genera. */
class MidiBridge(private val act: Activity) {

    private fun clean(name: String): String =
        name.replace(Regex("[^A-Za-z0-9 _.-]"), "_").ifBlank { "cumbia.mid" }

    /** Guarda el MIDI en Descargas/CumbiaLab y devuelve un mensaje para mostrar. */
    @JavascriptInterface
    fun save(base64: String, fileName: String): String {
        return try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val name = clean(fileName)
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "audio/midi")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CumbiaLab")
                }
                val uri = act.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return "No se pudo crear el archivo."
                act.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                "MIDI guardado en Descargas/CumbiaLab/$name"
            } else {
                val dir = act.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                val f = File(dir, name)
                f.writeBytes(bytes)
                "MIDI guardado en ${f.absolutePath}"
            }
        } catch (e: Exception) {
            "No se pudo guardar: ${e.message}"
        }
    }

    /** Abre el menú de compartir de Android con el .mid (Drive, WhatsApp, FL Studio Mobile, etc.). */
    @JavascriptInterface
    fun share(base64: String, fileName: String) {
        try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val f = File(act.cacheDir, clean(fileName))
            f.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(act, act.packageName + ".provider", f)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "audio/midi"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            act.runOnUiThread { act.startActivity(Intent.createChooser(intent, "Enviar MIDI")) }
        } catch (e: Exception) {
        }
    }
}
