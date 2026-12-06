package app.workouttimer;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.AtomicFile;

import app.workouttimer.Training.Timer;
import app.workouttimer.Training.TimerKind;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

final class WorkoutStore {
    private static WorkoutStore instance;
    private final AtomicFile file;
    private final int bootCount;
    private IOException loadError;
    State state = new State();
    Runnable listener;
    java.util.function.Consumer<TimerKind> timerAlert;

    private WorkoutStore(Context context) {
        file = new AtomicFile(new File(context.getFilesDir(), "workouts.json"));
        bootCount = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        try {
            load();
        } catch (IOException e) {
            loadError = e;
        }
    }

    static WorkoutStore get(Context context) {
        if (instance == null) instance = new WorkoutStore(context.getApplicationContext());
        return instance;
    }

    boolean unavailable() {
        return loadError != null;
    }

    private void load() throws IOException {
        try {
            state = State.read(new String(file.readFully(), StandardCharsets.UTF_8));
        } catch (FileNotFoundException e) {
            if (file.getBaseFile().exists()) throw e;
            state = new State();
        } catch (JSONException e) {
            throw new IOException("无法读取训练记录", e);
        }
    }

    void change(Runnable operation) throws IOException {
        if (loadError != null) throw loadError;
        operation.run();
        try {
            write(state);
        } catch (IOException e) {
            try {
                load();
            } catch (IOException recoveryError) {
                loadError = recoveryError;
            }
            throw e;
        }
        if (listener != null) listener.run();
    }

    void restore(State restored) throws IOException {
        write(restored);
        state = restored;
        loadError = null;
        if (listener != null) listener.run();
    }

