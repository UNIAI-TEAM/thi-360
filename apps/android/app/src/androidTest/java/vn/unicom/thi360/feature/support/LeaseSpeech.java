package vn.unicom.thi360.feature.support;

import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.util.Log;

/** Test-APK sink for the actual TalkBack engine. Never log arbitrary device text. */
public final class LeaseSpeech extends TextToSpeechService {
    @Override protected String[] onGetLanguage() { return new String[]{"eng", "USA", ""}; }
    @Override protected int onIsLanguageAvailable(String lang, String country, String variant) {
        return TextToSpeech.LANG_COUNTRY_AVAILABLE;
    }
    @Override protected int onLoadLanguage(String lang, String country, String variant) {
        return onIsLanguageAvailable(lang, country, variant);
    }
    @Override protected void onStop() {}

    @Override protected void onSynthesizeText(SynthesisRequest req, SynthesisCallback callback) {
        String[] callers = getPackageManager().getPackagesForUid(req.getCallerUid());
        if (callers != null) for (String pkg : callers) {
            if (!"com.google.android.marvin.talkback".equals(pkg)) continue;
            String spoken = req.getCharSequenceText().toString();
            if (spoken.contains("Không thể hoàn tất") || spoken.contains("Could not finish"))
                Log.i("SupportSpeech", "TALKBACK_ERROR");
            else if (spoken.contains("Đã nhận tin bổ sung") || spoken.contains("Your message was received"))
                Log.i("SupportSpeech", "TALKBACK_NEW_MESSAGE");
            else Log.d("SupportSpeech", "TALKBACK_OTHER");
        }
        if (callback.start(16000, AudioFormat.ENCODING_PCM_16BIT, 1) == TextToSpeech.SUCCESS) {
            byte[] silence = new byte[320];
            callback.audioAvailable(silence, 0, silence.length);
            callback.done();
        }
    }
}
