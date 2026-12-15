package org.wolfnative.sample;

import org.json.JSONObject;

/** Rules selected once per game. Game.dat's 10000 means the behavior of that player build.
 * Measured against the native 2.0x and 2.22 players. */
final class WolfCompatibility {
    final int sys114, sys115;
    final boolean legacyPictures;
    final boolean earlyTyping;
    private final boolean unicodePictures, westernPictures;
    final boolean classicChoices;
    final boolean modernRuby, shortRubyQuery, resetPictureSpeed;
    final boolean controlsAtStartup, controlsOnFirstUse;
    final boolean picturePassTiming;
    final boolean pictureEffects37, immediateScaleQuery;
    final boolean legacyChipNumbers;
    final boolean trailingPosition;
    final boolean dropTrailingGap;
    final boolean smallScreen;
    final boolean lastTextHeight;
    final boolean includeLastGlyph, legacyFadeQuery, truncatePosition, truncateZoom;
    private final boolean halfGap;
    private final boolean clampPause;

    WolfCompatibility(JSONObject config) {
        int engine = config.optInt("engineVersion");
        int selected = config.optInt("behaviorVersion", 10000);
        boolean wolf3 = "wolf3".equals(config.optString("formatFamily"));
        // the 3.691 player keeps Unicode timing under
        // profile 2.29. WOLF 2 counts encoded ANSI bytes instead.
        unicodePictures = wolf3;
        westernPictures = !wolf3 && config.optInt("textCodePage") == 1252;
        // Misao's measurements at speeds 1 and 20 match single-precision accumulation.
        int player = config.optInt("playerVersion",engine);
        pictureEffects37 = wolf3 && player >= 370;
        // Zero-duration 290/12, queried in its own event pass: old value on 3.717, new on 3.739.
        immediateScaleQuery = wolf3 && player >= 373;
        earlyTyping = "wolf2".equals(config.optString("formatFamily")) && player == 0;
        // 3.248 and 3.271 return 0 for Sys114. A 3.691 player reports the
        // selected profile even when running a Game.dat without a player field.
        sys115 = player == 0 && wolf3 && selected >= 300 && selected < 400 ? selected : player;
        int version = selected == 10000 ? sys115 : selected;
        // 3.691 under the 2.29 profile retains older ruby widths but still resets
        // the picture counter on a speed code. 3.271 retains one initial unit.
        resetPictureSpeed = wolf3 && player >= 369;
        modernRuby = resetPictureSpeed && version >= 300;
        shortRubyQuery = wolf3 && sys115 == 327;
        // Cold picture-control pass measured. Keep it
        // distinct from the selected ruby widths and the speed reset rule.
        controlsAtStartup = wolf3 && sys115 == 327;
        controlsOnFirstUse = wolf3 && player == 369;
        picturePassTiming = !wolf3 && (player == 220 || player == 222);
        sys114 = wolf3 && (engine > 0 || player >= 369) ? version : 0;
        // Measured. Zoom and position
        // are player properties (3.69 kept them even under its 2.29 profile).
        includeLastGlyph = version >= 368;
        legacyFadeQuery = version <= 339;
        truncatePosition = wolf3 && sys115 == 327;
        truncateZoom = wolf3;
        smallScreen = config.optInt("screenWidth") == 320 && config.optInt("screenHeight") == 240;
        classicChoices = !wolf3 && !smallScreen && (player == 220 || player == 222);
        legacyPictures = version < 350;
        legacyChipNumbers = version > 0 && version <= 229;
        trailingPosition = version < 366;
        dropTrailingGap = trailingPosition && (engine > 0 || selected != 10000);
        // 02ver_ajust documents a fix in 3.726. A three-digit 372 does not distinguish
        // 3.722 from 3.726. Only apply the new rule to unambiguous later profiles.
        lastTextHeight = version < 373;
        halfGap = legacyPictures && (smallScreen || config.optInt("tileSize") == 16);
        clampPause = !wolf3 && player >= 220;
    }

    // Sys6 is relative even for the older base systems that write 23 * scale.
    // PC upper limits observed at 696/720 (Twelve) and 928/960 (Claire, Yukino).
    float pauseTop(float messageY, int offset, int screenHeight) {
        float top = messageY + offset;
        return clampPause ? Math.min(top, screenHeight - screenHeight / 30) : top;
    }

    int pictureCharUnits(int cp) {
        if (cp < 0x80) return 1;
        if (unicodePictures) return 2;
        // Western maps are decoded before reaching the layout. A curly quote
        // or euro sign is still one byte in the original command.
        if (westernPictures || (cp >= 0xff61 && cp <= 0xff9f)) return 1;
        return 2;
    }

    int pictureGap(int value) { return halfGap ? value / 2 : value; }
    float verticalOffset(int value) { return smallScreen ? value / 2f : value; }
}
