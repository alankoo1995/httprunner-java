package io.github.httprunner;

/**
 * Reports one use case execution. A runner requests a fresh instance for each data row.
 * Callbacks run synchronously. Implementations should let execution failures propagate
 * and handle failures from their own reporting destination.
 */
public interface Report {
    default void start(String caseName, String rowName) {
    }

    /**
     * Runs a step, which may contain nested steps. Overrides must call execute exactly once
     * on the current thread and propagate any exception or error it throws.
     */
    default void step(String name, Runnable execute) {
        execute.run();
    }

    default void attach(String name, String content) {
    }

    /** Attaches formatted JSON. The default forwards it to the text attachment callback. */
    default void attachJson(String name, String content) {
        attach(name, content);
    }

    /** Receives null on success, or the execution failure. */
    default void finish(Throwable failure) {
    }
}
