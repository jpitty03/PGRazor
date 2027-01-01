package dev.pgrazor;

import android.app.Activity;
import android.app.Dialog;
import java.util.function.Consumer;
import org.json.JSONObject;

/** A session-scoped preview. Only the rules are downloaded. */
public interface PvpModule {
    interface Factory {
        PvpModule create(JSONObject rules) throws Exception;
    }

    void open(Activity activity, Consumer<Dialog> track);
}
