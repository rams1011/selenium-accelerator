package com.accelerator.data;

import com.accelerator.bdd.context.ValueResolver;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Reads test data rows from a file. Every format gives the same result: a list of rows, each a map of
 * column name to value, in file order.
 *
 * <table>
 *   <tr><td>{@code .csv}</td><td>first line is the header; quotes, commas and line breaks in quotes work;
 *       blank lines and lines starting with {@code #} are skipped</td></tr>
 *   <tr><td>{@code .xlsx}, {@code .xls}</td><td>first row is the header; cells are read as displayed
 *       (9000, not 9000.0), formulas are evaluated. Pick a sheet with {@code file.xlsx#Sheet name}
 *       (default: the first sheet)</td></tr>
 *   <tr><td>{@code .json}, {@code .yaml}, {@code .yml}</td><td>a list of objects, or an object of named
 *       objects (the name becomes the first column, {@code key})</td></tr>
 * </table>
 *
 * Files are looked up on the classpath first ({@code testdata/users.csv} for src/test/resources/testdata),
 * then as a path relative to the project folder. Text values can hold placeholders, resolved per row:
 * {@code ${random.alpha:6}}, {@code ${today+14}}, {@code ${config:base.url}}, {@code ${env:APP_PASSWORD}}.
 */
public final class DataSource {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    /** Turns row values into typed values: numbers, booleans, enums (any case), dates, records and POJOs. */
    private static final ObjectMapper CONVERT = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    static {
        // An empty cell gives null for numbers, booleans, enums and dates (text stays "").
        CONVERT.coercionConfigDefaults().setCoercion(CoercionInputShape.EmptyString, CoercionAction.AsNull);
    }

    private DataSource() {
    }

    /** All rows of the file ({@code "testdata/logins.xlsx#Invalid"} for one sheet). */
    public static List<Map<String, Object>> rows(String resource) {
        String file = resource;
        String sheet = null;
        int hash = resource.lastIndexOf('#');
        if (hash > 0) {
            file = resource.substring(0, hash);
            sheet = resource.substring(hash + 1);
        }
        String lower = file.toLowerCase();
        List<Map<String, Object>> rows;
        try (InputStream in = open(file)) {
            if (lower.endsWith(".csv")) {
                rows = csv(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } else if (lower.endsWith(".xlsx") || lower.endsWith(".xls")) {
                rows = excel(in, sheet, file);
            } else if (lower.endsWith(".json")) {
                rows = structured(JSON, in, file);
            } else if (lower.endsWith(".yaml") || lower.endsWith(".yml")) {
                rows = structured(YAML, in, file);
            } else {
                throw new IllegalArgumentException("Unsupported test data format: " + file
                        + " (use .csv, .xlsx, .xls, .json, .yaml or .yml)");
            }
        } catch (IOException e) {
            throw new IllegalStateException("Could not read test data " + resource, e);
        }
        rows.forEach(DataSource::resolvePlaceholders);
        return rows;
    }

    /** Rows matching every {@code column=value} condition ("run=yes, env=qa"). A blank filter keeps all rows. */
    public static List<Map<String, Object>> rows(String resource, String where) {
        List<Map<String, Object>> all = rows(resource);
        if (where == null || where.isBlank()) {
            return all;
        }
        Map<String, String> conditions = new LinkedHashMap<>();
        for (String part : where.split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("Filter must be column=value[, column=value]: " + where);
            }
            conditions.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
        }
        return all.stream()
                .filter(row -> conditions.entrySet().stream().allMatch(c ->
                        c.getValue().equalsIgnoreCase(String.valueOf(row.get(c.getKey())))))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /** The row whose first column equals {@code key}, e.g. {@code row("testdata/users.csv", "admin")}. */
    public static Map<String, Object> row(String resource, String key) {
        List<Map<String, Object>> all = rows(resource);
        for (Map<String, Object> row : all) {
            if (!row.isEmpty() && key.equals(String.valueOf(row.values().iterator().next()))) {
                return row;
            }
        }
        List<String> keys = all.stream().filter(r -> !r.isEmpty())
                .map(r -> String.valueOf(r.values().iterator().next())).toList();
        throw new IllegalArgumentException("No row '" + key + "' in " + resource
                + " (rows are found by their first column). Keys: " + keys);
    }

    /** All rows as records or POJOs, filled from the columns by name (extra columns are ignored). */
    public static <T> List<T> rows(String resource, Class<T> type) {
        return rows(resource).stream().map(row -> type.cast(convert(row, type))).toList();
    }

    /** The row whose first column equals {@code key}, as a record or POJO: {@code row(file, "flight", Booking.class)}. */
    public static <T> T row(String resource, String key, Class<T> type) {
        return type.cast(convert(row(resource, key), type));
    }

    /** Converts a cell value or a whole row to the given type. */
    public static Object convert(Object value, Type type) {
        return CONVERT.convertValue(value, CONVERT.getTypeFactory().constructType(type));
    }

    // ---------------------------------------------------------------- formats

    static List<Map<String, Object>> csv(String text) {
        List<List<String>> records = parseCsv(text.startsWith("﻿") ? text.substring(1) : text);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (records.isEmpty()) {
            return rows;
        }
        List<String> header = records.get(0).stream().map(String::trim).toList();
        for (List<String> record : records.subList(1, records.size())) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int c = 0; c < header.size(); c++) {
                row.put(header.get(c), c < record.size() ? record.get(c) : "");
            }
            rows.add(row);
        }
        return rows;
    }

    /** RFC 4180 style: "a, b" is one field, "" inside quotes is a quote. Skips blank and # comment lines. */
    private static List<List<String>> parseCsv(String text) {
        List<List<String>> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean lineStart = true;
        boolean comment = false;
        try (Reader r = new StringReader(text)) {
            int ch;
            while ((ch = r.read()) != -1) {
                char c = (char) ch;
                if (comment) {
                    if (c == '\n') {
                        comment = false;
                        lineStart = true;
                    }
                    continue;
                }
                if (lineStart && c == '#' && !quoted) {
                    comment = true;
                    continue;
                }
                lineStart = false;
                if (quoted) {
                    if (c == '"') {
                        r.mark(1);
                        int next = r.read();
                        if (next == '"') {
                            field.append('"');
                        } else {
                            quoted = false;
                            if (next != -1) {
                                r.reset();
                            }
                        }
                    } else {
                        field.append(c);
                    }
                } else if (c == '"' && field.toString().isBlank()) {
                    field.setLength(0);
                    quoted = true;
                } else if (c == ',') {
                    fields.add(field.toString().trim());
                    field.setLength(0);
                } else if (c == '\n' || c == '\r') {
                    if (c == '\r') {
                        r.mark(1);
                        if (r.read() != '\n') {
                            r.reset();
                        }
                    }
                    endRecord(records, fields, field);
                    fields = new ArrayList<>();
                    lineStart = true;
                } else {
                    field.append(c);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        endRecord(records, fields, field);
        return records;
    }

    private static void endRecord(List<List<String>> records, List<String> fields, StringBuilder field) {
        fields.add(field.toString().trim());
        field.setLength(0);
        boolean blank = fields.stream().allMatch(String::isEmpty);
        if (!blank) {
            records.add(fields);
        }
    }

    private static List<Map<String, Object>> excel(InputStream in, String sheetName, String file) throws IOException {
        try (Workbook workbook = WorkbookFactory.create(in)) {
            Sheet sheet = sheetName == null ? workbook.getSheetAt(0) : workbook.getSheet(sheetName);
            if (sheet == null) {
                List<String> names = new ArrayList<>();
                workbook.sheetIterator().forEachRemaining(s -> names.add(s.getSheetName()));
                throw new IllegalArgumentException("No sheet '" + sheetName + "' in " + file + ". Sheets: " + names);
            }
            DataFormatter format = new DataFormatter();
            FormulaEvaluator formulas = workbook.getCreationHelper().createFormulaEvaluator();
            List<Map<String, Object>> rows = new ArrayList<>();
            Row headerRow = sheet.getRow(sheet.getFirstRowNum());
            if (headerRow == null) {
                return rows;
            }
            List<String> header = new ArrayList<>();
            for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                header.add(format.formatCellValue(headerRow.getCell(c)).trim());
            }
            for (int r = sheet.getFirstRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                Map<String, Object> values = new LinkedHashMap<>();
                boolean blank = true;
                for (int c = 0; c < header.size(); c++) {
                    if (header.get(c).isEmpty()) {
                        continue;
                    }
                    Cell cell = row.getCell(c);
                    String text = cell == null ? "" : format.formatCellValue(cell, formulas).trim();
                    blank &= text.isEmpty();
                    values.put(header.get(c), text);
                }
                if (!blank) {
                    rows.add(values);
                }
            }
            return rows;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> structured(ObjectMapper mapper, InputStream in, String file) throws IOException {
        Object root = mapper.readValue(in, Object.class);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (root instanceof List<?> list) {
            for (Object item : list) {
                rows.add(new LinkedHashMap<>(mapper.convertValue(item, new TypeReference<Map<String, Object>>() {
                })));
            }
        } else if (root instanceof Map<?, ?> named) {
            for (Map.Entry<?, ?> e : named.entrySet()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("key", String.valueOf(e.getKey()));
                row.putAll((Map<String, Object>) e.getValue());
                rows.add(row);
            }
        } else if (root != null) {
            throw new IllegalArgumentException(file + " must hold a list of objects or an object of named objects");
        }
        return rows;
    }

    // ---------------------------------------------------------------- helpers

    /** Resolves placeholders in every text value, including values nested in YAML/JSON maps and lists. */
    @SuppressWarnings("unchecked")
    private static void resolvePlaceholders(Map<String, Object> row) {
        row.replaceAll((column, value) -> resolved(value));
        // Columns named like secrets (password, token, ...) are masked in reports and logs.
        row.forEach((column, value) -> {
            if (value instanceof String s) {
                com.accelerator.secrets.SecretMasker.registerIfSecret(column, s);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static Object resolved(Object value) {
        if (value instanceof String s && s.contains("${")) {
            return ValueResolver.resolve(s);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>((Map<String, Object>) map);
            copy.replaceAll((k, v) -> resolved(v));
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(DataSource::resolved).toList();
        }
        return value;
    }

    private static InputStream open(String file) throws IOException {
        InputStream in = DataSource.class.getClassLoader().getResourceAsStream(file);
        if (in != null) {
            return in;
        }
        Path path = Path.of(file);
        if (Files.exists(path)) {
            return Files.newInputStream(path);
        }
        throw new IllegalArgumentException("Test data not found on the classpath or at " + path.toAbsolutePath() + ": " + file);
    }
}
