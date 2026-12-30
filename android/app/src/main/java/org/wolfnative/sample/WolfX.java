package org.wolfnative.sample;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * WOLF RPG Pro ".wolfx" single-file encryption (for example "font.ttf.wolfx"), pure Java.
 *
 * Port of UberWolf's WolfX (GeneratorDetail.hpp, CrackDetail.hpp decryptFull, UtilsDetail.hpp, ValidateDetail.hpp,
 * DataManipDetail.hpp xorBufferBlobPlain; MIT License, Copyright (c) 2025 Sinflower, https://github.com/Sinflower/UberWolf).
 * Layout: "WOLFX", a big-endian header int (5..8), five masked bytes (10..14: two XOR bytes, a 3-byte index), a 5-byte
 * checksum (15..19) and the payload at 512 + staticBlob[0] + staticBlob[1]. Every byte from 15 on is XORed with a
 * 256-byte table derived from the key (empty unless the game sets one with the Pro function), an optional magic string
 * and magic number. The checksum samples five payload bytes, so a wrong key is detected.
 */
final class WolfX {
    private WolfX() {}

    static boolean isWolfX(byte[] d) {
        return d.length >= 20 && d[0] == 'W' && d[1] == 'O' && d[2] == 'L' && d[3] == 'F' && d[4] == 'X';
    }

    /** The decrypted payload, or null when the key/magic values do not pass the checksum. */
    static byte[] decrypt(byte[] enc, String key, String magicStr, int magicInt) {
        if (!isWolfX(enc)) return null;
        byte[] keyBytes = key == null ? new byte[0] : key.getBytes(StandardCharsets.UTF_8);
        byte[] magic = magicStr == null ? new byte[0] : magicStr.getBytes(StandardCharsets.UTF_8);
        int[] sb = staticBlob(keyBytes);
        int offset = 512 + sb[0] + sb[1];
        if (offset >= enc.length) return null;
        int seed = fnv1(sb) ^ be(enc, 5, 4);
        for (int b : sb) seed ^= b;
        int[] blob = new int[256];
        for (int i = 0; i < 256; i++) { seed = seed * 1664525 + 1013904223; blob[i] = seed & 0xFF; }
        byte[] dec = enc.clone();
        for (int i = 0; i < 5; i++) dec[10 + i] = (byte) (enc[10 + i] ^ blob[i]);
        int[] xorBytes = {dec[10] & 0xFF, dec[11] & 0xFF};
        int strHash = fnv1(magic);
        int intIndex = ((strHash & 0xFFFF0000) >>> 8) ^ (strHash & 0xFFFF) ^ be(dec, 12, 3);
        int[] intMod = new int[4];
        if (Integer.compareUnsigned(intIndex, 1000000) < 0) intMod = bytes((magicInt << 13) ^ (73244475 * magicInt), 4);
        int[] modVal = bytes(intIndex, 3);
        for (int i = 0; i < 256; i++) {
            int magicChar = magic.length == 0 ? 0 : magic[i % magic.length] & 0xFF;
            blob[i] ^= xorBytes[i % 2] ^ magicChar ^ intMod[i & 3] ^ modVal[i % 3];
        }
        for (int i = 15; i < enc.length; i++) dec[i] = (byte) (enc[i] ^ blob[(i - 10) % 256]);
        int size = dec.length - offset;
        long last = size - 1;
        for (int i = 0; i < 5; i++)
            if (dec[offset + (int) (last * 0.25 * i)] != dec[15 + i]) return null;
        return Arrays.copyOfRange(dec, offset, dec.length);
    }

    /** generateWolfxStaticBlob: 64 bytes. */
    static int[] staticBlob(byte[] key) {
        int[] d = new int[64];
        Arrays.fill(d, 0xAA);
        int dynamic = 0xBE;
        for (int i = 0; i < key.length; i++) {
            int k = key[i] & 0xFF, j = i % 64;
            d[j] ^= k;
            d[j] = (d[j] + dynamic) & 0xFF;
            d[j] = ((d[j] << 3) | (d[j] >>> 5)) & 0xFF;
            dynamic = (k ^ (0xB3 * dynamic)) & 0xFF;
        }
        for (int round = 0; round < 5; round++)
            for (int j = 0; j < 64; j++) {
                int v = (d[(j + 13) % 64] + (d[j] ^ d[(j + 7) % 64])) & 0xFF;
                d[j] = ((v >>> 7) | (v << 1)) & 0xFF; // rotr 7 on a byte
            }
        for (int j = 0; j < 64; j++) if (d[j] == 0) d[j] = 1;
        return d;
    }

    static int fnv1(int[] data) { int h = 0x811C9DC5; for (int b : data) h = 0x01000193 * (h ^ b); return h; }
    static int fnv1(byte[] data) { int h = 0x811C9DC5; for (byte b : data) h = 0x01000193 * (h ^ (b & 0xFF)); return h; }

    private static int be(byte[] d, int start, int n) { int r = 0; for (int i = 0; i < n; i++) r = (r << 8) | (d[start + i] & 0xFF); return r; }
    private static int[] bytes(int v, int n) { int[] r = new int[n]; for (int i = 0; i < n; i++) r[i] = (v >>> (8 * (n - 1 - i))) & 0xFF; return r; }
}
