package cn.local.studyreminder;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class BackupFlow {
    private static final int EXPORT = 61, IMPORT = 62;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final ExecutorService FILES = Executors.newSingleThreadExecutor();
    static boolean restoring;

    private final MainActivity activity;
    private final SharedPreferences prefs;
    private final StatsTracker tracker;
    private AlertDialog progress;

    BackupFlow(MainActivity activity) {
        this.activity = activity;
        prefs = Reminders.prefs(activity);
        tracker = StatsTracker.get(activity);
    }

    void pick(boolean exporting) {
        if (progress != null) return;
        Intent intent = new Intent(exporting ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(exporting ? "application/json" : "*/*");
        if (exporting) intent.putExtra(Intent.EXTRA_TITLE, "学习助手备份-" + LocalDate.now() + ".json");
        try {
            activity.startActivityForResult(intent, exporting ? EXPORT : IMPORT);
        } catch (ActivityNotFoundException missing) {
            tell("设备上没有可用的文件选择器");
        }
    }

    boolean result(int request, int result, Intent intent) {
        if (request != EXPORT && request != IMPORT) return false;
        if (result != Activity.RESULT_OK || intent == null || intent.getData() == null) return true;
        Uri uri = intent.getData();
        if (request == EXPORT) export(uri);
        else preview(uri);
        return true;
    }

    private void export(Uri uri) {
        busy("正在导出备份…");
        tracker.backup(backup -> {
            if (backup == null) {
                dismiss();
                tell("无法读取备份数据");
                return;
            }
            FILES.execute(() -> {
                boolean saved = false;
                byte[] data = backup.file.toString().getBytes(StandardCharsets.UTF_8);
                if (data.length <= MAX_BYTES) {
                    try (OutputStream stream = activity.getContentResolver().openOutputStream(uri, "wt")) {
                        if (stream == null) throw new IOException("Missing output");
                        stream.write(data);
                    } catch (IOException | RuntimeException failure) {
                        activity.runOnUiThread(() -> {
                            dismiss();
                            tell("导出失败，请检查保存位置");
                        });
                        return;
                    }
                    saved = true;
                }
                boolean success = saved;
                activity.runOnUiThread(() -> {
                    dismiss();
                    tell(success ? "已导出备份" : "备份文件超过 8 MB，无法导出");
                });
            });
        });
    }

    private void preview(Uri uri) {
        busy("正在校验备份…");
        FILES.execute(() -> {
            BackupData backup;
            try (InputStream stream = activity.getContentResolver().openInputStream(uri)) {
                if (stream == null) throw new IOException("Missing input");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                for (int read; (read = stream.read(chunk)) != -1;) {
                    if (bytes.size() + read > MAX_BYTES) throw new IOException("Backup too large");
                    bytes.write(chunk, 0, read);
                }
                backup = BackupData.parse(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            } catch (Exception failure) {
                activity.runOnUiThread(() -> {
                    dismiss();
                    tell("无法导入：文件无法读取、已损坏或格式不受支持");
                });
                return;
            }
            activity.runOnUiThread(() -> {
                dismiss();
                if (activity.isFinishing() || activity.isDestroyed()) return;
                new AlertDialog.Builder(activity).setTitle("恢复备份")
                        .setMessage("文件包含 " + backup.days.length() + " 天统计、" + backup.activity.length()
                                + " 段活动明细、" + backup.appUsage.length() + " 条 App 用量、" + backup.ruleCount()
                                + " 条 App 规则，以及星座进度和设置。恢复会替换本机这些数据，并关闭后台提醒和悬浮按钮。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("替换并恢复", (dialog, which) -> replace(backup)).show();
            });
        });
    }

    private void replace(BackupData backup) {
        if (prefs.contains(StudyTimer.TRANSITION) || prefs.getInt(StudyTimer.PHASE, StudyTimer.IDLE) != StudyTimer.IDLE) {
            tell("请结束本轮计时后再恢复备份");
            return;
        }
        restoring = true;
        activity.stopService(new Intent(activity, UsageMonitor.class));
        activity.stopService(new Intent(activity, FloatingStudyService.class));
        Reminders.cancelJumps(activity);
        busy("正在恢复备份…");
        tracker.restore(backup, done -> {
            restoring = false;
            dismiss();
            if (!done && recoverIfNeeded()) return;
            tell(done ? "已恢复备份" : "恢复失败，请重试");
            activity.refreshAfterBackup();
        });
    }

    boolean recoverIfNeeded() {
        if (!prefs.contains(BackupData.PENDING) && !restoring) return false;
        if (progress != null) return true;
        restoring = true;
        busy("正在完成上次备份恢复…");
        tracker.recoverRestore(done -> {
            restoring = false;
            dismiss();
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (done) activity.refreshAfterBackup();
            else new AlertDialog.Builder(activity).setTitle("恢复尚未完成").setCancelable(false)
                    .setMessage("无法保存恢复的设置。请重试。")
                    .setPositiveButton("重试", (dialog, which) -> recoverIfNeeded())
                    .setNegativeButton("关闭应用", (dialog, which) -> activity.finish()).show();
        });
        return true;
    }

    private void busy(String message) {
        if (!activity.isFinishing() && !activity.isDestroyed()) {
            progress = new AlertDialog.Builder(activity).setMessage(message).setCancelable(false).show();
        }
    }

    void dismiss() {
        if (progress != null) progress.dismiss();
        progress = null;
    }

    private void tell(String message) {
        Toast.makeText(activity.getApplicationContext(), message, Toast.LENGTH_LONG).show();
    }
}
