package io.github.httprunner;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ParameterCsv {
    private ParameterCsv() {
    }

    static List<ExecutionParameters> read(Path path, String rowNameColumn, String[] columns) {
        List<CSVRecord> records = readRecords(path);
        if (records.isEmpty()) {
            throw new IllegalArgumentException("Parameter CSV has no header");
        }
        CSVRecord header = records.get(0);
        List<CSVRecord> data = records.subList(1, records.size());
        for (CSVRecord record : data) {
            if (record.size() != header.size()) {
                throw new IllegalArgumentException("CSV record " + record.getRecordNumber() + " has "
                        + record.size() + " fields, expected " + header.size());
            }
        }

        Map<String, Integer> positions = new LinkedHashMap<>();
        for (int index = 0; index < header.size(); index++) {
            positions.put(field(header, index), index);
        }

        int rowNameIndex = columnIndex(positions, rowNameColumn);
        Map<String, Integer> selected = new LinkedHashMap<>();
        if (columns.length == 0) {
            selected.putAll(positions);
        } else {
            for (String column : columns) {
                selected.put(column, columnIndex(positions, column));
            }
        }

        List<ExecutionParameters> parameterSets = new ArrayList<>(data.size());
        for (CSVRecord record : data) {
            ExecutionParameters parameterSet = ExecutionParameters.named(field(record, rowNameIndex));
            selected.forEach((name, position) -> parameterSet.with(name, field(record, position)));
            parameterSets.add(parameterSet);
        }
        return parameterSets;
    }

    private static List<CSVRecord> readRecords(Path path) {
        try {
            String content = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
            if (content.endsWith("\r")) {
                content = content.substring(0, content.length() - 1);
            }
            validateQuotes(content);
            // Go keeps bare CR inside fields. Commons CSV also treats it as a record separator.
            String escaped = content.replace("\0", "\0-").replace("\r", "\0r");
            try (CSVParser parser = CSVFormat.DEFAULT.parse(new StringReader(escaped))) {
                return parser.getRecords();
            }
        } catch (UncheckedIOException error) {
            throw new IllegalArgumentException("Invalid parameter CSV: " + error.getCause().getMessage(), error);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot read parameter CSV", error);
        }
    }

    private static String field(CSVRecord record, int index) {
        String value = record.get(index);
        if (value.indexOf('\0') < 0) {
            return value;
        }
        StringBuilder decoded = new StringBuilder(value.length());
        for (int offset = 0; offset < value.length(); offset++) {
            char character = value.charAt(offset);
            if (character == '\0') {
                character = value.charAt(++offset) == 'r' ? '\r' : '\0';
            }
            decoded.append(character);
        }
        return decoded.toString();
    }

    private static void validateQuotes(String content) {
        // Commons CSV accepts bare quotes and whitespace after a closing quote. Go rejects both.
        boolean atFieldStart = true;
        boolean quoted = false;
        for (int index = 0; index < content.length(); index++) {
            char current = content.charAt(index);
            if (quoted) {
                if (current != '"') {
                    continue;
                }
                if (index + 1 < content.length()) {
                    char next = content.charAt(index + 1);
                    if (next == '"') {
                        index++;
                        continue;
                    }
                    if (!isFieldEnd(next)) {
                        throw invalidQuote(index);
                    }
                }
                quoted = false;
            } else {
                if (current == '"') {
                    if (!atFieldStart) {
                        throw invalidQuote(index);
                    }
                    quoted = true;
                }
                atFieldStart = isFieldEnd(current);
            }
        }
        if (quoted) {
            throw invalidQuote(content.length());
        }
    }

    private static boolean isFieldEnd(char character) {
        return character == ',' || character == '\n';
    }

    private static IllegalArgumentException invalidQuote(int offset) {
        return new IllegalArgumentException("Invalid parameter CSV quote at character " + (offset + 1));
    }

    private static int columnIndex(Map<String, Integer> positions, String column) {
        Integer index = positions.get(column);
        if (index == null) {
            throw new IllegalArgumentException("Missing CSV column: " + column);
        }
        return index;
    }
}
