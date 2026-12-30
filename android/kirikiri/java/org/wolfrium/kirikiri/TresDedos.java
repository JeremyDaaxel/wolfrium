package org.wolfrium.kirikiri;

import android.view.MotionEvent;

/**
 * Un toque corto con tres dedos abre el panel. Al llegar el tercero, el juego recibe un "cancelado": no le llega ni el clic
 * de un dedo ni el Esc de dos. Si los dedos se arrastran (la captura de pantalla de algunos moviles) o se quedan, no abre nada.
 * Si el juego ya estaba arrastrando con un dedo, el gesto es suyo: cancelarlo ahi le daria un clic.
 */
final class TresDedos {
    private static final long TOQUE_MS = 600;
    private final float holgura, quieto; // quieto: lo que el motor deja temblar a un dedo antes de tomarlo por arrastre (form.cpp)
    private final Runnable abre;
    private boolean nuestro, vale, arrastra;
    private long desde;
    private final float[] x = new float[32], y = new float[32];

    TresDedos(float densidad, Runnable abre) { holgura = 32 * densidad; quieto = Math.max(12, 8 * densidad); this.abre = abre; }

    /**
     * Lo que hay que pasar a la ventana: el mismo evento, uno de cancelar (al empezar el gesto) o null si es nuestro. Tiene que
     * ver todos los toques, tambien con el panel abierto: si no, se quedaria con el final de uno que no empezo aqui.
     */
    MotionEvent filtra(MotionEvent e, boolean panelAbierto) {
        int que = e.getActionMasked();
        if (que == MotionEvent.ACTION_DOWN) nuestro = arrastra = false;
        if (que == MotionEvent.ACTION_DOWN || que == MotionEvent.ACTION_POINTER_DOWN) {
            int i = e.getActionIndex(), id = e.getPointerId(i);
            if (id < x.length) { x[id] = e.getX(i); y[id] = e.getY(i); }
        }
        if (!nuestro) {
            for (int i = 0; i < e.getPointerCount(); i++) if (lejos(e, i, quieto)) arrastra = true;
            if (que != MotionEvent.ACTION_POINTER_DOWN || e.getPointerCount() != 3 || arrastra || panelAbierto) return e;
            nuestro = true;
            vale = true;
            desde = e.getEventTime();
            MotionEvent c = MotionEvent.obtain(e);
            c.setAction(MotionEvent.ACTION_CANCEL);
            return c;
        }
        if (e.getPointerCount() > 3 || que == MotionEvent.ACTION_CANCEL) vale = false;
        for (int i = 0; i < e.getPointerCount(); i++) if (lejos(e, i, holgura)) vale = false;
        if (que == MotionEvent.ACTION_UP && vale && !panelAbierto && e.getEventTime() - desde <= TOQUE_MS) abre.run();
        return null;
    }

    private boolean lejos(MotionEvent e, int i, float cuanto) {
        int id = e.getPointerId(i);
        return id < x.length && Math.hypot(e.getX(i) - x[id], e.getY(i) - y[id]) > cuanto;
    }
}
