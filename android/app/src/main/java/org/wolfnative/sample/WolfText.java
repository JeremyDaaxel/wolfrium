package org.wolfnative.sample;

import android.graphics.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Text layout shared by Show Message and string pictures, following the manual's "Special Characters Reference".
 * Variable insertion codes (\v, \s, \cself...) are expanded before layout; this handles the rest:
 * properties \f \m \c \E \N \- \font \A±, display control \\ \! \. \^ \> \< \mx \my \ax \ay \sp \space \r \i \img,
 * and alignment <L> <C> <R>. The layout is a list of steps in typing order: glyphs and timing controls.
 */
final class WolfText {
    /** JSON text without the carriage returns of its strings; an escaped backslash before an r is another thing. */
    static String oneBreak(String json) {
        if (!json.contains("\\r")) return json;
        StringBuilder out = new StringBuilder(json.length());
        for (int i = 0, n = json.length(); i < n; ) {
            int k = json.indexOf('\\', i);
            if (k < 0 || k + 1 >= n) { out.append(json, i, n); break; }
            out.append(json, i, k);
            if (json.charAt(k + 1) != 'r') out.append(json, k, k + 2);
            i = k + 2;
        }
        return out.toString();
    }

    static final int GLYPH = 0, PAUSE = 1, WAIT = 2, CLOSE = 3, INSTANT_ON = 4, INSTANT_OFF = 5, SPEED = 6, BREAK = 7, SOUND = 8;

    static final class Step {
        final int kind;
        /** Glyph: text (one character or a ruby base), image, position (top-left of the line box + baseline), style. */
        String text, ruby;
        /** A written backslash takes no time (WOLF 2 counts the one before an s that is no code);. */
        boolean free;
        /** File of an image, empty for an icon: WOLF 2 takes as long as writing it. */
        String path;
        int sourceCodePoint = -1; // Single glyph before Android's text presentation selector.
        Bitmap image;
        float x, baseline, size, width;
        int color;
        boolean edge;
        // Style changes have no ink or advance, but a picture query can observe
        // the boundary immediately after the preceding glyph.
        boolean styleAfter;
        /** \\cE[n] outline colour (-1 = black), \\wE[n] outline size in pixels (0 = default), \\cS[n] shadow colour, \\cR[n] ruby colour. */
        int edgeColor = -1, edgeSize, shadowColor = -1, rubyColor = -1;
        /** Shadow: -1 as Sys21 says, 0 none (\\sh-), 1 always (\\sh+). Ruby size: -1 = Sys23 (\\fR[n]). Size of an image after \\isize. */
        int shadow = -1, rubySize = -1, imageWidth, imageHeight;
        /** Image: from the top of its line, by what was already written there (bottom in WOLF 2, middle in WOLF 3). */
        float imageTop;
        /** Typeface of a ont[n] change (null = the paint's base font). */
        Typeface face;
        /** WAIT frames or SPEED characters per second. */
        int value;
        /** 0 <L>, 1 <C>, 2 <R>: the tag in force when the step was typed. */
        int align;
        Step(int kind) { this.kind = kind; }
    }

    static final class Layout {
        final List<Step> steps = new ArrayList<>();
        float width, height;
        boolean msGothicMessage, doubledSegoe, vlGothic;
        /** Top and height of every line (the rows of a choice). */
        final List<float[]> rows = new ArrayList<>();
        /** Game pixels of one pixel of the player's window; baseline of a letter in parts of its size (0 = the measured or default one). */
        float unit = 1, glyphBase;
        int glyphs;
    }

    /** Engine resources: colours (SysDB 12), icons (BasicData/iconNNN.png) and images relative to Data. */
    interface Env {
        int color(int index);
        Bitmap icon(int n);
        Bitmap image(String path);
        /** Game.dat sub font n (1-3) as shipped with the game, or null (keep the current font). */
        default Typeface font(int n) { return null; }
        /** Sys21: pixels the text shadow is moved down and right, 0 = no shadow. */
        default int shadow() { return 0; }
        /** Sys23: size of the ruby letters. */
        default int rubySize() { return 0; }
    }

    /**
     * Extra advance of edged (\E) glyphs: the 1 px outline on each side takes room on the PC player. Yukino's posting
     * site titles are "\E[18]" + "\-[2]..." (all 117 of them) and measure 276 px on the PC for a 266 px Arial run,
     * i.e. the -2 only cancels the outline; without this the titles overlapped. From one capture, not a probe.
     */
    static final int EDGE_ADVANCE = 2;

