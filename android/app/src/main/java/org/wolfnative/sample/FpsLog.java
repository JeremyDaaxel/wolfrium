package org.wolfnative.sample;

/** How fast the game ran, for the error log: the last minute of play second by second and the worst second of the session.
 * A frame counts when the game shows a new one, at any speed: 60 is a smooth game. Pauses and waits the game asks for are left out (reset). */
final class FpsLog {
    private static final int KEPT = 60, STOP = 100; // seconds kept; ms without a new frame that the player notices
    private final int[] fps = new int[KEPT], map = new int[KEPT], gap = new int[KEPT], gapLogic = new int[KEPT], logicUs = new int[KEPT], drawUs = new int[KEPT];
    private int seconds; // measured since the game opened; the arrays go round
    private long since, last, longest, longestLogic, logicNs, drawNs;
    private int frames, worst = Integer.MAX_VALUE, worstMap;
    private long worstAt;

    /** The next frame starts a new second: what has passed was not play. */
    void reset() { since = last = 0; }
    void logic(long ns) { logicNs += ns; longestLogic = Math.max(longestLogic, ns); }
    void drew(long ns) { drawNs += ns; }

    void frame(long now, int mapId) {
        if (since == 0) { start(now); return; }
        frames++;
        longest = Math.max(longest, now - last);
        last = now;
        if (now - since < 1000) return;
        int i = seconds++ % KEPT;
        fps[i] = Math.round(frames * 1000f / (now - since));
        map[i] = mapId; gap[i] = (int) longest; gapLogic[i] = (int) (longestLogic / 1000000);
        logicUs[i] = (int) (logicNs / 1000 / frames); drawUs[i] = (int) (drawNs / 1000 / frames);
        if (fps[i] < worst) { worst = fps[i]; worstMap = mapId; worstAt = now; }
        start(now);
    }

    private void start(long now) { since = last = now; frames = 0; longest = longestLogic = logicNs = drawNs = 0; }

    String text(long now) {
        int n = Math.min(seconds, KEPT);
        if (n == 0) return "FPS sin medir";
        long all = 0, logic = 0, draw = 0;
        int low = 0, stop = 0;
        for (int i = 0; i < n; i++) {
            all += fps[i]; logic += logicUs[i]; draw += drawUs[i];
            if (fps[i] < fps[low]) low = i;
            if (gap[i] > gap[stop]) stop = i;
        }
        StringBuilder s = new StringBuilder("FPS ").append(fps[(seconds - 1) % KEPT]).append(" · último minuto: media ").append(Math.round(all / (float) n))
            .append(", mínimo ").append(fps[low]).append(" en el mapa ").append(map[low]);
        if (gap[stop] >= STOP) s.append(", parón más largo ").append(gap[stop]).append(" ms en el mapa ").append(map[stop]).append(" (lógica ").append(gapLogic[stop]).append(" ms)");
        s.append(String.format(java.util.Locale.ROOT, "\nPor fotograma: lógica %.1f ms, dibujo %.1f ms", logic / 1000f / n, draw / 1000f / n));
        if (worst < fps[low]) s.append("\nPeor momento: ").append(worst).append(" FPS en el mapa ").append(worstMap).append(", hace ").append((now - worstAt) / 60000).append(" min");
        return s.toString();
    }
}
