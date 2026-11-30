package io.github.httprunner;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class Config {
    final String name;
    String baseUrl = "";
    Map<String, ?> variables = Collections.emptyMap();
    List<String> exports = Collections.emptyList();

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

    public Config exportVars(String... names) {
        exports = Arrays.asList(names.clone());
        return this;
    }
}
