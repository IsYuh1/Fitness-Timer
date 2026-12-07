package app.workouttimer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.ArrayAdapter;
import android.widget.AdapterView;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity {
    static final int BG = 0xff101511;
    static final int PANEL = 0xff1b241c;
    static final int RAISED = 0xff263328;
    static final int LINE = 0xff334538;
    static final int TEXT = 0xfff0f6ef;
    static final int MUTED = 0xffb5c4b6;
    static final int ACCENT = 0xffcbfa72;
    private static final int RECORDED_DAY = 0xff37572e;

    private static final int CSV = 110;
    private static final int BACKUP = 111;
    private static final int IMPORT = 112;
    private static final int CSV_RANGE = 113;
    private static final int CSV_SESSION = 114;
    private static final int CSV_PRESET = 115;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy年M月", Locale.CHINA);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::updateClock;
    private WorkoutStore store;
    private LinearLayout root;
    private LinearLayout body;
    private BottomNavigation nav;
    private ScrollView scroll;
    private TextView title;
    private TextView clock;
    private TextView elapsedTime;
    private Button back;
    private int tab;
    private Training.Plan presetEdit;
    private int presetIndex = -1;
    private Training.Workout historyDetail;
    private LocalDate historyDay;
    private boolean resetScroll;
    private boolean timerStartFailed;
    private OnBackInvokedCallback backCallback;
    private String exportFrom;
    private String exportThrough;
    private int exportIndex = -1;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = WorkoutStore.get(this);
        tab = saved == null ? 0 : saved.getInt("tab");
        if (saved != null) {
            exportFrom = saved.getString("exportFrom");
            exportThrough = saved.getString("exportThrough");
            exportIndex = saved.getInt("exportIndex", -1);
            String day = saved.getString("historyDay");
            if (day != null) historyDay = LocalDate.parse(day);
        }
        buildShell();
        render();
    }

    @Override protected void onStart() {
        super.onStart();
        store.listener = this::render;
        store.timerAlert = kind -> toast(RestService.finishedMessage(kind));
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        if (store.timer() != null) syncTimer();
    }

    @Override protected void onStop() {
        store.listener = null;
        store.timerAlert = null;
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
        out.putString("exportFrom", exportFrom);
        out.putString("exportThrough", exportThrough);
        out.putInt("exportIndex", exportIndex);
        if (historyDay != null) out.putString("historyDay", historyDay.toString());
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
        nav = new BottomNavigation(this, this::navigate);
        root.addView(nav, new LinearLayout.LayoutParams(-1, -2));
    }

    private void render() {
        int previousScroll = resetScroll ? 0 : scroll.getScrollY();
        resetScroll = false;
        clock = null;
        elapsedTime = null;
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
        nav.select(tab);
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
                : planSummary(plan) + " · 按计划休息 " + duration(plan.restSeconds());
        place(hero, text(summary, 14, MUTED, false), 8);
        if (!plan.movements.isEmpty()) {
            place(hero, button("开始训练", true, () -> startWorkout(plan, false)), 14);
        }
        if (!store.state.history.isEmpty()) {
            place(hero, button("复制上次训练", false,
                    () -> useToday(store.state.history.get(0).repeatPlan(), false)), 8);
        }
        planRows(plan, true);
        if (!plan.movements.isEmpty()) {
            place(body, button("新建空白训练", false, () -> confirm("清空今日动作计划？",
                    "你可以从空白计划添加动作。", "新建空白训练",
                    () -> change(() -> store.state.draft = store.state.newPlan("自由训练")))), 8);
        }
    }

    private void planRows(Training.Plan plan, boolean persist) {
        if (plan.movements.size() > 0) {
            LinearLayout section = row();
            section.setGravity(Gravity.CENTER_VERTICAL);
            section.addView(text("动作", 19, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
            section.addView(button("添加动作", false, () -> editMovement(plan, -1, persist)));
            place(body, section, 16);
        }
        if (plan.movements.size() > 1) {
            place(body, text("拖动动作右侧的手柄调整顺序", 13, MUTED, false), 4);
        }
        LinearLayout movementList = column();
        place(body, movementList, 0);
        MovementDrag drag = new MovementDrag(scroll, movementList,
                (from, to) -> editPlan(persist, () -> plan.move(from, to)));
        for (int i = 0; i < plan.movements.size(); i++) {
            int index = i;
            Training.Movement movement = plan.movements.get(i);
            LinearLayout item = card(movementList, PANEL, 9);
            LinearLayout heading = row();
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.addView(text(movement.name, 18, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
            if (plan.movements.size() > 1) {
                Button handle = button("☰", false, () -> movementMenu(plan, index, persist));
                handle.setContentDescription("拖动调整顺序 · " + movement.name);
                heading.addView(handle, new LinearLayout.LayoutParams(dp(48), dp(48)));
                drag.bind(handle, index);
            }
            place(item, heading, 0);
            String details = movementMode(movement);
            if (!movement.timed()) {
                details += movement.targets.isEmpty()
                        ? " · " + weightLabel(movement.weight, movement.unit) + " × " + movement.reps + " 次" : " · 分组目标";
            }
            if (!movement.timed() && movement.sets > 1) {
                details += movement.rest.uniform ? " · " + duration(movement.rest.common) + " 休息" : " · 自定义休息";
            }
            place(item, text(details, 13, MUTED, false), 5);
            movementDetails(item, movement);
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
        Training.Position position = active.current();
        Training.Timer timer = active.timer;
        LinearLayout header = card(body, PANEL, 2);
        place(header, text(active.plan.name, 16, TEXT, true), 0);
        place(header, text("已完成 " + active.completedMovements() + " / "
                + active.plan.movements.size() + " 个动作", 13, MUTED, false), 5);
        elapsedTime = text("", 13, MUTED, false);
        place(header, elapsedTime, 4);
        LinearLayout hero = card(body, RAISED, 12);
        boolean cardioInProgress = timer != null && timer.kind == Training.TimerKind.CARDIO;
        if (timer != null) {
            showTimer(hero, active, timer);
        } else if (active.finished()) {
            place(hero, text("计划动作已完成", 24, TEXT, true), 0);
            place(hero, button("保存训练记录", true, () -> finishDialog(active)), 14);
        } else if (position == null) {
            place(hero, text("选择要开始的动作", 24, TEXT, true), 0);
            place(hero, text("剩余 " + active.availableMovements().size() + " 个动作", 14, MUTED, false), 6);
            place(hero, button("选择动作", true, () -> chooseMovement(active)), 14);
        } else {
            Training.Movement movement = active.plan.movements.get(position.movement());
            if (movement.timed()) {
                place(hero, text(movement.name, 26, TEXT, true), 0);
                place(hero, text("有氧计时 · " + duration(movement.cardioSeconds), 15, ACCENT, true), 6);
                place(hero, button("开始计时", true, () -> {
                    if (run(store::restartCardio)) syncTimer();
                }), 12);
            } else {
                showSet(hero, active, position, movement);
            }
        }

        if (!active.entries.isEmpty() && !cardioInProgress) {
            place(body, button("撤销上一项记录", false, () -> confirm("撤销上一项记录？",
                    "这条记录及其间歇会被移除。", "撤销", () -> {
                        if (change(active::undo)) syncTimer();
                    })), 11);
        }
        if (!active.finished() && !cardioInProgress) {
            boolean haveRecords = !active.entries.isEmpty();
            place(body, button(haveRecords ? "提前结束并保存" : "退出训练", false,
                    () -> {
                        if (haveRecords) finishDialog(active);
                        else confirm("退出本次训练？", "动作计划仍会保留在今日训练。",
                                "退出", () -> finishWorkout(active, ""));
                    }), 8);
        }
    }

    private void chooseMovement(Training.Workout active) {
        ArrayList<Integer> available = active.availableMovements();
        String[] names = new String[available.size()];
        for (int i = 0; i < available.size(); i++) {
            Training.Movement movement = active.plan.movements.get(available.get(i));
            names[i] = movement.name + " · " + movementMode(movement);
        }
        int[] selected = {-1};
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("选择要开始的动作")
                .setSingleChoiceItems(names, -1, (d, which) -> {
                    selected[0] = available.get(which);
                    ((AlertDialog) d).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                }).setNegativeButton("取消", null)
                .setPositiveButton("开始动作", null).create();
        dialog.show();
        Button start = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        start.setEnabled(false);
        start.setOnClickListener(view -> {
            if (run(() -> store.chooseMovement(selected[0]))) {
                dialog.dismiss();
                syncTimer();
            }
        });
    }

    private void showTimer(LinearLayout hero, Training.Workout active, Training.Timer timer) {
        String title = RestService.title(timer.kind);
        place(hero, text(timer.paused > 0 ? title + "已暂停" : title, 16, ACCENT, true), 0);
        clock = text(RestService.format(store.remaining(timer)), 61, ACCENT, true);
        clock.setTypeface(Typeface.create("monospace", Typeface.BOLD));
        place(hero, clock, 5);
        Training.Position position = active.current();
        String detail = switch (timer.kind) {
            case CARDIO -> active.plan.movements.get(position.movement()).name;
            case MOVEMENT_REST -> "休息结束后选择下一项动作";
            case SET_REST -> "接下来 · " + active.plan.movements.get(position.movement()).name
                    + " 第 " + (position.set() + 1) + " 组";
        };
        place(hero, text(detail, 15, TEXT, false), 4);
        String toggle = timer.paused > 0 ? "继续" : "暂停";
        if (timer.kind == Training.TimerKind.CARDIO) {
            actions(hero, toggle, () -> timerAction(timer.id, "toggle"), "提前完成动作",
                    () -> confirm("提前完成有氧动作？", "本次训练会记录已计的有氧时长。", "完成动作",
                            () -> timerAction(timer.id, "finish")));
        } else {
            actions(hero, toggle, () -> timerAction(timer.id, "toggle"), "＋15 秒",
                    () -> timerAction(timer.id, "extend"));
            place(hero, button("跳过休息", true, () -> timerAction(timer.id, "skip")), 8);
        }
    }

    private void showSet(LinearLayout hero, Training.Workout active, Training.Position position,
                         Training.Movement movement) {
        place(hero, text("第 " + (position.set() + 1) + " / " + movement.sets + " 组",
                14, ACCENT, true), 0);
        place(hero, text(movement.name, 26, TEXT, true), 6);
        movementDetails(hero, movement);
        if (!movement.note.isEmpty()) place(hero, text(movement.note, 14, MUTED, false), 6);
        Training.Target target = active.currentTarget();
        double initialWeight = target.weight();
        EditText weight = input(movement.unit.format(initialWeight),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 10);
        EditText reps = input(Integer.toString(target.reps()),
                InputType.TYPE_CLASS_NUMBER, 3);
        inputPair(hero, weightCaption("重量", movement.unit), weight, "次数", reps);
        LinearLayout effort = column();
        EditText rpe = input("", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 4);
        EditText rir = input("", InputType.TYPE_CLASS_NUMBER, 2);
        rpe.setHint("1–10");
        rir.setHint("0–30");
        inputPair(effort, "RPE", rpe, "RIR", rir);
        effort.setVisibility(View.GONE);
        place(hero, button("填写 RPE / RIR（选填）", false, () -> effort.setVisibility(
                effort.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE)), 8);
        place(hero, effort, 0);
        java.util.function.Consumer<Boolean> complete = addSet -> {
            if (store.state.active != active || !position.equals(active.current()) || active.timer != null) return;
            try {
                double value = weightValue(weight, movement.unit, initialWeight);
                int times = repValue(reps);
                Double effortRpe = rpeValue(rpe);
                Integer effortRir = rirValue(rir);
                closeKeyboard(weight);
                if (run(() -> store.complete(value, times, effortRpe, effortRir, addSet))) {
                    syncTimer();
                }
            } catch (NumberFormatException e) {
                toast("请检查重量、次数和用力程度的数值。");
            }
        };
        Button finish = button("完成当前组", true, () -> complete.accept(false));
        if (active.canAddSet()) {
            LinearLayout choices = row();
            LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(0, -2, 1);
            addParams.setMarginEnd(dp(8));
            choices.addView(button("加一组", false, () -> complete.accept(true)), addParams);
            choices.addView(finish, new LinearLayout.LayoutParams(0, -2, 1));
            place(hero, choices, 13);
            place(hero, text("加一组会先保存当前组。", 13, MUTED, false), 5);
        } else {
            place(hero, finish, 13);
        }
    }

    private void startWorkout(Training.Plan plan, boolean replaceDraft) {
        if (plan.movements.isEmpty() || store.state.active != null) return;
        resetScroll = true;
        if (change(() -> {
            if (replaceDraft) store.state.draft = plan;
            store.state.active = new Training.Workout(plan.copy(), System.currentTimeMillis());
        })) {
            if (tab != 0) switchTab(0);
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
            }
        }
    }

    private void finishDialog(Training.Workout active) {
        boolean early = !active.finished();
        LinearLayout form = column();
        place(form, text("将保存 " + recordSummary(active) + "。", 14, MUTED, false), 0);
        EditText note = input(active.note, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 500);
        note.setMaxLines(5);
        labeled(form, "训练备注（选填）", note, 10);
        submitDialog(early ? "提前结束训练" : "保存训练记录", form, early ? "结束并保存" : "保存",
                () -> finishWorkout(active, note.getText().toString().trim()));
    }

    private boolean finishWorkout(Training.Workout active, String note) {
        resetScroll = true;
        if (change(() -> {
            if (!active.entries.isEmpty()) {
                if (active.timer != null) {
                    long left = store.remaining(active.timer);
                    active.endRest(left, left > 0);
                }
                active.ended = System.currentTimeMillis();
                active.note = note;
                store.state.history.add(0, active);
                store.state.sortHistory();
            }
            store.state.active = null;
        })) {
            syncTimer();
            if (!active.entries.isEmpty()) toast("训练记录已保存");
            return true;
        }
        return false;
    }

    private void updateClock() {
        handler.removeCallbacks(tick);
        if (elapsedTime != null && store.state.active != null) {
            long elapsed = Math.max(0, System.currentTimeMillis() - store.state.active.started);
            elapsedTime.setText("已训练 " + duration(elapsed / 1000));
        }
        Training.Timer timer = store.timer();
        if (clock == null || timer == null) {
            if (elapsedTime != null) handler.postDelayed(tick, 1000);
            return;
        }
        long remaining = store.remaining(timer);
        clock.setText(RestService.format(remaining));
        if (timerStartFailed && timer.paused == 0 && remaining == 0) {
            try {
                if (store.controlTimer(timer.id, "expire")) toast(RestService.finishedMessage(timer.kind));
                return;
            } catch (IOException e) {
                handler.postDelayed(tick, 3000);
                return;
            }
        }
        handler.postDelayed(tick, timer.paused > 0 ? 1000 : remaining == 0 ? 250 : remaining % 1000 + 40);
    }

    private void timerAction(String id, String action) {
        if (run(() -> store.controlTimer(id, action))) syncTimer();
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
            place(item, text(planSummary(plan), 14, MUTED, false), 5);
            place(item, button("开始训练", true, () -> usePreset(plan, true)), 10);
            actions(item, "载入今日训练", () -> usePreset(plan, false), "管理", () -> presetMenu(index));
        }
    }

    private void presetMenu(int index) {
        Training.Plan plan = store.state.presets.get(index);
        ArrayList<String> labels = new ArrayList<>(java.util.Arrays.asList("编辑", "复制为新预设", "导出预设 CSV"));
        ArrayList<Runnable> actions = new ArrayList<>();
        actions.add(() -> openPreset(index));
        actions.add(() -> saveNewPreset(plan));
        actions.add(() -> exportPreset(index));
        if (index > 0) {
            labels.add("上移");
            actions.add(() -> change(() -> java.util.Collections.swap(store.state.presets, index, index - 1)));
        }
        if (index + 1 < store.state.presets.size()) {
            labels.add("下移");
            actions.add(() -> change(() -> java.util.Collections.swap(store.state.presets, index, index + 1)));
        }
        labels.add("删除");
        actions.add(() -> confirm("删除预设？", plan.name, "删除",
                () -> change(() -> store.state.presets.remove(index))));
        new AlertDialog.Builder(this).setTitle(plan.name).setItems(labels.toArray(new String[0]),
                (d, which) -> actions.get(which).run()).show();
    }

    private void openPreset(int index) {
        presetIndex = index;
        presetEdit = index < 0 ? store.state.newPlan("新训练计划") : store.state.presets.get(index).copy();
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

    private void usePreset(Training.Plan plan, boolean start) {
        Training.Plan copy = plan.copy();
        copy.sourcePreset = plan.name;
        useToday(copy, start);
    }

    private void useToday(Training.Plan plan, boolean start) {
        if (store.state.active != null) {
            toast("请先结束当前训练。");
            return;
        }
        Runnable apply = () -> {
            if (start) startWorkout(plan, true);
            else if (change(() -> store.state.draft = plan)) switchTab(0);
        };
        if (store.state.draft.movements.isEmpty()) apply.run();
        else confirm("替换今日动作计划？", "将载入「" + plan.name + "」。",
                start ? "开始训练" : "载入", apply);
    }

    private void savePreset(Training.Plan plan) {
        if (store.state.presets.isEmpty()) {
            saveNewPreset(plan);
            return;
        }
        new AlertDialog.Builder(this).setTitle("存为预设")
                .setItems(new String[]{"新建预设", "追加到已有预设", "覆盖已有预设"}, (d, which) -> {
                    if (which == 0) saveNewPreset(plan);
                    else pickPreset(plan, which == 1);
                }).show();
    }

    private void saveNewPreset(Training.Plan plan) {
        nameDialog("存为预设", plan.name, name -> {
            Training.Plan copy = plan.copy();
            copy.name = name;
            copy.sourcePreset = "";
            if (change(() -> store.state.presets.add(copy))) toast("预设已保存");
        });
    }

    private void pickPreset(Training.Plan source, boolean append) {
        String[] labels = store.state.presets.stream()
                .map(plan -> plan.name + " · " + planSummary(plan)).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle(append ? "追加到哪个预设？" : "覆盖哪个预设？")
                .setItems(labels, (d, index) -> {
                    Training.Plan destination = store.state.presets.get(index);
                    if (append && source.movements.size() + destination.movements.size() > Training.MAX_MOVEMENTS) {
                        toast("追加后会超过 " + Training.MAX_MOVEMENTS + " 个动作。");
                        return;
                    }
                    Training.Plan updated = append ? destination.appended(source) : source.copy();
                    updated.name = destination.name;
                    updated.sourcePreset = "";
                    previewPreset(updated, append, index);
                }).show();
    }

    private void previewPreset(Training.Plan plan, boolean append, int index) {
        LinearLayout form = column();
        place(form, text(planSummary(plan), 15, TEXT, true), 0);
        for (int i = 0; i < plan.movements.size(); i++) {
            Training.Movement movement = plan.movements.get(i);
            place(form, text((i + 1) + ". " + movement.name + " · " + movementMode(movement),
                    15, TEXT, false), 9);
            if (!movement.timed() && movement.sets > 1) {
                StringBuilder rests = new StringBuilder("组间休息 ");
                for (int set = 0; set < movement.sets - 1; set++) {
                    if (set > 0) rests.append(" / ");
                    rests.append(RestService.format(movement.rest.seconds(set) * 1000L));
                }
                place(form, text(rests.toString(), 13, MUTED, false), 2);
            }
            if (plan.movements.size() > 1) {
                place(form, text("动作间休息 " + duration(plan.rest.seconds(i)), 13, MUTED, false), 2);
            }
        }
        submitDialog((append ? "追加到「" : "覆盖「") + plan.name + "」", form,
                append ? "确认追加" : "确认覆盖", () -> {
                    if (!change(() -> store.state.presets.set(index, plan))) return false;
                    toast("预设已保存");
                    return true;
                });
    }

    private void history() {
        if (historyDetail != null) {
            workoutDetail(historyDetail);
            return;
        }
        ZoneId zone = ZoneId.systemDefault();
        if (historyDay == null) {
            historyDay = store.state.history.isEmpty() ? LocalDate.now(zone)
                    : Instant.ofEpochMilli(store.state.history.get(0).started).atZone(zone).toLocalDate();
        }
        showCalendar(zone);
        List<Training.Workout> sessions = store.state.sessionsBetween(historyDay, historyDay, zone);
        place(body, text(historyDay.format(DAY) + " · " + sessions.size() + " 次训练", 17, TEXT, true), 16);
        if (sessions.isEmpty()) {
            place(body, text("这一天没有训练记录。", 14, MUTED, false), 8);
        }
        for (Training.Workout workout : sessions) {
            LinearLayout item = card(body, PANEL, 8);
            item.setFocusable(true);
            item.setOnClickListener(v -> {
                historyDetail = workout;
                resetScroll = true;
                render();
            });
            item.setBackground(touch(PANEL, 18));
            place(item, text(workout.plan.name, 20, TEXT, true), 0);
            place(item, text(stamp(workout.started, TIME), 13, MUTED, false), 8);
            place(item, text(recordSummary(workout) + " · " + sessionDuration(workout),
                    14, ACCENT, true), 6);
        }
    }

    private void showCalendar(ZoneId zone) {
        YearMonth month = YearMonth.from(historyDay);
        LocalDate first = month.atDay(1);
        HashMap<LocalDate, Integer> counts = new HashMap<>();
        for (Training.Workout workout : store.state.sessionsBetween(first, month.atEndOfMonth(), zone)) {
            LocalDate day = Instant.ofEpochMilli(workout.started).atZone(zone).toLocalDate();
            counts.merge(day, 1, Integer::sum);
        }

        LinearLayout calendar = card(body, PANEL, 2);
        calendar.setPadding(dp(4), dp(6), dp(4), dp(6));
        LinearLayout controls = row();
        controls.setBaselineAligned(false);
        Button previous = button("‹", false, () -> selectHistoryDay(historyDay.minusMonths(1)));
        previous.setContentDescription("上个月");
        controls.addView(previous, new LinearLayout.LayoutParams(dp(48), -2));
        Button title = button(month.format(MONTH), false, () -> new DatePickerDialog(this,
                (view, year, monthIndex, day) -> selectHistoryDay(LocalDate.of(year, monthIndex + 1, day)),
                historyDay.getYear(), historyDay.getMonthValue() - 1, historyDay.getDayOfMonth()).show());
        title.setContentDescription(month.format(MONTH) + "，跳转日期");
        title.setMaxLines(1);
        title.setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, TypedValue.COMPLEX_UNIT_SP);
        controls.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button next = button("›", false, () -> selectHistoryDay(historyDay.plusMonths(1)));
        next.setContentDescription("下个月");
        controls.addView(next, new LinearLayout.LayoutParams(dp(48), -2));
        place(calendar, controls, 0);

        LinearLayout weekdays = row();
        weekdays.setBaselineAligned(false);
        for (String caption : new String[]{"一", "二", "三", "四", "五", "六", "日"}) {
            TextView day = text(caption, 12, MUTED, false);
            day.setGravity(Gravity.CENTER);
            weekdays.addView(day, new LinearLayout.LayoutParams(0, dp(28), 1));
        }
        place(calendar, weekdays, 6);

        int offset = first.getDayOfWeek().getValue() - 1;
        int cells = ((offset + month.lengthOfMonth() + 6) / 7) * 7;
        for (int start = 0; start < cells; start += 7) {
            LinearLayout week = row();
            week.setBaselineAligned(false);
            for (int column = 0; column < 7; column++) {
                int dayOfMonth = start + column - offset + 1;
                View cell;
                if (dayOfMonth >= 1 && dayOfMonth <= month.lengthOfMonth()) {
                    LocalDate day = month.atDay(dayOfMonth);
                    cell = calendarDay(day, counts.getOrDefault(day, 0));
                } else {
                    cell = new View(this);
                }
                week.addView(cell, new LinearLayout.LayoutParams(0, dp(48), 1));
            }
            place(calendar, week, 0);
        }
    }

    private Button calendarDay(LocalDate day, int count) {
        boolean selected = day.equals(historyDay);
        boolean recorded = count > 0;
        Button cell = button(Integer.toString(day.getDayOfMonth()), false, () -> selectHistoryDay(day));
        GradientDrawable tile = background(recorded ? RECORDED_DAY : Color.TRANSPARENT, 10);
        if (selected) tile.setStroke(dp(2), TEXT);
        cell.setBackground(new RippleDrawable(ColorStateList.valueOf(0x25ffffff),
                new InsetDrawable(tile, dp(2)), new InsetDrawable(background(Color.WHITE, 10), dp(2))));
        cell.setPadding(dp(1), 0, dp(1), 0);
        cell.setGravity(Gravity.CENTER);
        cell.setMaxLines(1);
        cell.setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, TypedValue.COMPLEX_UNIT_SP);
        cell.setTextColor(recorded ? ACCENT : TEXT);
        cell.setSelected(selected);
        cell.setContentDescription(day.format(DAY) + "，" + count + " 次训练");
        return cell;
    }

    private void selectHistoryDay(LocalDate day) {
        historyDay = day;
        resetScroll = true;
        render();
    }

    private void workoutDetail(Training.Workout workout) {
        LinearLayout header = card(body, RAISED, 2);
        place(header, text(workout.plan.name, 25, TEXT, true), 0);
        place(header, text(stamp(workout.started, DAY) + " · " + sessionDuration(workout)
                        + " · " + recordSummary(workout),
                14, MUTED, false), 6);
        if (!workout.note.isEmpty()) place(header, text(workout.note, 14, MUTED, false), 8);
        place(header, button("编辑本次训练", false, () -> editSession(workout)), 10);
        LinearLayout group = null;
        int shown = -1;
        for (int i = 0; i < workout.entries.size(); i++) {
            Training.Position position = workout.position(i);
            Training.SetEntry entry = workout.entries.get(i);
            Training.Movement movement = workout.plan.movements.get(position.movement());
            int entryIndex = i;
            if (shown != position.movement()) {
                shown = position.movement();
                group = card(body, PANEL, 12);
                historyEditRow(group, movement.name, "编辑动作 " + movement.name,
                        () -> editRecordedMovement(workout, position.movement()), 19, 0);
                movementDetails(group, movement);
                if (!movement.note.isEmpty()) place(group, text(movement.note, 13, MUTED, false), 4);
            }
            String summary;
            String editLabel;
            if (entry.cardioMillis >= 0) {
                summary = "有氧 · " + duration(entry.cardioMillis / 1000) + " / 目标 " + duration(movement.cardioSeconds);
                editLabel = "编辑有氧记录";
            } else {
                summary = "第 " + (position.set() + 1) + " 组 · " + weightLabel(entry.weight, movement.unit)
                        + " × " + entry.reps + " 次";
                editLabel = "编辑第 " + (position.set() + 1) + " 组";
            }
            historyEditRow(group, summary, editLabel, () -> editEntry(workout, entryIndex), 15, 7);
            if (entry.rpe != null || entry.rir != null) {
                String effort = entry.rpe == null ? "" : "RPE " + number(entry.rpe);
                if (entry.rir != null) effort += (effort.isEmpty() ? "" : " · ") + "RIR " + entry.rir;
                place(group, text(effort, 13, MUTED, false), 3);
            }
            if (entry.plannedRest > 0 || entry.actualRest > 0) {
                String label = entry.restResult.equals("skipped") ? "已跳过 · 计时 " : "计时 ";
                place(group, text(label + duration(Math.round(entry.actualRest / 1000.0))
                        + " / 计划 " + duration(entry.plannedRest), 13, MUTED, false), 3);
            }
        }
        place(body, button("复制为今日训练", true, () -> useToday(workout.repeatPlan(), false)), 12);
        place(body, button("导出本次训练 CSV", false,
                () -> exportWorkout(store.state.history.indexOf(workout))), 8);
        actions(body, "存为预设", () -> savePreset(workout.plan), "删除记录",
                () -> confirm("删除这条训练？", workout.plan.name, "删除", () -> {
                    historyDetail = null;
                    if (!change(() -> store.state.history.remove(workout))) {
                        historyDetail = workout;
                        render();
                    }
                }));
    }

    private void historyEditRow(LinearLayout parent, String value, String editLabel, Runnable edit,
                                int size, int margin) {
        LinearLayout line = row();
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.addView(text(value, size, TEXT, size == 19), new LinearLayout.LayoutParams(0, -2, 1));
        Button button = button("编辑", false, edit);
        button.setContentDescription(editLabel);
        line.addView(button, new LinearLayout.LayoutParams(dp(56), -2));
        place(parent, line, margin);
    }

    private void editSession(Training.Workout workout) {
        LinearLayout form = column();
        EditText name = input(workout.plan.name, InputType.TYPE_CLASS_TEXT, 80);
        EditText note = input(workout.note, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 500);
        note.setMaxLines(5);
        labeled(form, "训练名称", name, 0);
        ZoneId zone = ZoneId.systemDefault();
        java.time.ZonedDateTime original = Instant.ofEpochMilli(workout.started).atZone(zone);
        LocalDate[] day = {original.toLocalDate()};
        LocalTime[] time = {original.toLocalTime()};
        dateSetting(form, "训练日期", day, 0);
        Button timeChoice = button("开始时间 · " + time[0].format(TIME), false, () -> {});
        timeChoice.setOnClickListener(v -> new TimePickerDialog(this, (view, hour, minute) -> {
            time[0] = time[0].withHour(hour).withMinute(minute);
            timeChoice.setText("开始时间 · " + time[0].format(TIME));
        }, time[0].getHour(), time[0].getMinute(), true).show());
        place(form, timeChoice, 6);
        labeled(form, "训练备注", note, 8);
        submitDialog("编辑本次训练", form, "保存", () -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) {
                name.setError("请输入训练名称");
                return false;
            }
            long start = day[0].equals(original.toLocalDate()) && time[0].equals(original.toLocalTime())
                    ? workout.started : day[0].atTime(time[0]).atZone(zone).toInstant().toEpochMilli();
            try {
                return updateHistory(workout, edited -> {
                    if (start != edited.started) edited.reschedule(start);
                    edited.plan.name = value;
                    edited.note = note.getText().toString().trim();
                });
            } catch (IllegalArgumentException | ArithmeticException e) {
                toast("请选择有效的训练时间。");
                return false;
            }
        });
    }

    private void editRecordedMovement(Training.Workout workout, int index) {
        Training.Movement movement = workout.plan.movements.get(index);
        LinearLayout form = column();
        EditText name = input(movement.name, InputType.TYPE_CLASS_TEXT, 80);
        EditText muscle = input(movement.muscle, InputType.TYPE_CLASS_TEXT, 60);
        EditText equipment = input(movement.equipment, InputType.TYPE_CLASS_TEXT, 60);
        EditText note = input(movement.note, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 300);
        note.setMaxLines(3);
        labeled(form, "动作名称", name, 0);
        inputPair(form, "肌群", muscle, "器械", equipment);
        labeled(form, "动作备注", note, 8);
        submitDialog("编辑历史动作", form, "保存", () -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) {
                name.setError("请输入动作名称");
                return false;
            }
            return updateHistory(workout, edited -> {
                Training.Movement target = edited.plan.movements.get(index);
                target.name = value;
                target.muscle = muscle.getText().toString().trim();
                target.equipment = equipment.getText().toString().trim();
                target.note = note.getText().toString().trim();
            });
        });
    }

    private void editEntry(Training.Workout workout, int index) {
        Training.SetEntry entry = workout.entries.get(index);
        Training.Position position = workout.position(index);
        Training.Movement movement = workout.plan.movements.get(position.movement());
        LinearLayout form = column();
        int decimal = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
        EditText weight = input(movement.unit.format(entry.weight), decimal, 10);
        EditText reps = input(Integer.toString(entry.reps), InputType.TYPE_CLASS_NUMBER, 3);
        EditText rpe = input(entry.rpe == null ? "" : number(entry.rpe), decimal, 4);
        EditText rir = input(entry.rir == null ? "" : Integer.toString(entry.rir), InputType.TYPE_CLASS_NUMBER, 2);
        EditText cardio = input(secondsText(Math.max(0, entry.cardioMillis)), decimal, 9);
        EditText rest = input(secondsText(entry.actualRest), decimal, 20);
        if (movement.timed()) {
            labeled(form, "有氧实际时长（秒）", cardio, 0);
        } else {
            inputPair(form, weightCaption("重量", movement.unit), weight, "次数", reps);
            inputPair(form, "RPE（选填）", rpe, "RIR（选填）", rir);
        }
        labeled(form, "实际休息（秒）", rest, 12);
        submitDialog(movement.timed() ? "编辑有氧记录" : "编辑第 " + (position.set() + 1) + " 组", form, "保存", () -> {
            try {
                long actualRest = millisValue(rest, Long.MAX_VALUE);
                double correctedWeight = movement.timed() ? 0 : weightValue(weight, movement.unit, entry.weight);
                int correctedReps = movement.timed() ? 0 : repValue(reps);
                Double correctedRpe = movement.timed() ? null : rpeValue(rpe);
                Integer correctedRir = movement.timed() ? null : rirValue(rir);
                long correctedCardio = movement.timed() ? millisValue(cardio, Training.MAX_CARDIO * 1000L) : -1;
                return updateHistory(workout, edited -> {
                    Training.SetEntry target = edited.entries.get(index);
                    target.weight = correctedWeight;
                    target.reps = correctedReps;
                    target.rpe = correctedRpe;
                    target.rir = correctedRir;
                    target.cardioMillis = correctedCardio;
                    target.actualRest = actualRest;
                    if (target.plannedRest == 0) target.restResult = actualRest == 0 ? "none" : "done";
                });
            } catch (NumberFormatException | ArithmeticException e) {
                toast("请检查训练数值和时长。");
                return false;
            }
        });
    }

    private boolean updateHistory(Training.Workout original, java.util.function.Consumer<Training.Workout> edit) {
        int index = store.state.history.indexOf(original);
        if (index < 0) return false;
        Training.Workout updated = original.copy();
        edit.accept(updated);
        LocalDate previousDay = historyDay;
        historyDay = Instant.ofEpochMilli(updated.started).atZone(ZoneId.systemDefault()).toLocalDate();
        historyDetail = updated;
        if (change(() -> {
            store.state.history.set(index, updated);
            store.state.sortHistory();
        })) return true;
        historyDay = previousDay;
        historyDetail = index < store.state.history.size() ? store.state.history.get(index) : null;
        render();
        return false;
    }

    private static String secondsText(long millis) {
        return java.math.BigDecimal.valueOf(millis, 3).stripTrailingZeros().toPlainString();
    }

    private static long millisValue(EditText field, long max) {
        String value = field.getText().toString().trim().replace(',', '.');
        long millis = new java.math.BigDecimal(value).movePointRight(3).longValueExact();
        if (millis < 0 || millis > max) throw new NumberFormatException();
        return millis;
    }

    private void editMovement(Training.Plan plan, int index, boolean persist) {
        if (index < 0 && plan.movements.size() >= Training.MAX_MOVEMENTS) {
            toast("一个计划最多可添加 " + Training.MAX_MOVEMENTS + " 个动作。");
            return;
        }
        Training.Movement movement;
        try {
            movement = index < 0 ? new Training.Movement("", store.state.defaultSetRest)
                    : Training.Movement.read(plan.movements.get(index).json(), Training.WeightUnit.KG);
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

        EditText muscle = input(movement.muscle, InputType.TYPE_CLASS_TEXT, 60);
        EditText equipment = input(movement.equipment, InputType.TYPE_CLASS_TEXT, 60);
        inputPair(form, "肌群（选填）", muscle, "器械（选填）", equipment);

        CheckBox timed = check("按时间训练（有氧）", movement.timed());
        place(form, timed, 12);
        int[] cardioSeconds = {movement.timed() ? movement.cardioSeconds : 180};
        Button cardioTime = button("训练时长 · " + duration(cardioSeconds[0]), false, () -> {});
        cardioTime.setOnClickListener(v -> timeDialog("有氧训练时长", cardioSeconds[0], Training.MAX_CARDIO / 60,
                value -> {
                    cardioSeconds[0] = value;
                    cardioTime.setText("训练时长 · " + duration(value));
                }));
        place(form, cardioTime, 4);
        LinearLayout strength = column();
        place(form, strength, 0);
        Runnable mode = () -> {
            cardioTime.setVisibility(timed.isChecked() ? View.VISIBLE : View.GONE);
            strength.setVisibility(timed.isChecked() ? View.GONE : View.VISIBLE);
        };
        timed.setOnCheckedChangeListener((view, checked) -> mode.run());
        mode.run();

        NumberPicker sets = picker(1, Training.MAX_SETS, movement.sets);
        LinearLayout setRow = row();
        setRow.setGravity(Gravity.CENTER_VERTICAL);
        setRow.addView(text("训练组数", 16, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        setRow.addView(sets, new LinearLayout.LayoutParams(dp(86), dp(120)));
        place(strength, setRow, 2);

        double[] displayedWeight = {movement.weight};
        EditText weight = input(movement.unit.format(displayedWeight[0]),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 10);
        EditText reps = input(Integer.toString(movement.reps), InputType.TYPE_CLASS_NUMBER, 3);
        Spinner unit = new Spinner(this, Spinner.MODE_DROPDOWN);
        ArrayAdapter<String> units = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                new String[]{"kg", "磅（lb）"});
        units.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        unit.setAdapter(units);
        unit.setMinimumHeight(dp(48));
        unit.setSelection(movement.unit.ordinal());
        unit.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                Training.WeightUnit next = Training.WeightUnit.values()[position];
                if (movement.unit == next) return;
                try {
                    displayedWeight[0] = weightValue(weight, movement.unit, displayedWeight[0]);
                    weight.setText(next.format(displayedWeight[0]));
                } catch (NumberFormatException ignored) {
                    // Keep invalid or unfinished input available for editing.
                }
                movement.unit = next;
            }

            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        labeled(strength, "重量单位", unit, 4);
        inputPair(strength, "默认重量", weight, "默认次数", reps);
        Button editTargets = button("设置每组目标", false, () -> {
            try {
                movement.weight = weightValue(weight, movement.unit, displayedWeight[0]);
                movement.reps = repValue(reps);
                movement.resizeTargets();
                editTargets(movement);
            } catch (NumberFormatException e) {
                toast("请先填写有效的默认重量和次数。");
            }
        });
        place(strength, editTargets, 6);
        EditText note = input(movement.note, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 300);
        note.setSingleLine(false);
        note.setMaxLines(3);
        labeled(form, "动作备注", note, 12);

        LinearLayout intervals = column();
        place(strength, intervals, 12);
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
            if (timed.isChecked()) {
                if (cardioSeconds[0] == 0) {
                    toast("有氧训练至少设置 1 秒。");
                    return false;
                }
                movement.cardioSeconds = cardioSeconds[0];
            } else {
                try {
                    movement.weight = weightValue(weight, movement.unit, displayedWeight[0]);
                    movement.reps = repValue(reps);
                } catch (NumberFormatException e) {
                    toast("请检查默认重量和次数，次数须为 1–999。");
                    return false;
                }
                movement.cardioSeconds = 0;
            }
            movement.name = value;
            movement.muscle = muscle.getText().toString().trim();
            movement.equipment = equipment.getText().toString().trim();
            movement.note = note.getText().toString().trim();
            movement.resizeTargets();
            return editPlan(persist, () -> {
                if (index < 0) plan.add(movement);
                else plan.movements.set(index, movement);
            });
        });
    }

    private void editTargets(Training.Movement movement) {
        LinearLayout form = column();
        CheckBox custom = check("为每组指定重量和次数", !movement.targets.isEmpty());
        place(form, custom, 0);
        LinearLayout individual = column();
        ArrayList<EditText> weights = new ArrayList<>();
        ArrayList<EditText> reps = new ArrayList<>();
        for (int i = 0; i < movement.sets; i++) {
            Training.Target target = movement.target(i);
            place(individual, text("第 " + (i + 1) + " 组", 15, TEXT, true), 10);
            EditText setWeight = input(movement.unit.format(target.weight()),
                    InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 10);
            EditText setReps = input(Integer.toString(target.reps()), InputType.TYPE_CLASS_NUMBER, 3);
            inputPair(individual, weightCaption("目标重量", movement.unit), setWeight, "目标次数", setReps);
            weights.add(setWeight);
            reps.add(setReps);
        }
        individual.setVisibility(custom.isChecked() ? View.VISIBLE : View.GONE);
        custom.setOnCheckedChangeListener((v, checked) -> individual.setVisibility(checked ? View.VISIBLE : View.GONE));
        place(form, individual, 2);
        submitDialog("每组目标", form, "确定", () -> {
            ArrayList<Training.Target> targets = new ArrayList<>();
            if (custom.isChecked()) {
                try {
                    for (int i = 0; i < movement.sets; i++) {
                        targets.add(new Training.Target(weightValue(weights.get(i), movement.unit, movement.target(i).weight()),
                                repValue(reps.get(i))));
                    }
                } catch (NumberFormatException e) {
                    toast("请检查每组重量和次数。");
                    return false;
                }
            }
            movement.targets.clear();
            movement.targets.addAll(targets);
            return true;
        });
    }

    private void movementDetails(LinearLayout target, Training.Movement movement) {
        if (movement.muscle.isEmpty() && movement.equipment.isEmpty()) return;
        String description = movement.muscle;
        if (!movement.equipment.isEmpty()) {
            description += (description.isEmpty() ? "" : " · ") + movement.equipment;
        }
        place(target, text(description, 13, MUTED, false), 4);
    }

    private void movementMenu(Training.Plan plan, int index, boolean persist) {
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> operations = new ArrayList<>();
        if (index > 0) {
            labels.add("上移");
            operations.add(() -> editPlan(persist, () -> plan.move(index, index - 1)));
        }
        if (index + 1 < plan.movements.size()) {
            labels.add("下移");
            operations.add(() -> editPlan(persist, () -> plan.move(index, index + 1)));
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
            copy = Training.Breaks.read(plan.rest.json(), plan.movements.size());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        LinearLayout form = column();
        place(form, text("动作完成后按此设置休息。训练的最后一项完成后直接结束。", 14, MUTED, false), 0);
        LinearLayout intervals = column();
        place(form, intervals, 10);
        drawBreaks(intervals, "动作间歇", copy, plan.movements.size(),
                index -> plan.movements.get(index).name + " 完成后");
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
        timeDialog(title, value, 59, receive);
    }

    private void timeDialog(String title, int value, int maxMinute, java.util.function.IntConsumer receive) {
        LinearLayout form = column();
        NumberPicker minutes = picker(0, maxMinute, value / 60);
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
        WorkoutStore.State state = store.state;
        place(form, text("训练默认值", 17, TEXT, true), 0);
        int[] defaults = {state.defaultSetRest, state.defaultMovementRest};
        timeSetting(form, "默认组间休息", defaults, 0);
        timeSetting(form, "默认动作间休息", defaults, 1);
        place(form, text("默认时间用于新建动作和计划。", 13, MUTED, false), 6);

        place(form, text("提醒", 17, TEXT, true), 14);
        CheckBox vibrate = check("间歇结束时震动", store.state.vibrate);
        CheckBox sound = check("间歇结束时播放提示音", store.state.sound);
        CheckBox keep = check("训练时保持屏幕常亮", store.state.keepScreenOn);
        place(form, vibrate, 0);
        place(form, sound, 0);
        String[] tone = {state.tone};
        String[] tones = {"system", "short", "double"};
        Button toneChoice = button(RestService.toneLabel(tone[0]), false, () -> {});
        toneChoice.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("提示音")
                .setSingleChoiceItems(new String[]{"系统提示音", "短提示音", "双提示音"},
                        java.util.Arrays.asList(tones).indexOf(tone[0]), (d, which) -> {
                            tone[0] = tones[which];
                            toneChoice.setText(RestService.toneLabel(tone[0]));
                            d.dismiss();
                        }).setNegativeButton("取消", null).show());
        place(form, toneChoice, 4);
        place(form, keep, 8);
        NotificationManager manager = getSystemService(NotificationManager.class);
        String notice = manager.areNotificationsEnabled()
                ? "勿扰模式或后台省电设置可能限制锁屏提醒。"
                : "通知已关闭。应用打开时，休息结束会显示提示。";
        place(form, text(notice, 14, MUTED, false), 10);
        place(form, button("打开系统通知设置", false, () ->
                launchSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)), 8);
        if (Build.VERSION.SDK_INT >= 36) {
            String status = manager.canPostPromotedNotifications() ? "系统允许实时更新" : "系统当前限制实时更新";
            place(form, text(status + "。状态栏胶囊由手机系统决定。", 14, MUTED, false), 10);
            place(form, button("打开实时更新设置", false, () ->
                    launchSettings(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)), 8);
        }
        place(form, text("数据", 17, TEXT, true), 14);
        Button data = button("导出与恢复", false, () -> {});
        place(form, data, 8);
        place(form, button("关于与隐私", false, () -> new AlertDialog.Builder(this).setTitle("健身计时 0.4.1")
                .setMessage("训练记录保存在本机。通知显示计时信息，导出的备份和表格可能包含个人训练备注。")
                .setPositiveButton("关闭", null).show()), 8);
        java.util.function.BooleanSupplier saveSettings = () -> change(() -> {
            store.state.vibrate = vibrate.isChecked();
            store.state.sound = sound.isChecked();
            store.state.keepScreenOn = keep.isChecked();
            store.state.defaultSetRest = defaults[0];
            store.state.defaultMovementRest = defaults[1];
            if (store.state.draft.movements.isEmpty()) store.state.draft.rest.common = defaults[1];
            store.state.tone = tone[0];
        });
        AlertDialog settingsDialog = submitDialog("设置", form, "保存", saveSettings);
        data.setOnClickListener(v -> {
            if (!store.unavailable() && !saveSettings.getAsBoolean()) return;
            settingsDialog.dismiss();
            navigate(3);
        });
    }

    private void timeSetting(LinearLayout form, String label, int[] values, int index) {
        Button button = button(label + " · " + RestService.format(values[index] * 1000L), false, () -> {});
        button.setOnClickListener(v -> timeDialog(label, values[index], selected -> {
            values[index] = selected;
            button.setText(label + " · " + RestService.format(selected * 1000L));
        }));
        place(form, button, 6);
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
        place(csv, text(store.state.history.size() + " 次训练。CSV 每行记录一组力量训练或一项有氧动作。",
                14, MUTED, false), 8);
        if (!store.unavailable()) {
            place(csv, button("导出 CSV", true, () -> createDocument(CSV, "text/csv", "csv")), 14);
            place(csv, button("按日期范围导出", false, this::chooseDateRange), 7);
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
        place(backup, text("备份与 CSV 可能包含个人训练数据。", 13, MUTED, false), 10);
        if (!store.unavailable()) {
            place(body, button("清空本机数据", false, () -> confirm("清空本机训练数据？",
                    "训练记录、预设、当前训练和设置都会被清除。已导出的文件仍可用于恢复。",
                    "确认清空", () -> {
                        if (run(() -> store.restore(new WorkoutStore.State()))) {
                            historyDay = null;
                            syncTimer();
                            toast("本机数据已清空");
                        }
                    })), 14);
        }
    }

    private void chooseDateRange() {
        if (store.state.history.isEmpty()) {
            toast("还没有训练记录。");
            return;
        }
        LinearLayout form = column();
        LocalDate today = LocalDate.now();
        LocalDate[] days = {today.minusDays(30), today};
        dateSetting(form, "从", days, 0);
        dateSetting(form, "到", days, 1);
        submitDialog("按日期范围导出", form, "选择保存位置", () -> {
            if (days[0].isAfter(days[1])) {
                toast("开始日期须早于或等于结束日期。");
                return false;
            }
            if (store.state.sessionsBetween(days[0], days[1], ZoneId.systemDefault()).isEmpty()) {
                toast("这个日期范围内没有训练记录。");
                return false;
            }
            exportFrom = days[0].toString();
            exportThrough = days[1].toString();
            createDocument(CSV_RANGE, "text/csv", "csv");
            return true;
        });
    }

    private void dateSetting(LinearLayout form, String label, LocalDate[] days, int index) {
        Button button = button(label + " " + days[index].format(DAY), false, () -> {});
        button.setOnClickListener(v -> {
            LocalDate initial = days[index];
            new DatePickerDialog(this, (view, year, month, day) -> {
                days[index] = LocalDate.of(year, month + 1, day);
                button.setText(label + " " + days[index].format(DAY));
            }, initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth()).show();
        });
        place(form, button, 6);
    }

    private void exportPreset(int index) {
        exportIndex = index;
        createDocument(CSV_PRESET, "text/csv", "csv");
    }

    private void exportWorkout(int index) {
        if (index < 0) return;
        exportIndex = index;
        createDocument(CSV_SESSION, "text/csv", "csv");
    }

    private void createDocument(int code, String type, String extension) {
        String name = switch (code) {
            case CSV_RANGE -> "健身计时-" + exportFrom + "至" + exportThrough;
            case CSV_PRESET -> "健身预设-" + fileName(store.state.presets.get(exportIndex).name);
            case CSV_SESSION -> "健身记录-" + fileName(store.state.history.get(exportIndex).plan.name);
            default -> "健身计时-" + LocalDate.now();
        };
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type).putExtra(Intent.EXTRA_TITLE, name + "." + extension);
        startActivityForResult(intent, code);
    }

    private String fileName(String raw) {
        return raw.replaceAll("[^\\p{L}\\p{N} _-]", "_");
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == IMPORT) {
            new Thread(() -> readBackup(uri), "backup-read").start();
        } else {
            WorkoutStore.State state = store.state;
            String output = switch (request) {
                case CSV -> state.csv();
                case BACKUP -> state.json().toString();
                case CSV_RANGE -> exportFrom == null || exportThrough == null ? null : WorkoutStore.State.csv(
                        state.sessionsBetween(LocalDate.parse(exportFrom), LocalDate.parse(exportThrough),
                                ZoneId.systemDefault()));
                case CSV_SESSION -> exportIndex < 0 || exportIndex >= state.history.size() ? null
                        : WorkoutStore.State.csv(java.util.Collections.singletonList(state.history.get(exportIndex)));
                case CSV_PRESET -> exportIndex < 0 || exportIndex >= state.presets.size() ? null
                        : WorkoutStore.State.presetCsv(state.presets.get(exportIndex));
                default -> null;
            };
            if (output == null) {
                toast("导出项目已不可用，请重新选择。");
                return;
            }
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
            if (restored.active != null && restored.active.timer != null) {
                restored.active.timer.boot = -1;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                confirm("恢复这份备份？", "备份包含 " + restored.history.size() + " 次训练和 "
                        + restored.presets.size() + " 个预设。恢复会覆盖手机上的现有训练数据。",
                        "恢复", () -> {
                            historyDetail = null;
                            presetEdit = null;
                            if (run(() -> store.restore(restored))) {
                                historyDay = null;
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

    private AlertDialog submitDialog(String title, LinearLayout form, String label,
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
        return dialog;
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

    private static double weightValue(EditText view, Training.WeightUnit unit, double originalKg) {
        return unit.parse(view.getText().toString(), originalKg);
    }

    private static int repValue(EditText view) {
        int value = Integer.parseInt(view.getText().toString().trim());
        if (value < 1 || value > 999) throw new NumberFormatException();
        return value;
    }

    private static Double rpeValue(EditText view) {
        String text = view.getText().toString().trim();
        if (text.isEmpty()) return null;
        double value = Double.parseDouble(text.replace(',', '.'));
        if (!Double.isFinite(value) || value < 1 || value > 10) throw new NumberFormatException();
        return value;
    }

    private static Integer rirValue(EditText view) {
        String text = view.getText().toString().trim();
        if (text.isEmpty()) return null;
        int value = Integer.parseInt(text);
        if (value < 0 || value > 30) throw new NumberFormatException();
        return value;
    }

    private static String movementMode(Training.Movement movement) {
        return movement.timed() ? "有氧 " + duration(movement.cardioSeconds) : movement.sets + " 组";
    }

    private static String planSummary(Training.Plan plan) {
        return plan.movements.size() + " 个动作 · " + activitySummary(plan.totalSets(), plan.timedCount());
    }

    private static String recordSummary(Training.Workout workout) {
        int cardio = 0;
        for (Training.SetEntry entry : workout.entries) if (entry.cardioMillis >= 0) cardio++;
        return activitySummary(workout.entries.size() - cardio, cardio);
    }

    private static String activitySummary(int sets, int cardio) {
        if (cardio == 0) return sets + " 组力量";
        if (sets == 0) return cardio + " 项有氧";
        return sets + " 组力量 · " + cardio + " 项有氧";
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

    private static String weightCaption(String label, Training.WeightUnit unit) {
        return label + "（" + unit.symbol + "）";
    }

    private static String weightLabel(double weight, Training.WeightUnit unit) {
        return weight == 0 ? "自重" : unit.format(weight) + " " + unit.symbol;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
