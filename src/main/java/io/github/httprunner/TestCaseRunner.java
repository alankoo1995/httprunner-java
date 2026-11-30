package io.github.httprunner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.burt.jmespath.JmesPathException;
import io.burt.jmespath.jackson.JacksonRuntime;
import io.qameta.allure.Allure;
import io.qameta.allure.AllureLifecycle;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static io.github.httprunner.Variables.JSON;

public final class TestCaseRunner {
    private static final MediaType APPLICATION_JSON = MediaType.get("application/json; charset=utf-8");

    private final OkHttpClient client = new OkHttpClient();
    private final JacksonRuntime jmesPath = new JacksonRuntime();

    /** Runs a named row in a fresh session. A failed step stops the run. */
    public void run(TestCase testCase, String rowName, Map<String, ?> row) {
        ReportRedaction redaction = new ReportRedaction();
        redaction.rememberFields(JSON.valueToTree(row));
        Map<String, JsonNode> inputs = Variables.merge(Collections.emptyMap(), row);
        inputs.forEach(redaction::remember);
        Map<String, JsonNode> defaults = caseDefaults(testCase.config, redaction);

        AllureLifecycle allure = Allure.getLifecycle();
        boolean reporting = allure.getCurrentTestCase().isPresent();
        if (reporting) {
            String caseName = redaction.text(testCase.config.name);
            allure.updateTestCase(result -> result.setName(caseName));
            Allure.parameter("数据行", redaction.text(rowName));
        }
        runCase(testCase, defaults, inputs, reporting, redaction);
    }

    private static Map<String, JsonNode> caseDefaults(Config config, ReportRedaction redaction) {
        Map<String, JsonNode> defaults = Variables.merge(Collections.emptyMap(), config.variables);
        defaults.forEach(redaction::remember);
        return defaults;
    }

    private Map<String, JsonNode> runCase(TestCase testCase, Map<String, JsonNode> defaults,
                                         Map<String, JsonNode> inputs, boolean reporting, ReportRedaction redaction) {
        String baseUrl = new Variables(defaults).resolveText(testCase.config.baseUrl);
        Map<String, JsonNode> session = new LinkedHashMap<>(defaults);
        session.putAll(inputs);
        for (Step step : testCase.steps) {
            Runnable execute = () -> {
                Map<String, JsonNode> stepValues = Variables.merge(session, step.variables);
                stepValues.forEach(redaction::remember);
                if (step instanceof Step.ReferenceStep) {
                    Step.ReferenceStep reference = (Step.ReferenceStep) step;
                    Map<String, JsonNode> childDefaults = caseDefaults(reference.child.config, redaction);
                    Map<String, JsonNode> child = runCase(reference.child, childDefaults, stepValues, reporting, redaction);
                    reference.child.config.exports.forEach(name -> export(session, child, name));
                    reference.exports.forEach(name -> export(session, child, name));
                } else {
                    runHttp((Step.HttpStep) step, baseUrl, stepValues, session, reporting, redaction);
                }
            };
            if (reporting) {
                Allure.step(redaction.text(step.name), execute::run);
            } else {
                execute.run();
            }
        }
        return session;
    }

    private static void export(Map<String, JsonNode> parent, Map<String, JsonNode> child, String name) {
        parent.put(name, child.getOrDefault(name, NullNode.getInstance()));
    }

    private void runHttp(Step.HttpStep step, String baseUrl, Map<String, JsonNode> stepValues,
                         Map<String, JsonNode> session, boolean reporting, ReportRedaction redaction) {
        Variables variables = new Variables(stepValues);
        Request request = request(step, baseUrl, variables, redaction);
        if (reporting) {
            StringBuilder summary = new StringBuilder(request.method());
            for (String name : step.headers.keySet()) {
                if (ReportRedaction.isSensitive(name)) {
                    summary.append('\n').append(redaction.text(name)).append(": ").append(ReportRedaction.MASK);
                }
            }
            Allure.addAttachment("HTTP 请求", summary.toString());
        }

        ObjectNode result = JSON.createObjectNode();
        try (Response response = client.newCall(request).execute()) {
            result.put("status_code", response.code());
            if (reporting) {
                Allure.addAttachment("HTTP 响应", "HTTP " + response.code());
            }
            result.set("body", readBody(response.body()));
        } catch (IOException error) {
            throw new IllegalStateException("HTTP request failed (" + error.getClass().getSimpleName() + ")");
        }
        redaction.rememberFields(result);

        step.extractions.forEach((name, expression) -> {
            JsonNode value = query(expression, result);
            redaction.remember(name, value);
            session.put(name, value);
        });
        for (Step.Equality assertion : step.assertions) {
            JsonNode actual = query(assertion.expression, result);
            JsonNode expected = variables.resolve(assertion.expected);
            if (!equal(expected, actual)) {
                boolean sensitive = ReportRedaction.isSensitiveExpression(assertion.expression);
                String expectedText = sensitive ? ReportRedaction.MASK : redaction.value(expected);
                String actualText = sensitive ? ReportRedaction.MASK : redaction.value(actual);
                throw new AssertionError(redaction.text(step.name) + " / " + redaction.text(assertion.message)
                        + " (" + redaction.text(assertion.expression) + "): expected " + expectedText
                        + ", actual " + actualText);
            }
        }
    }

    private static Request request(Step.HttpStep step, String baseUrl, Variables variables,
                                   ReportRedaction redaction) {
        String path = variables.resolveText(step.path);
        JsonNode body = step.body == null ? NullNode.getInstance() : variables.resolve(step.body);
        redaction.rememberFields(body);
        try {
            HttpUrl url = baseUrl.isEmpty() ? HttpUrl.get(path) : HttpUrl.get(baseUrl).resolve(path);
            if (url == null) {
                throw new IllegalArgumentException();
            }
            Request.Builder request = new Request.Builder().url(url);
            step.headers.forEach((name, expression) -> {
                JsonNode value = variables.resolve(expression);
                redaction.remember(name, value);
                request.header(name, Variables.asText(value));
            });

            RequestBody requestBody = step.body == null
                    ? ("POST".equals(step.method) ? RequestBody.create(new byte[0], null) : null)
                    : RequestBody.create(body.toString(), APPLICATION_JSON);
            return request.method(step.method, requestBody).build();
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Invalid HTTP request configuration");
        }
    }

    private static JsonNode readBody(ResponseBody body) throws IOException {
        if (body == null) {
            return NullNode.getInstance();
        }
        String content = body.string();
        try {
            JsonNode parsed = JSON.readTree(content);
            return parsed == null || parsed.isMissingNode() ? NullNode.getInstance() : parsed;
        } catch (JsonProcessingException error) {
            return JSON.getNodeFactory().textNode(content);
        }
    }

    private JsonNode query(String expression, JsonNode result) {
        try {
            JsonNode value = jmesPath.compile(expression).search(result);
            return value == null || value.isMissingNode() ? NullNode.getInstance() : value;
        } catch (JmesPathException error) {
            throw new IllegalArgumentException("Invalid JMESPath expression");
        }
    }

    private static boolean equal(JsonNode expected, JsonNode actual) {
        if (expected.isNumber() && actual.isNumber()) {
            return expected.decimalValue().compareTo(actual.decimalValue()) == 0;
        }
        return expected.equals(actual);
    }
}