    /**
     * Bracket codes, longest first. The two-letter ones are in Game.exe 3.69's code table (.rdata 0xc2e1xx: \\cE \\wE
     * \\isize \\cS \\bx \\fR \\cR \\iS \\imgS \\se); 2.22 already reports a missing "]" for \\cE[ and \\cS[. Without them
     * Vampire Diary's 1,236 "\\cE[14]\\wE[2]" lines printed "E[14]E[2]" as text.
     */
    static final java.util.regex.Pattern BRACKET = java.util.regex.Pattern.compile(
        "\\\\(space|(?i:font)|imgS|img|isize|iS|sp|se|mx|my|ax|ay|cE|cS|cR|wE|fR|bx|f\\+|[fmcir-])\\[([^\\]]*)\\]");
    /** WOLF 2 prints the WOLF 3 codes, and both print any other one, as written (2.29 and 3.69). */
    static final java.util.regex.Pattern BRACKET2 = java.util.regex.Pattern.compile(
        "\\\\(space|(?i:font)|img|sp|mx|my|ax|ay|[fmcir-])\\[([^\\]]*)\\]");

    /** A choice option that draws nothing has no row (<C>, \\c[1], \\E, \\!; in WOLF 3 a size code does keep it). */
    static boolean hidden(String text, boolean modern) {
        java.util.regex.Matcher m = (modern ? BRACKET : BRACKET2).matcher(text);
        for (int i = 0; i < text.length();) {
            if (text.startsWith("<C>", i) || text.startsWith("<L>", i) || text.startsWith("<R>", i)) { i += 3; continue; }
            if (text.charAt(i) != '\\') return false;
            if (m.region(i, text.length()).lookingAt()) {
                String code = m.group(1);
                if (code.startsWith("i") && !code.equals("isize") || code.equals("r") || modern && (code.equals("f") || code.equals("f+"))) return false;
                i = m.end(); continue;
            }
            int n = control(text, i, modern);
            if (n == 0) return false;
            i += n;
        }
        return true;
    }

    /** Length of a code without brackets at i, or 0 when the backslash is only a letter there. */
    private static int control(String s, int i, boolean modern) {
        if (i + 1 >= s.length()) return 0;
        if ("EN!.^><".indexOf(s.charAt(i + 1)) >= 0) return 2;
        if (s.startsWith("\\A+", i) || s.startsWith("\\A-", i)) return 3;
        return modern && (s.startsWith("\\sh+", i) || s.startsWith("\\sh-", i)) ? 4 : 0;
    }

    /**
     * Lays out text. baseSize: base font (system variable 8); padding: extra pixels between characters
     * (Game.dat text padding); lineSpacing: pixels between lines (Game.dat); alignWidth: reference width for
     * <C>/<R> (0 = the widest line).
     */
    static Layout layout(String text, Paint paint, Env env, int baseSize, float padding, float lineSpacing, float alignWidth) {
        return layout(text, paint, env, baseSize, padding, lineSpacing, alignWidth, null);
    }

    static Layout layout(String text, Paint paint, Env env, int baseSize, float padding, float lineSpacing,
                         float alignWidth, WolfCompatibility pictures) {
        return layout(text, paint, env, baseSize, padding, lineSpacing, alignWidth, pictures, false, "");
    }

    static Layout layout(String text, Paint paint, Env env, int baseSize, float padding, float lineSpacing,
                         float alignWidth, WolfCompatibility pictures, boolean doubledMessage, String messageFont) {
        return layout(text, paint, env, baseSize, padding, lineSpacing, alignWidth, pictures, doubledMessage, messageFont, null);
    }

    /** halfSpace: \\space[n] of a message counts client pixels, as the line spacing of the same player does. */
    static Layout layout(String text, Paint paint, Env env, int baseSize, float padding, float lineSpacing,
                         float alignWidth, WolfCompatibility pictures, boolean doubledMessage, String messageFont, WolfCompatibility gaps) {
        return layout(text, paint, env, baseSize, padding, lineSpacing, alignWidth, pictures, doubledMessage, messageFont, gaps, false);
    }

