package app.workouttimer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

final class Training {
    static final int MAX_REST = 59 * 60 + 59;
    static final int MAX_CARDIO = 99 * 60 + 59;
    static final int MAX_SETS = 30;
    static final int MAX_MOVEMENTS = 50;

    private Training() {}

    static int bounded(JSONObject data, String key, int min, int max) throws JSONException {
        int value = data.getInt(key);
        if (value < min || value > max) throw new JSONException(key);
        return value;
    }

    static String name(JSONObject data, String key) throws JSONException {
        String value = data.getString(key).trim();
        if (value.isEmpty() || value.length() > 80) throw new JSONException(key);
        return value;
    }

    static String optionalText(JSONObject data, String key, int max) throws JSONException {
        String value = data.has(key) ? data.getString(key) : "";
        if (value.length() > max) throw new JSONException(key);
        return value;
    }

    static void put(JSONObject data, String key, Object value) {
        try {
            data.put(key, value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(key, e);
        }
    }

    static final class Breaks {
        boolean uniform = true;
        int common;
        final ArrayList<Integer> values = new ArrayList<>();

        Breaks(int common) {
            this.common = common;
        }

        void resize(int count) {
            while (values.size() > count) values.remove(values.size() - 1);
            while (values.size() < count) values.add(common);
        }

        int seconds(int index) {
            return uniform ? common : values.get(index);
        }

        JSONObject json() {
            JSONObject data = new JSONObject();
            put(data, "uniform", uniform);
            put(data, "seconds", common);
            put(data, "individual", new JSONArray(values));
            return data;
        }

        static Breaks read(JSONObject data, int count) throws JSONException {
            Breaks breaks = new Breaks(bounded(data, "seconds", 0, MAX_REST));
            breaks.uniform = data.getBoolean("uniform");
            JSONArray values = data.getJSONArray("individual");
            if (values.length() != count) throw new JSONException("individual");
            for (int i = 0; i < count; i++) {
                int value = values.getInt(i);
                if (value < 0 || value > MAX_REST) throw new JSONException("individual");
                breaks.values.add(value);
            }
            return breaks;
        }
    }

    static final class Movement {
        String name;
        int sets = 3;
        double weight;
        int reps = 12;
        WeightUnit unit = WeightUnit.KG;
        int cardioSeconds;
        String note = "";
        String muscle = "";
        String equipment = "";
        Breaks rest;
        final ArrayList<Target> targets = new ArrayList<>();

        Movement(String name) {
            this(name, 90);
        }

        Movement(String name, int defaultRest) {
            this.name = name;
            rest = new Breaks(defaultRest);
            rest.resize(sets - 1);
        }

        Target target(int index) {
            return targets.isEmpty() ? new Target(weight, reps) : targets.get(index);
        }

        boolean timed() {
            return cardioSeconds > 0;
        }

        int steps() {
            return timed() ? 1 : sets;
        }

        void resizeTargets() {
            if (targets.isEmpty()) return;
            while (targets.size() > sets) targets.remove(targets.size() - 1);
            while (targets.size() < sets) targets.add(new Target(weight, reps));
        }

        JSONObject json() {
            JSONObject data = new JSONObject();
            put(data, "name", name);
            put(data, "sets", sets);
            put(data, "weightKg", weight);
            put(data, "weightUnit", unit.symbol);
            put(data, "reps", reps);
            if (timed()) put(data, "cardioSeconds", cardioSeconds);
            put(data, "note", note);
            if (!muscle.isEmpty()) put(data, "muscle", muscle);
            if (!equipment.isEmpty()) put(data, "equipment", equipment);
            if (!targets.isEmpty()) {
                JSONArray array = new JSONArray();
                for (Target target : targets) array.put(target.json());
                put(data, "targets", array);
            }
            put(data, "rest", rest.json());
            return data;
        }

        static Movement read(JSONObject data, WeightUnit legacyUnit) throws JSONException {
            Movement movement = new Movement(Training.name(data, "name"));
            movement.sets = bounded(data, "sets", 1, MAX_SETS);
            movement.weight = weight(data);
            movement.unit = data.has("weightUnit") ? WeightUnit.read(data.getString("weightUnit")) : legacyUnit;
            movement.reps = bounded(data, "reps", 1, 999);
            if (data.has("cardioSeconds")) {
                movement.cardioSeconds = bounded(data, "cardioSeconds", 1, MAX_CARDIO);
            }
            movement.note = optionalText(data, "note", 300);
            movement.muscle = optionalText(data, "muscle", 60);
            movement.equipment = optionalText(data, "equipment", 60);
            if (data.has("targets")) {
                JSONArray targets = data.getJSONArray("targets");
                if (targets.length() != movement.sets) throw new JSONException("targets");
                for (int i = 0; i < targets.length(); i++) {
                    movement.targets.add(Target.read(targets.getJSONObject(i)));
                }
            }
            movement.rest = Breaks.read(data.getJSONObject("rest"), movement.sets - 1);
            return movement;
        }
    }

    record Target(double weight, int reps) {
        JSONObject json() {
            JSONObject data = new JSONObject();
            put(data, "weightKg", weight);
            put(data, "reps", reps);
            return data;
        }

        static Target read(JSONObject data) throws JSONException {
            return new Target(Training.weight(data), bounded(data, "reps", 1, 999));
        }
    }

    enum WeightUnit {
        KG("kg", 1), LB("lb", 0.45359237);

        final String symbol;
        private final double kgPerUnit;

        WeightUnit(String symbol, double kgPerUnit) {
            this.symbol = symbol;
            this.kgPerUnit = kgPerUnit;
        }

        static WeightUnit read(String symbol) throws JSONException {
            return switch (symbol) {
                case "kg" -> KG;
                case "lb" -> LB;
                default -> throw new JSONException("weightUnit");
            };
        }

        String format(double kg) {
            BigDecimal value = BigDecimal.valueOf(kg / kgPerUnit);
            value = value.setScale(this == LB ? 2 : 4, RoundingMode.HALF_UP);
            return value.stripTrailingZeros().toPlainString();
        }

        double parse(String text, double originalKg) {
            double entered = Double.parseDouble(text.trim().replace(',', '.'));
            double kg = entered == Double.parseDouble(format(originalKg)) ? originalKg : entered * kgPerUnit;
            if (!Double.isFinite(kg) || kg < 0 || kg > 9999) throw new NumberFormatException();
            return kg;
        }
    }

    static double weight(JSONObject data) throws JSONException {
        double weight = data.getDouble("weightKg");
        if (!Double.isFinite(weight) || weight < 0 || weight > 9999) {
            throw new JSONException("weightKg");
        }
        return weight;
    }

    static final class Plan {
        String name;
        String sourcePreset = "";
        Breaks rest;
        final ArrayList<Movement> movements = new ArrayList<>();

        Plan(String name) {
            this(name, 120);
        }

        Plan(String name, int defaultRest) {
            this.name = name;
            rest = new Breaks(defaultRest);
        }

        void remove(int index) {
            rest.values.remove(index);
            movements.remove(index);
        }

        void add(Movement movement) {
            movements.add(movement);
            rest.resize(movements.size());
        }

        void move(int from, int to) {
            if (from == to) return;
            movements.add(to, movements.remove(from));
            rest.values.add(to, rest.values.remove(from));
        }

        Plan appended(Plan source) {
            if (movements.size() + source.movements.size() > MAX_MOVEMENTS) {
                throw new IllegalArgumentException("Too many movements");
            }
            if (source.movements.isEmpty()) return copy();
            if (movements.isEmpty()) {
                Plan result = source.copy();
                result.name = name;
                result.sourcePreset = sourcePreset;
                return result;
            }
            Plan result = copy();
            result.rest.values.clear();
            for (int i = 0; i < movements.size(); i++) result.rest.values.add(rest.seconds(i));
            for (int i = 0; i < source.movements.size(); i++) {
                result.rest.values.add(source.rest.seconds(i));
            }
            result.rest.uniform = rest.uniform
                    && result.rest.values.stream().allMatch(seconds -> seconds == rest.common);
            result.movements.addAll(source.copy().movements);
            return result;
        }

        int totalSets() {
            int sets = 0;
            for (Movement movement : movements) {
                if (!movement.timed()) sets += movement.sets;
            }
            return sets;
        }

        int timedCount() {
            int count = 0;
            for (Movement movement : movements) if (movement.timed()) count++;
            return count;
        }

        int totalSteps() {
            return totalSets() + timedCount();
        }

        int restSeconds() {
            int total = 0;
            for (Movement movement : movements) {
                for (int i = 0; i < movement.steps() - 1; i++) total += movement.rest.seconds(i);
            }
            for (int i = 0; i < movements.size() - 1; i++) total += rest.seconds(i);
            return total;
        }

        JSONObject json() {
            JSONObject data = new JSONObject();
            put(data, "name", name);
            if (!sourcePreset.isEmpty()) put(data, "sourcePreset", sourcePreset);
            put(data, "rest", rest.json());
            JSONArray array = new JSONArray();
            for (Movement movement : movements) array.put(movement.json());
            put(data, "movements", array);
            return data;
        }

        Plan copy() {
            try {
                return read(json(), WeightUnit.KG);
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }

        static Plan read(JSONObject data, WeightUnit legacyUnit) throws JSONException {
            Plan plan = new Plan(Training.name(data, "name"));
            plan.sourcePreset = optionalText(data, "sourcePreset", 80);
            JSONArray array = data.getJSONArray("movements");
            if (array.length() > MAX_MOVEMENTS) throw new JSONException("movements");
            for (int i = 0; i < array.length(); i++) {
                plan.movements.add(Movement.read(array.getJSONObject(i), legacyUnit));
            }
            JSONObject rest = data.getJSONObject("rest");
            int count = rest.getJSONArray("individual").length();
            if (count != array.length() && count != Math.max(0, array.length() - 1)) {
                throw new JSONException("movement rests");
            }
            plan.rest = Breaks.read(rest, count);
            plan.rest.resize(array.length());
            return plan;
        }
    }

    record Position(int movement, int set) {}

    static final class SetEntry {
        double weight;
        int reps;
        long completed;
        Double rpe;
        Integer rir;
        long cardioMillis = -1;
        boolean addedSet;
        int plannedRest;
        long actualRest;
        String restResult = "none";

        SetEntry(double weight, int reps, long completed) {
            this.weight = weight;
            this.reps = reps;
            this.completed = completed;
        }

        JSONObject json() {
            JSONObject data = new JSONObject();
            put(data, "weightKg", weight);
            put(data, "reps", reps);
            put(data, "completed", completed);
            if (rpe != null) put(data, "rpe", rpe);
            if (rir != null) put(data, "rir", rir);
            if (cardioMillis >= 0) put(data, "cardioMillis", cardioMillis);
            if (addedSet) put(data, "addedSet", true);
            put(data, "plannedRestSeconds", plannedRest);
            put(data, "actualRestMillis", actualRest);
            put(data, "restResult", restResult);
            return data;
        }

        static SetEntry read(JSONObject data) throws JSONException {
            boolean timed = data.has("cardioMillis");
            SetEntry entry = new SetEntry(weight(data), bounded(data, "reps", timed ? 0 : 1, timed ? 0 : 999),
                    data.getLong("completed"));
            if (data.has("addedSet")) entry.addedSet = data.getBoolean("addedSet");
            if (timed) {
                entry.cardioMillis = data.getLong("cardioMillis");
                if (entry.cardioMillis < 0 || entry.cardioMillis > MAX_CARDIO * 1000L) {
                    throw new JSONException("cardioMillis");
                }
            }
            if (data.has("rpe")) {
                entry.rpe = data.getDouble("rpe");
                if (!Double.isFinite(entry.rpe) || entry.rpe < 1 || entry.rpe > 10) throw new JSONException("rpe");
            }
            if (data.has("rir")) entry.rir = bounded(data, "rir", 0, 30);
            entry.plannedRest = bounded(data, "plannedRestSeconds", 0, MAX_REST);
            entry.actualRest = data.getLong("actualRestMillis");
            entry.restResult = data.getString("restResult");
            if (entry.actualRest < 0) throw new JSONException("actualRestMillis");
            switch (entry.restResult) {
                case "none", "running", "done", "skipped" -> { }
                default -> throw new JSONException("restResult");
            }
            return entry;
        }
    }

    enum TimerKind {
        SET_REST, MOVEMENT_REST, CARDIO
    }

    static final class Timer {
        final String id;
        final TimerKind kind;
        long endsElapsed;
        long endsWall;
        int boot;
        long paused;
        long usedMillis;
        long remainingAtStart;

        Timer(TimerKind kind) {
            this(UUID.randomUUID().toString(), kind);
        }

        private Timer(String id, TimerKind kind) {
            this.id = id;
            this.kind = kind;
        }

        void start(long duration, long elapsed, long wall, int bootCount) {
            paused = 0;
            remainingAtStart = duration;
            endsElapsed = elapsed + duration;
            endsWall = wall + duration;
            boot = bootCount;
        }

        long remaining(long elapsed, long wall, int bootCount) {
            if (paused > 0) return paused;
            long remaining = bootCount >= 0 && bootCount == boot
                    ? endsElapsed - elapsed : endsWall - wall;
            return Math.max(0, Math.min(remainingAtStart, remaining));
        }

        void account(long remaining) {
            if (paused == 0) usedMillis += Math.max(0, remainingAtStart - remaining);
        }

        JSONObject json() {
            JSONObject data = new JSONObject();
            put(data, "id", id);
            put(data, "betweenMovements", kind == TimerKind.MOVEMENT_REST);
            put(data, "endsElapsed", endsElapsed);
            put(data, "endsWall", endsWall);
            put(data, "boot", boot);
            put(data, "pausedMillis", paused);
            put(data, "usedMillis", usedMillis);
            put(data, "remainingAtStart", remainingAtStart);
            return data;
        }

        static Timer read(JSONObject data, boolean cardio) throws JSONException {
            TimerKind kind = cardio ? TimerKind.CARDIO : data.getBoolean("betweenMovements")
                    ? TimerKind.MOVEMENT_REST : TimerKind.SET_REST;
            Timer timer = new Timer(name(data, "id"), kind);
            timer.endsElapsed = data.getLong("endsElapsed");
            timer.endsWall = data.getLong("endsWall");
            timer.boot = data.getInt("boot");
            timer.paused = data.getLong("pausedMillis");
            timer.usedMillis = data.getLong("usedMillis");
            timer.remainingAtStart = data.getLong("remainingAtStart");
            long max = (cardio ? MAX_CARDIO : MAX_REST) * 1000L;
            if (timer.remainingAtStart <= 0 || timer.remainingAtStart > max
                    || timer.paused < 0 || timer.paused > max || timer.usedMillis < 0
                    || (cardio && timer.usedMillis > max)) {
                throw new JSONException("timer");
            }
            return timer;
        }
    }

    static final class Workout {
        final Plan plan;
        long started;
        final ArrayList<SetEntry> entries = new ArrayList<>();
        private final ArrayList<Integer> order = new ArrayList<>();
        long ended;
        String note = "";
        Timer timer;

        Workout(Plan plan, long started) {
            this.plan = plan;
            this.started = started;
        }

        Position position(int stepIndex) {
            for (int movement : order) {
                int steps = plan.movements.get(movement).steps();
                if (stepIndex < steps) return new Position(movement, stepIndex);
                stepIndex -= steps;
            }
            return null;
        }

        Position current() {
            return position(entries.size());
        }

        boolean finished() {
            return entries.size() == plan.totalSteps();
        }

        int completedMovements() {
            return order.size() - (current() == null ? 0 : 1);
        }

        ArrayList<Integer> availableMovements() {
            ArrayList<Integer> available = new ArrayList<>();
            for (int i = 0; i < plan.movements.size(); i++) {
                if (!order.contains(i)) available.add(i);
            }
            return available;
        }

        SetEntry last() {
            return entries.isEmpty() ? null : entries.get(entries.size() - 1);
        }

        boolean choose(int movement, long elapsed, long wall, int boot) {
            if (ended != 0 || timer != null || current() != null || movement < 0
                    || movement >= plan.movements.size() || order.contains(movement)) return false;
            order.add(movement);
            startCardio(elapsed, wall, boot);
            return true;
        }

        void startCardio(long elapsed, long wall, int boot) {
            Position current = current();
            if (timer != null || current == null || ended != 0) return;
            Movement movement = plan.movements.get(current.movement());
            if (movement.timed()) {
                timer = new Timer(TimerKind.CARDIO);
                timer.start(movement.cardioSeconds * 1000L, elapsed, wall, boot);
            }
        }

        boolean canAddSet() {
            Position current = current();
            if (current == null || timer != null || ended != 0) return false;
            Movement movement = plan.movements.get(current.movement());
            return !movement.timed() && current.set() + 1 == movement.sets && movement.sets < MAX_SETS;
        }

        Target currentTarget() {
            Position current = current();
            if (current.set() == 0) return plan.movements.get(current.movement()).target(0);
            SetEntry previous = last();
            return new Target(previous.weight, previous.reps);
        }

        void complete(double weight, int reps, Double rpe, Integer rir, boolean addSet,
                      long elapsed, long wall, int boot) {
            Position current = current();
            if (timer != null || current == null || ended != 0
                    || plan.movements.get(current.movement()).timed()) return;
            if (addSet && !canAddSet()) return;
            SetEntry entry = new SetEntry(weight, reps, wall);
            entry.rpe = rpe;
            entry.rir = rir;
            if (addSet) {
                Movement movement = plan.movements.get(current.movement());
                movement.sets++;
                movement.rest.resize(movement.sets - 1);
                if (!movement.targets.isEmpty()) movement.targets.add(new Target(weight, reps));
                entry.addedSet = true;
            }
            record(current, entry, elapsed, wall, boot);
        }

        void completeCardio(long remaining, long elapsed, long wall, int boot) {
            if (timer == null || timer.kind != TimerKind.CARDIO) return;
            Position current = current();
            timer.account(remaining);
            SetEntry entry = new SetEntry(0, 0, wall);
            entry.cardioMillis = Math.min(timer.usedMillis,
                    plan.movements.get(current.movement()).cardioSeconds * 1000L);
            timer = null;
            record(current, entry, elapsed, wall, boot);
        }

        private void record(Position current, SetEntry entry, long elapsed, long wall, int boot) {
            entries.add(entry);
            if (finished()) return;
            boolean between = current() == null;
            entry.plannedRest = between ? plan.rest.seconds(current.movement())
                    : plan.movements.get(current.movement()).rest.seconds(current.set());
            if (entry.plannedRest > 0) {
                timer = new Timer(between ? TimerKind.MOVEMENT_REST : TimerKind.SET_REST);
                timer.start(entry.plannedRest * 1000L, elapsed, wall, boot);
                entry.restResult = "running";
            }
        }

        Plan repeatPlan() {
            Plan repeated = plan.copy();
            for (int i = 0; i < entries.size(); i++) {
                Position position = position(i);
                Movement movement = repeated.movements.get(position.movement());
                if (movement.timed()) continue;
                if (movement.targets.isEmpty()) {
                    for (int set = 0; set < movement.sets; set++) {
                        movement.targets.add(new Target(movement.weight, movement.reps));
                    }
                }
                SetEntry entry = entries.get(i);
                movement.targets.set(position.set(), new Target(entry.weight, entry.reps));
            }
            return repeated;
        }

        void endRest(long remaining, boolean skipped) {
            if (timer == null || timer.kind == TimerKind.CARDIO) return;
            timer.account(remaining);
            last().actualRest = timer.usedMillis;
            last().restResult = skipped ? "skipped" : "done";
            timer = null;
        }

        void undo() {
            if (entries.isEmpty() || (timer != null && timer.kind == TimerKind.CARDIO)) return;
            int previous = position(entries.size() - 1).movement();
            if (order.get(order.size() - 1) != previous) order.remove(order.size() - 1);
            timer = null;
            SetEntry removed = entries.remove(entries.size() - 1);
            if (removed.addedSet) {
                Movement movement = plan.movements.get(previous);
                movement.sets--;
                movement.rest.resize(movement.sets - 1);
                movement.resizeTargets();
            }
        }

        Workout copy() {
            try {
                return read(json(), WeightUnit.KG);
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }

        void reschedule(long newStart) {
            if (ended == 0 || newStart <= 0) throw new IllegalArgumentException("start time");
            long shift = newStart - started;
            long newEnd = Math.addExact(ended, shift);
            if (newEnd <= 0) throw new IllegalArgumentException("end time");
            for (SetEntry entry : entries) {
                if (Math.addExact(entry.completed, shift) <= 0) {
                    throw new IllegalArgumentException("completion time");
                }
            }
            for (SetEntry entry : entries) entry.completed += shift;
            started = newStart;
            ended = newEnd;
        }

        JSONObject json() {
            JSONObject data = new JSONObject();
            put(data, "plan", plan.json());
            put(data, "started", started);
            put(data, "ended", ended);
            if (!note.isEmpty()) put(data, "note", note);
            put(data, "order", new JSONArray(order));
            JSONArray sets = new JSONArray();
            for (SetEntry entry : entries) sets.put(entry.json());
            put(data, "entries", sets);
            if (timer != null) {
                put(data, timer.kind == TimerKind.CARDIO ? "cardio" : "rest", timer.json());
            }
            return data;
        }

        private void readOrder(JSONObject data, int completed) throws JSONException {
            int steps = 0;
            if (!data.has("order")) {
                // Older workouts completed movements in plan order.
                for (int i = 0; i < plan.movements.size() && steps < completed; i++) {
                    order.add(i);
                    steps += plan.movements.get(i).steps();
                }
            } else {
                JSONArray savedOrder = data.getJSONArray("order");
                for (int i = 0; i < savedOrder.length(); i++) {
                    int movement = savedOrder.getInt(i);
                    if (movement < 0 || movement >= plan.movements.size()
                            || order.contains(movement) || steps > completed) {
                        throw new JSONException("movement order");
                    }
                    order.add(movement);
                    steps += plan.movements.get(movement).steps();
                }
            }
            if (steps < completed) throw new JSONException("unfinished movement order");
        }

        static Workout read(JSONObject data, WeightUnit legacyUnit) throws JSONException {
            Workout workout = new Workout(Plan.read(data.getJSONObject("plan"), legacyUnit), data.getLong("started"));
            workout.ended = data.getLong("ended");
            workout.note = optionalText(data, "note", 500);
            JSONArray sets = data.getJSONArray("entries");
            if (workout.started <= 0 || workout.plan.movements.isEmpty()
                    || sets.length() > workout.plan.totalSteps()
                    || (workout.ended != 0 && sets.length() == 0)) {
                throw new JSONException("workout");
            }
            workout.readOrder(data, sets.length());
            for (int i = 0; i < sets.length(); i++) {
                SetEntry entry = SetEntry.read(sets.getJSONObject(i));
                Position position = workout.position(i);
                Movement movement = workout.plan.movements.get(position.movement());
                if (movement.timed() != (entry.cardioMillis >= 0)
                        || (entry.addedSet && (movement.timed() || position.set() + 1 >= movement.sets))) {
                    throw new JSONException("entry movement type");
                }
                workout.entries.add(entry);
            }
            if (data.has("rest") || data.has("cardio")) {
                boolean cardio = data.has("cardio");
                Position current = workout.current();
                if (workout.ended != 0 || (cardio && data.has("rest"))
                        || (cardio && (current == null
                        || !workout.plan.movements.get(current.movement()).timed()))
                        || (!cardio && (sets.length() == 0 || workout.finished()))) {
                    throw new JSONException("active timer");
                }
                workout.timer = Timer.read(data.getJSONObject(cardio ? "cardio" : "rest"), cardio);
                if (workout.timer.kind == TimerKind.SET_REST && current == null) {
                    throw new JSONException("set rest without a selected movement");
                }
            }
            for (int i = 0; i < sets.length(); i++) {
                boolean shouldRun = workout.timer != null && workout.timer.kind != TimerKind.CARDIO
                        && i == sets.length() - 1;
                if (workout.entries.get(i).restResult.equals("running") != shouldRun) {
                    throw new JSONException("active rest state");
                }
            }
            return workout;
        }
    }
}
