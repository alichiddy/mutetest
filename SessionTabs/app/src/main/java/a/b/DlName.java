package a.b;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the file name a download is saved under, from the "Download file names" settings.
 * Pure Java (no Android classes). The extension is never touched: the pattern only shapes the name before the dot.
 */
final class DlName {
    private DlName() { }

    static final String[] SPACE_LABELS = {"keep spaces", "spaces become _", "spaces become -", "remove spaces"};
    static final String[] CASE_LABELS = {"keep as it is", "all lowercase", "ALL UPPERCASE"};
    static final int[] MAX_VALUES = {0, 40, 60, 80, 100, 150};

    /** The settings. An empty pattern means "keep the original name". */
    static final class Opts {
        String tpl = "";
        int space = 0;        // 0 keep, 1 _, 2 -, 3 remove
        int letters = 0;      // 0 keep, 1 lowercase, 2 UPPERCASE
        int max = 0;          // longest name before the dot, 0 = no limit
        boolean clean = false;   // replace odd characters (emoji, symbols) with _

        boolean active() { return !tpl.isEmpty() || space != 0 || letters != 0 || max != 0 || clean; }
        boolean usesCounter() { return NTOK.matcher(tpl).find() || RTOK.matcher(tpl).find(); }
    }

    /** What the pattern can use besides the file's own name. */
    static final class Ctx {
        long now = System.currentTimeMillis();
        String session = "", site = "", host = "", title = "", info = "", url = "";
        long count = 1;
    }

    private static final Pattern TOKEN = Pattern.compile("\\{([A-Za-z0-9]+)\\}");
    private static final Pattern NTOK = Pattern.compile("\\{n([1-9]?)\\}");
    private static final Pattern RTOK = Pattern.compile("\\{rev([1-9])\\}");
    private static final String RAND = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final int MAX_BYTES = 240;   // Android file systems allow 255 bytes per name

    /** Text for the "Placeholders" help screen. */
    static final String HELP =
            "Write the name you want, using these placeholders. The file extension (.pdf, .jpg ...) is always kept.\n\n"
            + "FILE\n"
            + "{original}  the original name (also {name})\n"
            + "{ext}  extension, {EXT} in capitals\n"
            + "{type}  image, video, audio, doc, archive, apk, code or other\n\n"
            + "DATE AND TIME (always year first)\n"
            + "{date}  2026-11-30\n"
            + "{time}  14-05-09\n"
            + "{datetime}  2026-11-30_14-05-09\n"
            + "{compact}  20261130-140509\n"
            + "{yyyy} {yy} {MM} {dd} {HH} {mm} {ss} {SSS}  single parts\n"
            + "{ts}  seconds since 1970, {ms} in milliseconds\n\n"
            + "NEWEST FIRST WHEN SORTED A TO Z\n"
            + "{rev}  a number that gets SMALLER every second, so newer files sort first\n"
            + "{revms}  the same, in milliseconds\n"
            + "{rev2} {rev3} {rev4} ... {rev9}  a SHORT number (2 to 9 digits) that counts DOWN with every download: 9999, 9998, 9997 ... so newer files sort first. After 0 it starts again at the top, so delete old files now and then.\n"
            + "(A plain date sorts the OLDEST first in A to Z. Use {rev} to get the newest first.)\n\n"
            + "WHERE IT CAME FROM\n"
            + "{session}  name of the session tab\n"
            + "{site}  website name without www (claude.ai)\n"
            + "{host}  website name exactly as the page has it (www.claude.ai)\n"
            + "{url}  the full link of the page without https:// (claude.ai/chat/abc), up to 100 letters\n"
            + "{title}  title of the page (first 40 letters)\n"
            + "{sinfo}  your info note of the session (first 40 letters)\n\n"
            + "OTHER\n"
            + "{n}  download counter (1, 2, 3 ...), {n4} = 0001, {n5} = 00001 ...\n"
            + "{rand}  4 random letters/digits\n\n"
            + "Any other text is kept as you typed it. A leading _ puts files before letters and digits in most file lists.";

