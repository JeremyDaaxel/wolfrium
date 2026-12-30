package org.wolfnative.sample;

import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The map as a save keeps it: every event's record, the party on its path, the chips and the camera. What the players
 * take back was measured by saving, changing everything and loading.
 */
final class MapState {
    private MapState() {}

    static void save(MainActivity a, JSONObject state) throws JSONException {
        JSONArray events = new JSONArray(), party = new JSONArray(), steps = new JSONArray();
        for (MainActivity.Actor e : a.actors.values()) events.put(record(a, e));
        for (MainActivity.Actor m : a.party) party.put(new JSONArray().put(m.x).put(m.y).put(m.direction));
        for (int[] d : a.heroSteps) steps.put(d[0] == 0 && d[1] == 0 ? 0 : 5 + d[0] - 3 * d[1]);
        state.put("events", events).put("party", party).put("steps", steps).put("moveDuringEvents", a.moveDuringEvents)
            .put("camera", new JSONArray().put((double) a.cameraX()).put((double) a.cameraY()).put(a.scrollLocked ? 1 : 0))
            .put("tileset", a.tilesetId).put("size", new JSONArray().put(a.mapW).put(a.mapH).put(a.layers))
            .put("cells", changes(a.tileData, a.mapCells())).put("chipFlags", changes(a.tileFlags, a.tilesetFlags(a.tilesetId)));
    }

    private static JSONObject record(MainActivity a, MainActivity.Actor e) throws JSONException {
        JSONObject r = new JSONObject().put("id", e.id).put("x", e.x).put("y", e.y).put("height", e.height).put("direction", e.direction)
            .put("graphic", a.graphicOf(e)).put("opacity", e.opacity).put("pattern", a.pose(e)).put("flags", e.flags() & 31).put("speed", a.speedIndex(e))
            .put("moveFrequency", a.moveFrequency(e)).put("animFrequency", a.animationFrequency(e)).put("full", e.full);
        if (e.erased) r.put("erased", true);
        if (e.variableShadow >= 0) r.put("shadow", e.variableShadow);
        if (e.fixedPattern != 0) r.put("fixedPattern", e.fixedPattern);
        if (e.steps) r.put("steps", true);
        if (e.layers != null && !e.layers.isEmpty()) { JSONObject l = new JSONObject(); for (java.util.Map.Entry<Integer, String> v : e.layers.entrySet()) l.put("" + v.getKey(), v.getValue()); r.put("layers", l); }
        if (e.pixelAdjustX != 0 || e.pixelAdjustY != 0) r.put("pixels", new JSONArray().put(e.pixelAdjustX).put(e.pixelAdjustY));
        if (e.routeIndex > 0 || e.routeStopped) r.put("route", e.routeIndex).put("routeStopped", e.routeStopped);
        if (e.forced != null) {
            r.put("forced", e.forced).put("forcedIndex", e.forcedIndex).put("forcedFlags", e.forcedFlags);
            if (e.forcedCtx != null) r.put("forcedCtx", new JSONArray().put(e.forcedCtx.mapId).put(e.forcedCtx.eventId).put(e.forcedCtx.ceId));
        }
        if (a.wolf3() && e.pattern >= 0) r.put("still", e.pattern);
        long shaken = a.frameCount - e.shakeStart;
        if (a.wolf3() && e.shakeTimes > 0 && shaken <= 2L * Math.max(1, e.shakeDuration) * e.shakeTimes)
            r.put("shake", new JSONArray().put(e.shakeX).put(e.shakeY).put(e.shakeDuration).put(e.shakeTimes).put(shaken));
        if (a.wolf3() && e.fadeTotal >= 0) r.put("fade", new JSONArray().put(e.fadeLeft).put(e.fadeTotal).put(e.fadeBase));
        if (e.blinkKind != 0) r.put("blink", new JSONArray(e.blinkRgb).put(e.blinkInterval).put(e.blinkKind));
        return r;
    }

    /** Index and value of what differs. */
    private static JSONArray changes(int[] now, int[] original) {
        JSONArray c = new JSONArray();
        for (int i = 0; i < now.length && i < original.length; i++) if (now[i] != original[i]) c.put(i).put(now[i]);
        return c;
    }
    private static void apply(JSONArray changes, int[] to) {
        for (int i = 0; changes != null && i + 1 < changes.length(); i += 2) { int k = changes.optInt(i, -1); if (k >= 0 && k < to.length) to[k] = changes.optInt(i + 1); }
    }

