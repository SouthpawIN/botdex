package ai.nousresearch.hermes.va;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;

/** The whole voice conversation. Summoned by the system assistant gesture (or the launcher icon),
 *  it listens until you stop talking, sends the audio to va-hub on omarchy, shows the transcript and
 *  the reply, speaks the reply, then listens again. */
public class AssistActivity extends Activity {
    static final String EXTRA_FROM_ASSIST = "from_assist";
    private static final int RATE = 16000;
    private static final int REQ_MIC = 41;
    private static final int SILENCE_MS = 950;
    private static final int NO_SPEECH_MS = 6000;
    private static final int MAX_MS = 15000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView status, heard, reply;
    private ScrollView scroll;
    private View dot;
    private volatile boolean running = true;
    private volatile boolean listening = false;
    private MediaPlayer player;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildUi());
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setStatus("waiting for microphone permission");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        } else {
            startTurn();
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == REQ_MIC && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) startTurn();
        else setStatus("microphone permission is required");
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#15181C"));
        root.setPadding(dp(22), dp(34), dp(22), dp(22));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("Hermes VA");
        title.setTextColor(Color.parseColor("#E4E2DC"));
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setOnLongClickListener(v -> { typeInstead(); return true; });
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button close = new Button(this);
        close.setText("✕");
        close.setTextColor(Color.parseColor("#E4E2DC"));
        close.setBackgroundColor(Color.TRANSPARENT);
        close.setOnClickListener(v -> finish());
        head.addView(close);
        root.addView(head);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(18), 0, dp(10));

        dot = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(Color.parseColor("#D4634D"));
        dot.setBackground(g);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(12), dp(12));
        dl.setMarginEnd(dp(10));
        row.addView(dot, dl);

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#D4634D"));
        status.setTextSize(13);
        status.setText("starting");
        row.addView(status);
        root.addView(row);

        heard = new TextView(this);
        heard.setTextColor(Color.parseColor("#8C8A84"));
        heard.setTextSize(14);
        heard.setPadding(0, dp(6), 0, dp(14));
        root.addView(heard);

        scroll = new ScrollView(this);
        reply = new TextView(this);
        reply.setTextColor(Color.parseColor("#E4E2DC"));
        reply.setTextSize(18);
        reply.setLineSpacing(dp(4), 1f);
        scroll.addView(reply);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        Button again = new Button(this);
        again.setText("Talk again");
        again.setAllCaps(false);
        again.setTextColor(Color.parseColor("#15181C"));
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(dp(26));
        pill.setColor(Color.parseColor("#D4634D"));
        again.setBackground(pill);
        again.setOnClickListener(v -> { if (!listening) startTurn(); });
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        al.topMargin = dp(14);
        root.addView(again, al);
        return root;
    }

    private void setStatus(final String s) {
        ui.post(() -> { if (status != null) status.setText(s); });
    }

    private void pulse(final boolean on) {
        ui.post(() -> { if (dot != null) dot.setAlpha(on ? 1f : 0.25f); });
    }

    private void startTurn() {
        listening = true;
        setStatus("listening");
        pulse(true);
        new Thread(this::recordAndAsk, "va-turn").start();
    }

    private void recordAndAsk() {
        byte[] pcm = record();
        listening = false;
        pulse(false);
        if (!running) return;
        if (pcm == null || pcm.length < RATE / 2) {
            setStatus("nothing heard — tap to talk again");
            return;
        }
        try {
            JSONObject body = new JSONObject();
            body.put("audio_b64", Base64.encodeToString(Wav.build(pcm, RATE), Base64.NO_WRAP));
            body.put("mime", "audio/wav");
            sendToHub(body);
        } catch (Exception e) {
            setStatus("hub unreachable");
        }
    }

    /** Long-press the title to type a turn instead of speaking it (testing, noisy rooms, privacy). */
    private void typeInstead() {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setHint("ask the hub");
        new android.app.AlertDialog.Builder(this)
                .setTitle("Type a turn")
                .setView(in)
                .setPositiveButton("Send", (d, w) -> {
                    String t = in.getText().toString().trim();
                    if (t.isEmpty()) return;
                    reply.setText("");
                    heard.setText("you said: " + t);
                    try {
                        JSONObject body = new JSONObject();
                        body.put("text", t);
                        sendToHub(body);
                    } catch (Exception e) {
                        setStatus("hub unreachable");
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void sendToHub(JSONObject body) {
        setStatus("thinking");
        try {
            JSONObject res = Hub.postJson(Prefs.turnUrl(this), body, 180000);
            final String t = res.optString("transcript", "");
            final String r = res.optString("reply", "");
            final String audio = res.optString("audio_b64", "");
            if (res.optBoolean("silence", false) || t.isEmpty()) {
                setStatus("nothing heard — tap to talk again");
                return;
            }
            ui.post(() -> {
                heard.setText("you said: " + t);
                reply.setText(r);
                scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
            });
            if (audio.isEmpty()) { setStatus("tap to talk again"); return; }
            setStatus("speaking");
            playThenListen(audio);
        } catch (Exception e) {
            setStatus("hub unreachable");
            ui.post(() -> reply.setText("Could not reach va-hub at " + Prefs.turnUrl(this)
                    + "\\n\\n" + e.getMessage()));
        }
    }

    private byte[] record() {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) return null;
        AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4);
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) return null;
        byte[] buf = new byte[Math.max(min, 3200)];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long t0 = System.currentTimeMillis();
        long lastVoice = 0;
        boolean speech = false;
        try {
            rec.startRecording();
            while (running) {
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) break;
                out.write(buf, 0, n);
                long sum = 0;
                for (int i = 0; i + 1 < n; i += 2) {
                    int s = (short) ((buf[i] & 0xff) | (buf[i + 1] << 8));
                    sum += (long) s * s;
                }
                double rms = Math.sqrt(sum / (double) Math.max(1, n / 2));
                long now = System.currentTimeMillis();
                if (rms > 520) { speech = true; lastVoice = now; }
                if (speech && now - lastVoice > SILENCE_MS) break;
                if (!speech && now - t0 > NO_SPEECH_MS) break;
                if (now - t0 > MAX_MS) break;
            }
        } catch (Exception e) {
            return null;
        } finally {
            try { rec.stop(); } catch (Exception ignored) { }
            rec.release();
        }
        if (!speech) return null;
        return out.toByteArray();
    }

    private void playThenListen(String b64) {
        try {
            byte[] wav = Base64.decode(b64, Base64.DEFAULT);
            File f = new File(getCacheDir(), "reply.wav");
            try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(wav); }
            if (player != null) { player.release(); player = null; }
            player = new MediaPlayer();
            player.setDataSource(f.getAbsolutePath());
            player.setOnCompletionListener(mp -> { if (running) startTurn(); });
            player.prepare();
            player.start();
        } catch (Exception e) {
            setStatus("tap to talk again");
        }
    }

    @Override protected void onPause() {
        super.onPause();
        if (player != null && player.isPlaying()) { player.stop(); player.release(); player = null; }
    }

    @Override protected void onDestroy() {
        running = false;
        if (player != null) { try { player.release(); } catch (Exception ignored) { } player = null; }
        super.onDestroy();
    }
}
