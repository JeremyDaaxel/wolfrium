package org.wolfnative.sample;

import org.json.JSONObject;

/** Rules selected once per game. Game.dat's 10000 means the behavior of that player build.
 * Measured against the native 2.0x and 2.22 players. */
final class WolfCompatibility {
    final int sys114, sys115;
    final boolean pictureItem22, pictureItems35;
    /** 290 shifts in whole pixels; the anchor takes half of a size cut to whole pixels. */
    final boolean wholeShift, halfExtent;
    final boolean legacyPictures;
    /** The behaviour version that the rules of the mouse over a picture ask for (230 turned ones, 364 far edges). */
    final int pictureVersion;
    final int imageScalingMethod;
    /** Negative pictures in five layers by hundred thousands (Game.dat byte 35), not in two. */
    final boolean sevenLayers;
    /** WOLF 3: the dark part of the screen colour covers the whole map scene, negative pictures included. */
    final boolean sceneTone;
    final boolean earlyTyping;
    private final boolean unicodePictures, westernPictures;
    final boolean classicChoices;
    final boolean contactFromEvent, bumpOnlyBlocked, contactBeforeRoute;
    final boolean modernRuby, shortRubyQuery, resetPictureSpeed;
    final boolean controlsAtStartup, controlsOnFirstUse;
    final boolean picturePassTiming;
    final boolean pictureEffects37, pictureItems, immediateScaleQuery;
    final boolean legacyChipNumbers;
    final boolean trailingPosition;
    final boolean dropTrailingGap;
    final boolean smallScreen;
    /** WOLF 3 data format, and 3.70-3.72 duration query (see Pictures.info, items 32 and 21-40). */
    final boolean wolf3Format, durationAtLeastOne, immediateRoutePattern, footCollision;
    final boolean integerPictureExtent;
    /** 124 character item 26 (opacity): 0 on 2.x and 3.271, the value on 3.691. The version that added it is not pinned. */
    final boolean actorOpacityQuery;
    /** Last 124 character item the player knows; the ones after it read 0. */
    final int lastCharacterItem;
    /** 124 on an erased event or one without a page gives -1 for the page and other items. */
    final boolean absentCharacter, eraseStopsRoute, commonsFollowMap, xyCodes;
    final boolean lastTextHeight;
    final boolean includeLastGlyph, legacyFadeQuery, truncatePosition, truncateZoom;
    /** 140 INITIALIZE leaves no BGM or BGS number; before, the same database entry asked again stayed silent. */
    final boolean initializeForgets;
    /** Sys95/97/100/101 cut a fade under way (2.00 FUN_0043f910); from 2.20 on they go inside it. */
    final boolean volumeCutsFade;
    /** 140 loop point below -1: the track plays only once. */
    final boolean negativeLoopOnce;
    /** 140 loop comments of the file: LOOPLENGTH (BGM only), and any of them for a BGS asked for by file name. */
    final boolean loopLengthComment, namedBgsLoopComments;
    /** 140 start position with the BGS entry, or the BGM or BGS file name, already playing: the same track jumps. */
    final boolean playingSoundJumps;
    /** 140: BGS channels, stopping effects by channel, balance, Sys93, 94 and 99 (3.50, official release log; measured on 3.69 to 3.739, not in 3.271). */
    final boolean soundChannels;
    /** A volume above 100 is louder than the file (2.25, 2.2961, 3.24, 3.271, 3.69; not 2.20 and 2.22). */
    final boolean loudSounds;
    /** 140 volume 0 is silence and not 100 (Game.dat option of 3.681, settings byte 39; files without it: 100). */
    final boolean zeroIsSilence;
    private final boolean halfGap;
    private final boolean clampPause;

    /** Letter padding used by text layout from Game.dat's raw byte (game.json textPadding). WOLF 2 (2.20/2.22) reads
     * it as a signed byte and moves each letter by half of it, truncated: 6 narrows every letter by 3 px, 250 (-6)
     * widens it by 3, 200 (-56) by 28, in string pictures and the message window alike (
     *; Alternate DiMansion Diary stores 250). WOLF 3.69 does the same
     * (at 320x240, at 640x480), but at 320x240, where it measures text at double
     * resolution, it keeps the half pixel: 255 (-1) widens each letter by 0.5 there and by 0 at 640x480. */
    float letterPadding(int raw) { return wolf3Format && smallScreen ? (byte) raw / 2f : (byte) raw / 2; }