    static Layout layout(String text, Paint paint, Env env, int baseSize, float padding, float lineSpacing,
                         float alignWidth, WolfCompatibility pictures, boolean doubledMessage, String messageFont, WolfCompatibility gaps, boolean choice) {
        Layout out = new Layout();
        out.doubledSegoe = doubledMessage && "segoeui".equals(messageFont);
        out.vlGothic = !doubledMessage && ("vlgothic".equals(messageFont) || "vlゴシック".equals(messageFont));
        // At 320x240 WOLF measures text pictures at double resolution. Retain half
        // pixels until the game asks for the integer width via Set Variable+.
        // The coordinates of \\ax \\ay \\mx \\my count those pixels too, in messages as in pictures.
        float unit = doubledMessage || pictures != null && pictures.smallScreen ? 0.5f : 1f;
        // Its smallest font is 2 there and 4 at other sizes (\\f[0]).
        int smallest = unit < 1 ? 2 : 4;
        out.unit = unit;
        Typeface base = paint.getTypeface(), face = null;
        float size = Math.max(1, baseSize), top = 0, yShift = 0;
        Integer lineHeight = null;
        WolfCompatibility rules = pictures != null ? pictures : gaps;
        boolean modern = rules == null || rules.wolf3Format;
        java.util.regex.Pattern codes = modern ? BRACKET : BRACKET2;
        int shadow = -1, rubySize = -1, percent = 100;
        float start = 0;
        int color = 0, spacing = 0, edgeColor = -1, edgeSize = 0, shadowColor = -1, rubyColor = -1;
        boolean edge = false;
        List<List<Step>> lines = new ArrayList<>();
        List<Float> lineWidths = new ArrayList<>(), pens = new ArrayList<>();
        // A tag lasts until the next one, line breaks included.
        int align = 0;
        // A line break at the very end adds no line (measured in Yukino's Game.exe, font 29:
        // "text\n" is 29 px high like "text", while "A\nB" is 64 and "A\n\nB" 99). Yukino's infomessage window sizes
        // itself from '\cself[5]\n\cself[6]' with an empty second line, so it used to be one line too tall.
        List<String> textLines = new ArrayList<>(java.util.Arrays.asList(text.replace("\r", "").split("\n", -1)));
        if (textLines.size() > 1 && textLines.get(textLines.size() - 1).isEmpty()) textLines.remove(textLines.size() - 1);
        for (String line : textLines) {
            if (!lines.isEmpty()) out.steps.add(new Step(BREAK)); // a line break takes one unit of typing
            List<Step> glyphs = new ArrayList<>();
            int positioned = 0, aligned = 0;
            boolean trailingAbsolute = false;
            // Line box = largest font actually drawn on the line; a leading \f[n] smaller than the base font shrinks it
            // (string pictures anchor the glyph tops at their y, which the base systems use to place their cursor bar).
            // After a line break the line starts as high as the letters in force, except in a choice.
            float x = start, right = 0, maxSize = lines.isEmpty() || choice ? 0 : size, forcedMax = 0, room = 0; // room: biggest \\f or \\m of the line, which counts once something follows
            int i = 0;
            java.util.regex.Matcher m = null; // one for the whole line
            while (i < line.length()) {
                right = Math.max(right, x);
                char ch = line.charAt(i);
                if (ch == '<' && i + 2 < line.length() && line.charAt(i + 2) == '>' && "LCR".indexOf(line.charAt(i + 1)) >= 0) {
                    while (aligned < glyphs.size()) glyphs.get(aligned++).align = align;
                    align = "LCR".indexOf(line.charAt(i + 1));
                    i += 3; continue;
                }
                if (ch == '\\' && i + 1 < line.length()) {
                    if (m == null) m = codes.matcher(line);
                    m.region(i, line.length());
                    if (m.lookingAt()) {
                        String code = m.group(1), arg = m.group(2);
                        if (code.equalsIgnoreCase("font")) code = "font";
                        int n = parse(arg);
                        if (pictures != null && !out.steps.isEmpty() && (code.equals("mx") ||
                                code.equals("my") || code.equals("c") || code.equals("f"))) {
                            out.steps.get(out.steps.size() - 1).styleAfter = true;
                        }
                        if (pictures != null && (code.equals("my") || code.equals("ay"))) {
                            // Preserve the pen position of glyphs emitted before this control.
                            while (positioned < glyphs.size()) glyphs.get(positioned++).baseline = top;
                            if (code.equals("ay")) {
                                top = pictures.verticalOffset(n);
                                trailingAbsolute = m.end() == line.length();
                            } else top += pictures.verticalOffset(n);
                            i = m.end();
                            continue;
                        }
                        switch (code) {
                            case "f": size = Math.max(smallest, n); room = Math.max(room, size); break;
                            case "m": forcedMax = n; room = Math.max(room, n); break;
                            case "c": color = Math.max(0, n); break;
                            // Game.exe 3.69 FUN_00960e50: token 0x25 (\\cE) is the outline colour, token 0x24 (\\wE) sets
                            // the outline width, which also turns it on (\\wE[3]AA is as wide as with \\E).
                            // Ranges as Retrom (GamePro.exe): colour -1..9999 (-1 = default black), size 1..5.
                            case "cE": edgeColor = Math.max(-1, Math.min(9999, n)); break;
                            case "wE": edgeSize = Math.max(1, Math.min(5, n)); edge = true; break;
                            case "cS": shadowColor = Math.max(-1, Math.min(9999, n)); break;
                            case "cR": rubyColor = Math.max(-1, Math.min(9999, n)); break;
                            case "f+": size = Math.max(smallest, size + n); room = Math.max(room, size); break;
                            case "fR": rubySize = Math.max(0, n); break;
                            case "bx": start = n * unit; break; // from the next line on
                            case "isize": percent = Math.max(0, Math.min(999, n)); break;
                            case "se": { Step s = new Step(SOUND); s.text = arg; out.steps.add(s); glyphs.add(s); break; }
                            case "-": spacing = n; break;
                            case "mx": x += n * unit; break;
                            case "my": yShift += n * unit; break;
                            case "ax": x = n * unit; break;
                            case "ay": top = n * unit; yShift = 0; break;
                            case "sp": { Step s = new Step(SPEED); s.value = n; out.steps.add(s); glyphs.add(s); break; }
                            case "space": lineHeight = n; break;
                            case "i": case "img": case "iS": case "imgS": {
                                Bitmap b = code.startsWith("img") ? env.image(arg) : env.icon(n);
                                Step s = new Step(GLYPH); s.image = b; s.path = code.startsWith("img") ? arg : ""; s.x = x; s.size = size;
                                if (b != null) { s.imageWidth = b.getWidth() * percent / 100; s.imageHeight = b.getHeight() * percent / 100; }
                                s.imageTop = Math.max(0, Math.max(maxSize, room) - s.imageHeight);
                                if (modern) s.imageTop /= 2;
                                s.width = s.imageWidth;
                                x += s.width - padding - spacing;
                                maxSize = Math.max(Math.max(maxSize, room), s.imageHeight);
                                glyphs.add(s); out.steps.add(s);
                                break;
                            }
                            case "r": {
                                int comma = arg.indexOf(',');
                                Step s = new Step(GLYPH);
                                s.text = comma >= 0 ? arg.substring(0, comma) : arg;
                                s.ruby = comma >= 0 ? arg.substring(comma + 1) : null;
                                maxSize = Math.max(Math.max(maxSize, room), size);
                                s.x = x; s.size = size; s.color = color; s.edge = edge; s.face = face;
                                style(s, edgeColor, edgeSize, shadowColor, rubyColor); s.shadow = shadow; s.rubySize = rubySize;
                                s.width = measure(paint, s.text, size, unit);
                                x += s.width - padding - spacing + (edge ? advance(edgeSize, unit) : 0);
                                glyphs.add(s); out.steps.add(s);
                                break;
                            }
                            // \font[n] (manual): 0 = base font, 1-3 = Game.dat sub fonts; a font the game does not ship keeps the current one.
                            case "font": { Typeface t = n == 0 ? null : env.font(n); if (n == 0 || t != null) face = t; paint.setTypeface(face != null ? face : base); break; }
                            default: break; // unknown bracket codes: no layout effect
                        }
                        i = m.end();
                        continue;
                    }
                    char c2 = line.charAt(i + 1);
                    int known = c2 == '\\' ? 2 : control(line, i, modern);
                    if (known == 4) shadow = line.charAt(i + 3) == '+' ? 1 : 0;
                    if (known > 2) { i += known; continue; }
                    i += Math.max(1, known);
                    if (known == 0) c2 = '\\'; // not a code: the backslash is written and the text goes on
                    switch (c2) {
                        case '\\': ch = '\\'; break; // literal backslash: falls through to glyph below
                        case 'E': edge = true; edgeSize = 0; continue;
                        case 'N': edge = false; continue;
                        case '!': { Step s = new Step(PAUSE); out.steps.add(s); glyphs.add(s); continue; }
                        case '.': { Step s = new Step(WAIT); s.value = 16; out.steps.add(s); glyphs.add(s); continue; }
                        case '^': { Step s = new Step(CLOSE); out.steps.add(s); glyphs.add(s); continue; }
                        case '>': { Step s = new Step(INSTANT_ON); out.steps.add(s); glyphs.add(s); continue; }
                        case '<': { Step s = new Step(INSTANT_OFF); out.steps.add(s); glyphs.add(s); continue; }
                        default: continue;
                    }
                    addGlyph(out, glyphs, String.valueOf(ch), paint, size, color, edge, face, unit);
                    Step g = glyphs.get(glyphs.size() - 1); style(g, edgeColor, edgeSize, shadowColor, rubyColor); g.shadow = shadow;
                    g.free = modern || known != 0 || i >= line.length() || line.charAt(i) != 's';
                    g.x = x; x += g.width - padding - spacing + (edge ? advance(edgeSize, unit) : 0);
                    maxSize = Math.max(Math.max(maxSize, room), size);
                    continue;
                }
                int cp = line.codePointAt(i), len = Character.charCount(cp);
                addGlyph(out, glyphs, line.substring(i, i + len), paint, size, color, edge, face, unit);
                Step g = glyphs.get(glyphs.size() - 1); style(g, edgeColor, edgeSize, shadowColor, rubyColor); g.shadow = shadow;
                g.x = x; x += g.width - padding - spacing + (edge ? advance(edgeSize, unit) : 0);
                maxSize = Math.max(Math.max(maxSize, room), size);
                i += len;
            }
            if (lines.size() + 1 < textLines.size()) maxSize = Math.max(maxSize, room);
            float boxSize = maxSize > 0 ? maxSize : Math.max(forcedMax, size);
            right = Math.max(right, x); pens.add(right);
            if (pictures != null && pictures.includeLastGlyph && !glyphs.isEmpty()) {
                // WOLF 3.69: the width is the larger of the
                // final cursor plus padding + |padding| and the farthest glyph plus |padding|. A positive padding steps the
                // letters back but still widens the line; a large one leaves the first letter farthest.
                float glyphRight = Float.NEGATIVE_INFINITY;
                for (Step g : glyphs)
                    if (g.kind == GLYPH) glyphRight = Math.max(glyphRight, g.x + g.width + (g.edge ? advance(g.edgeSize, unit) : 0));
                float cursor = x + padding + Math.abs(padding) + Math.max(0, spacing);
                right = glyphRight == Float.NEGATIVE_INFINITY ? right + padding + Math.max(0, spacing)
                    : Math.max(cursor, glyphRight + Math.max(0, -spacing) + Math.abs(padding));
            }
            while (aligned < glyphs.size()) glyphs.get(aligned++).align = align;
            lines.add(glyphs); lineWidths.add(right); out.rows.add(new float[]{top + (pictures == null ? yShift : 0), boxSize});
            for (Step g : glyphs) if (g.image != null) g.imageTop -= boxSize; // from the baseline of its line
            float gap = lineHeight == null ? lineSpacing : gaps != null && !choice ? gaps.spaceGap(lineHeight) : lineHeight;
            if (pictures == null) {
                for (Step s : glyphs) s.baseline = top + yShift + boxSize;
                out.height = Math.max(out.height, top + yShift + boxSize);
            } else {
                float end = top;
                boolean visible = false;
                for (int j = 0; j < glyphs.size(); j++) {
                    Step step = glyphs.get(j);
                    float y = j < positioned ? step.baseline : top;
                    step.baseline = (int)y + boxSize;
                    if (step.kind == GLYPH) {
                        visible = true;
                        end = y;
                        if (!pictures.lastTextHeight) out.height = Math.max(out.height, step.baseline);
                    }
                }
                if (visible && pictures.lastTextHeight) {
                    float height = (int)(pictures.trailingPosition ? top : end) + boxSize;
                    out.height = Math.max(0, height);
                }
                gap = lineHeight == null ? pictures.pictureGap((int)gap) : pictures.spaceGap(lineHeight);
                if ((trailingAbsolute && pictures.dropTrailingGap) || (!visible && lines.size() == 1)) gap = 0;
            }
            // \space[n] replaces the gap between lines ("linebreak height", manual p.135), not the whole advance:
            // Yukino's diary uses \f[22] with \space[16] and its ruled lines are exactly 38 px apart.
            top += boxSize + gap;
        }
        float widest = 0;
        for (float w : lineWidths) widest = Math.max(widest, w);
        float ref = 0; for (float w : pens) ref = Math.max(ref, w);
        if (alignWidth > 0) ref = alignWidth;
        for (int l = 0; l < lines.size(); l++) {
            // Each glyph goes to the side of its own tag: "HH<R>HH" leaves the first two on the left.
            float room = ref - pens.get(l);
            for (Step s : lines.get(l)) s.x += room * s.align / 2;
        }
        out.width = Math.max(widest, alignWidth);
        for (Step s : out.steps) if (s.kind == GLYPH) out.glyphs++;
        paint.setTypeface(base);
        return out;
    }