    /**
     * Pages of a map's events before any variable is read back: the player builds the map with cleared variables, puts
     * the records over it and only then chooses the pages from the loaded ones (2.22 FUN_004ac750, FUN_00446f20).
     */
    static Map<Integer, Integer> startPages(MainActivity a, int mapId) throws Exception {
        Map<Integer, Integer> pages = new HashMap<>();
        JSONArray events = a.mapFile(mapId).getJSONArray("events");
        for (int i = 0; i < events.length(); i++) pages.put(events.getJSONObject(i).getInt("id"), number(events.getJSONObject(i), a.activePage(events.getJSONObject(i))));
        return pages;
    }
    /** Of a page in its event, -1 none: a map read again has other objects. */
    private static int number(JSONObject event, JSONObject page) {
        JSONArray pages = event.optJSONArray("pages");
        for (int i = 0; page != null && i < pages.length(); i++) if (pages.opt(i) == page) return i;
        return -1;
    }

    /** After loadMap with the variables of the save. Saves from earlier builds have none of these fields: the map starts anew. */
    static void restore(MainActivity a, JSONObject state, Map<Integer, Integer> start) throws Exception {
        chips(a, state);
        a.moveDuringEvents = state.optBoolean("moveDuringEvents");
        JSONArray events = state.optJSONArray("events"), party = state.optJSONArray("party"), steps = state.optJSONArray("steps"), camera = state.optJSONArray("camera");
        for (int i = 0; events != null && i < events.length(); i++) {
            JSONObject r = events.getJSONObject(i);
            MainActivity.Actor e = a.actors.get(r.getInt("id"));
            if (e != null) event(a, e, r, start.getOrDefault(e.id, -1));
        }
        a.gatherParty();
        for (int i = 0; party != null && i < party.length() && i < a.party.length; i++) {
            MainActivity.Actor m = a.party[i];
            place(m, party.getJSONArray(i).optInt(0), party.getJSONArray(i).optInt(1));
            m.direction = party.getJSONArray(i).optInt(2, 2); m.full = !a.halfStep;
        }
        for (int i = 0; steps != null && i < steps.length(); i++) a.heroSteps.add(new int[]{MainActivity.dirX(steps.optInt(i)), MainActivity.dirY(steps.optInt(i))});
        if (camera != null) a.placeCamera((float) camera.optDouble(0), (float) camera.optDouble(1), camera.optInt(2) != 0);
    }

    private static void place(MainActivity.Actor e, int x, int y) { e.x = x; e.y = y; e.oldX = x; e.oldY = y; e.movedAt = 0; e.resetMotion(); }

