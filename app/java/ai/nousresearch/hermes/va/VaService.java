package ai.nousresearch.hermes.va;

import android.os.Bundle;
import android.service.voice.VoiceInteractionService;

/** Registered as the system's digital assistant. Android needs this class to exist and answer
 *  onReady() before it will let the app hold the ASSISTANT role. */
public class VaService extends VoiceInteractionService {
    @Override public void onReady() {
        super.onReady();
    }
}
