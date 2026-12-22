package dev.pgrazor;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.os.Build;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.CompoundButton;
import android.widget.TextView;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Lets the end-to-end tests read the preview app's front window ({@code e2e/device.py}). uiautomator waits for
 * a screen that does not change, and PGRazor's screens refresh every second. Only the preview registers it,
 * and only adb's shell may ask.
 */
final class PreviewScreen extends BroadcastReceiver {
    private static final String ACTION = "dev.pgrazor.preview.SCREEN";

    static PreviewScreen register(Activity activity) {
        if (Build.VERSION.SDK_INT < 33) return null;
        PreviewScreen reader = new PreviewScreen();
        activity.registerReceiver(reader, new IntentFilter(ACTION), "android.permission.DUMP", null, Context.RECEIVER_EXPORTED);
        return reader;
    }

    @Override public void onReceive(Context context, Intent intent) {
        JSONArray out = new JSONArray();
        View front = null;
        List<View> windows = WindowInspector.getGlobalWindowViews();
        for (View w : windows) if (w.isShown() && (front == null || w.hasWindowFocus() || !front.hasWindowFocus())) front = w;
        try { if (front != null) add(front, out); }
        catch (JSONException e) { setResultCode(0); return; }
        setResult(1, Base64.encodeToString(out.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP), null);
    }

    private static void add(View v, JSONArray out) throws JSONException {
        if (v.getVisibility() != View.VISIBLE || v.getAlpha() == 0) return;
        Rect box = new Rect(); int[] window = new int[2], screen = new int[2];
        if (!v.getGlobalVisibleRect(box)) return;
        v.getLocationInWindow(window); v.getLocationOnScreen(screen); box.offset(screen[0] - window[0], screen[1] - window[1]);
        JSONObject o = new JSONObject();
        o.put("kind", v.getClass().getSimpleName()); o.put("box", new JSONArray(new int[]{box.left, box.top, box.right, box.bottom}));
        if (v instanceof TextView) o.put("text", ((TextView) v).getText().toString());
        if (v.getContentDescription() != null) o.put("desc", v.getContentDescription().toString());
        if (v instanceof CompoundButton) o.put("checked", ((CompoundButton) v).isChecked());
        if (v instanceof android.widget.EditText) o.put("field", true);
        o.put("enabled", v.isEnabled()); o.put("scrollable", v.canScrollVertically(1) || v.canScrollVertically(-1));
        out.put(o);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) add(((ViewGroup) v).getChildAt(i), out);
    }
}
