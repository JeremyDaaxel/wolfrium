package org.wolfnative.sample;

import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

/** Event phases shared between the Android player and the desktop replay. */
final class EventScheduler {
    private boolean opening;

    void reset(boolean newGame) { opening = newGame; }

    void step(Map<Integer, Interpreter> maps, Runnable mapPass, Runnable mainPass,
              Map<Integer, Interpreter> commons, Runnable commonPass) {
        step(maps, mapPass, mainPass, commons, commonPass, false);
    }

    /** When held is true (a transition with wait runs), wait counters stay frozen (2.22/3.69; w180t). */
    void step(Map<Integer, Interpreter> maps, Runnable mapPass, Runnable mainPass,
              Map<Integer, Interpreter> commons, Runnable commonPass, boolean held) {
        boolean mapOnly = opening;
        opening = false;
        if (!held) for (Interpreter in : maps.values()) in.frame();
        mapPass.run();
        // Fresh start only. Recorded S1 begins 22, then 13 or 43.
        // No evidence for replaying the opening pass on transfers or restored saves.
        if (mapOnly) return;
        mainPass.run();
        if (!held) for (Interpreter in : commons.values()) in.frame();
        commonPass.run();
    }

    static boolean active(JSONObject ce, Memory memory, int mapId) {
        Memory.Ctx ctx = new Memory.Ctx(mapId, -1, ce.optInt("id"));
        return Memory.compare(memory.get(ce.optInt("variable"), ctx), ce.optInt("value"), // the number as it is, even from 1000000 on
               
                ce.optInt("condition") >> 4);
    }

    interface Runner { void run(Interpreter in); }

    /** Sample every common trigger before any common executes. An inactive waiting event is cancelled. */
    static void parallelCommons(Interpreter.Host host, Memory memory, int mapId, JSONArray events,
                                Map<Integer, Interpreter> running, Set<Integer> halted, Runner runner) throws JSONException {
        runCommons(host, mapId, events, sampleCommons(memory, mapId, events, running), running, halted, runner);
    }

    /**
     * The game samples them with the map pages: at the start of the frame and when the main event is idle, not while it
     * runs, so a variable that a busy main event sets counts from the next frame on (2.22 FUN_00449ee0, called by
     * FUN_0044b650 and FUN_0044ed30).
     */
    static boolean[] sampleCommons(Memory memory, int mapId, JSONArray events, Map<Integer, Interpreter> running) throws JSONException {
        boolean[] eligible = new boolean[events.length()];
        for (int i = 0; i < eligible.length; i++) {
            JSONObject ce = events.getJSONObject(i);
            int trigger = ce.optInt("condition") & 15, id = ce.getInt("id");
            // Trigger 3 is unconditional, even if an old comparison is still stored.
            eligible[i] = trigger == 3 || (trigger == 2 && active(ce, memory, mapId));
            if (!eligible[i]) {
                Interpreter old = running.remove(id);
                if (old != null) old.abort();
            }
        }
        return eligible;
    }

    static void runCommons(Interpreter.Host host, int mapId, JSONArray events, boolean[] eligible,
                           Map<Integer, Interpreter> running, Set<Integer> halted, Runner runner) throws JSONException {
        for (int i = 0; i < eligible.length; i++) {
            if (!eligible[i]) continue;
            JSONObject ce = events.getJSONObject(i);
            int id = ce.getInt("id");
            if (halted.contains(id)) continue;
            Interpreter in = running.get(id);
            if (in == null) {
                in = new Interpreter(host, "Común paralelo " + id + " " + ce.optString("name"), true,
                        ce.getJSONArray("commands"), new Memory.Ctx(mapId, -1, id));
                running.put(id, in);
            }
            runner.run(in);
            if (in.finished()) running.remove(id);
        }
    }
}
