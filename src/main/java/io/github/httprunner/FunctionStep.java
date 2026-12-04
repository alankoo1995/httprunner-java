package io.github.httprunner;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/** A named step that executes a Java function synchronously. */
public final class FunctionStep implements Step {
    public static FunctionStep of(String name, Runnable function) {
        return new FunctionStep(name, function);
    }

    private final String name;
    private final Runnable function;

    FunctionStep(String name, Runnable function) {
        this.name = Objects.requireNonNull(name, "name");
        this.function = Objects.requireNonNull(function, "function");
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Map<String, ?> variables() {
        return Collections.emptyMap();
    }

    @Override
    public void execute(StepContext context) {
        function.run();
    }
}
