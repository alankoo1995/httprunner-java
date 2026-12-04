package io.github.httprunner;

/** Defines the contract for a future loader of executable YAML test case definitions. */
@FunctionalInterface
public interface TestCaseYamlLoader {
    /**
     * Loads a runnable test case from a supported YAML definition.
     * TODO: implement in the future
     *
     * @throws IllegalArgumentException if the definition is invalid or uses unsupported features
     */
    TestCase fromYaml(String yaml);
}
