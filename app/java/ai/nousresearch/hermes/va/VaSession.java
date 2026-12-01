package ai.nousresearch.hermes.va;

import android.content.Context;
import android.content.Intent;
import android.service.voice.VoiceInteractionSession;

/** Summoning the assistant brings the pet up and opens the mic, so the gesture behaves like
 *  Gemini: swipe up from a corner, start talking. */
public class VaSession extends VoiceInteractionSession {
    VaSession(Context context) { super(context); }

    @Override public void onCreate() {
        super.onCreate();
        Intent i = new Intent(getContext(), PetService.class);
        i.setAction(PetService.ACTION_SHOW);
        i.putExtra(PetService.EXTRA_LISTEN, true);
        try {
            getContext().startForegroundService(i);
        } catch (Exception e) {
            i = new Intent(getContext(), AssistActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        }
        finish();
    }
}
