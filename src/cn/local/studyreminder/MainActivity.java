package cn.local.studyreminder;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import cn.local.studyreminder.AppPicker.Entry;

public final class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::refreshStatus;
    private SharedPreferences prefs;
    private LinearLayout root;
    private TextView autoStatus;
    private TextView timerStatus;
    private Button monitorButton;
    private Button startStudy;
    private Button endStudy;
    private Button floatingButton;
    private TextView groupStatus;
    private final Map<String, Entry> apps = new LinkedHashMap<>();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = Reminders.prefs(this);
        Reminders.createChannels(this);
    }

    @Override public void onResume() {
        super.onResume();
        loadApps();
        render();
    }

    @Override public void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    private void loadApps() {
        apps.clear();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        PackageManager pm = getPackageManager();
        for (ResolveInfo result : pm.queryIntentActivities(launcher, 0)) {
            String pkg = result.activityInfo.packageName;
            if (!pkg.equals(getPackageName())) {
                apps.putIfAbsent(pkg, new Entry(pkg, result.loadLabel(pm).toString(), result));
            }
        }
        Map<String, Integer> counts = new HashMap<>();
        for (Entry entry : apps.values()) counts.merge(entry.label, 1, Integer::sum);
        for (Entry entry : apps.values()) entry.duplicateLabel = counts.get(entry.label) > 1;
    }

    private void render() {
        handler.removeCallbacks(tick);
        ScrollView scroll = new ScrollView(this);
        root = column();
        scroll.addView(root);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(scroll);

        heading("学习休息提醒", 26);
        if (!Reminders.canNotify(this)) button(root, "允许提醒通知", this::requestNotifications);
        button(root, "发送一条测试提醒", () -> {
            if (Reminders.canNotify(this)) Reminders.post(this, 22, "测试提醒", "能看到这条消息，说明通知已开启。");
            else requestNotifications();
        });

        heading("学习计时", 21);
        timerStatus = label(root, "");
        label(root, "看网课、读纸质书或用电脑学习时，手动开始。学习和休息期间暂停 App 使用提醒。");
        startStudy = button(root, "开始学习", this::studyDialog);
        endStudy = button(root, "结束本轮", () -> {
            StudyTimer.stop(this);
            refreshStatus();
        });
        floatingButton = button(root, "", this::toggleFloatingButton);
        label(root, "悬浮按钮可拖动，点一下按上次设置开始学习。");
        if (Build.VERSION.SDK_INT >= 31 && !getSystemService(AlarmManager.class).canScheduleExactAlarms()) {
            button(root, "开启锁屏准时提醒（可选）", () -> openSettings(new Intent(
                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName()))));
            label(root, "未开启时，锁屏或省电状态下的学习计时提醒可能延后。");
        }

        heading("App 使用提醒", 21);
        autoStatus = label(root, "");
        label(root, "单个 App 按连续使用计时。娱乐组按当天合计，离组或锁屏时暂停。");
        if (!Reminders.hasUsageAccess(this)) {
            button(root, "授权使用情况访问", () -> openSettings(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
        }
        monitorButton = button(root, "", this::toggleMonitor);
        button(root, "添加 App 规则", this::pickApp);
        button(root, "批量设置跳转", this::pickBulkJump);
        button(root, "设置娱乐组", this::pickGroup);
        groupStatus = label(root, "");
        showRules();
        refreshStatus();
    }

    private void refreshStatus() {
        handler.removeCallbacks(tick);
        StudyTimer.advanceIfDue(this);
        int phase = prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE);
        boolean active = phase != StudyTimer.IDLE;
        if (active) {
            long seconds = Math.max(0, (prefs.getLong(StudyTimer.END, 0) - SystemClock.elapsedRealtime() + 999) / 1000);
            String remaining = String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
            timerStatus.setText((phase == StudyTimer.STUDY ? "学习中 · 剩余 " : "休息中 · 剩余 ") + remaining);
        } else {
            timerStatus.setText("计时未开始");
        }
        startStudy.setVisibility(active ? View.GONE : View.VISIBLE);
        endStudy.setVisibility(active ? View.VISIBLE : View.GONE);
        floatingButton.setText(FloatingStudyService.running ? "关闭悬浮按钮" : "开启悬浮按钮");
        String status = UsageMonitor.running ? (active ? "学习计时期间已暂停" : "后台提醒运行中") : "后台提醒未开启";
        autoStatus.setText(status);
        monitorButton.setText(UsageMonitor.running ? "停止后台提醒" : "开启后台提醒");
        int members = EntertainmentGroup.members(prefs).size();
        if (members == 0) groupStatus.setText("娱乐组未启用");
        else {
            long seconds = EntertainmentGroup.progress(prefs, System.currentTimeMillis()).used / 1000;
            groupStatus.setText(String.format(Locale.SIMPLIFIED_CHINESE,
                    "娱乐组 · %d 个 App · 今日累计 %d:%02d · 每 %d 分钟提醒",
                    members, seconds / 60, seconds % 60, EntertainmentGroup.minutes(prefs)));
        }
        handler.postDelayed(tick, 1000);
    }

    private void toggleMonitor() {
        Intent service = new Intent(this, UsageMonitor.class);
        if (UsageMonitor.running) stopService(service);
        else if (!Reminders.canNotify(this)) requestNotifications();
        else if (!Reminders.hasUsageAccess(this)) openSettings(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        else startForegroundService(service);
        refreshStatus();
    }

    private void toggleFloatingButton() {
        Intent service = new Intent(this, FloatingStudyService.class);
        if (FloatingStudyService.running) stopService(service);
        else if (!Settings.canDrawOverlays(this)) requestOverlayPermission();
        else if (!Reminders.canNotify(this)) requestNotifications();
        else startForegroundService(service);
        refreshStatus();
    }

    private void requestOverlayPermission() {
        openSettings(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())));
    }

    private void requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("askedNotifications", false)) {
            prefs.edit().putBoolean("askedNotifications", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            openSettings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        render();
    }

    private void openSettings(Intent intent) {
        try {
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException error) {
            Toast.makeText(this, "请在系统设置里手动开启。", Toast.LENGTH_SHORT).show();
        }
    }

    private void showRules() {
        boolean hasRules = false;
        boolean hasDirectJump = false;
        Set<String> members = EntertainmentGroup.members(prefs);
        for (String key : prefs.getAll().keySet()) {
            if (!key.startsWith(Rule.PREFIX)) continue;
            String pkg = key.substring(Rule.PREFIX.length());
            Rule rule = Rule.load(prefs, pkg);
            if (rule == null) continue;
            hasRules = true;
            hasDirectJump |= rule.action == Rule.JUMP_NOW;
            Entry app = entry(pkg);
            String action = rule.action == Rule.NOTIFY_ONLY ? "" : " · " + Rule.ACTION_LABELS[rule.action];
            String group = members.contains(pkg) ? " · 娱乐组" : "";
            button(root, app.label + " · " + (rule.study ? "学习" : "娱乐") + " · "
                    + rule.minutes + " 分钟" + action + group, () -> ruleDialog(Collections.singletonList(app)));
        }
        if (!hasRules) label(root, "还没有 App 规则。");
        if (hasDirectJump && !Settings.canDrawOverlays(this)) {
            button(root, "授权显示在其他应用上层", this::requestOverlayPermission);
            label(root, "直接跳转需要授权。授权前会发通知，点通知可打开学习 App。");
        }
    }

    private void pickApp() {
        List<Entry> available = new ArrayList<>();
        for (Entry app : apps.values()) if (Rule.load(prefs, app.pkg) == null) available.add(app);
        AppPicker.many(this, "选择要添加的 App", available, Collections.emptySet(), false, this::ruleDialog);
    }

    private Entry entry(String pkg) {
        Entry app = apps.get(pkg);
        return app == null ? new Entry(pkg, pkg, null) : app;
    }

    private List<Entry> configuredApps(boolean entertainmentOnly) {
        List<Entry> entries = new ArrayList<>();
        for (String key : prefs.getAll().keySet()) {
            if (!key.startsWith(Rule.PREFIX)) continue;
            String pkg = key.substring(Rule.PREFIX.length());
            Rule rule = Rule.load(prefs, pkg);
            if (rule != null && (!entertainmentOnly || !rule.study)) entries.add(entry(pkg));
        }
        return entries;
    }

    private void pickBulkJump() {
        AppPicker.many(this, "选择要修改跳转的 App", configuredApps(false),
                Collections.emptySet(), false, this::batchJumpDialog);
    }

    private void batchJumpDialog(List<Entry> selected) {
        LinearLayout form = column();
        label(form, "保留各 App 的时长、文案和重复设置。");
        ActionFields action = new ActionFields(form, selected, null, true, null);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("批量设置跳转 · " + selected.size() + " 个 App")
                .setView(form).setNegativeButton("取消", null).setPositiveButton("保存", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!action.valid()) return;
            SharedPreferences.Editor edit = prefs.edit();
            for (Entry app : selected) {
                Rule rule = Rule.load(prefs, app.pkg);
                if (rule == null || (rule.action == action.picked() && rule.targets.equals(action.targets()))) continue;
                rule.withAction(action.picked(), action.targets()).save(edit, app.pkg);
                Reminders.cancelJump(this, app.pkg);
            }
            edit.apply();
            dialog.dismiss();
            render();
        });
    }

    private void pickGroup() {
        AppPicker.many(this, "选择娱乐组成员", configuredApps(true), EntertainmentGroup.members(prefs),
                true, this::groupDialog);
    }

    private void groupDialog(List<Entry> selected) {
        LinearLayout form = column();
        label(form, selected.isEmpty() ? "保存后关闭合并计时。" : "组内 App 的使用时间会合计，离开后当天可续算。");
        EditText time = minutes(form, "合计提醒间隔（分钟）", EntertainmentGroup.minutes(prefs));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("娱乐组 · " + selected.size() + " 个 App")
                .setView(form).setNegativeButton("取消", null).setPositiveButton("保存", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int interval = readMinutes(time);
            if (interval == 0) return;
            Set<String> chosen = new LinkedHashSet<>();
            for (Entry app : selected) chosen.add(app.pkg);
            prefs.edit().putStringSet(EntertainmentGroup.MEMBERS, chosen)
                    .putInt(EntertainmentGroup.MINUTES, interval).apply();
            dialog.dismiss();
            render();
        });
    }

    private void ruleDialog(List<Entry> selected) {
        Entry single = selected.size() == 1 ? selected.get(0) : null;
        Rule saved = single == null ? null : Rule.load(prefs, single.pkg);
        LinearLayout form = column();
        label(form, "使用场景");
        Spinner type = new Spinner(this);
        ArrayAdapter<String> types = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, new String[]{"娱乐 · 到点提醒学习", "学习 · 到点提醒休息"});
        type.setAdapter(types);
        if (saved != null && saved.study) type.setSelection(1);
        form.addView(type);
        EditText time = minutes(form, "连续使用时长（分钟）", saved == null ? 20 : saved.minutes);
        EditText message = new EditText(this);
        message.setHint("自定义提醒，留空使用默认提示");
        if (saved != null && !saved.message.equals(defaultMessage(saved.action, saved.study))) {
            message.setText(saved.message);
        }
        form.addView(message);
        CheckBox repeat = new CheckBox(this);
        repeat.setText("如果继续使用，到点再提醒");
        repeat.setChecked(saved == null || saved.repeat);
        form.addView(repeat);
        ActionFields action = new ActionFields(form, selected, saved, false, repeat);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        String title = single != null ? single.label : "为 " + selected.size() + " 个 App 添加规则";
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle(title).setView(scroll)
                .setNegativeButton("取消", null).setPositiveButton("保存", null);
        if (saved != null) builder.setNeutralButton("删除规则", (dialog, which) -> {
            SharedPreferences.Editor edit = prefs.edit().remove(Rule.PREFIX + single.pkg);
            EntertainmentGroup.remove(prefs, edit, single.pkg);
            edit.apply();
            Reminders.cancelJump(this, single.pkg);
            render();
        });
        AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int minutes = readMinutes(time);
            if (minutes == 0 || !action.valid()) return;
            boolean study = type.getSelectedItemPosition() == 1;
            int picked = action.picked();
            String text = message.getText().toString().trim();
            if (text.isEmpty()) text = defaultMessage(picked, study);
            Rule rule = new Rule(study, minutes, repeat.isChecked(), text, picked, action.targets());
            SharedPreferences.Editor edit = prefs.edit();
            if (study && single != null) EntertainmentGroup.remove(prefs, edit, single.pkg);
            for (Entry app : selected) {
                Reminders.cancelJump(this, app.pkg);
                rule.save(edit, app.pkg);
            }
            edit.apply();
            dialog.dismiss();
            render();
        });
    }

    private final class ActionFields {
        private final Spinner action;
        private final int offset;
        private final List<String> chosen = new ArrayList<>();

        ActionFields(LinearLayout form, List<Entry> sources, Rule saved, boolean requireChoice, CheckBox repeat) {
            if (saved != null) chosen.addAll(saved.targets);
            offset = requireChoice ? 1 : 0;
            label(form, "到点动作");
            action = new Spinner(MainActivity.this);
            List<String> choices = new ArrayList<>();
            if (requireChoice) choices.add("选择到点动作");
            Collections.addAll(choices, Rule.ACTION_LABELS);
            action.setAdapter(new ArrayAdapter<>(MainActivity.this,
                    android.R.layout.simple_spinner_dropdown_item, choices));
            action.setSelection(saved == null ? 0 : saved.action);
            form.addView(action);
            Button target = new Button(MainActivity.this);
            target.setAllCaps(false);
            target.setText(targetLabel());
            target.setOnClickListener(view -> {
                List<Entry> destinations = new ArrayList<>(apps.values());
                for (Entry source : sources) destinations.removeIf(app -> app.pkg.equals(source.pkg));
                AppPicker.many(MainActivity.this, "选择跳转目标", destinations, new LinkedHashSet<>(chosen), true, apps -> {
                    chosen.clear();
                    for (Entry app : apps) chosen.add(app.pkg);
                    target.setText(targetLabel());
                });
            });
            form.addView(target);
            TextView hint = label(form, "");
            Runnable update = () -> {
                int picked = picked();
                if (repeat != null) repeat.setVisibility(picked == Rule.AFTER_GAME ? View.GONE : View.VISIBLE);
                target.setVisibility(picked > Rule.NOTIFY_ONLY ? View.VISIBLE : View.GONE);
                hint.setVisibility(target.getVisibility());
                hint.setText(picked == Rule.AFTER_GAME
                        ? "打完后点通知里的「这局结束，去学习」。多选目标时再挑一个打开。"
                        : "授权显示在其他应用上层后，到点直接打开；多选目标时先让你挑。");
            };
            action.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) {
                    update.run();
                }
                @Override public void onNothingSelected(AdapterView<?> parent) {}
            });
            update.run();
        }

        int picked() { return action.getSelectedItemPosition() - offset; }
        List<String> targets() { return picked() > Rule.NOTIFY_ONLY ? chosen : Collections.emptyList(); }

        private String targetLabel() {
            if (chosen.isEmpty()) return "选择跳转目标";
            if (chosen.size() == 1) return "跳转到 " + entry(chosen.get(0)).label;
            return "已选 " + chosen.size() + " 个跳转目标";
        }

        boolean valid() {
            if (picked() == Rule.NOTIFY_ONLY || picked() > Rule.NOTIFY_ONLY && !chosen.isEmpty()) return true;
            Toast.makeText(MainActivity.this, picked() < Rule.NOTIFY_ONLY
                    ? "请先选择到点动作。" : "请先选择跳转目标。", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private String defaultMessage(int action, boolean study) {
        if (action == Rule.AFTER_GAME) return "打完这局，去背几个单词。";
        return study ? Reminders.DEFAULT_STUDY : Reminders.DEFAULT_PLAY;
    }

    private void studyDialog() {
        if (!Reminders.canNotify(this)) {
            requestNotifications();
            return;
        }
        LinearLayout form = column();
        EditText work = minutes(form, "学习（分钟）", prefs.getInt(StudyTimer.STUDY_MINUTES, StudyTimer.DEFAULT_STUDY_MINUTES));
        EditText rest = minutes(form, "休息（分钟）", prefs.getInt(StudyTimer.REST_MINUTES, StudyTimer.DEFAULT_REST_MINUTES));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("开始一轮学习").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("开始", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int studyMinutes = readMinutes(work);
            int restMinutes = readMinutes(rest);
            if (studyMinutes == 0 || restMinutes == 0) return;
            StudyTimer.start(this, studyMinutes, restMinutes);
            dialog.dismiss();
            refreshStatus();
        });
    }

    private EditText minutes(LinearLayout parent, String title, int value) {
        label(parent, title);
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setSingleLine();
        field.setText(String.valueOf(value));
        parent.addView(field);
        return field;
    }

    private int readMinutes(EditText field) {
        try {
            int value = Integer.parseInt(field.getText().toString().trim());
            if (value >= 1 && value <= 240) return value;
        } catch (NumberFormatException ignored) {}
        field.setError("请输入 1–240 分钟");
        return 0;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(18), dp(10), dp(18), dp(18));
        return layout;
    }

    private TextView label(LinearLayout parent, String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(15);
        parent.addView(view);
        return view;
    }

    private void heading(String text, int size) {
        TextView title = label(root, text);
        title.setTextSize(size);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, dp(14), 0, dp(5));
    }

    private Button button(LinearLayout parent, String title, Runnable action) {
        Button view = new Button(this);
        view.setAllCaps(false);
        view.setText(title);
        view.setOnClickListener(button -> action.run());
        parent.addView(view);
        return view;
    }
}
