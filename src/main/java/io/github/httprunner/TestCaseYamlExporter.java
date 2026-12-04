package io.github.httprunner;

/** Exports test case definitions as YAML snapshots for review. */
@FunctionalInterface
public interface TestCaseYamlExporter {
    /**
     * Returns a single YAML snapshot with inline child definitions without running the case.
     * For a snapshot with separate files for child definitions, use {@link TestCaseYaml#toYamlFiles(ITestCase)}.
     * The snapshot includes declared values as supplied, including any secrets.
     * Java functions, JDBC data sources and parameter sets are represented by metadata.
     *
     * @throws IllegalArgumentException if a declared value cannot be written as YAML
     */
    String toYaml(ITestCase source);
}
