package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/** The resolved inputs and session state for one step execution. */
public final class StepContext {
    final String baseUrl;
    final DataSource dataSource;
    final Map<String, JsonNode> stepVariables;
    final Map<String, JsonNode> sessionVariables;
    final Report report;
    final SessionCookies cookies;
    private final BiConsumer<TestCase, List<String>> childCaseRunner;

    StepContext(String baseUrl, DataSource dataSource,
                Map<String, JsonNode> stepVariables, Map<String, JsonNode> sessionVariables,
                Report report, SessionCookies cookies,
                BiConsumer<TestCase, List<String>> childCaseRunner) {
        this.baseUrl = baseUrl;
        this.dataSource = dataSource;
        this.stepVariables = stepVariables;
        this.sessionVariables = sessionVariables;
        this.report = report;
        this.cookies = cookies;
        this.childCaseRunner = childCaseRunner;
    }

    /** Returns a resolved step variable, or null if it is absent. */
    public JsonNode getVariable(String name) {
        return stepVariables.get(name);
    }

    /** Makes a value available to later steps in this session. */
    public void exportVariable(String name, JsonNode value) {
        JsonNode stored = value == null ? NullNode.getInstance() : value;
        sessionVariables.put(name, stored);
    }

    void runChildCase(TestCase child, List<String> exports) {
        childCaseRunner.accept(child, exports);
    }
}
