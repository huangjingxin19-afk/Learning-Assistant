package cn.local.studyreminder;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import cn.local.studyreminder.AppPicker.Entry;

public final class MainActivity extends Activity {
    static final String TIMER_ENTRY = "openStudyTimer";
    private static final int HOME = 0, RULES = 1, SKY = 2, SETTINGS = 3, FOCUS = 4;
    private static final int BACKGROUND = 0xfff5f7f4;
    static final int SURFACE = 0xffffffff;
    static final int INK = 0xff20352d;
    static final int MUTED = 0xff597367;
    static final int GREEN = 0xff285d4e;
    static final int PALE_GREEN = 0xffddece2;
    private static final int BORDER = 0xffdbe4dc;
    private static final int REST_INK = 0xff355d7c;
    private static final int REST_FILL = 0xffdfeaf4;

    private boolean resumed;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::refreshStatus;
    private final SharedPreferences.OnSharedPreferenceChangeListener timerChanges = (settings, key) -> {
        if (resumed && (StudyTimer.PHASE.equals(key) || StudyTimer.TRANSITION.equals(key))) handler.post(tick);
    };
    private SharedPreferences prefs;
    private LinearLayout root;
    private TextView autoStatus;
    private TextView monitorSample;
    private TextView timerStatus;
    private TextView timerPhase;
    private TextView timerDetail;
    private LinearLayout timerCard;
    private int timerColor;
    private Switch monitorSwitch;
    private Button startStudy;
    private Button endStudy;
    private Button pauseStudy;
    private Button resumeStudy;
    private Button adjustStudy;
    private Switch floatingSwitch;
    private TextView groupStatus;
    private int page = HOME;
    private boolean editing;
    private SkyScreen sky;
    private DailyGoal dailyGoal;
    private BackupFlow backup;
    private final Map<String, Entry> apps = new LinkedHashMap<>();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = Reminders.prefs(this);
        sky = new SkyScreen(this, state);
        dailyGoal = new DailyGoal(this);
        backup = new BackupFlow(this);
        Reminders.createChannels(this);
        if (state != null) page = state.getInt("page", HOME);
        else if (consumeTimerEntry(getIntent())) page = FOCUS;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (consumeTimerEntry(intent)) navigate(FOCUS);
    }

    private boolean consumeTimerEntry(Intent intent) {
        if (!intent.getBooleanExtra(TIMER_ENTRY, false)) return false;
        intent.removeExtra(TIMER_ENTRY);
        return true;
    }

    @Override public void onResume() {
        super.onResume();
        resumed = true;
        prefs.registerOnSharedPreferenceChangeListener(timerChanges);
        loadApps();
        if (backup.recoverIfNeeded()) return;
        if (editing) refreshStatus();
        else render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("page", page);
        sky.save(state);
        super.onSaveInstanceState(state);
    }

    @Override public void onBackPressed() {
        if (!editing && page == SKY && sky.back()) return;
        if (editing || page != HOME) navigate(editing ? RULES : HOME);
        else super.onBackPressed();
    }

    @Override public void onPause() {
        resumed = false;
        handler.removeCallbacks(tick);
        prefs.unregisterOnSharedPreferenceChangeListener(timerChanges);
        super.onPause();
    }

    @Override protected void onDestroy() {
        backup.dismiss();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        backup.result(request, result, intent);
    }

    void refreshAfterBackup() {
        if (!isFinishing() && !isDestroyed()) render();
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

    private void navigate(int destination) {
        if (editing) getSystemService(InputMethodManager.class).hideSoftInputFromWindow(
                getWindow().getDecorView().getWindowToken(), 0);
        page = destination;
        render();
    }

    private LinearLayout screen() {
        autoStatus = monitorSample = timerStatus = timerPhase = timerDetail = groupStatus = null;
        timerCard = null;
        monitorSwitch = floatingSwitch = null;
        LinearLayout frame = new LinearLayout(this);
        frame.setOrientation(LinearLayout.VERTICAL);
        frame.setBackgroundColor(BACKGROUND);
        frame.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets safe = Build.VERSION.SDK_INT >= 30
                    ? insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                            | WindowInsets.Type.ime()) : null;
            view.setPadding(safe == null ? insets.getSystemWindowInsetLeft() : safe.left,
                    safe == null ? insets.getSystemWindowInsetTop() : safe.top,
                    safe == null ? insets.getSystemWindowInsetRight() : safe.right,
                    safe == null ? insets.getSystemWindowInsetBottom() : safe.bottom);
            return insets;
        });
        setContentView(frame);
        return frame;
    }

    private LinearLayout body(LinearLayout frame) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        frame.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = column();
        content.setPadding(dp(20), dp(8), dp(20), dp(20));
        scroll.addView(content);
        return content;
    }

    private void render() {
        editing = false;
        LinearLayout frame = screen();
        TextView title = text(frame, new String[]{"学习休息提醒", "提醒规则", "学习星空", "设置", "专注计时"}[page],
                24, INK, true);
        title.setPadding(dp(20), dp(12), dp(20), dp(10));
        root = body(frame);
        if (page == HOME) showHome();
        if (page == RULES) showRules();
        if (page == SKY) sky.show(root);
        if (page == SETTINGS) showSettings();
        if (page == FOCUS) {
            button(root, "返回首页", () -> navigate(HOME));
            showTimer();
        }

        LinearLayout navigation = new LinearLayout(this);
        navigation.setBackgroundColor(SURFACE);
        navigation.setPadding(dp(12), dp(5), dp(12), dp(5));
        frame.addView(navigation);
        String[] labels = {"首页", "规则", "星空", "设置"};
        int selected = page == FOCUS ? HOME : page;
        for (int index = 0; index < labels.length; index++) {
            final int destination = index;
            Button tab = control(labels[index], index == selected ? PALE_GREEN : SURFACE, GREEN,
                    () -> { if (page != destination) navigate(destination); });
            tab.setPadding(dp(2), dp(9), dp(2), dp(9));
            tab.setSelected(index == selected);
            navigation.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        refreshStatus();
    }

    private void showHome() {
        showTimer();
        dailyGoal.show(root);
        groupStatus = row(card(root, SURFACE), null, "娱乐组提醒累计", "", () -> navigate(RULES));
        autoStatus = row(card(root, SURFACE), null, "后台提醒", "", () -> navigate(SETTINGS));
    }

    private void showTimer() {
        LinearLayout timer = card(root, PALE_GREEN);
        timerCard = timer;
        timerColor = PALE_GREEN;
        timerPhase = text(timer, "", 16, GREEN, true);
        timerStatus = text(timer, "", 58, INK, true);
        timerStatus.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        timerStatus.setFontFeatureSettings("tnum");
        if (page == HOME) {
            timer.setOnClickListener(view -> navigate(FOCUS));
            timer.setFocusable(false);
            timerStatus.setOnClickListener(view -> navigate(FOCUS));
            timerStatus.setFocusable(true);
        }
        timerDetail = label(timer, "");
        startStudy = primary(timer, "开始学习", this::startStudyNow);
        adjustStudy = button(timer, "调整时长", this::studyDialog);
        pauseStudy = button(timer, "暂停学习", () -> StudyTimer.pause(this));
        resumeStudy = primary(timer, "继续学习", () -> StudyTimer.resume(this));
        endStudy = button(timer, "结束本轮", () -> {
            StudyTimer.stop(this);
            refreshStatus();
        });
    }

    private void showSettings() {
        section(root, "后台提醒");
        LinearLayout background = card(root, SURFACE);
        monitorSwitch = settingSwitch(background, "后台提醒", this::toggleMonitor);
        autoStatus = label(background, "");
        monitorSample = label(background, "");
        section(root, "学习快捷入口");
        LinearLayout quick = card(root, SURFACE);
        floatingSwitch = settingSwitch(quick, "悬浮按钮", this::toggleFloatingButton);
        label(quick, "拖到屏幕边缘收起，点小把手展开。");
        section(root, "通知与权限");
        LinearLayout permissions = card(root, SURFACE);
        row(permissions, null, "通知", access(Reminders.canNotify(this)), this::requestNotifications);
        row(permissions, null, "使用情况访问", access(Reminders.hasUsageAccess(this)), this::requestUsageAccess);
        row(permissions, null, "显示在其他应用上层", access(Settings.canDrawOverlays(this)),
                this::requestOverlayPermission);
        if (Build.VERSION.SDK_INT >= 31) {
            row(permissions, null, "锁屏准时提醒（可选）",
                    access(getSystemService(AlarmManager.class).canScheduleExactAlarms()),
                    () -> openSettings(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + getPackageName()))));
        }
        button(permissions, "发送测试通知", () -> {
            if (Reminders.canNotify(this)) Reminders.post(this, 22, "测试提醒", "能看到这条消息，说明通知已开启。");
            else requestNotifications();
        });
        section(root, "本地备份");
        LinearLayout data = card(root, SURFACE);
        button(data, "导出备份", () -> backup.pick(true));
        button(data, "恢复备份", () -> backup.pick(false));
    }

    private String access(boolean granted) {
        return granted ? "已允许" : "未允许 · 前往设置";
    }

    private void refreshStatus() {
        handler.removeCallbacks(tick);
        StudyTimer.advanceIfDue(this);
        int phase = prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE);
        boolean active = phase != StudyTimer.IDLE;
        boolean paused = phase == StudyTimer.PAUSED;
        boolean changing = prefs.contains(StudyTimer.TRANSITION);
        boolean remindersPaused = StudyTimer.remindersPaused(prefs);
        if (timerStatus != null) {
            int fill = phase == StudyTimer.REST ? REST_FILL : paused ? SURFACE : PALE_GREEN;
            if (timerColor != fill) {
                timerCard.setBackground(rounded(fill, 18));
                timerColor = fill;
            }
            timerPhase.setTextColor(phase == StudyTimer.REST ? REST_INK : GREEN);
            boolean countUp = StudyTimer.countUp(prefs);
            long seconds = StudyTimer.displaySeconds(prefs, phase);
            String clock = seconds >= 3600
                    ? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                    : String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
            updateText(timerStatus, clock);
            if (page == HOME) timerStatus.setContentDescription(timerStatus.getText() + "，打开专注详情");
            updateText(timerPhase, phase == StudyTimer.STUDY ? "学习中" : phase == StudyTimer.REST ? "休息中"
                    : paused ? "学习已暂停" : "学习计时");
            updateText(timerDetail, changing ? "正在保存计时状态…"
                    : paused ? (countUp ? "已保留累计计时" : "已保留剩余时间")
                    : remindersPaused ? (countUp ? "正计时  ·  App 使用提醒已暂停" : "App 使用提醒已暂停")
                    : countUp ? "正计时  ·  手动结束本轮"
                    : "学习 " + StudyTimer.studyMinutes(prefs) + " 分钟  ·  休息 " + StudyTimer.restMinutes(prefs) + " 分钟");
            startStudy.setVisibility(active ? View.GONE : View.VISIBLE);
            adjustStudy.setVisibility(startStudy.getVisibility());
            pauseStudy.setVisibility(phase == StudyTimer.STUDY ? View.VISIBLE : View.GONE);
            resumeStudy.setVisibility(paused ? View.VISIBLE : View.GONE);
            endStudy.setVisibility(active ? View.VISIBLE : View.GONE);
            startStudy.setEnabled(!changing);
            adjustStudy.setEnabled(!changing);
            pauseStudy.setEnabled(!changing);
            resumeStudy.setEnabled(!changing);
            endStudy.setEnabled(!changing);
        }
        if (floatingSwitch != null) floatingSwitch.setChecked(FloatingStudyService.running);
        if (monitorSwitch != null) monitorSwitch.setChecked(UsageMonitor.running);
        if (autoStatus != null) updateText(autoStatus, monitorStatus(remindersPaused));
        if (monitorSample != null) {
            long last = UsageMonitor.lastSuccessfulSample;
            updateText(monitorSample, last == 0 ? "本次运行还没有成功读取使用事件"
                    : "最近成功监测 " + android.text.format.DateFormat.getTimeFormat(this).format(new Date(last)));
            monitorSample.setVisibility(UsageMonitor.running || last != 0 ? View.VISIBLE : View.GONE);
        }
        if (groupStatus != null) {
            int members = EntertainmentGroup.members(prefs).size();
            long seconds = EntertainmentGroup.progress(prefs, System.currentTimeMillis()).used / 1000;
            updateText(groupStatus, members == 0 ? "设置娱乐组并合并计时" : String.format(Locale.SIMPLIFIED_CHINESE,
                    "累计 %d 分 %02d 秒  ·  %d 个 App", seconds / 60, seconds % 60, members));
        }
        if (page == SKY) sky.refresh();
        if (page == HOME) dailyGoal.refresh();
        handler.postDelayed(tick, 1000);
    }

    private String monitorStatus(boolean active) {
        if (!Reminders.hasUsageAccess(this)) return "需要使用情况访问权限";
        if (UsageMonitor.running) {
            if (UsageMonitor.queryUnavailable) return "暂时无法读取使用事件";
            return active ? "学习和休息期间暂停提醒" : "运行中";
        }
        return prefs.getBoolean(UsageMonitor.REQUESTED, false) ? "已停止 · 可重新开启" : "未开启";
    }

    private static void updateText(TextView view, String value) {
        if (!android.text.TextUtils.equals(view.getText(), value)) view.setText(value);
    }

    private void toggleMonitor() {
        Intent service = new Intent(this, UsageMonitor.class);
        if (UsageMonitor.running) {
            prefs.edit().remove(UsageMonitor.REQUESTED).apply();
            stopService(service);
        }
        else if (!Reminders.canNotify(this)) requestNotifications();
        else if (!Reminders.hasUsageAccess(this)) requestUsageAccess();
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

    private void requestUsageAccess() {
        openSettings(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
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
        primary(root, "添加 App", this::pickApp);
        Set<String> members = EntertainmentGroup.members(prefs);
        row(card(root, SURFACE), null, "娱乐组", members.isEmpty() ? "尚未设置"
                : members.size() + " 个 App  ·  每 " + EntertainmentGroup.minutes(prefs) + " 分钟提醒", this::pickGroup);
        section(root, "App 规则");
        List<Entry> entries = configuredApps(false);
        if (entries.isEmpty()) {
            label(card(root, SURFACE), "还没有 App 规则。添加 App 后，可以设置使用多久提醒你。");
            return;
        }
        button(root, "批量设置跳转", this::pickBulkJump);
        boolean hasDirectJump = false;
        LinearLayout study = null;
        LinearLayout entertainment = null;
        for (Entry app : entries) {
            Rule rule = Rule.load(prefs, app.pkg);
            hasDirectJump |= rule.action == Rule.JUMP_NOW;
            if (rule.study && study == null) study = ruleSection("学习");
            if (!rule.study && entertainment == null) entertainment = ruleSection("娱乐");
            String interval = members.contains(app.pkg) ? "娱乐组每 " + EntertainmentGroup.minutes(prefs) + " 分钟"
                    : "连续 " + rule.minutes + " 分钟";
            String detail = interval + "  ·  " + Rule.ACTION_LABELS[rule.action];
            if (rule.studyDuringManualSession) detail += "\n手动学习时计为学习";
            if (app.duplicateLabel) detail += "\n" + app.pkg;
            row(rule.study ? study : entertainment, app, app.label, detail,
                    () -> ruleDialog(Collections.singletonList(app)));
        }
        if (hasDirectJump && !Settings.canDrawOverlays(this)) {
            row(card(root, SURFACE), null, "授权显示在其他应用上层",
                    "直接跳转需要授权。授权前仍会发送通知。", this::requestOverlayPermission);
        }
    }

    private LinearLayout ruleSection(String title) {
        section(root, title);
        return card(root, SURFACE);
    }

    private void pickApp() {
        List<Entry> available = new ArrayList<>();
        for (Entry app : apps.values()) if (Rule.load(prefs, app.pkg) == null) available.add(app);
        AppPicker.many(this, "选择要添加的 App", available, Collections.emptySet(), false, this::ruleDialog);
    }

    Entry entry(String pkg) {
        Entry app = apps.get(pkg);
        return app == null ? new Entry(pkg, pkg, null) : app;
    }

    String appName(String pkg) {
        Entry app = apps.get(pkg);
        if (app == null) return pkg;
        return app.duplicateLabel ? app.label + " · " + pkg : app.label;
    }

    private List<Entry> configuredApps(boolean entertainmentOnly) {
        List<Entry> entries = new ArrayList<>();
        for (String key : prefs.getAll().keySet()) {
            if (!key.startsWith(Rule.PREFIX)) continue;
            String pkg = key.substring(Rule.PREFIX.length());
            Rule rule = Rule.load(prefs, pkg);
            if (rule != null && (!entertainmentOnly || !rule.study)) entries.add(entry(pkg));
        }
        java.text.Collator labels = java.text.Collator.getInstance(Locale.SIMPLIFIED_CHINESE);
        entries.sort((a, b) -> {
            int name = labels.compare(a.label, b.label);
            return name == 0 ? a.pkg.compareTo(b.pkg) : name;
        });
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
        editing = true;
        LinearLayout frame = screen();
        Button back = button(frame, "返回规则", () -> navigate(RULES));
        back.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        LinearLayout content = body(frame);
        text(content, single != null ? single.label : "为 " + selected.size() + " 个 App 添加规则", 25, INK, true);
        section(content, "计时");
        LinearLayout timing = card(content, SURFACE);
        label(timing, "使用场景");
        Spinner type = new Spinner(this);
        ArrayAdapter<String> types = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, new String[]{"娱乐 · 到点提醒学习", "学习 · 到点提醒休息"});
        type.setAdapter(types);
        if (saved != null && saved.study) type.setSelection(1);
        type.setMinimumHeight(dp(48));
        timing.addView(type);
        CheckBox dualUse = new CheckBox(this);
        dualUse.setText("手动学习时计为学习");
        dualUse.setMinHeight(dp(48));
        dualUse.setChecked(saved != null && saved.studyDuringManualSession);
        timing.addView(dualUse);
        TextView dualUseHint = label(timing, "适用于兼用 App，例如在同一个视频 App 刷视频和上网课。");
        Runnable showDualUse = () -> {
            int visibility = type.getSelectedItemPosition() == 0 ? View.VISIBLE : View.GONE;
            dualUse.setVisibility(visibility);
            dualUseHint.setVisibility(visibility);
        };
        type.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) {
                showDualUse.run();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        showDualUse.run();
        boolean grouped = single != null && EntertainmentGroup.members(prefs).contains(single.pkg);
        if (grouped) label(timing, "当前按娱乐组每 " + EntertainmentGroup.minutes(prefs) + " 分钟提醒。");
        EditText time = minutes(timing, grouped ? "移出组后的连续使用时长（分钟）" : "连续使用时长（分钟）",
                saved == null ? 20 : saved.minutes);
        CheckBox repeat = new CheckBox(this);
        repeat.setText("如果继续使用，到点再提醒");
        repeat.setChecked(saved == null || saved.repeat);
        timing.addView(repeat);
        section(content, "到点动作");
        ActionFields action = new ActionFields(card(content, SURFACE), selected, saved, false, repeat);
        section(content, "提醒文案");
        LinearLayout copy = card(content, SURFACE);
        EditText message = new EditText(this);
        message.setHint("自定义提醒，留空使用默认提示");
        if (saved != null && !saved.message.equals(defaultMessage(saved.action, saved.study))) {
            message.setText(saved.message);
        }
        copy.addView(message);
        if (saved != null) button(content, "删除规则", () -> new AlertDialog.Builder(this)
                .setTitle("删除这条规则？").setMessage(single.label).setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
            SharedPreferences.Editor edit = prefs.edit().remove(Rule.PREFIX + single.pkg);
            EntertainmentGroup.remove(prefs, edit, single.pkg);
            edit.apply();
            Reminders.cancelJump(this, single.pkg);
            navigate(RULES);
        }).show());
        LinearLayout footer = column();
        footer.setPadding(dp(20), dp(5), dp(20), dp(8));
        footer.setBackgroundColor(SURFACE);
        frame.addView(footer);
        primary(footer, "保存", () -> {
            int minutes = readMinutes(time);
            if (minutes == 0 || !action.valid()) return;
            boolean study = type.getSelectedItemPosition() == 1;
            int picked = action.picked();
            String text = message.getText().toString().trim();
            if (text.isEmpty()) text = defaultMessage(picked, study);
            Rule rule = new Rule(study, minutes, repeat.isChecked(), text, picked, action.targets(),
                    dualUse.isChecked());
            SharedPreferences.Editor edit = prefs.edit();
            if (study && single != null) EntertainmentGroup.remove(prefs, edit, single.pkg);
            for (Entry app : selected) {
                Reminders.cancelJump(this, app.pkg);
                rule.save(edit, app.pkg);
            }
            edit.apply();
            navigate(RULES);
        });
        refreshStatus();
    }

    private final class ActionFields {
        private final Spinner action;
        private final int offset;
        private final List<String> chosen = new ArrayList<>();

        ActionFields(LinearLayout form, List<Entry> sources, Rule saved, boolean requireChoice, CheckBox repeat) {
            if (saved != null) chosen.addAll(saved.targets);
            offset = requireChoice ? 1 : 0;
            if (requireChoice) label(form, "到点动作");
            action = new Spinner(MainActivity.this);
            List<String> choices = new ArrayList<>();
            if (requireChoice) choices.add("选择到点动作");
            Collections.addAll(choices, Rule.ACTION_LABELS);
            action.setAdapter(new ArrayAdapter<>(MainActivity.this,
                    android.R.layout.simple_spinner_dropdown_item, choices));
            action.setSelection(saved == null ? 0 : saved.action);
            action.setMinimumHeight(dp(48));
            form.addView(action);
            Button target = control(targetLabel(), PALE_GREEN, GREEN, null);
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
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = column();
        form.setPadding(dp(24), dp(8), dp(24), dp(8));
        scroll.addView(form);
        RadioGroup modes = new RadioGroup(this);
        form.addView(modes);
        int countdown = addTimerMode(modes, "倒计时");
        int countUp = addTimerMode(modes, "正计时");

        LinearLayout lengths = column();
        form.addView(lengths);
        LinearLayout presets = new LinearLayout(this);
        lengths.addView(presets);
        EditText work = minutes(lengths, "学习（分钟）", StudyTimer.studyMinutes(prefs));
        EditText rest = minutes(lengths, "休息（分钟）", StudyTimer.restMinutes(prefs));
        addTimerPreset(presets, work, rest, 25, 5);
        addTimerPreset(presets, work, rest, 50, 10);
        addTimerPreset(presets, work, rest, 90, 15);

        modes.setOnCheckedChangeListener((group, checked) ->
                lengths.setVisibility(checked == countUp ? View.GONE : View.VISIBLE));
        modes.check(StudyTimer.countUp(prefs) ? countUp : countdown);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("计时设置").setView(scroll)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            boolean selectedCountUp = modes.getCheckedRadioButtonId() == countUp;
            StudyTimer.advanceIfDue(this);
            if (prefs.contains(StudyTimer.TRANSITION) || prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE) != StudyTimer.IDLE) {
                Toast.makeText(this, "请结束本轮后再调整计时。", Toast.LENGTH_SHORT).show();
                dialog.dismiss();
                return;
            }
            SharedPreferences.Editor edit = prefs.edit().putBoolean(StudyTimer.COUNT_UP, selectedCountUp);
            if (!selectedCountUp) {
                int study = readMinutes(work);
                int pause = readMinutes(rest);
                if (study == 0 || pause == 0) return;
                edit.putInt(StudyTimer.STUDY_MINUTES, study).putInt(StudyTimer.REST_MINUTES, pause);
            }
            edit.apply();
            dialog.dismiss();
            refreshStatus();
        });
    }

    private int addTimerMode(RadioGroup modes, String text) {
        RadioButton button = new RadioButton(this);
        button.setId(View.generateViewId());
        button.setText(text);
        button.setMinHeight(dp(48));
        modes.addView(button);
        return button.getId();
    }

    private void addTimerPreset(LinearLayout parent, EditText work, EditText rest, int studyMinutes, int restMinutes) {
        Button preset = control(studyMinutes + "/" + restMinutes, PALE_GREEN, GREEN, () -> {
            work.setText(String.valueOf(studyMinutes));
            rest.setText(String.valueOf(restMinutes));
        });
        preset.setContentDescription("学习 " + studyMinutes + " 分钟，休息 " + restMinutes + " 分钟");
        preset.setPadding(dp(4), dp(8), dp(4), dp(8));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginEnd(dp(4));
        parent.addView(preset, params);
    }

    private void startStudyNow() {
        if (!StudyTimer.countUp(prefs) && !Reminders.canNotify(this)) {
            requestNotifications();
        } else if (prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE) == StudyTimer.IDLE) {
            StudyTimer.start(this);
            refreshStatus();
        }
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

    int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(18), dp(10), dp(18), dp(18));
        return layout;
    }

    TextView label(LinearLayout parent, String text) {
        return text(parent, text, 15, MUTED, false);
    }

    TextView text(LinearLayout parent, String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(null, Typeface.BOLD);
        parent.addView(view);
        return view;
    }

    private void section(LinearLayout parent, String title) {
        TextView view = text(parent, title, 16, INK, true);
        view.setPadding(0, dp(12), 0, dp(3));
        if (Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
    }

    private GradientDrawable rounded(int fill, int size) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(size));
        return shape;
    }

    LinearLayout card(LinearLayout parent, int fill) {
        LinearLayout card = column();
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable shape = rounded(fill, 20);
        if (fill == SURFACE) shape.setStroke(dp(1), BORDER);
        card.setBackground(shape);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        params.bottomMargin = dp(4);
        parent.addView(card, params);
        return card;
    }

    TextView row(LinearLayout parent, Entry app, String title, String detail, Runnable open) {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(dp(62));
        line.setPadding(dp(3), dp(9), dp(3), dp(9));
        line.setBackground(new RippleDrawable(ColorStateList.valueOf(PALE_GREEN), null, rounded(SURFACE, 10)));
        line.setOnClickListener(view -> open.run());
        line.setFocusable(true);
        if (app != null) {
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(app.launcher == null ? getPackageManager().getDefaultActivityIcon()
                    : app.launcher.loadIcon(getPackageManager()));
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(36), dp(36));
            iconSize.rightMargin = dp(12);
            line.addView(icon, iconSize);
        }
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        line.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        text(copy, title, 16, INK, true);
        TextView summary = text(copy, detail, 14, MUTED, false);
        TextView arrow = text(line, "›", 23, GREEN, false);
        arrow.setPadding(dp(10), 0, dp(2), 0);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(line, new LinearLayout.LayoutParams(-1, -2));
        return summary;
    }

    private Switch settingSwitch(LinearLayout parent, String title, Runnable change) {
        Switch view = new Switch(this);
        view.setText(title);
        view.setTextSize(16);
        view.setTextColor(INK);
        view.setMinimumHeight(dp(52));
        view.setOnClickListener(button -> change.run());
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private Button button(LinearLayout parent, String title, Runnable action) {
        return addButton(parent, title, PALE_GREEN, GREEN, action);
    }

    private Button primary(LinearLayout parent, String title, Runnable action) {
        return addButton(parent, title, GREEN, SURFACE, action);
    }

    private Button addButton(LinearLayout parent, String title, int fill, int foreground, Runnable action) {
        Button view = control(title, fill, foreground, action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        parent.addView(view, params);
        return view;
    }

    Button control(String title, int fill, int foreground, Runnable action) {
        Button view = new Button(this);
        view.setAllCaps(false);
        view.setText(title);
        view.setTextSize(15);
        view.setTextColor(foreground);
        view.setMinHeight(dp(48));
        view.setPadding(dp(12), dp(9), dp(12), dp(9));
        view.setStateListAnimator(null);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22285d4e), rounded(fill, 12), null));
        if (action != null) view.setOnClickListener(button -> action.run());
        return view;
    }
}
