package jp.wamsoft.krkrz;

import android.content.res.AssetManager;
import android.os.Bundle;
import org.libsdl.app.SDLActivity;

/** Arranca el motor nativo de Kirikiri. El paquete, la clase y los dos metodos nativos llevan los nombres que busca libkrkrz.so. */
public class KrkrzActivity extends SDLActivity {
    /** Carpeta del juego, terminada en barra. */
    protected static final String RAIZ = "raiz";

    private native void setAssetManager(AssetManager assets);
    private native void setAssetCacheDir(String carpeta);

    @Override protected String[] getLibraries() { return new String[] {"SDL3", "krkrz"}; }

    @Override protected void onCreate(Bundle b) {
        // super.onCreate arranca el hilo del motor: la orientacion y la carpeta tienen que estar puestas antes.
        try { android.system.Os.setenv("SDL_ORIENTATIONS", "LandscapeRight LandscapeLeft", true); }
        catch (android.system.ErrnoException e) { android.util.Log.w("WolfKiri", "SDL_ORIENTATIONS", e); }
        System.loadLibrary("SDL3");
        System.loadLibrary("krkrz");
        setAssetCacheDir(getIntent().getStringExtra(RAIZ));
        super.onCreate(b);
        setAssetManager(getAssets());
    }
}
