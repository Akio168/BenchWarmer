package com.benchwarmer.ui;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.speech.tts.TextToSpeech;
import android.util.Log;

import java.util.Locale;

/**
 * The sounds of the shot screen: sentences with the phone's built-in voice (TextToSpeech) and beeps for the start countdown.
 * Both use the media volume. Call {@link #close()} when the screen goes away.
 */
public class SpeechCaller {

    private static final String TAG = "Speech";

    private TextToSpeech tts;
    private boolean ready;                      // the voice engine starts in the background: nothing is said until it is up
    private ToneGenerator tones;
    private boolean closed;                     // the screen went away: a late answer from the voice engine is ignored

    /** @param onNoVoice called (later, on the main thread) if the phone turns out to have no usable English voice */
    public SpeechCaller(Context context, Runnable onNoVoice) {
        tts = new TextToSpeech(context.getApplicationContext(), status -> {
            // Android may rebuild the screen (e.g. when it turns to landscape). The old instance is closed by then, and
            // its late answer must not raise a "no voice" warning.
            if (closed) return;
            if (status != TextToSpeech.SUCCESS || tts == null) {
                Log.w(TAG, "No speech engine on this phone (status " + status + ")");
                onNoVoice.run();
                return;
            }
            int result = tts.setLanguage(Locale.US);
            ready = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED;
            Log.i(TAG, "English voice: " + (ready ? "ready" : "missing") + " (setLanguage " + result + ")");
            if (!ready) onNoVoice.run();
        });
        try {
            tones = new ToneGenerator(AudioManager.STREAM_MUSIC, 90);
        } catch (RuntimeException e) {          // thrown when the phone's audio is busy
            Log.w(TAG, "No beeps", e);
        }
    }

    public boolean canSpeak() {
        return ready;
    }

    /** Says the sentence now, cutting off an older one (the newest score is the one that counts). */
    public void say(String sentence) {
        if (ready) tts.speak(sentence, TextToSpeech.QUEUE_FLUSH, null, "call");
    }

    /** A short beep for a countdown second, a long one for "go". */
    public void beep(boolean go) {
        // The DTMF (phone keypad) tones play for as long as asked; the ready-made "beep" tones are a few milliseconds long.
        if (tones != null) tones.startTone(go ? ToneGenerator.TONE_DTMF_D : ToneGenerator.TONE_DTMF_1, go ? 700 : 150);
    }

    public void close() {
        closed = true;
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        ready = false;
        if (tones != null) {
            tones.release();
            tones = null;
        }
    }
}
