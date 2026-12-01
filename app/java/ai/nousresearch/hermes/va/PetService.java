package ai.nousresearch.hermes.va;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;

/**
 * The pet itself: a floating sprite that lives over every app. Press and hold it to talk
 * (push to talk), let go to send; the answer is spoken back and shown in a bubble.
 * Everything heavy — whisper, the agent, piper — stays on the hub.
 */
public class PetService extends Service {
    public static final String ACTION_SHOW = "ai.nousresearch.hermes.va.SHOW_PET";
    public static final String ACTION_HIDE = "ai.nousresearch.hermes.va.HIDE_PET";
    public static final String EXTRA_LISTEN = "listen";
    private static final int NOTIF_ID = 4711;
    private static final String CHAN = "va_pet";
    private static final int RATE = 16000;
    private static final int HOLD_MS = 180;        // hold this long and the mic opens
    private static final int DRAG_SLOP = 18;       // px of travel that means "move me", not "talk"
    private static final int MAX_RECORD_MS = 45000;

    private WindowManager wm;
    private View root;
    private ImageView pet;
    private TextView bubble;
    private WindowManager.LayoutParams lp;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private String state = "idle";
    private int frame;
    private boolean ticking;

    private AudioRecord rec;
    private boolean recording;
    private ByteArrayOutputStream pcm;
    private Thread reader;
    private MediaPlayer player;
    private String lastHeard = "";
    private volatile boolean busy;          // a turn is in flight
    private int bubbleSeq;                  // lets an old timer stop hiding a newer bubble

