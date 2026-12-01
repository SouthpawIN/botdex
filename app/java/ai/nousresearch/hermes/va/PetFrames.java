package ai.nousresearch.hermes.va;

import android.content.Context;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Decodes the pet's sprite rows out of assets/pet/*.png (192x208, 6 frames a row). */
final class PetFrames {
    static final int FRAME_W = 192;
    static final int FRAME_H = 208;
    static final int COUNT = 6;
    static final String[] STATES = {"idle", "waving", "jumping", "waiting", "failed", "running"};

    private static final Map<String, android.graphics.Bitmap[]> CACHE = new HashMap<>();

    static synchronized android.graphics.Bitmap[] row(Context c, String state) {
        android.graphics.Bitmap[] hit = CACHE.get(state);
        if (hit != null) return hit;
        android.graphics.Bitmap[] frames = new android.graphics.Bitmap[COUNT];
        for (int i = 0; i < COUNT; i++) {
            String path = "pet/" + state + "_" + i + ".png";
            try (InputStream in = c.getAssets().open(path)) {
                frames[i] = android.graphics.BitmapFactory.decodeStream(in);
            } catch (Exception e) {
                frames[i] = frames[0];   // reuse the first frame rather than draw nothing
            }
        }
        CACHE.put(state, frames);
        return frames;
    }
}
