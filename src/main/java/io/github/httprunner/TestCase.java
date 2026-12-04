package io.github.httprunner;

import java.util.Objects;

public final class TestCase implements ITestCase {
    final IConfig config;
    final Step[] steps;

    public static TestCase of(IConfig config, Step... steps) {
        return new TestCase(config, steps);
    }

    public TestCase(IConfig config, Step[] steps) {
        this.config = Objects.requireNonNull(config);
        this.steps = steps.clone();
    }

    @Override
    public TestCase getTestCase() {
        return this;
    }
}
