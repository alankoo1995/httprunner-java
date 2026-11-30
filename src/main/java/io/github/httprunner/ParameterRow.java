package io.github.httprunner;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** A named set of values for one execution of a test case. */
public final class ParameterRow {
    final String name;
    private final Map<String, Object> fields = new LinkedHashMap<>();
    final Map<String, ?> values = Collections.unmodifiableMap(fields);

    private ParameterRow(String name) {
        this.name = Objects.requireNonNull(name);
    }

    public static ParameterRow row(String name) {
        return new ParameterRow(name);
    }

    public ParameterRow with(String key, Object value) {
        fields.put(Objects.requireNonNull(key), value);
        return this;
    }

    ParameterRow copy() {
        ParameterRow copy = row(name);
        copy.fields.putAll(fields);
        return copy;
    }
}
