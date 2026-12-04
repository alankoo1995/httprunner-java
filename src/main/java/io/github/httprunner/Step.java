package io.github.httprunner;

import java.util.Map;

/** A named, executable case step. */
public interface Step {
    String name();

    Map<String, ?> variables();

    void execute(StepContext context);

    static StepBuilder of(String name) {
        return new StepBuilder(name);
    }
}