    private void write(State data) throws IOException {
        byte[] bytes = data.json().toString().getBytes(StandardCharsets.UTF_8);
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(bytes);
            file.finishWrite(stream);
        } catch (IOException | RuntimeException e) {
            file.failWrite(stream);
            throw e;
        }
    }

    Timer timer() {
        return state.active == null ? null : state.active.timer;
    }

    long remaining(Timer timer) {
        return timer.remaining(SystemClock.elapsedRealtime(), System.currentTimeMillis(), bootCount);
    }

    void chooseMovement(int index) throws IOException {
        change(() -> state.active.choose(index, SystemClock.elapsedRealtime(), System.currentTimeMillis(), bootCount));
    }

    void restartCardio() throws IOException {
        change(() -> state.active.startCardio(SystemClock.elapsedRealtime(), System.currentTimeMillis(), bootCount));
    }

    void complete(double weight, int reps, Double rpe, Integer rir) throws IOException {
        change(() -> state.active.complete(weight, reps, rpe, rir, SystemClock.elapsedRealtime(),
                System.currentTimeMillis(), bootCount));
    }

    boolean controlTimer(String id, String action) throws IOException {
        Timer timer = timer();
        if (timer == null || !timer.id.equals(id)) return false;
        boolean cardio = timer.kind == TimerKind.CARDIO;
        long elapsed = SystemClock.elapsedRealtime();
        long wall = System.currentTimeMillis();
        long left = timer.remaining(elapsed, wall, bootCount);
        boolean allowed = switch (action) {
            case "expire" -> left == 0 && timer.paused == 0;
            case "finish" -> cardio;
            case "toggle" -> left > 0;
            case "skip", "extend" -> !cardio && left > 0;
            default -> false;
        };
        if (!allowed) return false;
        change(() -> {
            switch (action) {
                case "expire", "skip", "finish" -> {
                    if (cardio) state.active.completeCardio(left, elapsed, wall, bootCount);
                    else state.active.endRest(left, action.equals("skip"));
                }
                case "toggle" -> {
                    if (timer.paused == 0) {
                        timer.account(left);
                        timer.paused = left;
                    } else {
                        timer.start(left, elapsed, wall, bootCount);
                    }
                }
                case "extend" -> {
                    long next = Math.min(Training.MAX_REST * 1000L, left + 15_000);
                    if (timer.paused > 0) {
                        timer.paused = next;
                    } else {
                        timer.account(left);
                        timer.start(next, elapsed, wall, bootCount);
                    }
                }
            }
        });
        return true;
    }

    static final class State {
        Training.Plan draft = new Training.Plan("自由训练");
        Training.Workout active;
        final ArrayList<Training.Plan> presets = new ArrayList<>();
        final ArrayList<Training.Workout> history = new ArrayList<>();
        boolean vibrate = true;
        boolean sound;
        boolean keepScreenOn;
        Training.WeightUnit weightUnit = Training.WeightUnit.KG;
        int defaultSetRest = 90;
        int defaultMovementRest = 120;
        String tone = "system";

        Training.Plan newPlan(String name) {
            return new Training.Plan(name, defaultMovementRest);
        }

        JSONObject json() {
            JSONObject data = new JSONObject();
            Training.put(data, "schemaVersion", 2);
            Training.put(data, "draft", draft.json());
            if (active != null) Training.put(data, "active", active.json());
            JSONArray saved = new JSONArray();
            for (Training.Plan plan : presets) saved.put(plan.json());
            JSONArray sessions = new JSONArray();
            for (Training.Workout workout : history) sessions.put(workout.json());
            Training.put(data, "presets", saved);
            Training.put(data, "history", sessions);
            Training.put(data, "vibrate", vibrate);
            Training.put(data, "sound", sound);
            Training.put(data, "keepScreenOn", keepScreenOn);
            Training.put(data, "weightUnit", weightUnit.symbol);
            Training.put(data, "defaultSetRest", defaultSetRest);
            Training.put(data, "defaultMovementRest", defaultMovementRest);
            Training.put(data, "tone", tone);
            return data;
        }

        static State read(String content) throws JSONException {
            JSONObject data = new JSONObject(content);
            int schema = data.getInt("schemaVersion");
            if (schema != 1 && schema != 2) throw new JSONException("schemaVersion");
            State state = new State();
            state.draft = Training.Plan.read(data.getJSONObject("draft"));
            if (data.has("active")) {
                state.active = Training.Workout.read(data.getJSONObject("active"));
                if (state.active.ended != 0) throw new JSONException("active");
            }
            JSONArray presets = data.getJSONArray("presets");
            for (int i = 0; i < presets.length(); i++) {
                Training.Plan preset = Training.Plan.read(presets.getJSONObject(i));
                if (preset.movements.isEmpty()) throw new JSONException("presets");
                state.presets.add(preset);
            }
            JSONArray history = data.getJSONArray("history");
            for (int i = 0; i < history.length(); i++) {
                Training.Workout workout = Training.Workout.read(history.getJSONObject(i));
                if (workout.ended == 0) throw new JSONException("history");
                state.history.add(workout);
            }
            state.vibrate = data.getBoolean("vibrate");
            state.sound = data.getBoolean("sound");
            state.keepScreenOn = data.getBoolean("keepScreenOn");
            if (data.has("weightUnit")) {
                state.weightUnit = switch (data.getString("weightUnit")) {
                    case "kg" -> Training.WeightUnit.KG;
                    case "lb" -> Training.WeightUnit.LB;
                    default -> throw new JSONException("weightUnit");
                };
            }
            if (data.has("defaultSetRest")) {
                state.defaultSetRest = Training.bounded(data, "defaultSetRest", 0, Training.MAX_REST);
            }
            if (data.has("defaultMovementRest")) {
                state.defaultMovementRest = Training.bounded(data, "defaultMovementRest", 0, Training.MAX_REST);
            }
            if (data.has("tone")) {
                state.tone = data.getString("tone");
                switch (state.tone) {
                    case "system", "short", "double" -> { }
                    default -> throw new JSONException("tone");
                }
            }
            return state;
        }

        List<Training.Workout> sessionsBetween(LocalDate from, LocalDate through, ZoneId zone) {
            ArrayList<Training.Workout> selected = new ArrayList<>();
            for (Training.Workout workout : history) {
                LocalDate day = Instant.ofEpochMilli(workout.started).atZone(zone).toLocalDate();
                if (!day.isBefore(from) && !day.isAfter(through)) selected.add(workout);
            }
            return selected;
        }

        String csv() {
            return csv(history);
        }

        static String csv(List<Training.Workout> sessions) {
            StringBuilder csv = new StringBuilder("\uFEFF训练名称,开始时间,结束时间,动作,组,重量(kg),次数,组完成时间,计划间歇(秒),实际计时(秒),间歇状态,RPE,RIR,动作备注,训练备注,预设名称,肌群,器械,有氧目标(秒),有氧实际(秒)\r\n");
            DateTimeFormatter time = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneId.systemDefault());
            for (Training.Workout workout : sessions) {
                for (int i = 0; i < workout.entries.size(); i++) {
                    Training.Position position = workout.position(i);
                    Training.SetEntry set = workout.entries.get(i);
                    Training.Movement movement = workout.plan.movements.get(position.movement());
                    csv.append(cell(workout.plan.name)).append(',')
                            .append(time.format(Instant.ofEpochMilli(workout.started))).append(',')
                            .append(time.format(Instant.ofEpochMilli(workout.ended))).append(',')
                            .append(cell(movement.name)).append(',');
                    if (movement.timed()) csv.append(",,,");
                    else csv.append(position.set() + 1).append(',').append(set.weight).append(',').append(set.reps).append(',');
                    csv.append(time.format(Instant.ofEpochMilli(set.completed))).append(',')
                            .append(set.plannedRest).append(',')
                            .append(set.actualRest / 1000.0).append(',')
                            .append(switch (set.restResult) {
                                case "done" -> "完成";
                                case "skipped" -> "跳过";
                                default -> "无";
                            }).append(',')
                            .append(set.rpe == null ? "" : set.rpe).append(',')
                            .append(set.rir == null ? "" : set.rir).append(',')
                            .append(cell(movement.note)).append(',')
                            .append(cell(workout.note)).append(',')
                            .append(cell(workout.plan.sourcePreset)).append(',')
                            .append(cell(movement.muscle)).append(',')
                            .append(cell(movement.equipment)).append(',');
                    if (movement.timed()) csv.append(movement.cardioSeconds).append(',').append(set.cardioMillis / 1000.0);
                    else csv.append(',');
                    csv.append("\r\n");
                }
            }
            return csv.toString();
        }

        static String presetCsv(Training.Plan plan) {
            StringBuilder csv = new StringBuilder("\uFEFF预设名称,动作顺序,动作,组,目标重量(kg),目标次数,组间休息(秒),动作间休息(秒),肌群,器械,备注,有氧目标(秒)\r\n");
            for (int i = 0; i < plan.movements.size(); i++) {
                Training.Movement movement = plan.movements.get(i);
                for (int set = 0; set < movement.steps(); set++) {
                    boolean last = set + 1 == movement.steps();
                    csv.append(cell(plan.name)).append(',').append(i + 1).append(',')
                            .append(cell(movement.name)).append(',');
                    if (movement.timed()) csv.append(",,,");
                    else {
                        Training.Target target = movement.target(set);
                        csv.append(set + 1).append(',').append(target.weight()).append(',').append(target.reps()).append(',');
                    }
                    if (!last) csv.append(movement.rest.seconds(set));
                    csv.append(',');
                    if (last && plan.movements.size() > 1) csv.append(plan.rest.seconds(i));
                    csv.append(',').append(cell(movement.muscle)).append(',')
                            .append(cell(movement.equipment)).append(',')
                            .append(cell(movement.note)).append(',');
                    if (movement.timed()) csv.append(movement.cardioSeconds);
                    csv.append("\r\n");
                }
            }
            return csv.toString();
        }

        private static String cell(String value) {
            String trimmed = value.trim();
            if (!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0) value = "'" + value;
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
    }
}
