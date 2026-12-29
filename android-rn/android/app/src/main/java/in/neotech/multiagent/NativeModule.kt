package `in`.neotech.multiagent

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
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
  override fun onNewIntent(intent: Intent) {}
}

class NativePackage : ReactPackage {
  override fun createNativeModules(ctx: ReactApplicationContext): List<NativeModule> =
    listOf(NativeModule(ctx))
  override fun createViewManagers(ctx: ReactApplicationContext): List<ViewManager<*,*>> = emptyList()
}
