package org.wolfrium.kirikiri;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jp.wamsoft.krkrz.KrkrzActivity;
import org.json.JSONObject;
import org.wolfnative.sample.AppLanguage;
import org.wolfnative.sample.ErrorLog;
import org.wolfnative.sample.WebSheet;

/**
 * Un juego de Kirikiri dentro de Wolfrium. Va en su propio proceso (:kirikiri): el motor no admite arrancar dos veces
 * en el mismo y, si se cierra, la biblioteca sigue abierta. Con el motor WOLF solo comparte el panel y el registro.
 */
public class JuegoActivity extends KrkrzActivity {
    public static final String CARPETA = "carpeta", PARTIDAS = "partidas", REGLA = "regla", NOMBRE = "nombre", FICHA = "ficha";

    private static String T(String es, String en) { return AppLanguage.tr(es, en); }

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(AppLanguage.wrap(base)); }

    @Override protected void onCreate(Bundle b) {
        // Dos procesos no pueden compartir los datos de WebView (el panel).
        try { android.webkit.WebView.setDataDirectorySuffix("kirikiri"); } catch (IllegalStateException yaPuesto) { }
        ErrorLog.install(this);
        ErrorLog.playing(nombre(), this::describe);
        getIntent().putExtra(RAIZ, getIntent().getStringExtra(CARPETA) + "/");
        new File(getIntent().getStringExtra(PARTIDAS)).mkdirs();
        super.onCreate(b);
        actual = this;
        prepara();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN); // la pantalla sube si el teclado tapa el cuadro
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ocupaTodo();
        if (b == null) bienvenida();
    }

    private String nombre() { return getIntent().getStringExtra(NOMBRE); }

    /** El juego usa la pantalla entera, sin barras y tambien junto a la camara. */
    @SuppressWarnings("deprecation")
    private void ocupaTodo() {
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(p);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(android.view.WindowInsets.Type.systemBars());
        } else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override public void onWindowFocusChanged(boolean tiene) {
        super.onWindowFocusChanged(tiene);
        if (tiene) ocupaTodo();
    }

    // ---- Panel: el menu de la ventana del juego (guardar, cargar...) ----
    private static volatile JuegoActivity actual;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private WebSheet panel;
    private boolean espera; // se ha pedido el menu y todavia no ha llegado
    private final Runnable sinRespuesta = () -> muestra(""); // el motor esta cargando o parado: se puede salir igualmente

    private static native void prepara();

    /** System.inputString: la llama el motor desde su hilo, que espera la respuesta. null al cancelar. */
    @SuppressWarnings("unused")
    private static String pideTexto(String titulo, String mensaje, String valor) {
        JuegoActivity a = actual;
        if (a == null) return null;
        String[] r = new String[1];
        java.util.concurrent.CountDownLatch listo = new java.util.concurrent.CountDownLatch(1);
        a.ui.post(() -> {
            if (a.isFinishing() || a.isDestroyed()) { listo.countDown(); return; }
            android.widget.EditText t = new android.widget.EditText(a);
            t.setSingleLine();
            t.setText(valor);
            t.setSelection(t.length());
            android.app.AlertDialog d = new android.app.AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle(titulo).setMessage(mensaje).setView(t)
                    .setPositiveButton(android.R.string.ok, (x, i) -> r[0] = t.getText().toString()).setNegativeButton(android.R.string.cancel, null).create();
            d.setOnDismissListener(x -> { listo.countDown(); a.ocupaTodo(); if (mSurface != null) mSurface.requestFocus(); });
            d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
            d.show();
            t.requestFocus();
        });
        try { listo.await(); } catch (InterruptedException e) { return null; }
        return r[0];
    }

    // ---- Teclado de los cuadros de texto que dibuja el juego ----
    private Teclado teclado;
    private final Runnable ocultaTeclado = () -> { if (teclado != null) teclado.oculta(); if (mSurface != null) mSurface.requestFocus(); };

    private static native void escribe(String teclas);

    /** La llama el motor desde su hilo cuando el juego empieza o deja de esperar texto. x, y: donde se escribe, en pixeles. */
    @SuppressWarnings("unused")
    private static void teclado(boolean si, int x, int y) {
        JuegoActivity a = actual;
        if (a != null) a.ui.post(() -> a.ponTeclado(si, x, y));
    }

    private void ponTeclado(boolean si, int x, int y) {
        ui.removeCallbacks(ocultaTeclado);
        if (isFinishing() || isDestroyed() || mLayout == null) return;
        if (!si) { if (teclado != null && teclado.getVisibility() == View.VISIBLE) ui.postDelayed(ocultaTeclado, 100); return; } // al pasar de un cuadro a otro no se cierra
        if (teclado == null) mLayout.addView(teclado = new Teclado(this, JuegoActivity::escribe), 1, 1);
        teclado.muestra(x, y);
    }

    /** Lo que se este componiendo es del cuadro de antes de este toque. */
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN && teclado != null && teclado.isFocused()) teclado.termina();
        if (tresDedos == null) tresDedos = new TresDedos(getResources().getDisplayMetrics().density, this::abrePanel);
        android.view.MotionEvent paraElJuego = tresDedos.filtra(e, panel != null && panel.isOpen());
        if (paraElJuego == null) return true;
        try { return super.dispatchTouchEvent(paraElJuego); } finally { if (paraElJuego != e) paraElJuego.recycle(); }
    }
    private TresDedos tresDedos; // un toque con tres dedos hace lo mismo que Atras
    private void abrePanel() {
        if (teclado != null && teclado.getVisibility() == View.VISIBLE) // quedaria encima del panel; Atras tambien lo cierra antes
            ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(teclado.getWindowToken(), 0);
        onBackPressed();
    }

    /** La primera vez que se abre un juego de Kirikiri, sea cual sea: la zorrita dice que ya funcionan y como llegar al panel. */
    private void bienvenida() {
        android.content.SharedPreferences p = getSharedPreferences("kirikiri", 0);
        if (p.getBoolean("bienvenida", false)) { avisaTresDedos(); return; }
        JSONObject o = WebSheet.notice("info", T("¡Wolfrium ahora soporta Kirikiri!", "Wolfrium now supports Kirikiri!"),
                T("Toca con tres dedos para abrir el menú", "Tap with three fingers to open the menu"), null, T("ok|Aceptar|primary", "ok|OK|primary"));
        try { o.put("teacher", true).put("dismissible", true); } catch (org.json.JSONException imposible) { }
        panel().show(o, a -> { if (a.optBoolean("closed")) p.edit().putBoolean("bienvenida", true).apply(); });
    }

    /** Muchos moviles no tienen boton Atras: al abrir un juego se dice como llegar al panel, hasta que se abre una vez. */
    private void avisaTresDedos() {
        if (!getSharedPreferences("kirikiri", 0).getBoolean("panelVisto", false))
            android.widget.Toast.makeText(this, T("Toca con tres dedos para abrir el menú", "Tap with three fingers to open the menu"), android.widget.Toast.LENGTH_LONG).show();
    }

    /** null pide el menu, que llega a recibeMenu; "1,0" pulsa la primera opcion del segundo menu. */
    private static native void pide(String ruta);

    /** La llama el motor desde su hilo. */
    @SuppressWarnings("unused")
    private static void recibeMenu(String texto) {
        JuegoActivity a = actual;
        if (a != null) a.ui.post(() -> a.muestra(texto));
    }

    /** Atras, o un toque con tres dedos, abre el panel; Atras lo cierra. Para salir hay una opcion dentro. */
    @Override public void onBackPressed() {
        if (panel != null && panel.back() || espera) return;
        espera = true;
        pide(null);
        ui.postDelayed(sinRespuesta, 600);
    }

    private WebSheet panel() {
        if (panel == null) {
            panel = new WebSheet(this, findViewById(android.R.id.content));
            panel.setOnHide(() -> { ocupaTodo(); if (mSurface != null) mSurface.requestFocus(); });
        }
        return panel;
    }

    private void muestra(String texto) {
        if (!espera || isFinishing() || isDestroyed()) return;
        espera = false;
        ui.removeCallbacks(sinRespuesta);
        panel();
        getSharedPreferences("kirikiri", 0).edit().putBoolean("panelVisto", true).apply();
        String ficha = getIntent().getStringExtra(FICHA);
        JSONObject menu = WebSheet.gameOptions(nombre(), 0, "Kirikiri", secciones(texto));
        WebSheet.image(menu, this, ficha == null ? null : new File(ficha));
        panel.show(menu, a -> {
            if (!a.optBoolean("closed")) return;
            String id = a.optString("id");
            if (id.startsWith("m:")) pide(id.substring(2));
            else if ("report".equals(id)) ErrorLog.show(this, panel, () -> { });
            else if ("exit".equals(id)) finish();
        });
    }

    /** Las opciones sueltas del menu del juego van en Partida; cada submenu, en su pestana (o todos en una si son muchos). */
    static JSONObject[] secciones(String texto) {
        List<JSONObject> sueltas = new ArrayList<>();
        Map<String, List<JSONObject>> grupos = new LinkedHashMap<>();
        Map<String, String> nombres = new java.util.HashMap<>();
        java.util.Set<String> tapados = new java.util.HashSet<>();
        for (String l : texto.split("\n")) {
            String[] c = l.split("\t", 5); // ruta, activa, marcada, tiene hijos, texto
            if (c.length < 5 || c[4].trim().equals("-") || c[4].trim().isEmpty()) continue;
            int corte = c[0].lastIndexOf(',');
            String padre = corte < 0 ? "" : c[0].substring(0, corte);
            String nombre = c[4].replaceAll("\\s*\\(&.\\)", "").replace("&", "").trim(); // "Guardar(&S)" se muestra "Guardar"
            if (!c[1].equals("1") || tapados.contains(padre)) { tapados.add(c[0]); continue; }
            if (c[3].equals("1")) { nombres.put(c[0], padre.isEmpty() ? nombre : nombres.get(padre) + " · " + nombre); continue; }
            JSONObject o = WebSheet.item("m:" + c[0], c[2].equals("1") ? "check" : icono(nombre), nombre, null);
            if (padre.isEmpty()) sueltas.add(o);
            else grupos.computeIfAbsent(nombres.get(padre), k -> new ArrayList<>()).add(o);
        }
        if (grupos.size() > 3) {
            List<JSONObject> todo = new ArrayList<>();
            for (Map.Entry<String, List<JSONObject>> g : grupos.entrySet()) for (JSONObject o : g.getValue())
                try { todo.add(o.put("detail", g.getKey())); } catch (org.json.JSONException imposible) { }
            grupos.clear();
            grupos.put(T("Menú", "Menu"), todo);
        }
        sueltas.add(WebSheet.item("report", "alert", "Report", T("Si algo falla en este juego, envíalo", "If something fails in this game, send it")));
        JSONObject salir = WebSheet.item("exit", "exit", T("Salir del juego", "Exit game"), T("Vuelve a la biblioteca", "Back to the library"));
        try { salir.put("style", "danger"); } catch (org.json.JSONException imposible) { }
        sueltas.add(salir);
        List<JSONObject> r = new ArrayList<>();
        r.add(WebSheet.section(T("Partida", "Game"), sueltas.toArray(new JSONObject[0])));
        for (Map.Entry<String, List<JSONObject>> g : grupos.entrySet()) r.add(WebSheet.section(g.getKey(), g.getValue().toArray(new JSONObject[0])));
        return r.toArray(new JSONObject[0]);
    }

    private static String icono(String nombre) {
        String n = nombre.toLowerCase(java.util.Locale.ROOT);
        if (n.matches(".*(load|ロード|読).*")) return "folder";
        if (n.matches(".*(save|セーブ|保存).*")) return "save";
        if (n.matches(".*(config|option|setting|設定).*")) return "settings";
        if (n.matches(".*(skip|スキップ|早送).*")) return "skip";
        if (n.matches(".*(auto|オート|自動).*")) return "fast";
        if (n.matches(".*(title|タイトル).*")) return "home";
        return "play";
    }

    // ---- Registro de errores ----

    /** Lo que ve quien reciba un Report: la regla de cifrado y las ultimas lineas que escribio el motor. */
    private String describe() {
        StringBuilder s = new StringBuilder("Kirikiri · cifrado ").append(getIntent().hasExtra(REGLA) ? getIntent().getStringExtra(REGLA) : "ninguno");
        File carpeta = new File(getIntent().getStringExtra(CARPETA));
        String exe = exe(carpeta);
        s.append(" · ").append(exe).append(" · versión ").append(exe == null ? null : ReglaXp3.version(new File(carpeta, exe))).append('\n');
        try {
            Process p = new ProcessBuilder("logcat", "-d", "-t", "60", "-v", "time", "--pid=" + android.os.Process.myPid()).redirectErrorStream(true).start();
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            try (java.io.InputStream in = p.getInputStream()) { for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); }
            String t = o.toString("UTF-8").trim();
            s.append("\nÚltimas líneas del motor:\n").append(t.substring(Math.max(0, t.length() - 6000)));
        } catch (Exception sinRegistro) { }
        return s.toString();
    }

    // ---- Arranque ----

    @Override protected String[] getArguments() {
        Intent i = getIntent();
        List<String> a = new ArrayList<>();
        a.add("-wolfkiri=resource://./adaptador/");
        a.add("-startup=resource://./adaptador/arranque.tjs");
        a.add("-datapath=" + i.getStringExtra(PARTIDAS) + "/");
        String regla = i.getStringExtra(REGLA), exe = exe(new File(i.getStringExtra(CARPETA)));
        if (regla != null) a.add("-reglaxp3=" + regla);
        if (exe != null) {
            a.add("-exejuego=" + exe);
            String version = ReglaXp3.version(new File(i.getStringExtra(CARPETA), exe));
            if (version != null) a.add("-wolfexe=" + version);
        }
        return a.toArray(new String[0]);
    }

    /** El .exe del juego: el que lleva los datos dentro, el que tiene un .cf con su nombre, el que es un Kirikiri o, si no, el primero. */
    public static String exe(File carpeta) {
        String[] l = carpeta.list((d, n) -> n.toLowerCase(java.util.Locale.ROOT).endsWith(".exe"));
        if (l == null || l.length == 0) return null;
        java.util.Arrays.sort(l);
        String dentro = existe(carpeta, "data.xp3") ? null : ReglaXp3.exeConDatos(carpeta);
        if (dentro != null) return dentro;
        for (String n : l) if (existe(carpeta, n.substring(0, n.length() - 4) + ".cf")) return n;
        for (String n : l) if (ReglaXp3.version(new File(carpeta, n)) != null) return n;
        return l[0];
    }
    /** Sin distinguir mayusculas, como en Windows. */
    private static boolean existe(File carpeta, String nombre) {
        if (new File(carpeta, nombre).exists()) return true;
        String[] l = carpeta.list((d, n) -> n.equalsIgnoreCase(nombre));
        return l != null && l.length > 0;
    }

    /** El motor sabe arrancar esta carpeta: con data.xp3, con los datos dentro del .exe o con una carpeta data sin empaquetar. */
    public static boolean arranca(File carpeta) {
        if (existe(carpeta, "data.xp3") || ReglaXp3.exeConDatos(carpeta) != null) return true;
        File[] d = carpeta.listFiles((x, n) -> n.equalsIgnoreCase("data"));
        if (d != null) for (File f : d) if (existe(f, "startup.tjs")) return true;
        return false;
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (actual == this) actual = null;
        if (isFinishing()) System.exit(0); // el motor deja datos globales: el siguiente juego empieza en un proceso limpio
    }
}
