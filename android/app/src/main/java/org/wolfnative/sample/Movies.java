package org.wolfnative.sample;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;

/** The videos on screen. They run in real time like in the player, not on the frames of the game. */
final class Movies {
    private final MainActivity game;
    private final ArrayList<Movie> playing = new ArrayList<>();
    private long last;
    private boolean cleaned;

    Movies(MainActivity game) { this.game = game; }

    Movie open(String name) {
        if (game.dryRun || game.missingImages.contains(name)) return null;
        File sounds = new File(game.getCacheDir(), "movies");
        if (!cleaned) { // sounds of an earlier game
            cleaned = true;
            File[] old = sounds.listFiles();
            if (old != null) for (File f : old) f.delete();
        }
        sweep(); // what this picture showed until now
        Movie m = null;
        try { m = Movie.open(game.cached(name), name, sounds); }
        catch (java.io.IOException | OutOfMemoryError e) { android.util.Log.w("WolfNative", "Movie " + name, e); }
        if (m == null) { game.missingImages.add(name); game.record("Vídeo no disponible: " + name); return null; }
        playing.add(m);
        return m;
    }

    private void sweep() {
        for (Iterator<Movie> i = playing.iterator(); i.hasNext(); ) {
            Movie m = i.next();
            if (!game.pics.shows(m)) { m.close(); i.remove(); }
        }
    }

    void tick(long nanos, int speed) {
        double ms = last == 0 ? 0 : (nanos - last) / 1e6;
        last = nanos;
        if (playing.isEmpty()) return;
        sweep();
        for (Movie m : playing) {
            // Manual: it sounds like an effect, with the general volume of the music and the one of 290 0x140.
            int percent = game.generalVolume(0, m.clock.volume);
            m.tick(ms, speed, Math.max(0, Math.min(1, percent <= 0 ? 0 : game.level(percent))));
        }
    }

    void pause() { last = 0; for (Movie m : playing) m.pause(); }

    void close() { for (Movie m : playing) m.close(); playing.clear(); }
}
