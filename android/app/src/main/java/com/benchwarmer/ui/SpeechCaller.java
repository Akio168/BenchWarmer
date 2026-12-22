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

    public SpeechCaller(Context context) {
        tts = new TextToSpeech(context.getApplicationContext(), status -> {
            if (status != TextToSpeech.SUCCESS || tts == null) {
                Log.w(TAG, "No speech engine on this phone");
                return;
            }
            int result = tts.setLanguage(Locale.US);
            ready = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED;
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
        if (tones != null) tones.startTone(ToneGenerator.TONE_PROP_BEEP, go ? 600 : 120);
    }

    public void close() {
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