    WolfCompatibility(JSONObject config) {
        imageScalingMethod = config.optInt("imageScalingMethod", -1);
        int engine = config.optInt("engineVersion");
        int selected = config.optInt("behaviorVersion", 10000);
        boolean wolf3 = "wolf3".equals(config.optString("formatFamily"));
        sevenLayers = wolf3 && config.optInt("pictureLayers") != 0;
        sceneTone = wolf3;
        // the 3.691 player keeps Unicode timing under
        // profile 2.29. WOLF 2 counts encoded ANSI bytes instead.
        unicodePictures = wolf3;
        westernPictures = !wolf3 && config.optInt("textCodePage") == 1252;
        // Misao's measurements at speeds 1 and 20 match single-precision accumulation.
        int player = config.optInt("playerVersion",engine);
        // 3.271 sizes the image before applying its anchor. The 3.691 player
        // quantizes each edge independently. Do not infer this from a forced profile.
        integerPictureExtent = wolf3 && (player == 327 || player == 0 && selected == 327);
        pictureEffects37 = wolf3 && player >= 370;
        pictureItems = wolf3 && player >= 369;
        // Zero-duration 290/12, queried in its own event pass: old value on 3.717, new on 3.739.
        immediateScaleQuery = wolf3 && player >= 373;
        wolf3Format = wolf3;
        contactFromEvent = !wolf3 && player >= 220;
        // Route patterns 50-57 show at once on 3.691; 2.2961 keeps the drawn pattern until the next animation step
        //. Earlier 3.x players are not measured.
        immediateRoutePattern = wolf3;
        // Event against event: 2.x tests the step's target only, against the mover's feet (2.22 FUN_00442730);
        // 3.691 overlaps both boxes (2.2961 and Ane Kasegi against 3.691).
        footCollision = !wolf3;
        // 124 picture item 32 (duration of the last Show/Move) after a zero-time Show: 1 on 3.717, 0 on 3.739
        //. Same unpinned boundary as immediateScaleQuery.
        durationAtLeastOne = pictureItems && player < 373;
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
        // Measured: 17 on 2.0x-2.29, 20 on 3.24 and 3.271, 30 on 3.691. In between, the official history: 27-29 came with
        // 3.50 and 30 with 3.534 (player numbers here have no third decimal: 353 counts as having it).
        lastCharacterItem = !wolf3 ? 17 : sys115 <= 0 ? Integer.MAX_VALUE : sys115 <= 327 ? 20 : sys115 < 350 ? 26 : sys115 < 353 ? 29 : Integer.MAX_VALUE;
        // 124 on an erased event gives -1 only above behaviour version 3.20 (3.69 FUN_009f24b0: 0x140 < version; 3.691 and
        // 3.739 under profiles 3.20 and 2.29 do not).
        commonsFollowMap = wolf3 && (player == 0 || player >= 317); // measured on 3.69 and 3.739; the version where it starts is not
        xyCodes = wolf3 && (sys115 <= 0 || sys115 >= 350); // the arrays came with 3.50; measured on 3.69
        eraseStopsRoute = wolf3 && player >= 370; // 3.692 on; measured on 3.691 and 3.739, third decimals are not known here
        absentCharacter = wolf3 && (version <= 0 || version > 320);
        actorOpacityQuery = wolf3 && lastCharacterItem >= 26;
        // Walking against a touch event counts only when the step is blocked, from behaviour version 3.26 on (3.69
        // FUN_009d6910: version < 0x146 or no way through). Before, every step counts.
        bumpOnlyBlocked = wolf3 && (version <= 0 || version >= 326);
        contactBeforeRoute = wolf3 && (version <= 0 || version >= 340); // same function, version < 0x154
        smallScreen = config.optInt("screenWidth") == 320 && config.optInt("screenHeight") == 240;
        classicChoices = !wolf3 && !smallScreen && (player == 220 || player == 222 || player == 229);
        legacyPictures = version < 350;
        pictureVersion = version > 0 ? version : wolf3 ? 300 : 200;
        legacyChipNumbers = version > 0 && version <= 229;
        trailingPosition = version < 366;
        dropTrailingGap = trailingPosition && (engine > 0 || selected != 10000);
        // 02ver_ajust documents a fix in 3.726. A three-digit 372 does not distinguish
        // 3.722 from 3.726. Only apply the new rule to unambiguous later profiles.
        lastTextHeight = version < 373;
        // Measured on 2.00, 2.20, 2.22, 2.27 (its games say 225), 2.2961, 3.271, 3.69, 3.738 and 3.739.
        // What changed between 3.271 and 3.69 is put at 3.69, the first one measured with the new rule.
        volumeCutsFade = !wolf3 && player < 220;
        initializeForgets = wolf3 || player >= 229;
        negativeLoopOnce = !wolf3 && player < 225;
        loopLengthComment = player >= 220 && player < 369;
        // 3.738 does not look at them and 3.739 does; both are 373 here.
        namedBgsLoopComments = wolf3 ? player >= 374 : player < 225;
        playingSoundJumps = player >= 369;
        soundChannels = wolf3 && player >= 350;
        loudSounds = player >= 225;
        zeroIsSilence = config.optInt("zeroIsSilence") != 0;
        halfGap = legacyPictures && (smallScreen || config.optInt("tileSize") == 16);
        clampPause = !wolf3 && player >= 220;
        pictureItem22 = wolf3 || player >= 225;
        pictureItems35 = wolf3 && player >= 350;
        wholeShift = !wolf3 || player > 0 && player < 327;
        halfExtent = wolf3 && player >= 300 && player < 350;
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
    /** \\space[n] keeps the half pixel at 320x240. */
    float spaceGap(int value) { return !halfGap ? value : smallScreen ? value / 2f : value / 2; }
    float verticalOffset(int value) { return smallScreen ? value / 2f : value; }
}