    /** The new name for [name] (which already has its extension), or [name] itself if nothing is switched on. */
    static String build(String name, Opts o, Ctx c) {
        if (name == null) name = "";
        if (o == null || !o.active()) return name;
        if (c == null) c = new Ctx();
        String ext = "", base = name;
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1 && name.length() - dot <= 11) {
            ext = name.substring(dot + 1);
            base = name.substring(0, dot);
        }
        String tpl = o.tpl.isEmpty() ? "{original}" : o.tpl;
        String rand = randomPart();
        String out = render(tpl, base, ext, c, o, rand);
        for (int i = 0; i < 2 && o.max > 0 && out.length() > o.max; i++) {   // too long: shorten the original name first, so the date etc. stay
            int cut = Math.max(1, base.length() - (out.length() - o.max));
            if (cut >= base.length()) break;
            base = cutAt(base, cut);
            out = render(tpl, base, ext, c, o, rand);
        }
        if (o.max > 0 && out.length() > o.max) out = cutAt(out, o.max);
        while ((out + "." + ext).getBytes(StandardCharsets.UTF_8).length > MAX_BYTES && out.length() > 1) out = cutAt(out, out.length() - 1);
        out = out.replaceAll("[\\s.]+$", "");
        if (out.startsWith(".")) out = "_" + out;
        if (out.isEmpty()) out = "download";
        if (ext.isEmpty() && out.matches("[0-9a-fA-F-]{12,}|[0-9]+")) out = out + "_file";   // would be mistaken for a blob id
        return ext.isEmpty() ? out : out + "." + ext;
    }

    private static String render(String tpl, String orig, String ext, Ctx c, Opts o, String rand) {
        Matcher m = TOKEN.matcher(tpl);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String v = value(m.group(1), orig, ext, c, rand);
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? m.group() : v));
        }
        m.appendTail(sb);
        String s = sb.toString().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (o.space != 0) s = s.replaceAll("\\s+", o.space == 1 ? "_" : o.space == 2 ? "-" : "");
        if (o.clean) {
            s = s.replaceAll("[^\\p{L}\\p{N}\\p{M} ._()\\[\\]+&,-]", "_").replaceAll("_{2,}", "_").replaceAll(" _ ", " ").replaceAll("\\s{2,}", " ");
            s = s.replaceAll("[ ._-]+$", "");
        }
        if (o.letters == 1) s = s.toLowerCase(Locale.ROOT);
        else if (o.letters == 2) s = s.toUpperCase(Locale.ROOT);
        return s.trim();
    }

    /** Value of one placeholder, or null when it is not one we know (it then stays as typed, so a typo is easy to see). */
    private static String value(String t, String orig, String ext, Ctx c, String rand) {
        switch (t) {
            case "original": case "name": return orig;
            case "ext": return ext.toLowerCase(Locale.ROOT);
            case "EXT": return ext.toUpperCase(Locale.ROOT);
            case "type": return typeOf(ext);
            case "date": return fmt("yyyy-MM-dd", c.now);
            case "time": return fmt("HH-mm-ss", c.now);
            case "datetime": return fmt("yyyy-MM-dd_HH-mm-ss", c.now);
            case "compact": return fmt("yyyyMMdd-HHmmss", c.now);
            case "yyyy": case "yy": case "MM": case "dd": case "HH": case "mm": case "ss": case "SSS": return fmt(t, c.now);
            case "ts": return String.valueOf(c.now / 1000);
            case "ms": return String.valueOf(c.now);
            case "rev": return String.format(Locale.US, "%010d", Math.max(0L, 9999999999L - c.now / 1000));
            case "revms": return String.format(Locale.US, "%013d", Math.max(0L, 9999999999999L - c.now));
            case "session": return c.session == null ? "" : c.session;
            case "site": return c.site == null ? "" : c.site;
            case "host": return c.host == null ? "" : c.host;
            case "title": return title(c.title);
            case "sinfo": return title(c.info);
            case "url": return urlPart(c.url);
            case "rand": return rand;
            default:
                Matcher r = RTOK.matcher("{" + t + "}");
                if (r.matches()) {   // short countdown: 9999, 9998 ... (newer = smaller)
                    int w = Integer.parseInt(r.group(1));
                    long mod = 1;
                    for (int i = 0; i < w; i++) mod *= 10;
                    return String.format(Locale.US, "%0" + w + "d", mod - 1 - (Math.max(1L, c.count) - 1) % mod);
                }
                Matcher n = NTOK.matcher("{" + t + "}");
                if (n.matches()) {
                    int w = n.group(1).isEmpty() ? 1 : Integer.parseInt(n.group(1));
                    return String.format(Locale.US, "%0" + w + "d", c.count);
                }
                return null;
        }
    }

    private static String fmt(String pattern, long t) {
        return new SimpleDateFormat(pattern, Locale.US).format(new Date(t));   // Locale.US: Latin digits on every phone language
    }

    private static String title(String s) {
        if (s == null) return "";
        s = s.trim();
        return s.length() > 40 ? cutAt(s, 40).trim() : s;
    }

    private static String urlPart(String u) {
        if (u == null) return "";
        u = u.trim().replaceFirst("^[A-Za-z][A-Za-z0-9+.-]*://", "").replaceFirst("^www\\.", "").replaceFirst("/+$", "");
        return u.length() > 100 ? cutAt(u, 100) : u;
    }

    private static String randomPart() {
        Random r = new Random();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 4; i++) b.append(RAND.charAt(r.nextInt(RAND.length())));
        return b.toString();
    }

    /** Cuts to n chars without splitting an emoji / surrogate pair. */
    private static String cutAt(String s, int n) {
        if (n >= s.length()) return s;
        if (n > 0 && Character.isHighSurrogate(s.charAt(n - 1))) n--;
        return s.substring(0, Math.max(0, n));
    }

    private static final String[] IMG = {"jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic", "heif", "avif"};
    private static final String[] VID = {"mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v"};
    private static final String[] AUD = {"mp3", "m4a", "wav", "ogg", "flac", "aac", "opus"};
    private static final String[] DOC = {"pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "rtf", "odt", "epub"};
    private static final String[] ARC = {"zip", "rar", "7z", "tar", "gz", "bz2", "xz"};
    private static final String[] APK = {"apk", "xapk", "apks"};
    private static final String[] COD = {"json", "xml", "html", "htm", "js", "css", "py", "java", "kt", "sh"};

    static String typeOf(String ext) {
        String e = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
        if (in(IMG, e)) return "image";
        if (in(VID, e)) return "video";
        if (in(AUD, e)) return "audio";
        if (in(DOC, e)) return "doc";
        if (in(ARC, e)) return "archive";
        if (in(APK, e)) return "apk";
        if (in(COD, e)) return "code";
        return "other";
    }

    private static boolean in(String[] a, String e) {
        for (String x : a) if (x.equals(e)) return true;
        return false;
    }
}
