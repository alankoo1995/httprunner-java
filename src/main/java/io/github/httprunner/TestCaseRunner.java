package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import io.github.httprunner.internal.report.CaseReport;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

public final class TestCaseRunner {
    private final Supplier<? extends Report> reportFactory;

    /** Uses the built-in Allure report. */
    public TestCaseRunner() {
        this.reportFactory = null;
    }

    /** Uses a caller-provided factory that supplies a fresh report for every execution. */
    public TestCaseRunner(Supplier<? extends Report> reportFactory) {
        this.reportFactory = Objects.requireNonNull(reportFactory, "reportFactory");
    }

    private Report createReport() {
        return reportFactory == null ? CaseReport.current()
                : Objects.requireNonNull(reportFactory.get(), "reportFactory returned null");
    }


    /** Discovers and runs cases from YAML or JSON files and directories. */
    public void runYaml(Path... paths) {
        List<TestCase> cases = TestCaseYaml.load(paths);
        if (reportFactory == null) {
            CaseReport.withStandaloneRows(createRowReport -> runYamlCases(cases, createRowReport));
        } else {
            runYamlCases(cases, identity -> createReport());
        }
    }

    private void runYamlCases(List<TestCase> cases, Function<String, ? extends Report> createRowReport) {
        for (int index = 0; index < cases.size(); index++) {
            TestCase testCase = cases.get(index);
            Config config = testCase.config.get();
            List<ExecutionParameters> parameterSets = config.parameterSets();
            String caseIdentity = "file:" + index;
            if (parameterSets.isEmpty()) {
                execute(testCase, config, config.name, Collections.emptyMap(), createRowReport.apply(caseIdentity))
                        .throwIfFailed();
            } else {
                runParameterSets(testCase, config, parameterSets,
                        row -> createRowReport.apply(caseIdentity + ":" + row), true);
            }
        }
    }

    /** Runs a case with the supplied input variables in a fresh session. */
    public void run(ITestCase source, String rowName, Map<String, ?> inputVariables) {
        execute(source, rowName, inputVariables).throwIfFailed();
    }

    /** Runs the configured parameter sets in order, then propagates any failures. */
    public void run(ITestCase source) {
        TestCase testCase = source.getTestCase();
        Config config = testCase.config.get();
        List<ExecutionParameters> parameterSets = config.parameterSets();
        if (parameterSets.isEmpty()) {
            execute(testCase, config, config.name, Collections.emptyMap(), createReport()).throwIfFailed();
            return;
        }
        if (reportFactory == null) {
            CaseReport.withStandaloneRows(createRowReport ->
                    runParameterSets(testCase, config, parameterSets, createRowReport, false));
        } else {
            runParameterSets(testCase, config, parameterSets, identity -> createReport(), false);
        }
    }

    private void runParameterSets(TestCase testCase, Config config, List<ExecutionParameters> parameterSets,
                                  Function<String, ? extends Report> createRowReport, boolean failFast) {
        TestCaseSummary firstFailure = null;
        int parameterSetIndex = 0;
        for (ExecutionParameters parameterSet : parameterSets) {
            String identity = config.parameterSource() + ":" + parameterSetIndex++;
            Report report = createRowReport.apply(identity);
            TestCaseSummary result = execute(testCase, config, parameterSet.name, parameterSet.values, report);
            if (!result.isSuccessful()) {
                if (failFast) {
                    result.throwIfFailed();
                }
                if (firstFailure == null) {
                    firstFailure = result;
                } else {
                    firstFailure.getFailure().addSuppressed(result.getFailure());
                }
            }
        }
        if (firstFailure != null) {
            firstFailure.throwIfFailed();
        }
    }

    /** Returns declared exports even when a step fails. */
    public TestCaseSummary execute(ITestCase source, String rowName, Map<String, ?> inputVariables) {
        TestCase testCase = source.getTestCase();
        return execute(testCase, testCase.config.get(), rowName, inputVariables, createReport());
    }

    private TestCaseSummary execute(TestCase testCase, Config config, String rowName, Map<String, ?> inputVariables,
                               Report report) {
        Map<String, JsonNode> session = new LinkedHashMap<>();
        Throwable failure = null;
        try {
            report.start(config.name, rowName);
            Map<String, JsonNode> defaults = Variables.resolveConfig(config.variables, inputVariables);
            inputVariables.keySet().forEach(name -> session.put(name, defaults.get(name)));
            if (report instanceof CaseReport) {
                ((CaseReport) report).attachTestCaseYaml(() -> TestCaseYaml.toYaml(TestCase.of(config, testCase.steps)));
            }
            String baseUrl = new Variables(defaults).resolveText(config.baseUrl);
            runCase(testCase, defaults, baseUrl, config.dataSource, session, report, new SessionCookies());
        } catch (RuntimeException | AssertionError error) {
            failure = error;
        } catch (Error error) {
            failure = error;
            throw error;
        } finally {
            report.finish(failure);
        }
        Map<String, JsonNode> exports = new LinkedHashMap<>();
        config.exports.forEach(name -> export(exports, session, name));
        return new TestCaseSummary(exports, failure);
    }

    private void runCase(TestCase testCase, Map<String, JsonNode> defaults, String baseUrl, DataSource dataSource,
                         Map<String, JsonNode> session, Report report, SessionCookies cookies) {
        for (Step step : testCase.steps) {
            runReportedStep(step, defaults, baseUrl, dataSource, session, report, cookies);
        }
    }

    private void runReportedStep(Step step, Map<String, JsonNode> defaults, String baseUrl, DataSource dataSource,
                                 Map<String, JsonNode> session, Report report, SessionCookies cookies) {
        report.step(step.name(), () -> {
            Map<String, JsonNode> inherited = new LinkedHashMap<>(defaults);
            inherited.putAll(session);
            Map<String, JsonNode> inputs = Variables.merge(inherited, step.variables());
            StepContext context = new StepContext(baseUrl, dataSource, inputs, session, report, cookies,
                    (child, exports) -> runChildCase(child, exports, inputs, session, report, cookies));
            step.execute(context);
        });
    }

    private void runChildCase(TestCase testCase, List<String> exports, Map<String, JsonNode> inputs,
                              Map<String, JsonNode> parent, Report report, SessionCookies cookies) {
        Config config = testCase.config.get();
        Map<String, JsonNode> defaults = Variables.resolveChildConfig(config.variables, inputs);
        String baseUrl = new Variables(defaults).resolveText(config.baseUrl);
        Map<String, JsonNode> child = new LinkedHashMap<>(inputs);
        try {
            runCase(testCase, defaults, baseUrl, config.dataSource, child, report, cookies);
        } finally {
            config.exports.forEach(name -> export(parent, child, name));
            exports.forEach(name -> export(parent, child, name));
        }
    }

    private static void export(Map<String, JsonNode> parent, Map<String, JsonNode> child, String name) {
        parent.put(name, child.getOrDefault(name, NullNode.getInstance()));
    }
}
