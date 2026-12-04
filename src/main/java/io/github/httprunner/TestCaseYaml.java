package io.github.httprunner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Formats test case definitions as YAML snapshots for review. */
public final class TestCaseYaml {
    private static final ObjectMapper YAML = new YAMLMapper();
    private static final String ROOT_PATH = "testcase.yaml";

    private TestCaseYaml() {
    }

    /** Returns the default implementation of the snapshot export interface. */
    public static TestCaseYamlExporter exporter() {
        return TestCaseYaml::toYaml;
    }

    /** Returns the default loader for executable YAML definitions. */
    public static TestCaseYamlLoader loader() {
        return fileLoader();
    }

    static YamlCaseLoader fileLoader() {
        return new YamlCaseLoader(YAML.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS));
    }

    /** Loads case files and discovers cases recursively in supplied directories. */
    public static List<TestCase> load(Path... paths) {
        return fileLoader().load(paths);
    }

    /** Loads a case from YAML text. Paths resolve from the current directory. */
    public static TestCase fromYaml(String yaml) {
        return loader().fromYaml(yaml);
    }

    /** Loads a case from a YAML file, including its referenced files. */
    public static TestCase fromYaml(Path path) {
        return loader().fromYaml(path);
    }

    /** Loads YAML and supplies the JDBC data source for its SQL steps and referenced cases. */
    public static TestCase fromYaml(Path path, DataSource dataSource) {
        return fileLoader().fromYaml(path, Objects.requireNonNull(dataSource, "dataSource"));
    }

    /** @see TestCaseYamlExporter#toYaml(ITestCase) */
    public static String toYaml(ITestCase source) {
        return encode(TestCaseDefinition.inline(Objects.requireNonNull(source, "source").getTestCase()));
    }

    /** Writes one YAML file with inline child definitions. */
    public static void dumpToYaml(ITestCase source, Path destination) throws IOException {
        Files.write(destination, toYaml(source).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Returns the parent and its referenced test cases keyed by relative file path.
     * Write the entries under a common directory to retain the file references.
     */
    public static Map<String, String> toYamlFiles(ITestCase source) {
        TestCase testCase = Objects.requireNonNull(source, "source").getTestCase();
        return new ReferencedFiles().export(testCase);
    }

    private static String encode(TestCaseDefinition definition) {
        try {
            return YAML.writeValueAsString(definition);
        } catch (JsonProcessingException error) {
            throw new IllegalArgumentException("Cannot write test case YAML", error);
        }
    }

    private static final class ReferencedFiles {
        private final Map<TestCase, String> paths = new IdentityHashMap<>();
        private final Map<String, TestCaseDefinition> documents = new LinkedHashMap<>();

        Map<String, String> export(TestCase root) {
            add(root, ROOT_PATH);
            Map<String, String> files = new LinkedHashMap<>();
            documents.forEach((path, definition) -> files.put(path, encode(definition)));
            return Collections.unmodifiableMap(files);
        }

        private void add(TestCase testCase, String path) {
            paths.put(testCase, path);
            documents.put(path, null);
            documents.put(path, new TestCaseDefinition(testCase, this::reference));
        }

        private String reference(TestCase child) {
            String path = paths.get(child);
            if (path == null) {
                path = "testcases/ref-" + paths.size() + ".yaml";
                add(child, path);
            }
            return path;
        }
    }
}
