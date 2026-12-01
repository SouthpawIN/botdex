package ai.nousresearch.hermes.va;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Setup + the pet's on/off switch. The pet is the interface; everything hard lives on the hub. */
public class MainActivity extends Activity {
    private EditText url;
    private TextView status;

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#15181C"));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(44), dp(24), dp(32));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Hermes VA");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.parseColor("#E4E2DC"));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("the pet · backed by your own hub");
        sub.setTextSize(13);
        sub.setTextColor(Color.parseColor("#D4634D"));
        sub.setPadding(0, dp(4), 0, dp(22));
        root.addView(sub);

        root.addView(section("The pet"));
        TextView lead = new TextView(this);
        lead.setText("Hold the pet to talk — it opens the mic while you hold and sends the moment you let go. "
                + "Tap it to bring the last answer back. Drag it anywhere.");
        lead.setTextSize(13);
        lead.setTextColor(Color.parseColor("#8C8A84"));
        lead.setPadding(0, 0, 0, dp(12));
        root.addView(lead);

        Button show = pill("Bring the pet out", "#D4634D", "#15181C");
        show.setOnClickListener(v -> bringPet());
        root.addView(show, block(dp(8)));

        Button hide = pill("Put the pet away", "#22262C", "#E4E2DC");
        hide.setOnClickListener(v -> {
            stopService(new Intent(this, PetService.class));
            setStatus("pet hidden");
        });
        root.addView(hide, block(dp(8)));

        Button perms = pill("Mic + floating permission", "#22262C", "#E4E2DC");
        perms.setOnClickListener(v -> {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 7);
            }
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            setStatus("allow 'display over other apps', then bring the pet out again");
        });
        root.addView(perms, block(dp(8)));

        root.addView(section("Hub"));
        url = new EditText(this);
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(Prefs.baseUrl(this));
        url.setHint("http://your-hub:8788");
        url.setTextColor(Color.parseColor("#E4E2DC"));
        url.setTextSize(15);
        url.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable box = new GradientDrawable();
        box.setCornerRadius(dp(12));
        box.setColor(Color.parseColor("#22262C"));
        url.setBackground(box);
        root.addView(url, block(dp(8)));

        Button save = pill("Save", "#22262C", "#E4E2DC");
        save.setOnClickListener(v -> {
            String v2 = url.getText().toString().trim();
            if (!v2.isEmpty()) Prefs.setTurnUrl(this, v2.endsWith("/turn") ? v2 : v2 + "/turn");
            setStatus("saved " + Prefs.baseUrl(this));
        });
        root.addView(save, block(dp(8)));

        Button test = pill("Test hub", "#22262C", "#E4E2DC");
        test.setOnClickListener(v -> {
            setStatus("testing …");
            new Thread(() -> {
                try {
                    setStatus(Hub.get(Prefs.healthUrl(this)));
                } catch (Exception e) {
                    setStatus("unreachable: " + e.getMessage());
                }
            }).start();
        });
        root.addView(test, block(dp(8)));

        root.addView(section("Assistant"));
        Button role = pill("Assistant settings", "#22262C", "#E4E2DC");
        role.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        });
        root.addView(role, block(dp(8)));

        Button chat = pill("Keyboard chat (test bench)", "#22262C", "#E4E2DC");
        chat.setOnClickListener(v -> startActivity(new Intent(this, AssistActivity.class)));
        root.addView(chat, block(dp(8)));

        status = new TextView(this);
        status.setTextSize(12);
        status.setTextColor(Color.parseColor("#8C8A84"));
        status.setGravity(Gravity.START);
        status.setPadding(dp(2), dp(16), dp(2), dp(2));
        root.addView(status);

        TextView hint = new TextView(this);
        hint.setText("Summon: swipe up from a bottom corner (gesture nav), or long-press Home in "
                + "3-button nav. Holding power opens the power menu on this build and GrapheneOS "
                + "does not offer the assistant there — but the pet floats over everything, so you "
                + "can just hold it.");
        hint.setTextSize(12);
        hint.setTextColor(Color.parseColor("#5F5D58"));
        hint.setPadding(0, dp(18), 0, 0);
        root.addView(hint);

        setContentView(scroll);
    }

    private void bringPet() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            setStatus("allow 'display over other apps', then tap again");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 7);
            setStatus("allow the microphone, then tap again");
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 8);
        }
        startForegroundService(new Intent(this, PetService.class).setAction(PetService.ACTION_SHOW));
        setStatus("pet is out — hold it to talk");
    }

    private TextView section(String t) {
        TextView v = new TextView(this);
        v.setText(t.toUpperCase());
        v.setTextSize(11);
        v.setTextColor(Color.parseColor("#5F5D58"));
        v.setPadding(0, dp(20), 0, dp(8));
        return v;
    }

    private Button pill(String text, String bg, String fg) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor(fg));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(Color.parseColor(bg));
        b.setBackground(g);
        return b;
    }

    private LinearLayout.LayoutParams block(int topMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        p.topMargin = topMargin;
        return p;
    }

    private void setStatus(final String s) {
        runOnUiThread(() -> { if (status != null) status.setText(s); });
    }
}
