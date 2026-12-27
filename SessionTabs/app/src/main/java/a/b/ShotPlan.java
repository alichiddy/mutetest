package a.b;

import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java (no Android classes) helpers for "Capture page as image / HTML":
 * how a long page is cut into output images, which web fonts are worth embedding, and the
 * @@A12@@ / @@C12@@ placeholders that shot.js leaves in the HTML for pictures and fonts.
 */
final class ShotPlan {
    static final int PART_MAX_PX = 16000000;     // one output image never holds more pixels than this (64 MB in memory)
    static final int PART_MAX_H = 16000;         // WebP cannot be taller than 16383
    static final int SINGLE_MAX_PX = 40000000;   // "shrink into one image" limit

    final double s;          // output scale against the phone's real pixels
    final int outW;
    final int totalOutH;
    final int partH;
    final int parts;
    final boolean split;

    private ShotPlan(double s, int outW, int totalOutH, int partH, int parts, boolean split) {
        this.s = s; this.outW = outW; this.totalOutH = totalOutH; this.partH = partH; this.parts = parts; this.split = split;
    }

    /**
     * @param regionW   width of the captured area in real pixels
     * @param totalPx   height of the whole page in real pixels
     * @param userScale 1.0, 0.75, 0.5 ...
     * @param split     true = several images when it is long, false = shrink into one image
     */
    static ShotPlan make(int regionW, double totalPx, double userScale, boolean split) {
        double s = userScale <= 0 ? 1.0 : userScale;
        totalPx = Math.max(1, totalPx);
        regionW = Math.max(1, regionW);
        if (!split) {
            double h = totalPx * s, w = regionW * s;
            double fit = Math.min(1.0, Math.min(PART_MAX_H / h, Math.sqrt(SINGLE_MAX_PX / (w * h))));
            s *= fit;
        }
        int outW = Math.max(1, (int) Math.round(regionW * s));
        int totalOutH = Math.max(1, (int) Math.ceil(totalPx * s));
        int partH = split ? Math.max(800, Math.min(PART_MAX_H, PART_MAX_PX / outW)) : totalOutH;
        int parts = (totalOutH + partH - 1) / partH;
        return new ShotPlan(s, outW, totalOutH, partH, parts, split);
    }

    /** Height of the bitmap to allocate for part k (the last one gets a little room in case the page grows). */
    int partHeight(int k) {
        int rest = totalOutH - k * partH;
        if (rest <= 0) return split ? partH : 1;
        if (!split) return totalOutH;
        if (k == parts - 1) return Math.min(partH, rest + rest / 4 + 200);
        return partH;
    }

    int top(double stCss, double ppc) { return (int) Math.round(stCss * ppc * s); }

    int bottom(double stCss, double ppc, int srcH) {
        int b = (int) Math.round((stCss * ppc + srcH) * s);
        int t = top(stCss, ppc);
        return b <= t ? t + 1 : b;
    }

    // ------------------------------------------------------------------ web fonts

    /** Does a CSS unicode-range ("U+0000-00FF, U+0131, U+4??") cover at least one of the characters in {@code chars}? Empty range = all. */
    static boolean inRange(String ranges, String chars) {
        if (ranges == null || ranges.trim().isEmpty()) return true;
        if (chars == null || chars.isEmpty()) return true;
        Matcher m = RANGE.matcher(ranges);
        while (m.find()) {
            long lo, hi;
            String a = m.group(1), b = m.group(2);
            try {
                if (a.indexOf('?') >= 0) {
                    lo = Long.parseLong(a.replace('?', '0'), 16);
                    hi = Long.parseLong(a.replace('?', 'F'), 16);
                } else {
                    lo = Long.parseLong(a, 16);
                    hi = b != null ? Long.parseLong(b, 16) : lo;
                }
            } catch (NumberFormatException e) { continue; }
            for (int i = 0; i < chars.length(); ) {
                int cp = chars.codePointAt(i);
                i += Character.charCount(cp);
                if (cp >= lo && cp <= hi) return true;
            }
        }
        return false;
    }

    private static final Pattern RANGE = Pattern.compile("U\\+([0-9a-fA-F?]+)(?:-([0-9a-fA-F]+))?");
    private static final Pattern FACE = Pattern.compile("@font-face\\s*\\{([^}]*)\\}", Pattern.CASE_INSENSITIVE);
    private static final Pattern URLF = Pattern.compile("url\\(\\s*([\"']?)(.*?)\\1\\s*\\)\\s*(?:format\\(\\s*([\"']?)(.*?)\\3\\s*\\))?", Pattern.CASE_INSENSITIVE);

