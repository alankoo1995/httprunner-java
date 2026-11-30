package io.github.httprunner;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public final class Config {
    final String name;
    String baseUrl = "";
    Map<String, ?> variables = Collections.emptyMap();
    List<String> exports = Collections.emptyList();
    private Supplier<List<ParameterRow>> parameters;
    private String parameterSource;

    private Config(String name) {
        this.name = Objects.requireNonNull(name);
    }

    public static Config newConfig(String name) {
        return new Config(name);
    }

    public Config setBaseURL(String baseUrl) {
        this.baseUrl = Objects.requireNonNull(baseUrl);
        return this;
    }

    public Config withVariables(Map<String, ?> variables) {
        this.variables = new LinkedHashMap<>(variables);
        return this;
    }

    /** Sets the named data rows in execution order. */
    public Config withParameters(ParameterRow... rows) {
        List<ParameterRow> configured = new ArrayList<>(rows.length);
        for (ParameterRow row : rows) {
            configured.add(row.copy());
        }
        parameters = () -> configured;
        parameterSource = "inline";
        return this;
    }

    /** Reads named rows from a UTF-8 CSV at run time. With no selected columns, uses all columns. */
    public Config withParametersCsv(Path path, String rowNameColumn, String... columns) {
        Objects.requireNonNull(path);
        Objects.requireNonNull(rowNameColumn);
        String[] selectedColumns = columns.clone();
        parameters = () -> ParameterCsv.read(path, rowNameColumn, selectedColumns);
        parameterSource = "csv";
        return this;
    }

    boolean hasParameters() {
        return parameters != null;
    }

    String parameterSource() {
        return parameterSource;
    }

    List<ParameterRow> parameterRows() {
        return parameters == null ? Collections.emptyList() : parameters.get();
    }

    public Config exportVars(String... names) {
        exports = Arrays.asList(names.clone());
        return this;
    }
}
