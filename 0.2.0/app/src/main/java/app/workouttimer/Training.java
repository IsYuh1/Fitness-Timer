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
            put(data, "reps", reps);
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

        static Movement read(JSONObject data) throws JSONException {
            Movement movement = new Movement(Training.name(data, "name"));
            movement.sets = bounded(data, "sets", 1, MAX_SETS);
            movement.weight = weight(data);
            movement.reps = bounded(data, "reps", 1, 999);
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

        String format(double kg) {
            BigDecimal value = BigDecimal.valueOf(kg / kgPerUnit);
            if (this == LB) value = value.setScale(2, RoundingMode.HALF_UP);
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
            int edge = index > 0 ? index - 1 : index;
            if (edge < rest.values.size()) rest.values.remove(edge);
            movements.remove(index);
            rest.resize(Math.max(0, movements.size() - 1));
        }

        void add(Movement movement) {
            movements.add(movement);
            rest.resize(movements.size() - 1);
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
            for (int i = 0; i < movements.size() - 1; i++) result.rest.values.add(rest.seconds(i));
            result.rest.values.add(rest.common);
            for (int i = 0; i < source.movements.size() - 1; i++) {
                result.rest.values.add(source.rest.seconds(i));
            }
            result.rest.uniform = rest.uniform
                    && result.rest.values.stream().allMatch(seconds -> seconds == rest.common);
            result.movements.addAll(source.copy().movements);
            return result;
        }

        int totalSets() {
            int sets = 0;
            for (Movement movement : movements) sets += movement.sets;
            return sets;
        }

        int restSeconds() {
            int total = 0;
            for (Movement movement : movements) {
                for (int i = 0; i < movement.sets - 1; i++) total += movement.rest.seconds(i);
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
                return read(json());
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }

        static Plan read(JSONObject data) throws JSONException {
            Plan plan = new Plan(Training.name(data, "name"));
            plan.sourcePreset = optionalText(data, "sourcePreset", 80);
            JSONArray array = data.getJSONArray("movements");
            if (array.length() > MAX_MOVEMENTS) throw new JSONException("movements");
            for (int i = 0; i < array.length(); i++) {
                plan.movements.add(Movement.read(array.getJSONObject(i)));
            }
            plan.rest = Breaks.read(data.getJSONObject("rest"), Math.max(0, array.length() - 1));
            return plan;
        }
    }

    record Position(int movement, int set) {}

    static final class SetEntry {
        final double weight;
        final int reps;
        final long completed;
        Double rpe;
        Integer rir;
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
            put(data, "plannedRestSeconds", plannedRest);
            put(data, "actualRestMillis", actualRest);
            put(data, "restResult", restResult);
            return data;
        }

        static SetEntry read(JSONObject data) throws JSONException {
            SetEntry entry = new SetEntry(weight(data), bounded(data, "reps", 1, 999),
                    data.getLong("completed"));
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

    static final class Rest {
        final String id;
        final boolean betweenMovements;
        long endsElapsed;
        long endsWall;
        int boot;
        long paused;
        long usedMillis;
        long remainingAtStart;

        Rest(boolean betweenMovements) {
            this(UUID.randomUUID().toString(), betweenMovements);
        }

        private Rest(String id, boolean betweenMovements) {
            this.id = id;
            this.betweenMovements = betweenMovements;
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
            put(data, "betweenMovements", betweenMovements);
            put(data, "endsElapsed", endsElapsed);
            put(data, "endsWall", endsWall);
            put(data, "boot", boot);
            put(data, "pausedMillis", paused);
            put(data, "usedMillis", usedMillis);
            put(data, "remainingAtStart", remainingAtStart);
            return data;
        }

        static Rest read(JSONObject data) throws JSONException {
            Rest rest = new Rest(name(data, "id"), data.getBoolean("betweenMovements"));
            rest.endsElapsed = data.getLong("endsElapsed");
            rest.endsWall = data.getLong("endsWall");
            rest.boot = data.getInt("boot");
            rest.paused = data.getLong("pausedMillis");
            rest.usedMillis = data.getLong("usedMillis");
            rest.remainingAtStart = data.getLong("remainingAtStart");
            if (rest.remainingAtStart <= 0 || rest.remainingAtStart > MAX_REST * 1000L
                    || rest.paused < 0 || rest.paused > MAX_REST * 1000L || rest.usedMillis < 0) {
                throw new JSONException("rest");
            }
            return rest;
        }
    }

    static final class Workout {
        final Plan plan;
        final long started;
        final ArrayList<SetEntry> entries = new ArrayList<>();
        long ended;
        String note = "";
        Rest rest;

        Workout(Plan plan, long started) {
            this.plan = plan;
            this.started = started;
        }

        Position position(int setIndex) {
            for (int i = 0; i < plan.movements.size(); i++) {
                int sets = plan.movements.get(i).sets;
                if (setIndex < sets) return new Position(i, setIndex);
                setIndex -= sets;
            }
            return null;
        }

        SetEntry last() {
            return entries.isEmpty() ? null : entries.get(entries.size() - 1);
        }

        void complete(double weight, int reps, long elapsed, long wall, int boot) {
            complete(weight, reps, null, null, elapsed, wall, boot);
        }

        void complete(double weight, int reps, Double rpe, Integer rir, long elapsed, long wall, int boot) {
            Position current = position(entries.size());
            if (rest != null || current == null || ended != 0) return;
            SetEntry entry = new SetEntry(weight, reps, wall);
            entry.rpe = rpe;
            entry.rir = rir;
            entries.add(entry);
            Position next = position(entries.size());
            if (next == null) return;
            boolean between = current.movement() != next.movement();
            int duration = between ? plan.rest.seconds(current.movement())
                    : plan.movements.get(current.movement()).rest.seconds(current.set());
            last().plannedRest = duration;
            if (duration > 0) {
                rest = new Rest(between);
                rest.start(duration * 1000L, elapsed, wall, boot);
                last().restResult = "running";
            }
        }

        Plan repeatPlan() {
            Plan repeated = plan.copy();
            int current = -1;
            for (int i = 0; i < entries.size(); i++) {
                Position position = position(i);
                Movement movement = repeated.movements.get(position.movement());
                if (current != position.movement() && movement.targets.isEmpty()) {
                    for (int set = 0; set < movement.sets; set++) {
                        movement.targets.add(new Target(movement.weight, movement.reps));
                    }
                }
                current = position.movement();
                SetEntry entry = entries.get(i);
                movement.targets.set(position.set(), new Target(entry.weight, entry.reps));
            }
            return repeated;
        }

        void endRest(long remaining, boolean skipped) {
            if (rest == null) return;
            rest.account(remaining);
            last().actualRest = rest.usedMillis;
            last().restResult = skipped ? "skipped" : "done";
            rest = null;
        }

        void undo() {
            if (entries.isEmpty()) return;
            rest = null;
            entries.remove(entries.size() - 1);
        }

        JSONObject json() {
            JSONObject data = new JSONObject();
            put(data, "plan", plan.json());
            put(data, "started", started);
            put(data, "ended", ended);
            if (!note.isEmpty()) put(data, "note", note);
            JSONArray sets = new JSONArray();
            for (SetEntry entry : entries) sets.put(entry.json());
            put(data, "entries", sets);
            if (rest != null) put(data, "rest", rest.json());
            return data;
        }

        static Workout read(JSONObject data) throws JSONException {
            Workout workout = new Workout(Plan.read(data.getJSONObject("plan")),
                    data.getLong("started"));
            workout.ended = data.getLong("ended");
            workout.note = optionalText(data, "note", 500);
            JSONArray sets = data.getJSONArray("entries");
            if (workout.started <= 0 || workout.plan.movements.isEmpty()
                    || sets.length() > workout.plan.totalSets()
                    || (workout.ended != 0 && sets.length() == 0)) {
                throw new JSONException("workout");
            }
            for (int i = 0; i < sets.length(); i++) {
                workout.entries.add(SetEntry.read(sets.getJSONObject(i)));
            }
            if (data.has("rest")) {
                if (workout.ended != 0 || sets.length() == 0 || workout.position(sets.length()) == null) {
                    throw new JSONException("active rest");
                }
                workout.rest = Rest.read(data.getJSONObject("rest"));
            }
            for (int i = 0; i < sets.length(); i++) {
                boolean shouldRun = workout.rest != null && i == sets.length() - 1;
                if (workout.entries.get(i).restResult.equals("running") != shouldRun) {
                    throw new JSONException("active rest state");
                }
            }
            return workout;
        }
    }
}