    /** One @font-face the page can use: {family, absolute url, format, weight, style, stretch, unicode-range}. */
    static List<String[]> faceBlocks(String css, String sheetUrl, Set<String> used, String chars) {
        ArrayList<String[]> out = new ArrayList<>();
        if (css == null) return out;
        css = css.replaceAll("(?s)/\\*.*?\\*/", "");
        Matcher m = FACE.matcher(css);
        while (m.find()) {
            String blk = m.group(1);
            String fam = unquote(desc(blk, "font-family"));
            if (fam.isEmpty() || !used.contains(fam.toLowerCase(java.util.Locale.ROOT).trim())) continue;
            String range = desc(blk, "unicode-range");
            if (!inRange(range, chars)) continue;
            String[] src = pickSrc(desc(blk, "src"), sheetUrl);
            if (src == null) continue;
            out.add(new String[]{fam, src[0], src[1], desc(blk, "font-weight"), desc(blk, "font-style"), desc(blk, "font-stretch"), range});
        }
        return out;
    }

    /** The best single font file out of a src list: woff2, then woff, then ttf/otf. Returns {absoluteUrl, format} or null. */
    static String[] pickSrc(String src, String baseUrl) {
        if (src == null) return null;
        Matcher m = URLF.matcher(src);
        String bestU = null, bestF = "";
        int bestRank = 99;
        while (m.find()) {
            String u = m.group(2);
            String fmt = m.group(4) == null ? "" : m.group(4).toLowerCase(java.util.Locale.ROOT);
            if (u.startsWith("data:")) continue;
            String lu = u.toLowerCase(java.util.Locale.ROOT);
            int rank = fmt.contains("woff2") || lu.matches(".*\\.woff2([?#].*)?") ? 0
                    : fmt.contains("woff") || lu.matches(".*\\.woff([?#].*)?") ? 1
                    : (fmt + lu).contains("truetype") || (fmt + lu).contains("opentype") || lu.matches(".*\\.(ttf|otf)([?#].*)?") ? 2 : 3;
            if (rank < bestRank) { bestRank = rank; bestU = u; bestF = fmt; }
        }
        if (bestU == null) return null;
        try {
            String abs = new URL(new URL(baseUrl), bestU).toString();
            return new String[]{abs, bestF};
        } catch (Exception e) {
            return null;
        }
    }

    private static String desc(String blk, String name) {
        Matcher m = Pattern.compile("(?<![\\w-])" + Pattern.quote(name) + "\\s*:\\s*([^;]+)", Pattern.CASE_INSENSITIVE).matcher(blk);
        return m.find() ? m.group(1).trim() : "";
    }

    private static String unquote(String s) {
        s = s.trim();
        if (s.length() >= 2 && (s.charAt(0) == '"' || s.charAt(0) == '\'') && s.charAt(s.length() - 1) == s.charAt(0)) s = s.substring(1, s.length() - 1);
        return s;
    }

    /** CSS text of one embeddable face; {@code urlToken} is what stands inside url("..."). */
    static String faceCss(String[] f, String urlToken) {
        StringBuilder b = new StringBuilder("@font-face{font-family:\"").append(f[0].replace("\"", "")).append("\";src:url(\"").append(urlToken).append("\")");
        if (!f[2].isEmpty()) b.append(" format(\"").append(f[2].replace("\"", "")).append("\")");
        if (!f[3].isEmpty()) b.append(";font-weight:").append(f[3]);
        if (!f[4].isEmpty()) b.append(";font-style:").append(f[4]);
        if (!f[5].isEmpty()) b.append(";font-stretch:").append(f[5]);
        if (!f[6].isEmpty()) b.append(";unicode-range:").append(f[6]);
        return b.append("}").toString();
    }

    // ------------------------------------------------------------------ placeholders

    private static final Pattern TOK = Pattern.compile("@@([AC])(\\d+)@@");

    interface Rep { String get(char kind, int id); }

    static String replaceTokens(String s, Rep r) {
        Matcher m = TOK.matcher(s);
        StringBuilder sb = new StringBuilder(s.length() + 1024);
        int last = 0;
        while (m.find()) {
            sb.append(s, last, m.start()).append(r.get(m.group(1).charAt(0), Integer.parseInt(m.group(2))));
            last = m.end();
        }
        return sb.append(s, last, s.length()).toString();
    }

    /** Every resource id that is used by a placeholder in {@code s}. */
    static void tokenIds(String s, Set<Integer> into) {
        Matcher m = TOK.matcher(s);
        while (m.find()) into.add(Integer.parseInt(m.group(2)));
    }

    static String attrEsc(String s) {
        return s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String cssUrlEsc(String s) {
        return s.replace("\\", "%5C").replace("\"", "%22").replace("\n", "").replace("\r", "");
    }
}
