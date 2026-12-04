package cn.local.studyreminder;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Rule {
    static final String PREFIX = "rule:";
    static final int NOTIFY_ONLY = 0;
    static final int JUMP_NOW = 1;
    static final int AFTER_GAME = 2;
    static final String[] ACTION_LABELS = {"仅通知", "直接跳转", "打完再跳"};
    final boolean study;
    final boolean studyDuringManualSession;
    final int minutes;
    final boolean repeat;
    final String message;
    final int action;
    final List<String> targets;

    Rule(boolean study, int minutes, boolean repeat, String message, int action, List<String> targets,
         boolean studyDuringManualSession) {
        this.study = study;
        this.studyDuringManualSession = !study && studyDuringManualSession;
        this.minutes = minutes;
        this.repeat = repeat;
        this.message = message;
        Set<String> distinct = new LinkedHashSet<>(targets);
        distinct.remove("");
        this.action = (action == JUMP_NOW || action == AFTER_GAME) && !distinct.isEmpty() ? action : NOTIFY_ONLY;
        this.targets = this.action == NOTIFY_ONLY ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(distinct));
    }

    static Rule load(SharedPreferences prefs, String pkg) {
        if (pkg == null) return null;
        String saved = prefs.getString(PREFIX + pkg, null);
        if (saved == null) return null;
        try {
            JSONObject json = new JSONObject(saved);
            JSONArray array = json.optJSONArray("targets");
            List<String> targets = new ArrayList<>();
            if (array == null) targets.add(json.optString("target", ""));
            else {
                for (int i = 0; i < array.length(); i++) targets.add(array.optString(i, ""));
            }
            return new Rule(json.getBoolean("study"), json.getInt("minutes"),
                    json.getBoolean("repeat"), json.getString("message"),
                    json.optInt("action", NOTIFY_ONLY), targets,
                    json.optBoolean("studyDuringManualSession", false));
        } catch (JSONException ignored) {
            return null;
        }
    }

    void save(SharedPreferences.Editor editor, String pkg) {
        try {
            JSONObject json = new JSONObject().put("study", study).put("minutes", minutes)
                    .put("repeat", repeat).put("message", message)
                    .put("action", action).put("targets", new JSONArray(targets))
                    .put("studyDuringManualSession", studyDuringManualSession);
            editor.putString(PREFIX + pkg, json.toString());
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    Rule withAction(int action, List<String> targets) {
        return new Rule(study, minutes, repeat, message, action, targets, studyDuringManualSession);
    }
}