    /**
     * An event keeps its record. When its page is not the one the map starts with, its route starts over and the page
     * gives direction and pattern: WOLF 2 only if the two pages differ in them, but then also direction fix, slip, above
     * and step width. Graphic, opacity, speed, frequencies, animation and height stay as saved. A 173 fade, a 290 shake
     * and the still pattern of a route go on in WOLF 3 only (they are not in the file of WOLF 2).
     */
    private static void event(MainActivity a, MainActivity.Actor e, JSONObject r, int startPage) throws JSONException {
        JSONObject page = e.page, start = startPage < 0 ? null : e.event.getJSONArray("pages").getJSONObject(startPage);
        boolean turned = page != start, fromPage = turned && page != null, flags = fromPage && !a.wolf3();
        place(e, r.optInt("x"), r.optInt("y"));
        e.height = r.optInt("height"); e.opacity = r.optInt("opacity", 255); e.erased = r.optBoolean("erased");
        e.pageDirection = start == null ? 2 : start.optInt("direction", 2);
        e.pageFrame = start == null ? 1 : start.optInt("frame", 1);
        e.direction = r.optInt("direction", 2);
        e.walk.show(r.optInt("pattern", 1));
        if (fromPage) e.facePage(page, a.wolf3());
        e.flagMask = flags ? 3 : 31; e.flagBits = r.optInt("flags") & e.flagMask;
        e.full = flags ? !a.halfStep : r.optBoolean("full", e.full);
        e.speed = r.optInt("speed", -1); e.moveFrequency = r.optInt("moveFrequency", -1); e.animFrequency = r.optInt("animFrequency", -1);
        if (!fromPage) {
            e.variableShadow = r.optInt("shadow", -1); e.fixedPattern = r.optInt("fixedPattern"); e.steps = r.optBoolean("steps");
            JSONObject l = r.optJSONObject("layers");
            if (l != null) for (java.util.Iterator<String> k = l.keys(); k.hasNext(); ) { String slot = k.next(); e.layer(Integer.parseInt(slot), l.optString(slot)); }
        }
        JSONArray fade = r.optJSONArray("fade"), pixels = r.optJSONArray("pixels");
        if (pixels != null) { e.pixelAdjustX = pixels.optInt(0); e.pixelAdjustY = pixels.optInt(1); }
        if (!fromPage) e.pattern = r.optInt("still", -1);
        JSONArray shake = r.optJSONArray("shake");
        if (shake != null) {
            e.shakeX = shake.optInt(0); e.shakeY = shake.optInt(1); e.shakeDuration = shake.optInt(2); e.shakeTimes = shake.optInt(3);
            e.shakeStart = a.frameCount - shake.optLong(4);
        }
        if (fade != null) { e.fadeLeft = fade.optInt(0); e.fadeTotal = fade.optInt(1, -1); e.fadeBase = fade.optInt(2); }
        String graphic = r.optString("graphic");
        e.graphic = turned && page == null || page != null && graphic.equals(page.optString("graphic")) ? null : graphic;
        if (!turned) { e.routeIndex = r.optInt("route"); e.routeStopped = r.optBoolean("routeStopped"); }
        e.forced = r.optJSONArray("forced"); e.forcedIndex = r.optInt("forcedIndex"); e.forcedFlags = r.optInt("forcedFlags");
        JSONArray ctx = r.optJSONArray("forcedCtx"), blink = r.optJSONArray("blink");
        e.forcedCtx = e.forced == null ? null : ctx == null ? a.eventCtx(e.id) : new Memory.Ctx(ctx.optInt(0), ctx.optInt(1), ctx.optInt(2));
        if (blink != null) {
            for (int k = 0; k < 3; k++) e.blinkRgb[k] = blink.optInt(k);
            e.blinkInterval = blink.optInt(3); e.blinkKind = blink.optInt(4); e.blinkStart = a.frameCount;
        }
    }

    /** Cells, tileset and chip properties. A save of the PC player has them whole and names the tileset by its image. */
    private static void chips(MainActivity a, JSONObject state) throws Exception {
        JSONArray size = state.optJSONArray("size"), cells = state.optJSONArray("allCells"), flags = state.optJSONArray("allChipFlags");
        if (size == null) return;
        if (size.optInt(0) == a.mapW && size.optInt(1) == a.mapH) { // else the game's map was replaced after the save
            for (int i = 0; cells != null && i < cells.length() && i < a.tileData.length; i++) a.tileData[i] = cells.optInt(i);
            if (size.optInt(2) == a.layers) apply(state.optJSONArray("cells"), a.tileData);
        }
        int tileset = state.has("tilesetImage") ? tilesetOf(a, state.optString("tilesetImage"), flags) : state.optInt("tileset", a.tilesetId);
        if (tileset != a.tilesetId && tileset >= 0 && tileset < a.tilesets.length()) a.useTileset(tileset);
        if (flags != null && flags.length() == a.tileFlags.length) for (int i = 0; i < a.tileFlags.length; i++) a.tileFlags[i] = flags.optInt(i);
        apply(state.optJSONArray("chipFlags"), a.tileFlags);
        a.chips.revision++;
    }
    private static int tilesetOf(MainActivity a, String image, JSONArray flags) {
        int found = a.tilesetId;
        for (int i = -1; i < a.tilesets.length(); i++) {
            JSONObject t = a.tilesets.optJSONObject(i < 0 ? a.tilesetId : i); // the map's own first
            if (t != null && t.optString("base").replace('\\', '/').equalsIgnoreCase(image.replace('\\', '/'))
                && (flags == null || t.optJSONArray("passability").length() == flags.length())) { found = i < 0 ? a.tilesetId : i; break; }
        }
        return found;
    }
}
