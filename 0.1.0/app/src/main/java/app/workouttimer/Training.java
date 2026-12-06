package app.workouttimer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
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
        Breaks rest = new Breaks(90);

        Movement(String name) {
            this.name = name;
            rest.resize(sets - 1);
        }

        JSONObject json() {
            JSONObject data = new JSONObject();
            put(data, "name", name);
            put(data, "sets", sets);
            put(data, "weightKg", weight);
            put(data, "reps", reps);
            put(data, "note", note);
            put(data, "rest", rest.json());
            return data;
        }

        static Movement read(JSONObject data) throws JSONException {
            Movement movement = new Movement(Training.name(data, "name"));
            movement.sets = bounded(data, "sets", 1, MAX_SETS);
            movement.weight = weight(data);
            movement.reps = bounded(data, "reps", 1, 999);
            movement.note = data.getString("note");
            if (movement.note.length() > 300) throw new JSONException("note");
            movement.rest = Breaks.read(data.getJSONObject("rest"), movement.sets - 1);
            return movement;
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
        Breaks rest = new Breaks(120);
        final ArrayList<Movement> movements = new ArrayList<>();

        Plan(String name) {
            this.name = name;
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
            put(data, "plannedRestSeconds", plannedRest);
            put(data, "actualRestMillis", actualRest);
            put(data, "restResult", restResult);
            return data;
        }

        static SetEntry read(JSONObject data) throws JSONException {
            SetEntry entry = new SetEntry(weight(data), bounded(data, "reps", 1, 999),
                    data.getLong("completed"));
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
            Position current = position(entries.size());
            if (rest != null || current == null || ended != 0) return;
            entries.add(new SetEntry(weight, reps, wall));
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
