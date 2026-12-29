package `in`.neotech.multiagent

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.core.content.FileProvider
import com.facebook.react.modules.core.DeviceEventManagerModule
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.util.Base64
import com.facebook.react.bridge.*
import com.facebook.react.ReactPackage
import com.facebook.react.uimanager.ViewManager
import java.util.Locale

class NativeModule(ctx: ReactApplicationContext) : ReactContextBaseJavaModule(ctx), ActivityEventListener {
  private var pickPromise: Promise? = null
  private var speechPromise: Promise? = null
  private var tts: TextToSpeech? = null
  init { ctx.addActivityEventListener(this) }
  override fun getName() = "MultiAgentNative"
  override fun getConstants(): MutableMap<String, Any> {
    val res = reactApplicationContext.resources
    // Actual navigation/gesture inset, not navigation_bar_height dimen
    // (48dp even for gesture bar -> huge gap under composer).
    var px = 0
    try {
      val act = currentActivity
      val insets = act?.window?.decorView?.rootWindowInsets
      if (insets != null) {
        px = if (Build.VERSION.SDK_INT >= 30)
          insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
        else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
      }
    } catch (e: Exception) { px = 0 }
    val dp = if (px > 0) (px / res.displayMetrics.density).toDouble() else 16.0
    return mutableMapOf("navInset" to dp)
  }

  @ReactMethod fun speak(text: String) {
    val act = currentActivity ?: return
    if (tts == null) tts = TextToSpeech(act) { st ->
      if (st == TextToSpeech.SUCCESS) { tts?.language = Locale.US
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ma") } }
    else tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ma")
  }
  @ReactMethod fun stopSpeak() { tts?.stop() }

  @ReactMethod fun speech(promise: Promise) {
    val act = currentActivity ?: run { promise.reject("no_activity", "No activity"); return }
    speechPromise = promise
    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
      putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
      putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
      putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Main Agent")
    }
    try { act.startActivityForResult(i, 4102) }
    catch (e: Exception) { promise.reject("no_speech", e.message) }
  }

  @ReactMethod fun pickFile(promise: Promise) {
    val act = currentActivity ?: run { promise.reject("no_activity", "No activity"); return }
    pickPromise = promise
    val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
      addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
    }
    try { act.startActivityForResult(i, 4101) }
    catch (e: Exception) { promise.reject("no_picker", e.message) }
  }

  override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) {
    if (requestCode == 4102) {
      val p = speechPromise; speechPromise = null
      if (resultCode == Activity.RESULT_OK) {
        val txt = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: ""
        p?.resolve(txt)
      } else p?.reject("cancelled", "Speech cancelled")
      return
    }
    if (requestCode != 4101) return
    val p = pickPromise; pickPromise = null
    val uri: Uri? = data?.data
    if (resultCode != Activity.RESULT_OK || uri == null) { p?.reject("cancelled", "Picker cancelled"); return }
    Thread {
      try {
        val cr = activity.contentResolver
        val mime = cr.getType(uri) ?: "application/octet-stream"
        var name = "attachment"
        cr.query(uri, null, null, null, null)?.use { c ->
          val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
        }
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
        val capped = if (bytes.size > 2_000_000) bytes.copyOf(2_000_000) else bytes
        val isText = mime.startsWith("text/") || mime.contains("json") ||
          name.endsWith(".md") || name.endsWith(".txt") || name.endsWith(".csv")
        val map = Arguments.createMap().apply {
          putString("name", name); putString("mime", mime); putInt("size", bytes.size)
          putString("text", if (isText) String(capped, Charsets.UTF_8).take(200000) else "")
          putString("base64", if (!isText && mime.startsWith("image/"))
            Base64.encodeToString(capped, Base64.NO_WRAP) else "")
        }
        p?.resolve(map)
      } catch (e: Exception) { p?.reject("read_failed", e.message) }
    }.start()
  }
  private fun emitProgress(pct: Int) {
    try { reactApplicationContext.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
      .emit("MultiAgentUpdateProgress", pct) } catch (e: Exception) {}
  }
  private fun updateFile() = File(reactApplicationContext.cacheDir, "update.apk")

  @ReactMethod fun downloadUpdate(url: String, promise: Promise) {
    Thread {
      try {
        var u = url; var conn: HttpURLConnection? = null; var hops = 0
        while (true) {
          conn = (URL(u).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false; connectTimeout = 30000; readTimeout = 60000
            setRequestProperty("User-Agent", "MultiAgent-OTA")
          }
          val code = conn.responseCode
          if (code in 300..399) {
            val loc = conn.getHeaderField("Location") ?: throw Exception("Redirect without location")
            conn.disconnect(); u = URL(URL(u), loc).toString()
            if (++hops > 6) throw Exception("Too many redirects")
          } else if (code == 200) break
          else throw Exception("Download HTTP " + code)
        }
        val total = conn!!.contentLengthLong
        val tmp = File(reactApplicationContext.cacheDir, "update.apk.part")
        var done = 0L; var lastPct = -1
        conn.inputStream.use { input -> FileOutputStream(tmp).use { out ->
          val buf = ByteArray(65536)
          while (true) { val n = input.read(buf); if (n < 0) break
            out.write(buf, 0, n); done += n
            if (total > 0) { val pct = (done * 100 / total).toInt()
              if (pct != lastPct) { lastPct = pct; emitProgress(pct) } } }
        } }
        conn.disconnect()
        if (done < 1_000_000) { tmp.delete(); throw Exception("Download too small (" + done + " bytes)") }
        tmp.inputStream().use { val m = ByteArray(2); it.read(m)
          if (m[0] != 'P'.code.toByte() || m[1] != 'K'.code.toByte()) { tmp.delete(); throw Exception("Not an APK file") } }
        val dest = updateFile(); if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) { tmp.copyTo(dest, true); tmp.delete() }
        emitProgress(100); promise.resolve(done.toDouble())
      } catch (e: Exception) { promise.reject("download_failed", e.message ?: "Download failed") }
    }.start()
  }

  @ReactMethod fun installUpdate(promise: Promise) {
    val act = currentActivity ?: run { promise.reject("no_activity", "No activity"); return }
    val f = updateFile()
    if (!f.exists()) { promise.reject("no_file", "Update file missing, tap to download again"); return }
    if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
      try { act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:" + act.packageName))) } catch (e: Exception) {}
      promise.reject("need_permission", "Allow install permission, then tap again"); return
    }
    try {
      val uri = FileProvider.getUriForFile(act, act.packageName + ".fileprovider", f)
      val i = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      act.startActivity(i); promise.resolve(true)
    } catch (e: Exception) { promise.reject("install_failed", e.message ?: "Install failed") }
  }
  override fun onNewIntent(intent: Intent) {}
}

class NativePackage : ReactPackage {
  override fun createNativeModules(ctx: ReactApplicationContext): List<NativeModule> =
    listOf(NativeModule(ctx))
  override fun createViewManagers(ctx: ReactApplicationContext): List<ViewManager<*,*>> = emptyList()
}
