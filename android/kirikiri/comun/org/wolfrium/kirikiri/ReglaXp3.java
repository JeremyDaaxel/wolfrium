package org.wolfrium.kirikiri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Averigua con que regla estan cifrados los XP3 de un juego mirando solo sus archivos.
 * Cada archivo del indice trae la suma Adler-32 de su contenido limpio: se busca el byte que la hace cuadrar
 * y despues la regla que da ese byte a partir de la suma. Ninguna regla se da por buena sin cuadrar con varios archivos.
 * El motor aplica el mismo texto de regla (kirikiri/plugins/wolfkiri/reglas.h):
 *   s,c   (suma >> s) ^ c; con s = -1, solo c          +s,c  (suma >> s) + c          -s,c  c - (suma >> s)
 *   L:m0,...,m7,c,z   cada bit de la clave es la paridad de suma & m, y luego ^ c; si sale 0 se usa z
 *   N:nombre[,k]      las que dependen de la posicion; los nombres y sus formulas, en descifra()
 */
public final class ReglaXp3 {
    private static final byte[] MAGIA = {'X', 'P', '3', 13, 10, ' ', 10, 0x1a, (byte) 0x8b, 0x67, 1};
    private static final int MUESTRAS = 6, MINIMO = 64, MAXIMO = 1 << 18, MAX_INDICE = 1 << 28, MAX_ENTRADAS = 60000;
    /** Las que no llevan mas dato que su nombre. "stripe" lleva ademas un byte. */
    static final String[] NOMBRES = {"applique", "nephrite", "damegane", "hibiki", "exa", "okiba", "highrunning", "rhapsody", "flying", "seiten", "pinpoint"};

    /** Resultado: conocida=false si ninguna regla descifra los archivos. */
    public static final class Resultado {
        public final boolean conocida;
        private final String regla;
        Resultado(boolean conocida, String regla) { this.conocida = conocida; this.regla = regla; }
        /** Valor de la opcion -reglaxp3, o null si no hace falta. */
        public String opcion() { return regla; }
        @Override public String toString() { return !conocida ? "desconocida" : regla == null ? "sin cifrar" : regla; }
    }
    private static final Resultado LIMPIO = new Resultado(true, null), DESCONOCIDA = new Resultado(false, null);

    private static final class Entrada { File de; long base; int suma, real, segPos, segN; ByteBuffer indice; String nombre; }
    private static final class Muestra { int suma, clave; Muestra(int s, int c) { suma = s; clave = c; } }

    private ReglaXp3() {}

