package com.battlezone.royale.bridge

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import androidx.core.content.FileProvider
import com.battlezone.royale.BuildConfig
import com.battlezone.royale.net.HotspotServer
import java.io.File

class AndroidBridge(
    private val context: Context,
    private val hotspotServer: HotspotServer,
    private val onOpenSettings: () -> Unit = {}
) {

    private val prefs = context.getSharedPreferences("battlezone_user_data", Context.MODE_PRIVATE)

    @JavascriptInterface
    fun getAppVersion(): String = BuildConfig.VERSION_NAME

    @JavascriptInterface
    fun openNativeSettings() {
        onOpenSettings()
    }

    @JavascriptInterface
    fun savePref(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    @JavascriptInterface
    fun loadPref(key: String): String {
        return prefs.getString(key, "") ?: ""
    }

    @JavascriptInterface
    fun startHotspotServer(): String = hotspotServer.start()

    @JavascriptInterface
    fun stopHotspotServer() {
        hotspotServer.stop()
    }

    @JavascriptInterface
    fun getLocalIpAddress(): String = hotspotServer.getLocalIpAddress()

    @JavascriptInterface
    fun getHotspotClientCount(): Int = hotspotServer.getClientCount()

    @JavascriptInterface
    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Battlezone", text))
    }

    @JavascriptInterface
    fun saveToDownloads(fileName: String, base64Data: String, mimeType: String): Boolean {
        return try {
            val cleanBase64 = base64Data.substringAfter("base64,", base64Data)
            val bytes = Base64.decode(cleanBase64, Base64.DEFAULT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                File(dir, fileName).writeBytes(bytes)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    @JavascriptInterface
    fun shareFile(fileName: String, base64Data: String, mimeType: String) {
        try {
            val cleanBase64 = base64Data.substringAfter("base64,", base64Data)
            val bytes = Base64.decode(cleanBase64, Base64.DEFAULT)
            val file = File(context.cacheDir, fileName)
            file.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, fileName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }
}
