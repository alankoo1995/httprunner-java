package io.github.httprunner;

import java.util.Objects;

public final class TestCase {
    final Config config;
    final Step[] steps;

    public TestCase(Config config, Step[] steps) {
        this.config = Objects.requireNonNull(config);
        this.steps = steps.clone();
    }
}
