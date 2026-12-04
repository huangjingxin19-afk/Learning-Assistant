package cn.local.studyreminder;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.ResolveInfo;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

final class AppPicker {
    static final class Entry {
        final String pkg;
        final String label;
        final ResolveInfo launcher;
        boolean duplicateLabel;

        Entry(String pkg, String label, ResolveInfo launcher) {
            this.pkg = pkg;
            this.label = label;
            this.launcher = launcher;
        }
    }

    private final Activity activity;
    private final List<Entry> all;
    private final List<Entry> shown = new ArrayList<>();
    private final Set<String> selected;
    private final boolean multiple;

    private AppPicker(Activity activity, List<Entry> entries, Set<String> initial, boolean multiple) {
        this.activity = activity;
        all = new ArrayList<>(entries);
        Collator chinese = Collator.getInstance(Locale.SIMPLIFIED_CHINESE);
        all.sort((a, b) -> {
            int label = chinese.compare(a.label, b.label);
            return label == 0 ? a.pkg.compareTo(b.pkg) : label;
        });
        shown.addAll(all);
        selected = new LinkedHashSet<>(initial);
        this.multiple = multiple;
    }

    static void one(Activity activity, String title, List<Entry> entries, Consumer<Entry> next, Runnable closed) {
        new AppPicker(activity, entries, Collections.emptySet(), false)
                .show(title, false, chosen -> next.accept(chosen.get(0)), closed);
    }

    static void many(Activity activity, String title, List<Entry> entries, Set<String> initial,
                     boolean allowEmpty, Consumer<List<Entry>> next) {
        new AppPicker(activity, entries, initial, true).show(title, allowEmpty, next, () -> {});
    }

    private void show(String title, boolean allowEmpty, Consumer<List<Entry>> next, Runnable closed) {
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(16), dp(6), dp(16), 0);
        EditText search = new EditText(activity);
        search.setSingleLine();
        search.setHint("搜索 App 名称或包名");
        form.addView(search);
        ListView list = new ListView(activity);
        list.setAdapter(new Rows());
        form.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView empty = new TextView(activity);
        empty.setText("没有匹配的 App");
        empty.setPadding(dp(4), dp(8), 0, dp(8));
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        list.setVisibility(shown.isEmpty() ? View.GONE : View.VISIBLE);
        form.addView(empty);
        AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle(title)
                .setView(form).setNegativeButton("取消", null);
        if (multiple) builder.setPositiveButton("下一步", (dialog, which) -> {
            List<Entry> chosen = new ArrayList<>();
            for (Entry entry : all) if (selected.contains(entry.pkg)) chosen.add(entry);
            dialog.dismiss();
            next.accept(chosen);
        });
        AlertDialog dialog = builder.create();
        dialog.setOnDismissListener(ignored -> closed.run());
        list.setOnItemClickListener((parent, view, position, id) -> {
            Entry entry = shown.get(position);
            if (multiple) {
                if (!selected.remove(entry.pkg)) selected.add(entry.pkg);
                updateButton(dialog, allowEmpty);
                ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
            } else {
                next.accept(Collections.singletonList(entry));
                dialog.dismiss();
            }
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                String query = s.toString().trim().toLowerCase(Locale.ROOT);
                shown.clear();
                for (Entry entry : all) {
                    if (entry.label.toLowerCase(Locale.ROOT).contains(query) || entry.pkg.contains(query)) {
                        shown.add(entry);
                    }
                }
                empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
                list.setVisibility(shown.isEmpty() ? View.GONE : View.VISIBLE);
                ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
                list.setSelection(0);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        form.setFocusableInTouchMode(true);
        form.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        int height = activity.getResources().getConfiguration().screenHeightDp;
        int preferred = multiple ? height : Math.min(480, height);
        dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, dp(preferred));
        if (multiple) updateButton(dialog, allowEmpty);
    }

    private void updateButton(AlertDialog dialog, boolean allowEmpty) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("下一步（已选 " + selected.size() + "）");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(allowEmpty || !selected.isEmpty());
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Entry getItem(int position) { return shown.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            Row row = recycled instanceof Row ? (Row) recycled : new Row();
            Entry entry = getItem(position);
            row.icon.setImageDrawable(entry.launcher == null
                    ? activity.getPackageManager().getDefaultActivityIcon()
                    : entry.launcher.loadIcon(activity.getPackageManager()));
            row.name.setText(entry.label);
            row.detail.setText(entry.pkg);
            row.detail.setVisibility(entry.duplicateLabel ? View.VISIBLE : View.GONE);
            row.check.setChecked(selected.contains(entry.pkg));
            return row;
        }
    }

    private final class Row extends LinearLayout {
        final ImageView icon;
        final TextView name;
        final TextView detail;
        final CheckBox check;

        Row() {
            super(activity);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(52));
            setPadding(dp(4), dp(5), dp(4), dp(5));
            icon = new ImageView(activity);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, new LayoutParams(dp(34), dp(34)));
            LinearLayout labels = new LinearLayout(activity);
            labels.setOrientation(VERTICAL);
            labels.setPadding(dp(10), 0, dp(6), 0);
            name = new TextView(activity);
            name.setTextSize(16);
            detail = new TextView(activity);
            detail.setTextSize(12);
            labels.addView(name);
            labels.addView(detail);
            addView(labels, new LayoutParams(0, -2, 1));
            check = new CheckBox(activity);
            check.setClickable(false);
            check.setFocusable(false);
            check.setVisibility(multiple ? View.VISIBLE : View.GONE);
            addView(check);
        }
    }
}
