package io.github.httprunner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.core.util.Separators;
import com.fasterxml.jackson.databind.ObjectWriter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/** Exports test case definitions as JSON snapshots for review. */
public final class TestCaseJson {
    private static final ObjectWriter JSON = jsonWriter();

    private TestCaseJson() {
    }

    private static ObjectWriter jsonWriter() {
        DefaultIndenter indenter = new DefaultIndenter("    ", "\n");
        DefaultPrettyPrinter printer = new DefaultPrettyPrinter()
                .withObjectIndenter(indenter)
                .withArrayIndenter(indenter)
                .withSeparators(Separators.createDefaultInstance()
                        .withObjectFieldValueSpacing(Separators.Spacing.AFTER));
        return Variables.JSON.writer(printer);
    }

    /**
     * Returns one JSON snapshot with inline child definitions without running the case.
     * The snapshot includes declared values as supplied, including any secrets.
     *
     * @throws IllegalArgumentException if a declared value cannot be written as JSON
     */
    public static String toJson(ITestCase source) {
        TestCase testCase = Objects.requireNonNull(source, "source").getTestCase();
        try {
            return JSON.writeValueAsString(TestCaseDefinition.inline(testCase));
        } catch (JsonProcessingException error) {
            throw new IllegalArgumentException("Cannot write test case JSON", error);
        }
    }

    /** Writes the JSON snapshot to a single UTF-8 file. */
    public static void dumpToJson(ITestCase source, Path destination) throws IOException {
        Files.write(destination, toJson(source).getBytes(StandardCharsets.UTF_8));
    }
}
