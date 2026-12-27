package a.b;

import java.util.ArrayList;
import java.util.List;

/** Plain CSV reading / writing for the password backup (Chrome style: name,url,username,password,note). Pure Java. */
final class PassCsv {
    private PassCsv() { }

    static String field(String s) {
        if (s == null) s = "";
        boolean q = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ',' || c == '"' || c == '\n' || c == '\r') { q = true; break; }
        }
        return q ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    static String write(List<String[]> rows) {
        StringBuilder b = new StringBuilder();
        for (String[] r : rows) {
            for (int i = 0; i < r.length; i++) {
                if (i > 0) b.append(',');
                b.append(field(r[i]));
            }
            b.append("\r\n");
        }
        return b.toString();
    }

    /** Reads CSV (comma, or semicolon / tab when the first line has no comma). Quotes and doubled quotes are understood. */
    static List<String[]> read(String s) {
        List<String[]> rows = new ArrayList<>();
        if (s == null || s.isEmpty()) return rows;
        int nl = s.indexOf('\n');
        String first = nl < 0 ? s : s.substring(0, nl);
        char d = first.indexOf(',') >= 0 ? ',' : first.indexOf(';') >= 0 ? ';' : first.indexOf('\t') >= 0 ? '\t' : ',';
        ArrayList<String> row = new ArrayList<>();
        StringBuilder f = new StringBuilder();
        boolean q = false;
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (q) {
                if (c == '"') {
                    if (i + 1 < n && s.charAt(i + 1) == '"') { f.append('"'); i++; }
                    else q = false;
                } else f.append(c);
            } else if (c == '"' && f.length() == 0) {
                q = true;
            } else if (c == d) {
                row.add(f.toString());
                f.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < n && s.charAt(i + 1) == '\n') i++;
                row.add(f.toString());
                f.setLength(0);
                if (!(row.size() == 1 && row.get(0).isEmpty())) rows.add(row.toArray(new String[0]));
                row = new ArrayList<>();
            } else f.append(c);
        }
        if (f.length() > 0 || !row.isEmpty()) {
            row.add(f.toString());
            rows.add(row.toArray(new String[0]));
        }
        return rows;
    }
}
