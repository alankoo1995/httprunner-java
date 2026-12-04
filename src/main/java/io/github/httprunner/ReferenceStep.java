package io.github.httprunner;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ReferenceStep implements Step {
    public static ReferenceStep of(String name, ITestCase child) {
        return new StepBuilder(name).callRefCase(child);
    }

    final String name;
    final Map<String, ?> variables;
    final TestCase child;
    List<String> exports = Collections.emptyList();

    ReferenceStep(String name, Map<String, ?> variables, TestCase child) {
        this.name = name;
        this.variables = variables;
        this.child = Objects.requireNonNull(child);
    }

    @Override
    public void execute(StepContext context) {
        context.runChildCase(child, exports);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Map<String, ?> variables() {
        return variables;
    }

    public ReferenceStep export(String... names) {
        exports = Arrays.asList(names.clone());
        return this;
    }
}
