package vn.unicom.thi360.reporting.export;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** RFC 4180 records. Only typed longs can bypass spreadsheet text protection. */
final class CsvCells {
    static final class Limit extends RuntimeException {}
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final int limit;
    private int records;

    CsvCells(int limit) { this.limit = limit; }

    void row(Object... cells) {
        if (records > limit) throw new Limit(); // first record is the header
        var line = new StringBuilder();
        for (int i=0; i<cells.length; i++) {
            if (i>0) line.append(',');
            if (cells[i] instanceof Long n) line.append(n);
            else if (cells[i] instanceof String s) text(line, s);
            else if (cells[i]!=null) throw new IllegalArgumentException("Unsupported CSV column");
        }
        byte[] bytes = line.append("\r\n").toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES - out.size()) throw new Limit();
        out.writeBytes(bytes);
        records++;
    }

    private static void text(StringBuilder out, String s) {
        int pos=0;
        while (pos<s.length() && (Character.isWhitespace(s.charAt(pos)) || Character.isSpaceChar(s.charAt(pos))
                || s.charAt(pos)=='\ufeff')) pos++;
        if (pos<s.length() && "=+-@".indexOf(s.charAt(pos))>=0) s="'"+s;
        if (s.indexOf(',')>=0 || s.indexOf('"')>=0 || s.indexOf('\r')>=0 || s.indexOf('\n')>=0)
            out.append('"').append(s.replace("\"", "\"\"")).append('"');
        else out.append(s);
    }

    int rows() { return records-1; }
    byte[] bytes() { return out.toByteArray(); }
}
