package in.neotech.multiagent;

import android.Manifest;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import org.json.JSONException;

import java.util.ArrayList;
import java.util.Locale;

@CapacitorPlugin(name = "Voice", permissions = {
        @Permission(strings = {Manifest.permission.RECORD_AUDIO}, alias = "microphone")
})
public class VoicePlugin extends Plugin {
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private PluginCall pendingStart;

    @Override
    public void load() {
        tts = new TextToSpeech(getContext(), status -> {
            ttsReady = status == TextToSpeech.SUCCESS;
            if (ttsReady) {
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {}
                    @Override public void onDone(String id) { notifyTtsEnd(id); }
                    @Override public void onError(String id) { notifyTtsEnd(id); }
                });
            }
        });
    }

    private void notifyTtsEnd(String id) {
        JSObject d = new JSObject();
        d.put("id", id);
        notifyListeners("ttsEnd", d);
    }

    @PluginMethod
    public void start(PluginCall call) {
        if (getPermissionState("microphone") != PermissionState.GRANTED) {
            pendingStart = call;
            requestPermissionForAlias("microphone", call, "micPermsCallback");
            return;
        }
        startListening(call);
    }

    @PermissionCallback
    private void micPermsCallback(PluginCall call) {
        if (getPermissionState("microphone") == PermissionState.GRANTED) {
            startListening(call);
        } else {
            call.reject("Microphone permission denied");
        }
    }

    private void startListening(PluginCall call) {
        String lang = call.getString("lang", "hi-IN");
        int maxAlt = call.getInt("maxAlternatives", 3);
        getActivity().runOnUiThread(() -> {
            try {
                if (recognizer != null) { recognizer.destroy(); recognizer = null; }
                if (!SpeechRecognizer.isRecognitionAvailable(getContext())) {
                    call.reject("Speech recognition not available on this device");
                    return;
                }
                recognizer = SpeechRecognizer.createSpeechRecognizer(getContext());
                recognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle p) {}
                    @Override public void onBeginningOfSpeech() {}
                    @Override public void onRmsChanged(float v) {}
                    @Override public void onBufferReceived(byte[] b) {}
                    @Override public void onEndOfSpeech() {}
                    @Override public void onError(int error) {
                        JSObject d = new JSObject();
                        d.put("error", errorName(error));
                        notifyListeners("error", d);
                    }
                    @Override public void onResults(Bundle results) { emit(results, true); notifyListeners("end", new JSObject()); }
                    @Override public void onPartialResults(Bundle partial) { emit(partial, false); }
                    @Override public void onEvent(int t, Bundle p) {}
                });
                Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
                intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, Math.max(1, maxAlt));
                intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getContext().getPackageName());
                recognizer.startListening(intent);
                call.resolve();
            } catch (Exception e) {
                call.reject("Could not start listening: " + e.getMessage());
            }
        });
    }

    private void emit(Bundle results, boolean isFinal) {
        ArrayList<String> texts = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (texts == null || texts.isEmpty()) return;
        float[] conf = results.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES);
        JSArray alts = new JSArray();
        for (int i = 0; i < texts.size(); i++) {
            JSObject a = new JSObject();
            a.put("transcript", texts.get(i));
            a.put("confidence", conf != null && i < conf.length ? conf[i] : 0);
            try { alts.put(a); } catch (Exception ignored) {}
        }
        JSObject d = new JSObject();
        d.put("transcript", texts.get(0));
        d.put("confidence", conf != null && conf.length > 0 ? conf[0] : 0);
        d.put("isFinal", isFinal);
        d.put("alternatives", alts);
        notifyListeners("result", d);
    }

    private String errorName(int e) {
        switch (e) {
            case SpeechRecognizer.ERROR_NO_MATCH: return "no-speech";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "no-speech";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "not-allowed";
            case SpeechRecognizer.ERROR_AUDIO: return "audio-capture";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return "network";
            default: return "aborted";
        }
    }

    @PluginMethod
    public void stop(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            try { if (recognizer != null) recognizer.stopListening(); } catch (Exception ignored) {}
            call.resolve();
        });
    }

    @PluginMethod
    public void speak(PluginCall call) {
        String id = call.getString("id", "u1");
        String text = call.getString("text", "");
        String lang = call.getString("lang", "en-IN");
        float rate = call.getFloat("rate", 1f);
        if (!ttsReady || tts == null) { call.reject("Text to speech not ready"); return; }
        Locale locale = Locale.forLanguageTag(lang);
        int r = tts.setLanguage(locale);
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(new Locale("en", "IN"));
        }
        tts.setSpeechRate(rate > 0 ? rate : 1f);
        Bundle params = new Bundle();
        tts.speak(text, TextToSpeech.QUEUE_ADD, params, id);
        call.resolve();
    }

    @PluginMethod
    public void cancelSpeak(PluginCall call) {
        if (tts != null) tts.stop();
        call.resolve();
    }
}
