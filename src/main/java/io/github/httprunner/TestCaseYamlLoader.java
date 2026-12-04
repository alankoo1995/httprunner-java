package io.github.httprunner;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Loads supported test case definitions without executing their steps. */
@FunctionalInterface
public interface TestCaseYamlLoader {
    /** @throws IllegalArgumentException if the definition is invalid or unsupported */
    TestCase fromYaml(String yaml);

    /** Loads a UTF-8 YAML file. The default implementation reads it as text. */
    default TestCase fromYaml(Path path) {
        try {
            return fromYaml(new String(Files.readAllBytes(path), StandardCharsets.UTF_8));
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot read test case " + path, error);
        }
    }
}
