package ai.nousresearch.hermes.va;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    // No default hub: the app is useless without one, and shipping someone else's
    // address would point every install at that person's machine.
    static final String DEFAULT_TURN = "";

    static SharedPreferences p(Context c) { return c.getSharedPreferences("va", Context.MODE_PRIVATE); }

    static String turnUrl(Context c) { return p(c).getString("turn_url", DEFAULT_TURN); }
    static void setTurnUrl(Context c, String v) { p(c).edit().putString("turn_url", v).apply(); }

    static String baseUrl(Context c) {
        String t = turnUrl(c).trim();
        if (t.endsWith("/")) t = t.substring(0, t.length() - 1);
        for (String tail : new String[]{"/turn", "/chat", "/health"}) {
            if (t.endsWith(tail)) t = t.substring(0, t.length() - tail.length());
        }
        return t;
    }

    static String healthUrl(Context c) { return baseUrl(c) + "/health"; }
    static String chatUrl(Context c) { return baseUrl(c) + "/chat"; }

    static int petX(Context c) { return p(c).getInt("pet_x", -1); }
    static int petY(Context c) { return p(c).getInt("pet_y", -1); }
    static void setPetPos(Context c, int x, int y) {
        p(c).edit().putInt("pet_x", x).putInt("pet_y", y).apply();
    }
}