    /** Los archivos con XP3 de la carpeta: los .xp3 (data.xp3 primero) y los .exe que llevan uno pegado al final. */
    private static File[] paquetes(File carpeta) {
        File[] l = carpeta.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".xp3"));
        List<File> r = new ArrayList<>(l == null ? new ArrayList<>() : Arrays.asList(l));
        r.sort((a, b) -> {
            boolean x = a.getName().equalsIgnoreCase("data.xp3"), y = b.getName().equalsIgnoreCase("data.xp3");
            return x != y ? Boolean.compare(y, x) : a.compareTo(b);
        });
        String e = r.isEmpty() || !r.get(0).getName().equalsIgnoreCase("data.xp3") ? exeConDatos(carpeta) : null;
        if (e != null) r.add(0, new File(carpeta, e));
        return r.toArray(new File[0]);
    }

    /** Nombre del .exe que lleva los datos del juego dentro, o null. */
    public static String exeConDatos(File carpeta) {
        File[] l = carpeta.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".exe"));
        if (l == null) return null;
        Arrays.sort(l);
        for (File f : l) try { if (inicio(f) > 0) return f.getName(); } catch (IOException sinLeer) { }
        return null;
    }

    private static long inicio(File f) throws IOException { try (InputStream in = new FileInputStream(f)) { return inicio(in); } }

    /** Donde empieza el XP3: 0 en un .xp3, detras del programa en un .exe (a multiplos de 16, como lo busca Kirikiri), -1 si no hay. */
    public static long inicio(InputStream in) throws IOException {
        byte[] b = new byte[1 << 16];
        int n = llena(in, b, 0, 4096);
        if (marca(b, 0, n)) return 0;
        long p = finPrograma(ByteBuffer.wrap(b, 0, n).order(ByteOrder.LITTLE_ENDIAN)) & ~15L;
        if (p < 4096) return -1;
        for (long falta = p - n; falta > 0; ) { long k = in.skip(falta); if (k <= 0) { if (in.read() < 0) return -1; k = 1; } falta -= k; }
        long tope = p + (1 << 20);
        for (int queda = 0; p < tope; ) { // bloques de 64 KB que se solapan 16 bytes
            n = llena(in, b, queda, b.length);
            for (int i = 0; i < n; i += 16) if (marca(b, i, n)) return p + i;
            if (n < b.length) return -1;
            System.arraycopy(b, n - 16, b, 0, 16);
            p += n - 16; queda = 16;
        }
        return -1;
    }
    private static int llena(InputStream in, byte[] b, int n, int hasta) throws IOException {
        for (int k; n < hasta && (k = in.read(b, n, hasta - n)) > 0; ) n += k;
        return n;
    }
    private static boolean marca(byte[] b, int i, int n) {
        if (i + MAGIA.length > n) return false;
        for (int j = 0; j < MAGIA.length; j++) if (b[i + j] != MAGIA[j]) return false;
        return true;
    }

    /** Final de las secciones de un programa de Windows, por su cabecera; 0 si no lo es. */
    private static long finPrograma(ByteBuffer c) {
        if (c.limit() < 256 || c.getShort(0) != 0x5a4d) return 0;
        int pe = c.getInt(60);
        if (pe < 0 || pe + 24 > c.limit() || c.getInt(pe) != 0x4550) return 0;
        long fin = 0;
        for (int i = 0, t = pe + 24 + Short.toUnsignedInt(c.getShort(pe + 20)); i < Short.toUnsignedInt(c.getShort(pe + 6)) && t + 40 <= c.limit(); i++, t += 40)
            fin = Math.max(fin, Integer.toUnsignedLong(c.getInt(t + 16)) + Integer.toUnsignedLong(c.getInt(t + 20)));
        return fin;
    }

    /**
     * Version de Kirikiri del .exe del juego, para la opcion -wolfexe: "2.31.2013.411"; las Z empiezan por 1. Muchos juegos
     * ponen ahi la suya propia, asi que quien decide entre 2 y Z es el texto del propio motor. null si no es un Kirikiri.
     */
    public static String version(File exe) {
        byte[] b;
        try (InputStream in = new FileInputStream(exe)) {
            byte[] c = new byte[4096];
            int n = llena(in, c, 0, c.length);
            long fin = finPrograma(ByteBuffer.wrap(c, 0, n).order(ByteOrder.LITTLE_ENDIAN));
            if (fin <= n || fin > 1 << 25) return null;
            b = Arrays.copyOf(c, (int) fin);
            llena(in, b, n, b.length);
        } catch (IOException sinLeer) { return null; }
        byte[] texto = "KIRIKIRI) ".getBytes(StandardCharsets.UTF_16LE);
        char clase = 0;
        String v = null;
        for (int i = 0; i + 64 < b.length; i++) {
            if (b[i] == 'K' && clase == 0) {
                int j = 0;
                while (j < texto.length && b[i + j] == texto[j]) j++;
                if (j == texto.length && (b[i + j] == '2' || b[i + j] == 'Z')) clase = (char) b[i + j];
            } else if (v == null && (b[i] & 255) == 0xbd && b[i + 1] == 4 && (b[i + 2] & 255) == 0xef && (b[i + 3] & 255) == 0xfe && (i & 3) == 0) {
                ByteBuffer o = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
                v = o.getChar(i + 10) + 0 + "." + (int) o.getChar(i + 8) + "." + (int) o.getChar(i + 14) + "." + (int) o.getChar(i + 12);
            }
        }
        if (clase == '2') return v != null && v.startsWith("2.") ? v : "2.32";
        if (clase == 'Z') return v != null && v.startsWith("1.") ? v : "1.4";
        return null;
    }

    public static Resultado detecta(File carpeta) throws IOException {
        List<Entrada> todas = new ArrayList<>();
        File[] paquetes = paquetes(carpeta);
        if (paquetes.length == 0) return LIMPIO; // carpeta "data" sin empaquetar
        for (File f : paquetes) lee(f, todas);
        List<Entrada> utiles = new ArrayList<>();
        for (Entrada e : todas) if (e.real >= MINIMO && e.real <= MAXIMO) utiles.add(e);
        // Los muy cortos, al final: algunas reglas usan otra clave a partir del byte 100 y ellos no la ensenan
        utiles.sort((a, b) -> Boolean.compare(a.real < 400, b.real < 400));
        List<Muestra> muestras = new ArrayList<>();
        int probados = 0;
        for (Entrada e : utiles) {
            if (muestras.size() >= MUESTRAS || probados >= MUESTRAS * 4) break;
            byte[] d = contenido(e);
            if (d == null) continue;
            probados++;
            int k = clave(d, e.suma);
            if (k >= 0) muestras.add(new Muestra(e.suma, k));
        }
        if (probados == 0) return LIMPIO; // sin archivos utiles: se dejan como estan
        // Alguno puede ir sin cifrar por su tipo, pero si falla la mayoria la regla depende de la posicion
        if (muestras.size() * 2 <= probados) return porPosicion(utiles);
        boolean limpio = true;
        for (Muestra m : muestras) limpio &= m.clave == 0;
        if (limpio) return sumaDeLoCifrado(todas);
        for (int pasada = 0; pasada < 2; pasada++) // primero sin constante
            for (int s = 0; s < 25; s++) {
                int c = (muestras.get(0).suma >>> s & 255) ^ muestras.get(0).clave;
                if ((pasada == 1 || c == 0) && cuadra(muestras, s, c, 0)) return new Resultado(true, s + "," + c);
            }
        if (cuadra(muestras, -1, muestras.get(0).clave, 0)) return new Resultado(true, "-1," + muestras.get(0).clave);
        for (int signo = 1; signo >= -1; signo -= 2)
            for (int s = 0; s < 25; s++) {
                int c = muestras.get(0).clave - signo * (muestras.get(0).suma >>> s) & 255;
                if (cuadra(muestras, s, c, signo)) return new Resultado(true, (signo > 0 ? "+" : "-") + s + "," + c);
            }
        return mezcla(utiles);
    }

    private static boolean cuadra(List<Muestra> l, int s, int c, int signo) {
        for (Muestra m : l) {
            int h = s < 0 ? 0 : m.suma >>> s;
            if (((signo == 0 ? h ^ c : c + signo * h) & 255) != m.clave) return false;
        }
        return true;
    }

    // ---- Cualquier mezcla de desplazamientos y XOR de la suma: cada bit de la clave es la paridad de unos cuantos bits suyos ----

    private static Resultado mezcla(List<Entrada> l) throws IOException {
        List<Muestra> m = new ArrayList<>();
        for (int i = 0, paso = Math.max(1, l.size() / 160); i < l.size() && m.size() < 120; i += paso) {
            byte[] d = contenido(l.get(i));
            int k = d == null ? -1 : clave(d, l.get(i).suma);
            if (k >= 0) m.add(new Muestra(l.get(i).suma, k));
        }
        if (m.size() < 48) return DESCONOCIDA; // con menos, cualquier cosa cuadraria
        Random azar = new Random(1);
        for (int intento = 0; intento < 40; intento++) { // por sorteo: algun archivo suelto puede no seguir la regla (clave 0)
            java.util.Collections.shuffle(m, azar);
            int[] r = resuelve(m.subList(0, Math.min(44, m.size() - 4)));
            if (r == null) continue;
            int bien = 0, cero = -1;
            boolean vale = true;
            for (Muestra x : m) {
                int k = lineal(r, x.suma);
                if (k == x.clave) bien++;
                else if (k == 0 && (cero < 0 || cero == x.clave)) cero = x.clave;
                else vale = false;
            }
            if (!vale || bien * 20 < m.size() * 19) continue;
            for (int i = 0, vistos = 0; cero < 0 && i < l.size() && vistos < 3; i++) if (lineal(r, l.get(i).suma) == 0) {
                byte[] d = contenido(l.get(i));
                int k = d == null ? -1 : clave(d, l.get(i).suma);
                if (k < 0) continue;
                vistos++;
                if (k > 0) cero = k;
            }
            StringBuilder t = new StringBuilder("L:");
            for (int j = 0; j < 8; j++) t.append(Integer.toHexString(r[j])).append(',');
            return new Resultado(true, t.append(r[8]).append(',').append(Math.max(0, cero)).toString());
        }
        return DESCONOCIDA;
    }

    static int lineal(int[] r, int suma) {
        int k = r[8];
        for (int j = 0; j < 8; j++) k ^= (Integer.bitCount(suma & r[j]) & 1) << j;
        return k;
    }

    /** Ocho mascaras y la constante, por eliminacion en GF(2); null si las muestras se contradicen. */
    private static int[] resuelve(List<Muestra> l) {
        long[] f = new long[l.size()];
        for (int i = 0; i < f.length; i++) f[i] = l.get(i).suma & 0xffffffffL | 1L << 32 | (long) l.get(i).clave << 33;
        int fila = 0;
        int[] r = new int[9], de = new int[33];
        Arrays.fill(de, -1);
        for (int c = 0; c < 33; c++) {
            int p = fila;
            while (p < f.length && (f[p] >>> c & 1) == 0) p++;
            if (p == f.length) continue;
            long x = f[p]; f[p] = f[fila]; f[fila] = x;
            for (int i = 0; i < f.length; i++) if (i != fila && (f[i] >>> c & 1) != 0) f[i] ^= x;
            de[c] = fila++;
        }
        for (int i = fila; i < f.length; i++) if (f[i] >>> 33 != 0) return null;
        for (int c = 0; c < 33; c++) if (de[c] >= 0) for (int j = 0; j < 8; j++)
            if ((f[de[c]] >>> (33 + j) & 1) != 0) { if (c < 32) r[j] |= 1 << c; else r[8] |= 1 << j; }
        return r;
    }

    // ---- Reglas que dependen de la posicion ----

    private static Resultado porPosicion(List<Entrada> l) throws IOException {
        List<Entrada> orden = new ArrayList<>(l);
        orden.sort((a, b) -> Integer.compare(a.real, b.real));
        List<byte[]> datos = new ArrayList<>(); List<Integer> sumas = new ArrayList<>();
        // Pequenos, pero que pasen de los primeros 100 bytes, donde algunas cambian de clave
        for (Entrada e : orden) if (e.real >= 400 && datos.size() < 5) { byte[] d = contenido(e); if (d != null) { datos.add(d); sumas.add(e.suma); } }
        if (datos.size() < 3) return DESCONOCIDA;
        for (String n : NOMBRES) if (sirve(n, 0, datos, sumas)) return new Resultado(true, "N:" + n);
        for (int k = 1; k < 256; k++) if (sirve("stripe", k, datos, sumas)) return new Resultado(true, "N:stripe," + k);
        return DESCONOCIDA;
    }

    private static boolean sirve(String n, int k, List<byte[]> datos, List<Integer> sumas) {
        int mal = 0;
        for (int i = 0; i < datos.size(); i++) {
            byte[] d = datos.get(i).clone();
            descifra(n, k, sumas.get(i), d);
            java.util.zip.Adler32 a = new java.util.zip.Adler32();
            a.update(d);
            if ((int) a.getValue() != sumas.get(i) && ++mal > datos.size() / 4) return false;
        }
        return true;
    }

    /** Lo mismo que hace el motor en reglas.h, con el archivo entero. */
    static void descifra(String nombre, int k, int h, byte[] d) {
        for (int o = 0; o < d.length; o++) {
            int v = d[o] & 255;
            switch (nombre) {
                case "applique": if (o >= 5) v ^= h >>> 12; break;
                case "nephrite": v ^= (o & 1) != 0 ? o : h; break;
                case "damegane": v ^= (o & 1) != 0 ? h : o; break;
                case "hibiki": v ^= (o & 4) != 0 || o <= 0x64 ? h >>> 5 : h >>> 8; break;
                case "exa": v ^= h >>> o % 5; break;
                case "okiba": v ^= o < 0x65 ? h >>> 4 : h >>> (8 * (o - 0x65 & 3 ^ 1)); break;
                case "highrunning": if ((h & 255) != 0 && o % (h & 255) != 0) v ^= h; break;
                case "rhapsody": { int p = o % 12; v ^= (p < 4 ? h : p < 8 ? 0x6E1DA9B2 : 0x0040C800) >>> (8 * (p & 3)); break; }
                case "flying": {
                    int x = h >>> 8 & 255, s = (h & 255) == 0 ? 7 : h & 7;
                    v ^= x == 0 ? 0xF0 : x;
                    v = v >>> s | v << 8 - s;
                    break;
                }
                case "seiten": {
                    int c = h ^ o;
                    if ((c & 2) != 0) { int s = c & 0x18; v ^= c >>> s | c >>> (s & 8); }
                    if ((c & 4) != 0) v += c;
                    if ((c & 8) != 0) v -= c >>> (c & 0x10);
                    break;
                }
                case "pinpoint": { int n = Integer.bitCount(v) & 7; v = v << n | v >>> 8 - n; break; }
                case "stripe": v = (v ^ k) + 1; break;
                default: throw new IllegalArgumentException(nombre);
            }
            d[o] = (byte) v;
        }
    }

    // ---- La suma puede ser la del contenido ya cifrado: entonces todo parece limpio, pero los guiones no se leen ----

    private static Resultado sumaDeLoCifrado(List<Entrada> todas) throws IOException {
        List<byte[]> guiones = new ArrayList<>();
        for (Entrada e : todas) if (guiones.size() < 6 && e.real >= 24 && e.real <= MAXIMO && e.nombre.matches("(?i).*\\.(tjs|ks)")) {
            byte[] d = contenido(e);
            if (d == null) continue;
            if (legible(d, 0)) return LIMPIO;
            guiones.add(d);
        }
        if (guiones.size() < 2) return LIMPIO;
        for (int k = 1; k < 256; k++) {
            boolean todos = true;
            for (byte[] d : guiones) if (!legible(d, k)) { todos = false; break; }
            // Las dos conocidas con estas claves cambian ademas algun byte suelto
            if (todos) return new Resultado(true, k == 0x36 ? "N:fate" : k == 0xB6 ? "N:mizukake" : "-1," + k);
        }
        return LIMPIO; // otra clase de archivo: que lo lea el juego
    }

    /** Un guion: Unicode con su marca, ofuscado o compilado por Kirikiri, o texto casi todo ASCII sin bytes de control. */
    private static boolean legible(byte[] d, int k) {
        int a = (d[0] ^ k) & 255, b = (d[1] ^ k) & 255;
        if (a == 0xff && b == 0xfe || a == 0xfe && b == 0xfe && ((d[2] ^ k) & 255) <= 2 || a == 'T' && b == 'J' && (d[2] ^ k) == 'S') return true;
        if (a == 0xef && b == 0xbb && ((d[2] ^ k) & 255) == 0xbf) return true;
        int n = Math.min(d.length, 4096), ascii = 0, saltos = 0;
        for (int i = 0; i < n; i++) {
            int v = (d[i] ^ k) & 255;
            if (v < 9 || v > 13 && v < 32 && v != 27) return false;
            if (v < 127) ascii++;
            if (v == 10) saltos++;
        }
        return ascii * 2 > n && saltos * 400 > n;
    }

    // ---- Lectura de los XP3 ----

    private static void lee(File f, List<Entrada> salida) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long base = inicio(f);
            if (base < 0) return;
            r.seek(base + MAGIA.length);
            long pos = u64(r);
            Set<Long> vistos = new HashSet<>();
            while (pos > 0 && base + pos < r.length() && vistos.add(pos) && vistos.size() <= 16) {
                r.seek(base + pos);
                int modo = r.read();
                long empacado = u64(r), real = (modo & 7) == 1 ? u64(r) : empacado;
                if (modo < 0 || empacado < 0 || real < 0 || empacado > MAX_INDICE || real > MAX_INDICE || empacado > r.length()) return;
                byte[] ind = new byte[(int) empacado];
                r.readFully(ind);
                if ((modo & 7) == 1) ind = infla(ind, (int) real);
                recorre(f, base, r.length(), ByteBuffer.wrap(ind).order(ByteOrder.LITTLE_ENDIAN), salida);
                if ((modo & 0x80) == 0) break;
                pos = u64(r);
            }
        }
    }

    private static void recorre(File f, long base, long largo, ByteBuffer b, List<Entrada> salida) {
        while (b.remaining() >= 12 && salida.size() < MAX_ENTRADAS) {
            int id = b.getInt();
            long n = b.getLong();
            if (n < 0 || n > b.remaining()) break;
            int fin = b.position() + (int) n;
            if (id == id("File")) {
                Entrada e = new Entrada();
                e.de = f; e.base = base; e.indice = b; e.nombre = "";
                while (fin - b.position() >= 12) {
                    int sub = b.getInt();
                    long k = b.getLong();
                    int ini = b.position();
                    if (k < 0 || k > fin - ini) break;
                    if (sub == id("info") && k >= 22) {
                        e.real = (int) Math.min(Integer.MAX_VALUE, Math.max(0, b.getLong(ini + 4)));
                        int letras = Math.min(Short.toUnsignedInt(b.getShort(ini + 20)), (int) (k - 22) / 2);
                        e.nombre = new String(b.array(), ini + 22, letras * 2, StandardCharsets.UTF_16LE);
                    } else if (sub == id("segm")) { e.segPos = ini; e.segN = (int) (k / 28); }
                    else if (sub == id("adlr") && k >= 4) e.suma = b.getInt(ini);
                    b.position(ini + (int) k);
                }
                // Suma 0: la ponen los parches de traduccion para decir "este no va cifrado"
                if (e.suma != 0 && e.segN > 0) salida.add(e);
            }
            b.position(fin);
        }
    }

    private static byte[] contenido(Entrada e) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(e.real);
        try (RandomAccessFile r = new RandomAccessFile(e.de, "r")) {
            for (int i = 0, p = e.segPos; i < e.segN; i++, p += 28) {
                int modo = e.indice.getInt(p) & 7;
                long pos = e.indice.getLong(p + 4), orig = e.indice.getLong(p + 12), emp = e.indice.getLong(p + 20);
                if (pos < 0 || emp < 0 || orig < 0 || orig > MAXIMO || emp > MAXIMO * 2 || e.base + pos + emp > r.length()) return null;
                byte[] d = new byte[(int) emp];
                r.seek(e.base + pos);
                r.readFully(d);
                if (modo == 1) try { d = infla(d, (int) orig); } catch (IOException malo) { return null; }
                o.write(d);
            }
        }
        return o.size() == e.real ? o.toByteArray() : null;
    }

    /** Byte que, aplicado a todo el archivo, da la suma; -1 si ninguno. */
    private static int clave(byte[] d, int suma) {
        long[] veces = new long[256], pesos = new long[256]; // de cada valor: cuantas veces sale y la suma de lo que falta hasta el final
        for (int i = 0; i < d.length; i++) { veces[d[i] & 255]++; pesos[d[i] & 255] += d.length - i; }
        for (int k = 0; k < 256; k++) {
            long a = 1, b = d.length;
            for (int v = 0; v < 256; v++) { a += (v ^ k) * veces[v]; b += (v ^ k) * pesos[v]; }
            if ((int) (b % 65521 << 16 | a % 65521) == suma) return k;
        }
        return -1;
    }

    private static byte[] infla(byte[] d, int n) throws IOException {
        Inflater z = new Inflater();
        try {
            z.setInput(d);
            byte[] o = new byte[n];
            int k = 0;
            while (k < n) {
                int v = z.inflate(o, k, n - k);
                if (v == 0) throw new IOException("XP3 incompleto");
                k += v;
            }
            return o;
        } catch (DataFormatException e) {
            throw new IOException("XP3 no valido", e);
        } finally { z.end(); }
    }

    private static int id(String s) { return s.charAt(0) | s.charAt(1) << 8 | s.charAt(2) << 16 | s.charAt(3) << 24; }

    private static long u64(RandomAccessFile r) throws IOException { return Long.reverseBytes(r.readLong()); }

    public static void main(String[] a) throws IOException { for (String s : a) {
        System.out.println(s + " -> " + detecta(new File(s)));
        for (File f : new File(s).listFiles((d, n) -> n.endsWith(".exe"))) System.err.println("  " + f.length() + " bytes, Kirikiri " + version(f));
    } }
}
