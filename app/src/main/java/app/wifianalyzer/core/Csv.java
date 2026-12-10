package app.wifianalyzer.core;

import java.util.ArrayList;
import java.util.List;

/** RFC 4180 CSV: quotes fields that need it, and splits quoted lines back. */
public final class Csv {
    private Csv() { }

    /**
     * Export-only protection for explicitly textual spreadsheet columns. A visible prefix prevents
     * formula-looking text from becoming a formula without relying on a client's quote/tab escape
     * rules. It deliberately changes that exported cell's text; stored data and raw CSV stay intact.
     * Do not use this on numeric columns, including numbers already formatted as strings.
     */
    public static String spreadsheetText(String value) {
        if (value == null || value.isEmpty()) return value;
        int start = 0;
        while (start < value.length()) {
            int c = value.codePointAt(start);
            // Some clients trim whitespace or treat a leading apostrophe as a text escape. Look
            // past those characters too, so saving and reopening cannot expose a formula leader.
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c) && !Character.isISOControl(c)
                    && Character.getType(c) != Character.FORMAT && c != '\'') break;
            start += Character.charCount(c);
        }
        if (start == value.length()) return value;
        int c = value.codePointAt(start);
        return c == '=' || c == '+' || c == '-' || c == '@'
                || c == '\uff1d' || c == '\uff0b' || c == '\uff0d' || c == '\uff20'
                ? "text: " + value : value;
    }

    public static String field(Object o) {
        String s = o == null ? "" : String.valueOf(o);
        if (s.indexOf(',') < 0 && s.indexOf('"') < 0 && s.indexOf('\n') < 0 && s.indexOf('\r') < 0) return s;
        return '"' + s.replace("\"", "\"\"") + '"';
    }

    public static String line(Object... fields) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < fields.length; i++) b.append(i == 0 ? "" : ",").append(field(fields[i]));
        return b.append("\r\n").toString();
    }

    /** Splits one line (no embedded newlines). */
    public static List<String> split(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
                else if (c == '"') quoted = false;
                else cur.append(c);
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                out.add(cur.toString());
                cur.setLength(0);
            } else if (c != '\r') {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }
}
