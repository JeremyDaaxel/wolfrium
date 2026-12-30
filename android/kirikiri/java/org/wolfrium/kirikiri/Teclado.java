package org.wolfrium.kirikiri;

import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;
import android.widget.EditText;
import android.widget.RelativeLayout;
import java.util.function.Consumer;
import org.libsdl.app.SDLActivity;

/**
 * El teclado del movil para los cuadros de texto que dibuja el juego. Es un cuadro real, para que valga con cualquier
 * teclado, pero no se ve: lo que cambia en el sale como teclas. El juego no dice que texto tiene; por eso empieza con
 * espacios, para que siempre haya algo que borrar.
 */
final class Teclado extends EditText {
    private static final String RELLENO = new String(new char[64]).replace('\0', ' ');
    private static final int ALTO = 16;

    private final Consumer<String> sale;
    private String visto = RELLENO;
    private boolean lote, repone;

    Teclado(Context c, Consumer<String> sale) {
        super(c);
        this.sale = sale;
        setAlpha(0);
        setBackground(null);
        setPadding(0, 0, 0, 0);
        setTextSize(TypedValue.COMPLEX_UNIT_PX, ALTO / 2);
        setCursorVisible(false);
        setLongClickable(false);
        setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int i, int a, int d) { }
            @Override public void onTextChanged(CharSequence s, int i, int a, int d) { }
            @Override public void afterTextChanged(Editable s) { if (!lote) revisa(); }
        });
        setOnEditorActionListener((v, accion, tecla) -> {
            if (tecla != null && tecla.getAction() != KeyEvent.ACTION_DOWN) return true;
            termina();
            this.sale.accept("\r");
            if (tecla == null) teclado().hideSoftInputFromWindow(getWindowToken(), 0);
            return true;
        });
        repone();
    }

    private InputMethodManager teclado() { return (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE); }

    /** x, y: donde escribe el juego, para que la pantalla suba si el teclado lo tapa. */
    void muestra(int x, int y) {
        termina();
        repone();
        View padre = (View) getParent();
        RelativeLayout.LayoutParams p = new RelativeLayout.LayoutParams(1, ALTO);
        p.leftMargin = Math.max(0, Math.min(x, padre.getWidth() - 1));
        p.topMargin = Math.max(0, Math.min(y, padre.getHeight() - ALTO));
        setLayoutParams(p);
        setVisibility(VISIBLE);
        requestFocus();
        teclado().showSoftInput(this, 0);
    }

    void oculta() {
        termina();
        teclado().hideSoftInputFromWindow(getWindowToken(), 0);
        setVisibility(GONE);
    }

    /** Da por bueno lo que se este componiendo. */
    void termina() {
        if (BaseInputConnection.getComposingSpanStart(getText()) < 0) return;
        clearComposingText();
        revisa();
        teclado().restartInput(this);
    }

    private void repone() {
        repone = true;
        setText(RELLENO);
        setSelection(RELLENO.length());
        visto = RELLENO;
        repone = false;
    }

    @Override public void onBeginBatchEdit() { lote = true; }
    @Override public void onEndBatchEdit() { lote = false; revisa(); }

    private void revisa() {
        if (repone || visto == null) return;
        Editable s = getText();
        String ahora = s.toString();
        int a = BaseInputConnection.getComposingSpanStart(s), b = BaseInputConnection.getComposingSpanEnd(s);
        if (a > b) { int t = a; a = b; b = t; }
        boolean compone = a >= 0 && b > a;
        if (compone && (Teclas.seCompone(ahora.substring(a, b)) || idiomaQueCompone())) ahora = ahora.substring(0, a) + ahora.substring(b);
        String t = Teclas.de(visto, ahora);
        visto = ahora;
        if (!t.isEmpty()) sale.accept(t);
        if (!compone && (ahora.length() < RELLENO.length() / 2 || ahora.length() > 1000)) post(this::repone);
    }

    private boolean idiomaQueCompone() {
        InputMethodSubtype s = teclado().getCurrentInputMethodSubtype();
        return s != null && (s.getLanguageTag().isEmpty() ? s.getLocale() : s.getLanguageTag()).matches("(ja|zh|ko)\\b.*|(ja|zh|ko)_.*");
    }

    /** El cursor del juego no se puede mover desde aqui: siempre al final. */
    @Override protected void onSelectionChanged(int a, int b) {
        super.onSelectionChanged(a, b);
        if (sale == null || a == length() && b == length()) return;
        post(() -> { if (BaseInputConnection.getComposingSpanStart(getText()) < 0) setSelection(length()); });
    }

    // Las teclas que no escriben (flechas, mando...) van al juego como si este cuadro no estuviera
    private static boolean delJuego(int c, KeyEvent e) {
        if (KeyEvent.isGamepadButton(c) || c >= KeyEvent.KEYCODE_F1 && c <= KeyEvent.KEYCODE_F12) return true;
        switch (c) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_TAB: case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_FORWARD_DEL:
            case KeyEvent.KEYCODE_MOVE_HOME: case KeyEvent.KEYCODE_MOVE_END: case KeyEvent.KEYCODE_PAGE_UP: case KeyEvent.KEYCODE_PAGE_DOWN:
            case KeyEvent.KEYCODE_CTRL_LEFT: case KeyEvent.KEYCODE_CTRL_RIGHT: return true;
            default: return e.isCtrlPressed();
        }
    }
    @Override public boolean onKeyDown(int c, KeyEvent e) { return delJuego(c, e) ? SDLActivity.handleKeyEvent(this, c, e, null) : super.onKeyDown(c, e); }
    @Override public boolean onKeyUp(int c, KeyEvent e) { return delJuego(c, e) ? SDLActivity.handleKeyEvent(this, c, e, null) : super.onKeyUp(c, e); }

    @Override public boolean onTouchEvent(MotionEvent e) { return false; }
    @Override public void getFocusedRect(android.graphics.Rect r) { r.set(0, 0, getWidth(), getHeight()); }
}
