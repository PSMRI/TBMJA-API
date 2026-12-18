package com.iemr.tbmja.web;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * List export for DB-10: CSV (UTF-8 with BOM, so Excel shows Hindi names right) and .xlsx. The
 * .xlsx is written as plain Office Open XML in a zip (one sheet, text cells), so no extra library
 * is needed. Callers pass rows that are already masked; nothing here unmasks or adds fields.
 */
public final class Export {

    /** One column: header text and the row key it reads. */
    public record Column(String header, String key) { }

    private Export() {
    }

    /** "csv", "xlsx" or null for a normal JSON response. Anything else is a 400. */
    public static String format(String raw) {
        if (raw == null || raw.isBlank() || raw.equalsIgnoreCase("json")) return null;
        String f = raw.trim().toLowerCase(Locale.ROOT);
        if (f.equals("csv") || f.equals("xlsx") || f.equals("excel")) return f.equals("excel") ? "xlsx" : f;
        throw new PageSupport.ApiError(400, "bad-format");
    }

    /** Most rows one export holds: a longer list is cut to its first MAX_ROWS rows (X-Truncated: true). */
    public static final int MAX_ROWS = 50_000;

    /**
     * Rows in the whole list, before the cut. Exact when {@link #TOTAL_EXACT} is "true"; when it is "false"
     * (a cut list whose size comes from a count read apart from the rows, which may be cached or older) it is
     * an estimate, never below the rows sent plus one.
     */
    public static final String TOTAL_ROWS = "X-Total-Rows";
    /** "true" when {@link #TOTAL_ROWS} is the exact size of the whole list, "false" when it is an estimate. */
    public static final String TOTAL_EXACT = "X-Total-Rows-Exact";
    /** Rows in the file. */
    public static final String EXPORTED_ROWS = "X-Exported-Rows";
    /** "true" when the file holds only the first {@link #MAX_ROWS} rows of the list. */
    public static final String TRUNCATED = "X-Truncated";

    /** A whole list as a file: {@code rows} is every row there is. */
    public static ResponseEntity<Object> file(String format, String baseName, List<Column> cols, List<Map<String, Object>> rows) {
        return file(format, baseName, cols, rows, rows.size());
    }

    /**
     * {@code rows} as a file, with {@code totalRows} the size of the whole list they come from: X-Total-Rows,
     * X-Exported-Rows and X-Truncated (totalRows above the rows sent) say whether the file is the whole list.
     * The headers are exposed to the browser, so a dashboard on another origin can read them too.
     */
    public static ResponseEntity<Object> file(String format, String baseName, List<Column> cols, List<Map<String, Object>> rows,
                                              long totalRows) {
        return file(format, baseName, cols, rows, totalRows, true);
    }

    /**
     * As {@link #file(String, String, List, List, long)}, with {@code totalExact} false when {@code totalRows} is
     * an estimate (X-Total-Rows-Exact: false), e.g. a cut list sized by a cached count.
     */
    public static ResponseEntity<Object> file(String format, String baseName, List<Column> cols, List<Map<String, Object>> rows,
                                              long totalRows, boolean totalExact) {
        byte[] body = "csv".equals(format) ? csv(cols, rows) : xlsx(cols, rows);
        String name = baseName + ("csv".equals(format) ? ".csv" : ".xlsx");
        MediaType type = "csv".equals(format)
                ? new MediaType("text", "csv", StandardCharsets.UTF_8)
                : MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        long total = Math.max(totalRows, rows.size());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .header(TOTAL_ROWS, String.valueOf(total))
                .header(EXPORTED_ROWS, String.valueOf(rows.size()))
                .header(TOTAL_EXACT, String.valueOf(totalExact))
                .header(TRUNCATED, String.valueOf(total > rows.size()))
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                        String.join(", ", HttpHeaders.CONTENT_DISPOSITION, TOTAL_ROWS, TOTAL_EXACT, EXPORTED_ROWS, TRUNCATED))
                .contentType(type)
                .body(body);
    }

    /** The first {@link #MAX_ROWS} of {@code rows} (all of them when there are fewer). */
    public static <T> List<T> firstRows(List<T> rows) {
        return rows.size() <= MAX_ROWS ? rows : rows.subList(0, MAX_ROWS);
    }

    static byte[] csv(List<Column> cols, List<Map<String, Object>> rows) {
        StringBuilder sb = new StringBuilder("﻿");
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(csvCell(cols.get(i).header()));
        }
        sb.append("\r\n");
        for (Map<String, Object> r : rows) {
            for (int i = 0; i < cols.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(csvCell(text(r.get(cols.get(i).key()))));
            }
            sb.append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String csvCell(String v) {
        String s = v == null ? "" : v;
        // A leading = + - @ would run as a formula in Excel: prefix with an apostrophe.
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !s.matches("-?\\d+(\\.\\d+)?")) s = "'" + s;
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            s = "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    static byte[] xlsx(List<Column> cols, List<Map<String, Object>> rows) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                    <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                    <Default Extension="xml" ContentType="application/xml"/>
                    <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                    <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    </Types>""");
            put(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>""");
            put(zip, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <sheets><sheet name="Data" sheetId="1" r:id="rId1"/></sheets>
                    </workbook>""");
            put(zip, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                    </Relationships>""");
            StringBuilder sheet = new StringBuilder(
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                            + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
            int r = 1;
            sheet.append("<row r=\"1\">");
            for (Column c : cols) sheet.append(cell(c.header()));
            sheet.append("</row>");
            for (Map<String, Object> row : rows) {
                r++;
                sheet.append("<row r=\"").append(r).append("\">");
                for (Column c : cols) sheet.append(cell(row.get(c.key())));
                sheet.append("</row>");
            }
            sheet.append("</sheetData></worksheet>");
            put(zip, "xl/worksheets/sheet1.xml", sheet.toString());
        } catch (IOException e) {
            throw new IllegalStateException("xlsx export", e);
        }
        return out.toByteArray();
    }

    /** Numbers as numbers, everything else as inline text. */
    private static String cell(Object v) {
        if (v instanceof Number n) return "<c><v>" + n + "</v></c>";
        String s = text(v);
        if (s.isEmpty()) return "<c/>";
        return "<c t=\"inlineStr\"><is><t xml:space=\"preserve\">" + xml(s) + "</t></is></c>";
    }

    private static String xml(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                default -> {
                    if (ch >= 0x20 || ch == '\t' || ch == '\n' || ch == '\r') b.append(ch);
                }
            }
        }
        return b.toString();
    }

    private static String text(Object v) {
        if (v == null) return "";
        if (v instanceof Boolean b) return b ? "Yes" : "No";
        return String.valueOf(v);
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
