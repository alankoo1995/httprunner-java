package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Collections;
import java.util.Map;

/** The declared exports and outcome of one execution, including a failed execution. */
public final class TestCaseSummary {
    private final Map<String, JsonNode> exportedVariables;
    private final Throwable failure;

    TestCaseSummary(Map<String, JsonNode> exportedVariables, Throwable failure) {
        this.exportedVariables = Collections.unmodifiableMap(exportedVariables);
        this.failure = failure;
    }

    public Map<String, JsonNode> getExportedVariables() {
        return exportedVariables;
    }

    public boolean isSuccessful() {
        return failure == null;
    }

    public Throwable getFailure() {
        return failure;
    }

    public void throwIfFailed() {
        if (failure instanceof AssertionError) {
            throw (AssertionError) failure;
        }
        if (failure != null) {
            throw (RuntimeException) failure;
        }
    }
}