    private int mode = 0;               // 0 idle, 1 pending-hold, 2 listening, 3 dragging
    private float downRawX, downRawY, startX, startY;
    private int startLpX, startLpY;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Bitmap[] row = PetFrames.row(PetService.this, state);
            pet.setImageBitmap(row[frame % PetFrames.COUNT]);
            frame++;
            ticking = true;
            ui.postDelayed(this, "waiting".equals(state) ? 220 : 130);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        startForeground(NOTIF_ID, notification());
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        buildOverlay();
        ui.post(tick);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_HIDE.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && intent.getBooleanExtra(EXTRA_LISTEN, false)) {
            ui.postDelayed(this::startListening, 350);
        }
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        ticking = false;
        ui.removeCallbacksAndMessages(null);
        stopRecording(false);
        stopPlayback();
        try { if (root != null) wm.removeView(root); } catch (Exception ignored) { }
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Exception ignored) { }
        super.onDestroy();
    }

    // ---------------------------------------------------------------- overlay

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private void buildOverlay() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        bubble = new TextView(this);
        bubble.setTextColor(Color.parseColor("#EDE7E2"));
        bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        bubble.setMaxWidth(dp(250));
        bubble.setMaxLines(8);
        bubble.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#F015181C"));
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), Color.parseColor("#33D4634D"));
        bubble.setBackground(bg);
        bubble.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = dp(6);
        col.addView(bubble, blp);

        pet = new ImageView(this);
        Bitmap first = PetFrames.row(this, "idle")[0];
        pet.setImageBitmap(first);
        pet.setAdjustViewBounds(true);
        int w = dp(112);
        int h = (int) (w * (float) PetFrames.FRAME_H / PetFrames.FRAME_W);
        col.addView(pet, new LinearLayout.LayoutParams(w, h));
        pet.setAlpha(0.94f);

        root = col;
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        int sx = Prefs.petX(this), sy = Prefs.petY(this);
        lp.x = sx < 0 ? dp(16) : sx;
        lp.y = sy < 0 ? dp(220) : sy;

        pet.setOnTouchListener(this::onPetTouch);
        try {
            wm.addView(root, lp);
        } catch (Exception e) {
            say("I need the floating pet permission — open Hermes VA");
        }
    }

    private boolean onPetTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = e.getRawX(); downRawY = e.getRawY();
                startX = e.getRawX(); startY = e.getRawY();
                startLpX = lp.x; startLpY = lp.y;
                mode = 1;
                ui.postDelayed(holdRunnable, HOLD_MS);
                return true;

            case MotionEvent.ACTION_MOVE:
                float dx = e.getRawX() - downRawX, dy = e.getRawY() - downRawY;
                if (mode == 1 && Math.hypot(dx, dy) > DRAG_SLOP) {
                    ui.removeCallbacks(holdRunnable);
                    mode = 3;
                }
                if (mode == 3) {
                    lp.x = (int) (startLpX + dx);
                    lp.y = (int) (startLpY + dy);
                    try { wm.updateViewLayout(root, lp); } catch (Exception ignored) { }
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                ui.removeCallbacks(holdRunnable);
                if (mode == 2) {
                    stopRecording(true);
                } else if (mode == 3) {
                    Prefs.setPetPos(this, lp.x, lp.y);
                    snapInside();
                } else if (Math.hypot(e.getRawX() - startX, e.getRawY() - startY) <= DRAG_SLOP) {
                    tap();
                }
                mode = 0;
                return true;
        }
        return false;
    }

    private final Runnable holdRunnable = new Runnable() {
        @Override public void run() {
            if (mode == 1) {
                if (busy) { say("still thinking — one sec"); return; }
                mode = 2;
                startListening();
            }
        }
    };

    private void snapInside() {
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        int maxX = m.widthPixels - root.getWidth() - dp(4);
        int maxY = m.heightPixels - root.getHeight() - dp(4);
        boolean moved = false;
        if (lp.x < 0) { lp.x = 0; moved = true; }
        if (lp.y < 0) { lp.y = 0; moved = true; }
        if (maxX > 0 && lp.x > maxX) { lp.x = maxX; moved = true; }
        if (maxY > 0 && lp.y > maxY) { lp.y = maxY; moved = true; }
        if (moved) {
            try { wm.updateViewLayout(root, lp); } catch (Exception ignored) { }
            Prefs.setPetPos(this, lp.x, lp.y);
        }
    }

    /** A short tap: reopen the last exchange, or say hello if there is nothing to reopen. */
    private void tap() {
        if (bubble.getVisibility() == View.VISIBLE) {
            bubble.setVisibility(View.GONE);
            return;
        }
        say(lastHeard.isEmpty() ? "hold me to talk" : lastHeard);
        ui.postDelayed(() -> bubble.setVisibility(View.GONE), 6000);
    }

    // ---------------------------------------------------------------- talking

    private void startListening() {
        if (recording) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            say("mic permission is off — open Hermes VA and allow the microphone");
            setState("failed");
            ui.postDelayed(() -> setState("idle"), 1600);
            return;
        }
        try {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE / 2));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("recorder busy");
            pcm = new ByteArrayOutputStream(RATE * 2 * 8);
            recording = true;
            rec.startRecording();
            final AudioRecord r = rec;
            reader = new Thread(() -> {
                byte[] buf = new byte[RATE / 4];
                long started = System.currentTimeMillis();
                while (recording) {
                    int n = r.read(buf, 0, buf.length);
                    if (n > 0) pcm.write(buf, 0, n);
                    if (System.currentTimeMillis() - started > MAX_RECORD_MS) break;
                }
            }, "va-rec");
            reader.start();
            setState("waving");
            say("listening…");
        } catch (Exception e) {
            recording = false;
            say("could not open the mic: " + e.getMessage());
            setState("failed");
            ui.postDelayed(() -> setState("idle"), 1600);
        }
    }

    private void stopRecording(boolean send) {
        if (!recording) return;
        recording = false;
        try { rec.stop(); } catch (Exception ignored) { }
        try { rec.release(); } catch (Exception ignored) { }
        rec = null;
        try { if (reader != null) reader.join(700); } catch (InterruptedException ignored) { }
        byte[] raw = pcm == null ? new byte[0] : pcm.toByteArray();
        pcm = null;
        if (!send) { setState("idle"); return; }
        if (raw.length < RATE / 2) {
            say("nothing heard");
            setState("idle");
            ui.postDelayed(() -> bubble.setVisibility(View.GONE), 1800);
            return;
        }
        sendTurn(Wav.build(raw, RATE));
    }

    /** Show a bubble for a while, without letting an older timer hide a newer bubble. */
    private void sayFor(final String text, final int ms) {
        say(text);
        final int seq = ++bubbleSeq;
        ui.postDelayed(() -> { if (seq == bubbleSeq) bubble.setVisibility(View.GONE); }, ms);
    }

    private void sendTurn(byte[] wav) {
        busy = true;
        final int seq = ++bubbleSeq;
        setState("waiting");
        say("thinking…");
        ui.postDelayed(() -> {
            if (busy && seq == bubbleSeq) {
                busy = false;
                say("no answer yet — the hub is slow or asleep");
                setState("failed");
                ui.postDelayed(() -> setState("idle"), 2000);
            }
        }, 45000);
        if (Prefs.baseUrl(this).isEmpty()) {
            busy = false;
            say("set your hub address in the app first");
            setState("failed");
            ui.postDelayed(() -> setState("idle"), 2200);
            return;
        }
        new Thread(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("audio_b64", Base64.encodeToString(wav, Base64.NO_WRAP));
                body.put("mime", "audio/wav");
                JSONObject res = Hub.postJson(Prefs.turnUrl(this), body, 180000);
                String heard = res.optString("transcript", "").trim();
                String reply = res.optString("reply", "").trim();
                String audio = res.optString("audio_b64", "");
                ui.post(() -> {
                    busy = false;
                    lastHeard = heard.isEmpty() ? reply : "“" + heard + "”\n" + reply;
                    sayFor(heard.isEmpty() ? reply : "“" + heard + "”\n\n" + reply, 14000);
                    setState("jumping");
                    ui.postDelayed(() -> setState("idle"), 1400);
                });
                if (!audio.isEmpty()) play(Base64.decode(audio, Base64.DEFAULT));
            } catch (Exception e) {
                ui.post(() -> {
                    busy = false;
                    say("can't reach the hub — " + Prefs.baseUrl(this));
                    setState("failed");
                    ui.postDelayed(() -> setState("idle"), 2000);
                });
            }
        }, "va-turn").start();
    }

    private void play(byte[] wav) {
        try {
            File f = new File(getCacheDir(), "reply.wav");
            try (FileOutputStream out = new FileOutputStream(f)) { out.write(wav); }
            ui.post(() -> {
                stopPlayback();
                try {
                    player = new MediaPlayer();
                    player.setDataSource(f.getAbsolutePath());
                    player.prepare();
                    player.start();
                    ui.post(() -> setState("running"));
                } catch (Exception ignored) { }
            });
        } catch (Exception ignored) { }
    }

    private void stopPlayback() {
        try { if (player != null) { player.stop(); player.release(); } } catch (Exception ignored) { }
        player = null;
    }

    // ---------------------------------------------------------------- bits

    private void say(String text) {
        bubble.setText(text);
        bubble.setVisibility(View.VISIBLE);
    }

    private void setState(String s) {
        state = s;
        frame = 0;
        if (!ticking) ui.post(tick);
    }

    private Notification notification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(CHAN) == null) {
            nm.createNotificationChannel(new NotificationChannel(CHAN, "Hermes pet",
                    NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHAN)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Hermes is floating")
                .setContentText("hold the pet to talk")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }
}
