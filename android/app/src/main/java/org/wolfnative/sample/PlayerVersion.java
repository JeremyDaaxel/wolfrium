package org.wolfnative.sample;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/** Identify measured WOLF players from the file version resource. Never store or run the executable. */
public final class PlayerVersion {
    private PlayerVersion() {}
    private static final byte[] KEY = "VS_VERSION_INFO".getBytes(StandardCharsets.UTF_16LE);
    private static final byte[] PLAYER = "Game.exe".getBytes(StandardCharsets.UTF_16LE);

    private static boolean matches(byte[] data, int at, byte[] value) {
        for (int i=0; i<value.length; i++) if (data[at+i] != value[i]) return false;
        return true;
    }

    static int word(byte[] b, int i) { return (b[i]&255) | (b[i+1]&255)<<8; }

    /**
     * True when the WOLF 2 player runs 260 "open address": its edition check (Sys value 15000-15499, Pro) around the
     * ShellExecuteA call is missing. Free players keep both conditional jumps (7c, 7d) and skip the command. A Pro
     * player with the check intact is not recognised here (no sample measured).
     */
    public static boolean opensAddresses(InputStream in) throws IOException {
        // cmp dword [eax],-1; jne; mov ecx,[obj]; movsx edx,word [ecx]; cmp edx,15000; <jl or nop nop>
        final int[] head = {0x83,0x38,0xff,0x75,-1,0x8b,0x0d,-1,-1,-1,-1,0x0f,0xbf,0x11,0x81,0xfa,0x98,0x3a,0x00,0x00};
        final int overlap = 64;
        byte[] bytes = new byte[65536+overlap];
        int saved=0, left=32*1024*1024;
        while (left > 0) {
            int n = in.read(bytes, saved, Math.min(bytes.length-saved,left));
            if (n <= 0) break;
            left -= n;
            int end=saved+n;
            scan:
            for (int i=0; i+head.length+2<=end; i++) {
                for (int k=0; k<head.length; k++) if (head[k]>=0 && (bytes[i+k]&255)!=head[k]) continue scan;
                int next = bytes[i+head.length]&255;
                return next != 0x7c;
            }
            saved=Math.min(overlap,end);
            System.arraycopy(bytes,end-saved,bytes,0,saved);
        }
        return false;
    }

    public static int read(InputStream in) throws IOException {
        final int overlap = 4096;
        byte[] bytes = new byte[65536+overlap];
        int saved=0, left=32*1024*1024;
        while (left > 0) {
            int n = in.read(bytes, saved, Math.min(bytes.length-saved,left));
            if (n <= 0) break;
            left -= n;
            int end=saved+n;
            for (int i=6; i+46<=end; i++) {
                if (bytes[i]!='V' || !matches(bytes,i,KEY)) continue;
                int fixed=i+34;
                int major=word(bytes,fixed+10);
                if (word(bytes,fixed)!=0x04bd || word(bytes,fixed+2)!=0xfeef || (major!=2 && major!=3)) continue;
                int minor=word(bytes,fixed+8);
                if (major == 3 && minor >= 1000) continue;
                // The 2.24 Windows resource reports 222 in Sys115 (including
                // older Game.dat files without a version). Only map verified pairs.
                int reported;
                if (major == 3) reported = 300 + minor / 10;
                else if (minor == 20) reported = 220;
                else if (minor == 24) reported = 222;
                else if (minor == 27) reported = 225;
                else if (minor == 2961) reported = 229;
                else continue;
                int limit = Math.min(end, i-6+Math.min(overlap,word(bytes,i-6)));
                for (int j=fixed+52; j+PLAYER.length<=limit; j+=2)
                    if (matches(bytes,j,PLAYER)) return reported;
            }
            saved=Math.min(overlap,end);
            System.arraycopy(bytes,end-saved,bytes,0,saved);
        }
        return 0;
    }

    // Older library imports have only Data and inventory.json. Require BOTH hashes of a
    // measured build, never a game title. A fresh import's player resource takes priority.
    static int measured(JSONArray inventory, JSONObject known) {
        String settings="", commons="";
        for (int i=0; i<inventory.length(); i++) {
            JSONObject file = inventory.optJSONObject(i);
            if (file == null) continue;
            String path = file.optString("path");
            if (path.equalsIgnoreCase("Data/BasicData/Game.dat")) settings=file.optString("sha256");
            if (path.equalsIgnoreCase("Data/BasicData/CommonEvent.dat")) commons=file.optString("sha256");
        }
        JSONObject build=known.optJSONObject(settings);
        return build!=null && !commons.isEmpty() && commons.equals(build.optString("commons"))
                ? build.optInt("sys115") : 0;
    }
}
