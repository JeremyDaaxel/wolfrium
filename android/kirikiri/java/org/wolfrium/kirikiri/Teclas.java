package org.wolfrium.kirikiri;

/** De lo que cambia en un cuadro de texto a las teclas que lo escribirian: "\b" borra hacia atras, "\r" es Intro. */
final class Teclas {
    /** Los dos textos, con el cursor siempre al final. Se cuenta en char, como borra el juego. */
    static String de(String antes, String ahora) {
        int n = Math.min(antes.length(), ahora.length()), i = 0;
        while (i < n && antes.charAt(i) == ahora.charAt(i)) i++;
        // un caracter de dos char va entero
        if (i > 0 && Character.isHighSurrogate(antes.charAt(i - 1)) && (i < antes.length() || i < ahora.length())) i--;
        StringBuilder s = new StringBuilder();
        for (int k = i; k < antes.length(); k++) s.append('\b');
        for (int k = i; k < ahora.length(); k++) if (ahora.charAt(k) >= ' ' && ahora.charAt(k) != 0x7f) s.append(ahora.charAt(k));
        return s.toString();
    }

    /** Escrituras que se componen antes de darlas por buenas (kana a kanji, silabas): al juego solo va el resultado, como en Windows. */
    static boolean seCompone(CharSequence t) {
        for (int i = 0; i < t.length(); ) {
            int c = Character.codePointAt(t, i);
            i += Character.charCount(c);
            switch (Character.UnicodeScript.of(c)) {
                case HIRAGANA: case KATAKANA: case HAN: case HANGUL: case BOPOMOFO: return true;
                default:
            }
        }
        return false;
    }

    private Teclas() { }
}
