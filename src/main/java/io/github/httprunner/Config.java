package io.github.httprunner;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public final class Config implements IConfig {
    final String name;
    DataSource dataSource;
    String baseUrl = "";
    Map<String, ?> variables = Collections.emptyMap();
    List<String> exports = Collections.emptyList();
    private Supplier<List<ExecutionParameters>> parameters;
    private String parameterSource;

    private Config(String name) {
        this.name = Objects.requireNonNull(name);
    }

    public static Config of(String name) {
        return new Config(name);
    }

    @Override
    public Config get() {
        return this;
    }

    public Config setBaseURL(String baseUrl) {
        return baseUrl(baseUrl);
    }

    public Config baseUrl(String baseUrl) {
        this.baseUrl = Objects.requireNonNull(baseUrl);
        return this;
    }

    /** Sets the default JDBC data source for SQL steps in this case. */
    public Config withDataSource(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        return this;
    }

    public Config withVariables(Map<String, ?> variables) {
        this.variables = new LinkedHashMap<>(variables);
        return this;
    }

    /** Sets the named parameter sets in execution order. A run requires at least one set. */
    public Config withParameters(ExecutionParameters... parameterSets) {
        List<ExecutionParameters> configured = new ArrayList<>(parameterSets.length);
        for (ExecutionParameters parameterSet : parameterSets) {
            configured.add(parameterSet.copy());
        }
        parameters = () -> configured;
        parameterSource = "inline";
        return this;
    }

    /**
     * Reads named parameter sets from a UTF-8 CSV with at least one data row at run time.
     * With no selected columns, uses all columns.
     */
    public Config withParametersCsv(Path path, String rowNameColumn, String... columns) {
        Objects.requireNonNull(path);
        Objects.requireNonNull(rowNameColumn);
        String[] selectedColumns = columns.clone();
        parameters = () -> ParameterCsv.read(path, rowNameColumn, selectedColumns);
        parameterSource = "csv";
        return this;
    }

    String parameterSource() {
        return parameterSource;
    }

    List<ExecutionParameters> parameterSets() {
        if (parameters == null) {
            return Collections.emptyList();
        }
        List<ExecutionParameters> parameterSets = parameters.get();
        if (parameterSets.isEmpty()) {
            throw new IllegalArgumentException("No parameter rows in " + parameterSource + " data source");
        }
        return parameterSets;
    }

    public Config export(String... names) {
        exports = Arrays.asList(names.clone());
        return this;
    }
}
