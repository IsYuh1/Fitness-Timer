package app.workouttimer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;

public final class MainActivity extends Activity {
    static final int BG = 0xff101511;
    static final int PANEL = 0xff1b241c;
    static final int RAISED = 0xff263328;
    static final int LINE = 0xff334538;
    static final int TEXT = 0xfff0f6ef;
    static final int MUTED = 0xffb5c4b6;
    static final int ACCENT = 0xffcbfa72;

    private static final int CSV = 110;
    private static final int BACKUP = 111;
    private static final int IMPORT = 112;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::updateClock;
    private WorkoutStore store;
    private LinearLayout root;
    private LinearLayout body;
    private LinearLayout nav;
    private ScrollView scroll;
    private TextView title;
    private TextView clock;
    private Button back;
    private int tab;
    private Training.Plan presetEdit;
    private int presetIndex = -1;
    private Training.Workout historyDetail;
    private boolean resetScroll;
    private boolean timerStartFailed;
    private OnBackInvokedCallback backCallback;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = WorkoutStore.get(this);
        tab = saved == null ? 0 : saved.getInt("tab");
        buildShell();
        render();
    }

    @Override protected void onStart() {
        super.onStart();
        store.listener = this::render;
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        if (store.rest() != null) syncTimer();
    }

    @Override protected void onStop() {
        store.listener = null;
        handler.removeCallbacks(tick);
        super.onStop();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        navigate(0);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
        }
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (presetEdit != null) {
            leavePreset();
        } else if (historyDetail != null) {
            navigate(2);
        } else if (tab != 0) {
            navigate(0);
        } else {
            super.onBackPressed();
        }
    }

    private void buildShell() {
        root = column();
        root.setBackgroundColor(BG);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                root.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            } else {
                root.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        if (Build.VERSION.SDK_INT < 35) getWindow().setStatusBarColor(BG);
        root.requestApplyInsets();

        LinearLayout toolbar = row();
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(20), dp(10), dp(14), dp(8));
        back = button("‹", false, this::onBackPressed);
        back.setContentDescription("返回");
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        title = text("", 27, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button settings = button("设置", false, this::settings);
        toolbar.addView(settings, new LinearLayout.LayoutParams(-2, dp(48)));
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        body = column();
        body.setPadding(dp(20), dp(8), dp(20), dp(28));
        scroll.addView(body, new FrameLayout.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        View divider = new View(this);
        divider.setBackgroundColor(LINE);
        root.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        nav = row();
        nav.setPadding(dp(8), dp(4), dp(8), dp(6));
        nav.setBackgroundColor(0xff181f18);
        root.addView(nav, new LinearLayout.LayoutParams(-1, -2));
    }

    private void render() {
        int previousScroll = resetScroll ? 0 : scroll.getScrollY();
        resetScroll = false;
        clock = null;
        body.removeAllViews();
        String[] tabs = {"今日训练", "预设训练", "历史训练", "导出数据"};
        title.setText(presetEdit != null ? (presetIndex < 0 ? "新建预设" : "编辑预设")
                : historyDetail != null ? "训练详情" : tabs[tab]);
        back.setVisibility(presetEdit != null || historyDetail != null ? View.VISIBLE : View.GONE);
        if (Build.VERSION.SDK_INT >= 33) {
            if (tab != 0 && backCallback == null) {
                backCallback = this::onBackPressed;
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
            } else if (tab == 0 && backCallback != null) {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
                backCallback = null;
            }
        }
        nav.removeAllViews();
        for (int i = 0; i < tabs.length; i++) {
            int selectedTab = i;
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(2), dp(6), dp(2), dp(5));
            item.setMinimumHeight(dp(58));
            item.setSelected(tab == i);
            item.setContentDescription(tabs[i]);
            item.setClickable(true);
            item.setFocusable(true);
            item.setBackground(touch(tab == i ? RAISED : Color.TRANSPARENT, 17));
            item.setOnClickListener(v -> navigate(selectedTab));
            TabIcon icon = new TabIcon(this, i, tab == i ? ACCENT : MUTED);
            item.addView(icon, new LinearLayout.LayoutParams(dp(23), dp(23)));
            TextView label = text(tabs[i], 11, tab == i ? ACCENT : MUTED, tab == i);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            place(item, label, 4);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
            params.setMargins(dp(2), 0, dp(2), 0);
            nav.addView(item, params);
        }
        if (store.state.keepScreenOn && tab == 0 && store.state.active != null) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (store.unavailable() && tab != 3) {
            notice("无法读取本地记录", "已有备份可在「导出数据」中恢复。");
        } else {
            switch (tab) {
                case 0 -> today();
                case 1 -> presets();
                case 2 -> history();
                case 3 -> exportPage();
            }
        }
        scroll.post(() -> scroll.scrollTo(0, previousScroll));
        updateClock();
    }

    private void navigate(int destination) {
        if (presetEdit != null && destination != tab) {
            confirm("离开预设编辑？", "本次修改会丢失。", "离开", () -> switchTab(destination));
            return;
        }
        if (destination != tab || historyDetail != null) switchTab(destination);
    }

    private void switchTab(int destination) {
        presetEdit = null;
        historyDetail = null;
        tab = destination;
        resetScroll = true;
        render();
    }

    private void today() {
        Training.Workout active = store.state.active;
        if (active != null) {
            workout(active);
            return;
        }
        Training.Plan plan = store.state.draft;
        LinearLayout hero = card(body, RAISED, 2);
        place(hero, text(DAY.format(Instant.now().atZone(ZoneId.systemDefault())), 13, ACCENT, true), 0);
        place(hero, text(plan.name, 25, TEXT, true), 8);
        String summary = plan.movements.isEmpty() ? "添加你的第一个动作，设置组数和间歇。"
                : count(plan.movements.size(), plan.totalSets()) + " · 计划休息 " + duration(plan.restSeconds());
        place(hero, text(summary, 14, MUTED, false), 8);
        if (!plan.movements.isEmpty()) {
            place(hero, button("开始训练", true, () -> startWorkout(plan)), 14);
        }
        planRows(plan, true);
    }

    private void planRows(Training.Plan plan, boolean persist) {
        if (plan.movements.size() > 0) {
            LinearLayout section = row();
            section.setGravity(Gravity.CENTER_VERTICAL);
            section.addView(text("动作", 19, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
            section.addView(button("添加动作", false, () -> editMovement(plan, -1, persist)));
            place(body, section, 16);
        }
        for (int i = 0; i < plan.movements.size(); i++) {
            int index = i;
            Training.Movement movement = plan.movements.get(i);
            LinearLayout item = card(body, PANEL, 9);
            place(item, text(movement.name, 18, TEXT, true), 0);
            String details = movement.sets + " 组 · " + weightLabel(movement.weight) + " × " + movement.reps + " 次";
            if (movement.sets > 1) {
                details += movement.rest.uniform ? " · " + duration(movement.rest.common) + " 休息" : " · 自定义休息";
            }
            place(item, text(details, 13, MUTED, false), 5);
            actions(item, "编辑", () -> editMovement(plan, index, persist), "更多",
                    () -> movementMenu(plan, index, persist));
        }
        if (plan.movements.isEmpty()) {
            place(body, button("＋ 添加动作", true, () -> editMovement(plan, -1, persist)), 16);
        }
        if (plan.movements.size() >= 2) {
            place(body, button("动作间歇设置", false, () -> editBigRest(plan, persist)), 12);
        }
        if (persist && !plan.movements.isEmpty()) {
            actions(body, "更改训练名称", () -> nameDialog("训练名称", plan.name,
                    name -> change(() -> plan.name = name)), "存为预设", () -> savePreset(plan));
        }
    }

    private void workout(Training.Workout active) {
        Training.Position position = active.position(active.entries.size());
        int done = active.entries.size();
        LinearLayout header = card(body, PANEL, 2);
        place(header, text(active.plan.name, 16, TEXT, true), 0);
        place(header, text("已完成 " + done + " / " + active.plan.totalSets() + " 组", 13, MUTED, false), 5);
        Training.Rest rest = active.rest;
        LinearLayout hero = card(body, RAISED, 12);
        if (position == null) {
            place(hero, text("计划组数已完成", 24, TEXT, true), 0);
            place(hero, button("保存训练记录", true, () -> finishWorkout(active)), 14);
        } else {
            Training.Movement movement = active.plan.movements.get(position.movement());
            if (rest != null) {
                place(hero, text(rest.paused > 0 ? "间歇已暂停"
                        : rest.betweenMovements ? "动作间歇" : "组间休息", 16, ACCENT, true), 0);
                clock = text(RestService.format(store.remaining(rest)), 61, ACCENT, true);
                clock.setTypeface(Typeface.create("monospace", Typeface.BOLD));
                place(hero, clock, 5);
                place(hero, text("接下来 · " + movement.name + " 第 " + (position.set() + 1) + " 组",
                        15, TEXT, false), 4);
                actions(hero, rest.paused > 0 ? "继续" : "暂停", () -> restAction("toggle"),
                        "＋15 秒", () -> restAction("extend"));
                place(hero, button("跳过休息", true, () -> restAction("skip")), 8);
            } else {
                place(hero, text("第 " + (position.set() + 1) + " / " + movement.sets + " 组",
                        14, ACCENT, true), 0);
                place(hero, text(movement.name, 26, TEXT, true), 6);
                if (!movement.note.isEmpty()) place(hero, text(movement.note, 14, MUTED, false), 6);
                Training.SetEntry prior = position.set() > 0 ? active.last() : null;
                EditText weight = input(number(prior == null ? movement.weight : prior.weight),
                        InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 10);
                EditText reps = input(Integer.toString(prior == null ? movement.reps : prior.reps),
                        InputType.TYPE_CLASS_NUMBER, 3);
                inputPair(hero, "重量（kg）", weight, "次数", reps);
                place(hero, button("完成当前组", true, () -> {
                    try {
                        double value = weightValue(weight);
                        int times = repValue(reps);
                        closeKeyboard(weight);
                        if (run(() -> store.complete(value, times))) {
                            syncTimer();
                        }
                    } catch (NumberFormatException e) {
                        toast("重量须为 0–9999 kg，次数须为 1–999。");
                    }
                }), 13);
            }
        }
        if (done > 0) {
            place(body, button("撤销上一组", false, () -> confirm("撤销上一组？",
                    "该组记录及其间歇将被移除。", "撤销", () -> {
                        if (change(active::undo)) syncTimer();
                    })), 11);
        }
        if (position != null) {
            place(body, button(done > 0 ? "提前结束并保存" : "退出训练", false,
                    () -> confirm(done > 0 ? "提前结束训练？" : "退出本次训练？",
                            done > 0 ? "已完成的组会保存到历史训练。" : "动作计划仍会保留在今日训练。",
                            done > 0 ? "结束并保存" : "退出", () -> finishWorkout(active))), 8);
        }
    }

    private void startWorkout(Training.Plan plan) {
        if (plan.movements.isEmpty()) return;
        resetScroll = true;
        if (change(() -> store.state.active = new Training.Workout(plan.copy(), System.currentTimeMillis()))) {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
            }
        }
    }

    private void finishWorkout(Training.Workout active) {
        resetScroll = true;
        if (change(() -> {
            if (!active.entries.isEmpty()) {
                if (active.rest != null) {
                    long left = store.remaining(active.rest);
                    active.endRest(left, left > 0);
                }
                active.ended = System.currentTimeMillis();
                store.state.history.add(0, active);
            }
            store.state.active = null;
        })) {
            syncTimer();
            if (!active.entries.isEmpty()) toast("训练记录已保存");
        }
    }

    private void updateClock() {
        handler.removeCallbacks(tick);
        Training.Rest rest = store.rest();
        if (clock == null || rest == null) return;
        long remaining = store.remaining(rest);
        clock.setText(RestService.format(remaining));
        if (timerStartFailed && rest.paused == 0 && remaining == 0) {
            run(() -> store.controlRest(rest.id, "expire"));
            return;
        }
        if (rest.paused == 0) handler.postDelayed(tick, remaining == 0 ? 250 : remaining % 1000 + 40);
    }

    private void restAction(String action) {
        Training.Rest rest = store.rest();
        if (rest != null && run(() -> store.controlRest(rest.id, action))) syncTimer();
    }

    private void syncTimer() {
        try {
            RestService.refresh(this);
            timerStartFailed = false;
        } catch (IllegalStateException | SecurityException e) {
            timerStartFailed = true;
            toast("系统暂未允许后台计时。可在应用内继续计时。");
        }
    }

    private void presets() {
        if (presetEdit != null) {
            LinearLayout header = card(body, PANEL, 2);
            place(header, text(presetEdit.name, 23, TEXT, true), 0);
            place(header, button("更改预设名称", false, () ->
                    nameDialog("预设名称", presetEdit.name, name -> {
                        presetEdit.name = name;
                        render();
                    })), 10);
            planRows(presetEdit, false);
            place(body, button("保存预设", true, this::commitPreset), 16);
            return;
        }
        place(body, button("＋ 新建训练计划", true, () -> openPreset(-1)), 2);
        if (store.state.presets.isEmpty()) {
            notice("还没有预设", "今日训练里的动作可以保存为预设，以后直接载入。");
        }
        for (int i = 0; i < store.state.presets.size(); i++) {
            int index = i;
            Training.Plan plan = store.state.presets.get(i);
            LinearLayout item = card(body, PANEL, 12);
            place(item, text(plan.name, 20, TEXT, true), 0);
            place(item, text(count(plan.movements.size(), plan.totalSets()), 14, MUTED, false), 5);
            actions(item, "载入今日训练", () -> loadPreset(plan), "管理",
                    () -> new AlertDialog.Builder(this).setTitle(plan.name)
                            .setItems(new String[]{"编辑", "复制为新预设", "删除"}, (d, which) -> {
                                if (which == 0) openPreset(index);
                                if (which == 1) savePreset(plan);
                                if (which == 2) confirm("删除预设？", plan.name, "删除",
                                        () -> change(() -> store.state.presets.remove(index)));
                            }).show());
        }
    }

    private void openPreset(int index) {
        presetIndex = index;
        presetEdit = index < 0 ? new Training.Plan("新训练计划") : store.state.presets.get(index).copy();
        resetScroll = true;
        render();
    }

    private void leavePreset() {
        confirm("离开预设编辑？", "本次修改会丢失。", "离开", () -> switchTab(1));
    }

    private void commitPreset() {
        Training.Plan plan = presetEdit;
        if (plan.movements.isEmpty()) {
            toast("请先添加至少一个动作。");
            return;
        }
        if (change(() -> {
            if (presetIndex < 0) store.state.presets.add(plan);
            else store.state.presets.set(presetIndex, plan);
        })) {
            switchTab(1);
            toast("预设已保存");
        }
    }

    private void loadPreset(Training.Plan plan) {
        if (store.state.active != null) {
            toast("请先结束当前训练。");
            return;
        }
        Runnable load = () -> {
            if (change(() -> store.state.draft = plan.copy())) switchTab(0);
        };
        if (store.state.draft.movements.isEmpty()) load.run();
        else confirm("替换今日动作计划？", "将载入「" + plan.name + "」。", "载入", load);
    }

    private void savePreset(Training.Plan plan) {
        nameDialog("存为预设", plan.name, name -> {
            Training.Plan copy = plan.copy();
            copy.name = name;
            if (change(() -> store.state.presets.add(copy))) toast("预设已保存");
        });
    }

    private void history() {
        if (historyDetail != null) {
            workoutDetail(historyDetail);
            return;
        }
        if (store.state.history.isEmpty()) {
            notice("还没有训练记录", "保存本次训练后，可以在这里查看每组重量、次数和间歇。");
            return;
        }
        for (Training.Workout workout : store.state.history) {
            LinearLayout item = card(body, PANEL, 8);
            item.setFocusable(true);
            item.setOnClickListener(v -> {
                historyDetail = workout;
                resetScroll = true;
                render();
            });
            item.setBackground(touch(PANEL, 18));
            place(item, text(workout.plan.name, 20, TEXT, true), 0);
            place(item, text(stamp(workout.started, DAY) + " · " + stamp(workout.started, TIME),
                    13, MUTED, false), 8);
            place(item, text(workout.entries.size() + " 组 · " + sessionDuration(workout),
                    14, ACCENT, true), 6);
        }
    }

    private void workoutDetail(Training.Workout workout) {
        LinearLayout header = card(body, RAISED, 2);
        place(header, text(workout.plan.name, 25, TEXT, true), 0);
        place(header, text(stamp(workout.started, DAY) + " · " + sessionDuration(workout),
                14, MUTED, false), 6);
        LinearLayout group = null;
        int shown = -1;
        for (int i = 0; i < workout.entries.size(); i++) {
            Training.Position position = workout.position(i);
            Training.SetEntry entry = workout.entries.get(i);
            if (shown != position.movement()) {
                shown = position.movement();
                group = card(body, PANEL, 12);
                place(group, text(workout.plan.movements.get(shown).name, 19, TEXT, true), 0);
            }
            place(group, text("第 " + (position.set() + 1) + " 组 · " + weightLabel(entry.weight)
                    + " × " + entry.reps + " 次", 15, TEXT, false), 9);
            if (entry.plannedRest > 0) {
                String label = entry.restResult.equals("skipped") ? "已跳过 · 计时 " : "计时 ";
                place(group, text(label + duration(Math.round(entry.actualRest / 1000.0))
                        + " / 计划 " + duration(entry.plannedRest), 13, MUTED, false), 3);
            }
        }
        actions(body, "存为预设", () -> savePreset(workout.plan), "删除记录",
                () -> confirm("删除这条训练？", workout.plan.name, "删除", () -> {
                    historyDetail = null;
                    if (!change(() -> store.state.history.remove(workout))) {
                        historyDetail = workout;
                        render();
                    }
                }));
    }

    private void editMovement(Training.Plan plan, int index, boolean persist) {
        if (index < 0 && plan.movements.size() >= Training.MAX_MOVEMENTS) {
            toast("一个计划最多可添加 " + Training.MAX_MOVEMENTS + " 个动作。");
            return;
        }
        Training.Movement movement;
        try {
            movement = index < 0 ? new Training.Movement("")
                    : Training.Movement.read(plan.movements.get(index).json());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        LinearLayout form = column();
        AutoCompleteTextView name = new AutoCompleteTextView(this);
        styleInput(name, movement.name, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 80);
        name.setSingleLine(true);
        name.setThreshold(1);
        name.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, movementNames()));
        labeled(form, "动作名称", name, 0);

        NumberPicker sets = picker(1, Training.MAX_SETS, movement.sets);
        LinearLayout setRow = row();
        setRow.setGravity(Gravity.CENTER_VERTICAL);
        setRow.addView(text("训练组数", 16, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        setRow.addView(sets, new LinearLayout.LayoutParams(dp(86), dp(120)));
        place(form, setRow, 2);

        EditText weight = input(number(movement.weight),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 10);
        EditText reps = input(Integer.toString(movement.reps), InputType.TYPE_CLASS_NUMBER, 3);
        inputPair(form, "初始重量（kg）", weight, "初始次数", reps);
        EditText note = input(movement.note, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 300);
        note.setSingleLine(false);
        note.setMaxLines(3);
        labeled(form, "动作备注", note, 12);

        LinearLayout intervals = column();
        place(form, intervals, 12);
        Runnable redraw = () -> drawBreaks(intervals, "组间间歇", movement.rest,
                movement.sets - 1, i -> "第 " + (i + 1) + " 组结束后");
        sets.setOnValueChangedListener((picker, oldValue, newValue) -> {
            movement.sets = newValue;
            movement.rest.resize(newValue - 1);
            redraw.run();
        });
        redraw.run();
        submitDialog(index < 0 ? "添加动作" : "编辑动作", form, "保存", () -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) {
                name.setError("请输入动作名称");
                return false;
            }
            try {
                movement.weight = weightValue(weight);
                movement.reps = repValue(reps);
            } catch (NumberFormatException e) {
                toast("重量须为 0–9999 kg，次数须为 1–999。");
                return false;
            }
            movement.name = value;
            movement.note = note.getText().toString().trim();
            return editPlan(persist, () -> {
                if (index < 0) plan.add(movement);
                else plan.movements.set(index, movement);
            });
        });
    }

    private void movementMenu(Training.Plan plan, int index, boolean persist) {
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> operations = new ArrayList<>();
        if (index > 0) {
            labels.add("上移");
            operations.add(() -> editPlan(persist, () -> java.util.Collections.swap(plan.movements,
                    index, index - 1)));
        }
        if (index + 1 < plan.movements.size()) {
            labels.add("下移");
            operations.add(() -> editPlan(persist, () -> java.util.Collections.swap(plan.movements,
                    index, index + 1)));
        }
        labels.add("移除");
        operations.add(() -> confirm("移除动作？", plan.movements.get(index).name, "移除",
                () -> editPlan(persist, () -> plan.remove(index))));
        new AlertDialog.Builder(this).setTitle(plan.movements.get(index).name)
                .setItems(labels.toArray(new String[0]), (d, which) -> operations.get(which).run())
                .show();
    }

    private void editBigRest(Training.Plan plan, boolean persist) {
        Training.Breaks copy;
        try {
            copy = Training.Breaks.read(plan.rest.json(), plan.movements.size() - 1);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        LinearLayout form = column();
        drawBreaks(form, "动作间歇", copy, plan.movements.size() - 1,
                index -> plan.movements.get(index).name + " → " + plan.movements.get(index + 1).name);
        submitDialog("动作间歇设置", form, "保存", () -> editPlan(persist, () -> plan.rest = copy));
    }

    private void drawBreaks(LinearLayout view, String title, Training.Breaks breaks,
            int count, java.util.function.IntFunction<String> label) {
        view.removeAllViews();
        place(view, text(title, 16, TEXT, true), 0);
        if (count == 0) {
            place(view, text("当前只有一组。", 14, MUTED, false), 6);
            return;
        }
        Runnable refresh = () -> drawBreaks(view, title, breaks, count, label);
        CheckBox uniform = check("间歇时间一致", breaks.uniform);
        place(view, uniform, 2);
        uniform.setOnCheckedChangeListener((button, checked) -> {
            breaks.uniform = checked;
            refresh.run();
        });
        if (breaks.uniform) {
            place(view, button("统一间歇 · " + RestService.format(breaks.common * 1000L), false,
                    () -> timeDialog("统一间歇", breaks.common, value -> {
                        if (breaks.values.stream().allMatch(seconds -> seconds == breaks.common)) {
                            java.util.Collections.fill(breaks.values, value);
                        }
                        breaks.common = value;
                        refresh.run();
                    })), 5);
        } else {
            for (int i = 0; i < count; i++) {
                int index = i;
                String text = label.apply(i);
                int seconds = breaks.values.get(i);
                place(view, button(text + " · " + RestService.format(seconds * 1000L), false,
                        () -> timeDialog(text, seconds, value -> {
                            breaks.values.set(index, value);
                            refresh.run();
                        })), 5);
            }
        }
    }

    private void timeDialog(String title, int value, java.util.function.IntConsumer receive) {
        LinearLayout form = column();
        NumberPicker minutes = picker(0, 59, value / 60);
        NumberPicker seconds = picker(0, 59, value % 60);
        minutes.setFormatter(v -> String.format(Locale.ROOT, "%02d", v));
        seconds.setFormatter(v -> String.format(Locale.ROOT, "%02d", v));
        inputPair(form, "分钟", minutes, "秒", seconds);
        submitDialog(title, form, "确定", () -> {
            minutes.clearFocus();
            seconds.clearFocus();
            receive.accept(minutes.getValue() * 60 + seconds.getValue());
            return true;
        });
    }

    private ArrayList<String> movementNames() {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (Training.Movement movement : store.state.draft.movements) names.add(movement.name);
        for (Training.Plan plan : store.state.presets) {
            for (Training.Movement movement : plan.movements) names.add(movement.name);
        }
        for (Training.Workout workout : store.state.history) {
            for (Training.Movement movement : workout.plan.movements) names.add(movement.name);
        }
        return new ArrayList<>(names);
    }

    private void settings() {
        LinearLayout form = column();
        CheckBox vibrate = check("间歇结束时震动", store.state.vibrate);
        CheckBox sound = check("间歇结束时播放提示音", store.state.sound);
        CheckBox keep = check("训练时保持屏幕常亮", store.state.keepScreenOn);
        place(form, vibrate, 0);
        place(form, sound, 0);
        place(form, keep, 0);
        place(form, text("通知权限控制锁屏倒计时和间歇提醒。", 14, MUTED, false), 10);
        place(form, button("打开系统通知设置", false, () ->
                launchSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)), 8);
        if (Build.VERSION.SDK_INT >= 36) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            String status = manager.canPostPromotedNotifications() ? "系统允许实时更新" : "系统当前限制实时更新";
            place(form, text(status + "。状态栏胶囊由手机系统决定。", 14, MUTED, false), 10);
            place(form, button("打开实时更新设置", false, () ->
                    launchSettings(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)), 8);
        }
        submitDialog("设置", form, "保存", () -> change(() -> {
            store.state.vibrate = vibrate.isChecked();
            store.state.sound = sound.isChecked();
            store.state.keepScreenOn = keep.isChecked();
        }));
    }

    private void launchSettings(String action) {
        try {
            startActivity(new Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } catch (android.content.ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        }
    }

    private void exportPage() {
        LinearLayout csv = card(body, PANEL, 2);
        place(csv, text("训练记录", 20, TEXT, true), 0);
        place(csv, text(store.state.history.size() + " 次训练。CSV 每行记录一组，可在 Excel 中打开。",
                14, MUTED, false), 8);
        if (!store.unavailable()) {
            place(csv, button("导出 CSV", true, () -> createDocument(CSV, "text/csv", "csv")), 14);
        }
        LinearLayout backup = card(body, PANEL, 12);
        place(backup, text("完整备份", 20, TEXT, true), 0);
        place(backup, text("JSON 包含训练记录、预设、今日计划、训练进度和设置。",
                14, MUTED, false), 8);
        if (!store.unavailable()) {
            place(backup, button("导出 JSON 备份", false,
                    () -> createDocument(BACKUP, "application/json", "json")), 14);
        }
        place(backup, button("从 JSON 恢复", false, () -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, IMPORT);
        }), 8);
    }

    private void createDocument(int code, String type, String extension) {
        String day = Instant.now().atZone(ZoneId.systemDefault()).toLocalDate().toString();
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type).putExtra(Intent.EXTRA_TITLE, "健身计时-" + day + "." + extension);
        startActivityForResult(intent, code);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == IMPORT) {
            new Thread(() -> readBackup(uri), "backup-read").start();
        } else if (request == CSV || request == BACKUP) {
            String output = request == CSV ? store.state.csv() : store.state.json().toString();
            new Thread(() -> {
                try (OutputStream stream = getContentResolver().openOutputStream(uri, "wt")) {
                    if (stream == null) throw new IOException("No destination");
                    stream.write(output.getBytes(StandardCharsets.UTF_8));
                    stream.flush();
                } catch (IOException | SecurityException e) {
                    runOnUiThread(() -> toast("导出失败，请检查目标文件夹。"));
                    return;
                }
                runOnUiThread(() -> toast("文件已导出"));
            }, "backup-write").start();
        }
    }

    private void readBackup(Uri uri) {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Empty input");
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] bytes = new byte[8192];
            int count;
            while ((count = input.read(bytes)) != -1) {
                if (buffer.size() + count > 32 * 1024 * 1024) throw new IOException("Backup too large");
                buffer.write(bytes, 0, count);
            }
            WorkoutStore.State restored = WorkoutStore.State.read(
                    new String(buffer.toByteArray(), StandardCharsets.UTF_8));
            if (restored.active != null && restored.active.rest != null) {
                restored.active.rest.boot = -1;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                confirm("恢复这份备份？", "备份包含 " + restored.history.size() + " 次训练和 "
                        + restored.presets.size() + " 个预设。恢复会覆盖手机上的现有训练数据。",
                        "恢复", () -> {
                            historyDetail = null;
                            presetEdit = null;
                            if (run(() -> store.restore(restored))) {
                                syncTimer();
                                toast("备份已恢复");
                            }
                        });
            });
        } catch (IOException | JSONException | SecurityException e) {
            runOnUiThread(() -> toast("读取失败，请选择本应用导出的 JSON 备份。"));
        }
    }

    private void nameDialog(String title, String current, java.util.function.Consumer<String> receive) {
        EditText name = input(current, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 80);
        LinearLayout form = column();
        place(form, name, 0);
        submitDialog(title, form, "保存", () -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) {
                name.setError("请输入名称");
                return false;
            }
            receive.accept(value);
            return true;
        });
    }

    private boolean editPlan(boolean persist, Runnable edit) {
        if (persist) return change(edit);
        edit.run();
        render();
        return true;
    }

    private boolean change(Runnable edit) {
        return run(() -> store.change(edit));
    }

    private boolean run(IoAction edit) {
        try {
            edit.run();
            return true;
        } catch (IOException e) {
            render();
            toast("无法写入本地数据，请检查手机存储空间。");
            return false;
        }
    }

    @FunctionalInterface private interface IoAction {
        void run() throws IOException;
    }

    private void submitDialog(String title, LinearLayout form, String label,
            java.util.function.BooleanSupplier submit) {
        form.setPadding(dp(22), dp(8), dp(22), dp(12));
        ScrollView frame = new ScrollView(this);
        frame.setFillViewport(false);
        frame.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(frame)
                .setNegativeButton("取消", null).setPositiveButton(label, null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (submit.getAsBoolean()) dialog.dismiss();
        });
    }

    private void confirm(String title, String detail, String label, Runnable action) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(detail)
                .setNegativeButton("取消", null).setPositiveButton(label, (d, which) -> action.run()).show();
    }

    private void notice(String title, String message) {
        LinearLayout card = card(body, PANEL, 12);
        place(card, text(title, 20, TEXT, true), 0);
        place(card, text(message, 14, MUTED, false), 8);
    }

    private LinearLayout card(LinearLayout container, int color, int margin) {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(15), dp(16), dp(15));
        card.setBackground(background(color, 18));
        place(container, card, margin);
        return card;
    }

    private void labeled(LinearLayout target, String label, View view, int margin) {
        TextView caption = text(label, 14, MUTED, true);
        if (view.getId() == View.NO_ID) view.setId(View.generateViewId());
        caption.setLabelFor(view.getId());
        place(target, caption, margin);
        place(target, view, 4);
    }

    private void inputPair(LinearLayout target, String leftLabel, View leftView, String rightLabel, View rightView) {
        LinearLayout fields = row();
        LinearLayout left = column();
        LinearLayout right = column();
        labeled(left, leftLabel, leftView, 0);
        labeled(right, rightLabel, rightView, 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginEnd(dp(10));
        fields.addView(left, params);
        fields.addView(right, new LinearLayout.LayoutParams(0, -2, 1));
        place(target, fields, 12);
    }

    private void actions(LinearLayout parent, String left, Runnable leftAction, String right, Runnable rightAction) {
        LinearLayout actions = row();
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginEnd(dp(8));
        actions.addView(button(left, false, leftAction), params);
        actions.addView(button(right, false, rightAction), new LinearLayout.LayoutParams(0, -2, 1));
        place(parent, actions, 8);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        return layout;
    }

    private void place(LinearLayout target, View item, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        target.addView(item, params);
    }

    private TextView text(String label, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return text;
    }

    private Button button(String label, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTextColor(primary ? 0xff18240c : TEXT);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setMinHeight(dp(48));
        button.setMinimumWidth(0);
        button.setMinWidth(0);
        button.setPadding(dp(8), dp(8), dp(8), dp(8));
        button.setBackground(touch(primary ? ACCENT : RAISED, 12));
        button.setStateListAnimator(null);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private CheckBox check(String label, boolean enabled) {
        CheckBox box = new CheckBox(this);
        box.setMinHeight(dp(48));
        box.setText(label);
        box.setTextColor(TEXT);
        box.setChecked(enabled);
        return box;
    }

    private EditText input(String value, int kind, int limit) {
        EditText input = new EditText(this);
        styleInput(input, value, kind, limit);
        return input;
    }

    private void styleInput(EditText input, String value, int kind, int limit) {
        input.setSingleLine((kind & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0);
        input.setInputType(kind);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        input.setText(value);
        input.setTextSize(16);
        input.setTextColor(TEXT);
        input.setPadding(dp(12), dp(9), dp(12), dp(9));
        input.setMinHeight(dp(48));
        input.setBackground(background(PANEL, 10));
        input.setSelectAllOnFocus(true);
    }

    private NumberPicker picker(int min, int max, int value) {
        NumberPicker picker = new NumberPicker(this);
        picker.setMinValue(min);
        picker.setMaxValue(max);
        picker.setValue(value);
        picker.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        return picker;
    }

    private GradientDrawable background(int fill, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private RippleDrawable touch(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x25ffffff),
                background(fill, radius), background(Color.WHITE, radius));
    }

    private void closeKeyboard(View input) {
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    private static double weightValue(EditText view) {
        double value = Double.parseDouble(view.getText().toString().trim().replace(',', '.'));
        if (!Double.isFinite(value) || value < 0 || value > 9999) throw new NumberFormatException();
        return value;
    }

    private static int repValue(EditText view) {
        int value = Integer.parseInt(view.getText().toString().trim());
        if (value < 1 || value > 999) throw new NumberFormatException();
        return value;
    }

    private static String count(int movements, int sets) {
        return movements + " 个动作 · " + sets + " 组";
    }

    private static String stamp(long time, DateTimeFormatter format) {
        return format.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()));
    }

    private static String sessionDuration(Training.Workout workout) {
        return duration(Math.max(0, (workout.ended - workout.started) / 1000));
    }

    private static String duration(long seconds) {
        if (seconds >= 3600) return seconds / 3600 + " 小时 " + seconds / 60 % 60 + " 分";
        if (seconds >= 60) return seconds / 60 + " 分 " + seconds % 60 + " 秒";
        return seconds + " 秒";
    }

    private static String number(double value) {
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static String weightLabel(double weight) {
        return weight == 0 ? "自重" : number(weight) + " kg";
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