    private static void style(Step s, int edgeColor, int edgeSize, int shadowColor, int rubyColor) {
        s.edgeColor = edgeColor; s.edgeSize = edgeSize; s.shadowColor = shadowColor; s.rubyColor = rubyColor;
    }

    /** Advance added by an edged glyph: the outline on both sides (1 px each by default, measured on Yukino). */
    private static float advance(int edgeSize, float unit) {
        return (edgeSize > 0 ? 2 * edgeSize : EDGE_ADVANCE) * unit;
    }

    private static float measure(Paint paint, String text, float size, float unit) {
        paint.setTextSize(size / unit);
        float width = Math.round(WolfUi.advance(paint, text)) * unit;
        if (unit != 1) paint.setTextSize(size);
        return width;
    }

    private static void addGlyph(Layout out, List<Step> glyphs, String text, Paint paint, float size, int color, boolean edge, Typeface face, float unit) {
        Step s = new Step(GLYPH);
        s.sourceCodePoint = text.codePointAt(0);
        text = WolfUi.plainGlyphs(text);
        s.text = text; s.size = size; s.color = color; s.edge = edge; s.face = face;
        s.width = measure(paint, text, size, unit);
        int index = measuredSize(size);
        if (out.doubledSegoe && face == null && index >= 0 && " ".equals(text))
            s.width = SEGOE_SPACE[index] * .5f;
        glyphs.add(s); out.steps.add(s);
    }

