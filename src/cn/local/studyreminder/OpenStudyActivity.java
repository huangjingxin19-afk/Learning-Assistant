package cn.local.studyreminder;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class OpenStudyActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String source = getIntent().getStringExtra("source");
        Rule rule = Rule.load(Reminders.prefs(this), source);
        if (!canChoose(rule)) {
            finish();
            return;
        }
        Reminders.cancelJump(this, source);
        if (rule.targets.size() == 1) {
            openTarget(rule.targets.get(0));
            finish();
            return;
        }
        List<AppPicker.Entry> candidates = new ArrayList<>();
        Map<String, Integer> labels = new HashMap<>();
        PackageManager pm = getPackageManager();
        for (String target : rule.targets) {
            Intent launch = launchIntent(this, target);
            ResolveInfo info = launch == null ? null : pm.resolveActivity(launch, 0);
            if (info == null) continue;
            String label = info.loadLabel(pm).toString();
            candidates.add(new AppPicker.Entry(target, label, info));
            labels.merge(label, 1, Integer::sum);
        }
        if (candidates.isEmpty()) {
            unavailable();
            finish();
            return;
        }
        for (AppPicker.Entry entry : candidates) entry.duplicateLabel = labels.get(entry.label) > 1;
        AppPicker.one(this, "选择要打开的学习 App", candidates, entry -> {
            if (canChoose(Rule.load(Reminders.prefs(this), source))) openTarget(entry.pkg);
        }, this::finish);
    }

    private boolean canChoose(Rule rule) {
        List<String> requested = getIntent().getStringArrayListExtra("targets");
        if (requested == null) requested = Collections.singletonList(getIntent().getStringExtra("target"));
        return rule != null && rule.action != Rule.NOTIFY_ONLY
                && rule.action == getIntent().getIntExtra("action", Rule.NOTIFY_ONLY)
                && rule.targets.equals(requested)
                && Reminders.prefs(this).getInt(StudyTimer.PHASE, StudyTimer.IDLE) == StudyTimer.IDLE;
    }

    private void openTarget(String target) {
        if (!open(this, launchIntent(this, target))) unavailable();
    }

    private void unavailable() {
        Toast.makeText(this, "无法打开学习 App，请检查它是否还在手机上。", Toast.LENGTH_LONG).show();
    }

    static Intent route(Context context, String source, Rule rule) {
        return new Intent(context, OpenStudyActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .setData(Uri.fromParts("study-jump", source, null))
                .putExtra("source", source).putExtra("action", rule.action)
                .putStringArrayListExtra("targets", new ArrayList<>(rule.targets));
    }

    static Intent launchIntent(Context context, String target) {
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(target);
        return launch == null ? null : launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static boolean open(Context context, Intent launch) {
        if (launch == null) return false;
        try {
            context.startActivity(launch);
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return false;
        }
    }
}
