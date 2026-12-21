package com.carmaps;

import android.content.Context;
import android.media.AudioAttributes;
import android.speech.tts.TextToSpeech;
import android.util.Log;

import java.util.Locale;

/** Spoken directions through whatever text-to-speech engine the car has. Silent if it has none. */
final class Speaker {

    private TextToSpeech tts;
    private boolean ready;
    private final android.media.AudioManager audio;
    private final Prefs prefs;
    private final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
    private android.media.AudioFocusRequest focus;
    private int serial;
    private String active;
    private final Runnable timeout=()->finish(active);

    private void finish(String id) {
        if(id==null || !id.equals(active))return;
        active=null;
        main.removeCallbacks(timeout);
        if(focus!=null) {
            try { audio.abandonAudioFocusRequest(focus); } catch(RuntimeException ignored) {}
            focus=null;
        }
    }
    private String pending;
    Speaker(Context c) {
        audio=c.getSystemService(android.media.AudioManager.class);
        prefs=new Prefs(c);
        try {
            tts = new TextToSpeech(c.getApplicationContext(), status -> {
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    Log.w("Speaker", "No text-to-speech engine");
                    return;
                }
                try {
                    tts.setLanguage(Locale.getDefault());
                    tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener(){
                        public void onStart(String id) {}
                        public void onDone(String id) { main.post(()->finish(id)); }
                        public void onError(String id) { onDone(id); }
                        public void onStop(String id,boolean interrupted) { onDone(id); }
                    });
                    tts.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build());
                } catch (RuntimeException ignored) {
                    // keep the engine's defaults
                }
                ready = true;
                if (pending != null) say(pending);
                pending = null;
            });
        } catch (RuntimeException e) {
            tts = null;
        }
    }

    void say(String text) {
        if (tts == null || text == null || text.isEmpty()) return;
        if (!ready) {
            pending = text;
            return;
        }
        try {
            finish(active);
            active="nav"+(++serial);
            if(audio!=null && !prefs.option("noDuck")) {
                try {
                    android.media.AudioFocusRequest request=new android.media.AudioFocusRequest.Builder(
                            android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                            .setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                            .build();
                    if(audio.requestAudioFocus(request)==android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED)focus=request;
                } catch(RuntimeException ignored) { /* Continue speaking if the car denies audio focus. */ }
            }
            main.postDelayed(timeout,20000);
            if(tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, active)==TextToSpeech.ERROR)finish(active);
        } catch (RuntimeException ignored) {
            finish(active);
            // the engine went away
        }
    }

    void release() {
        finish(active);
        pending=null;
        ready=false;
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (RuntimeException ignored) {
                // nothing to do
            }
            tts = null;
        }
    }
}