    /** C atol, as the player reads a bracket: blanks, a sign and digits up to anything else ("20-0" is 20, "x12" 0). */
    static int parse(String s) {
        int i = 0, n = s.length();
        while (i < n && (s.charAt(i) == ' ' || s.charAt(i) >= 9 && s.charAt(i) <= 13)) i++;
        boolean minus = i < n && s.charAt(i) == '-';
        if (minus || i < n && s.charAt(i) == '+') i++;
        long v = 0;
        for (; i < n && s.charAt(i) >= '0' && s.charAt(i) <= '9'; i++) v = Math.min(v * 10 + s.charAt(i) - '0', 1L << 31);
        return (int) (minus ? -v : Math.min(v, Integer.MAX_VALUE));
    }

    // Physical client pixels at even sizes 10..24. H measured at 100/255 coverage,
    // spaces from the difference between HH and H + ten spaces + H.
    private static final byte[] SEGOE_SPACE = {5,6,7,9,10,11,12,13};
    private static final byte[] SEGOE_BASE = {18,23,26,29,34,37,40,45};
    private static final byte[] VL_BASE = {9,10,12,14,15,17,19,21};
    private static int measuredSize(float size) {
        return size >= 10 && size <= 24 && size % 2 == 0 ? ((int)size - 10) / 2 : -1;
    }

