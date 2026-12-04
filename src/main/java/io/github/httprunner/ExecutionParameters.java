package io.github.httprunner;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** A named set of values for one execution of a test case. */
public final class ExecutionParameters {
    final String name;
    private final Map<String, Object> fields = new LinkedHashMap<>();
    final Map<String, ?> values = Collections.unmodifiableMap(fields);

    private ExecutionParameters(String name) {
        this.name = Objects.requireNonNull(name);
    }

    public static ExecutionParameters named(String name) {
        return new ExecutionParameters(name);
    }

    public ExecutionParameters with(String key, Object value) {
        fields.put(Objects.requireNonNull(key), value);
        return this;
    }

    ExecutionParameters copy() {
        ExecutionParameters copy = named(name);
        copy.fields.putAll(fields);
        return copy;
    }
}