    // Exclusive bottom of capital H from the line origin, sizes 8..48 in the PC
    // MS Gothic message raster. Keep images, subfonts and text pictures independent.
    private static final byte[] GOTHIC_BASELINES = {
         6, 7, 8, 9,10,11,12,13,14,14,15,16,17,18,19,20,
        20,21,22,23,24,25,26,26,27,28,29,30,31,31,32,33,
        34,35,36,37,37,38,39,40,41
    };

    static float baselineInset(float size, boolean gothic) {
        int index = (int) size - 8;
        if (gothic && index >= 0 && index < GOTHIC_BASELINES.length && size == (int) size)
            return size - GOTHIC_BASELINES[index];
        return size * 0.12f;
    }

    /** Draws the first `count` glyphs at (ox, oy). Edges (\E) are a dark 1 px outline; the default has none (manual). */
    static void draw(Canvas c, Layout layout, int count, float ox, float oy, Paint paint, Env env, int alpha) {
        Typeface base = paint.getTypeface();
        try { drawSteps(c, layout, count, ox, oy, paint, env, alpha, base); } finally { paint.setTypeface(base); }
    }

    private static void drawSteps(Canvas c, Layout layout, int count, float ox, float oy, Paint paint, Env env, int alpha, Typeface base) {
        int drawn = 0, sys21 = env.shadow(), sys23 = env.rubySize();
        for (Step s : layout.steps) {
            if (s.kind != GLYPH) continue;
            if (drawn++ >= count) break;
            if (s.image != null) {
                Paint p = new Paint(); p.setAlpha(alpha); p.setColorFilter(paint.getColorFilter());
                float top = oy + s.baseline + s.imageTop;
                if (s.imageHeight == s.image.getHeight()) c.drawBitmap(s.image, ox + s.x, top, p);
                else if (s.imageHeight > 0) c.drawBitmap(s.image, null, new RectF(ox + s.x, top, ox + s.x + s.imageWidth, top + s.imageHeight), p);
                continue;
            }
            if (s.text == null) continue;
            paint.setTypeface(s.face != null ? s.face : base);
            paint.setTextSize(s.size);
            int size23 = s.rubySize >= 0 ? s.rubySize : sys23;
            if (s.ruby != null && size23 > 0 && !s.ruby.isEmpty()) {
                paint.setTextSize(size23);
                // Over its letters: one by one in equal parts of the base, or all together in the middle when they do not fit.
                float rw = WolfUi.advance(paint, s.ruby), base23 = oy + s.baseline - s.size - baselineInset(size23, layout.msGothicMessage && s.face == null);
                int rgb = env.color(s.rubyColor >= 0 ? s.rubyColor : 13), letters = s.ruby.codePointCount(0, s.ruby.length());
                if (rw >= s.width) fill(c, s.ruby, ox + s.x + (s.width - rw) / 2, base23, paint, rgb, alpha, s, env, layout.unit);
                else for (int i = 0, k = 0; i < s.ruby.length(); k++) {
                    String letter = new String(Character.toChars(s.ruby.codePointAt(i))); i += letter.length();
                    fill(c, letter, ox + s.x + (s.width * (2 * k + 1) / letters - WolfUi.advance(paint, letter)) / 2, base23, paint, rgb, alpha, s, env, layout.unit);
                }
                paint.setTextSize(s.size);
            }
            float inset = baselineInset(s.size, layout.msGothicMessage && s.face == null);
            int index = measuredSize(s.size);
            if (index >= 0 && s.face == null) {
                if (layout.doubledSegoe) inset = s.size - SEGOE_BASE[index] * .5f;
                if (layout.vlGothic) inset = s.size - VL_BASE[index];
            }
            if (layout.glyphBase > 0 && !(layout.msGothicMessage && s.face == null)) inset = s.size * (1 - layout.glyphBase);
            // An outlined letter carries its border, which moves it down and right.
            float border = s.edge ? Math.max(1, s.edgeSize) * layout.unit : 0;
            float gx = ox + s.x + border, y = oy + s.baseline - inset + border;
            int shift = s.shadow < 0 ? sys21 : s.shadow == 0 ? 0 : Math.max(1, sys21);
            if (shift != 0) fill(c, s.text, gx + shift * layout.unit, y + shift * layout.unit, paint, s.shadowColor >= 0 ? env.color(s.shadowColor) : Color.BLACK, alpha, null, env, layout.unit);
            fill(c, s.text, gx, y, paint, env.color(s.color), alpha, s, env, layout.unit);
        }
    }

    private static void fill(Canvas c, String text, float x, float y, Paint paint, int rgb, int alpha, Step style, Env env, float unit) {
        if (style != null && style.edge) {
            // \\wE[n]: n window pixels of outline on each side (a stroke of 2n), 1 with \\E.
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(2 * Math.max(1, style.edgeSize) * unit);
            int e = style.edgeColor >= 0 ? env.color(style.edgeColor) : Color.BLACK;
            paint.setColor(Color.argb(alpha, Color.red(e), Color.green(e), Color.blue(e)));
            WolfUi.drawText(c, text, x, y, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        paint.setColor(Color.argb(alpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb)));
        WolfUi.drawText(c, text, x, y, paint);
    }
}
