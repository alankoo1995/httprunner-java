package io.github.httprunner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.burt.jmespath.JmesPathException;
import io.burt.jmespath.jackson.JacksonRuntime;
import io.qameta.allure.AllureLifecycle;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static io.github.httprunner.Variables.JSON;

public final class TestCaseRunner {
    private static final MediaType APPLICATION_JSON = MediaType.get("application/json; charset=utf-8");
    // Go converts numbers returned directly by a query, while numbers inside a JSON object stay JSON values.
    private static final ObjectReader RESPONSE_JSON = JSON.reader().with(
            DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_INTEGER_FOR_INTS,
            DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final OkHttpClient client = new OkHttpClient();
    private final JacksonRuntime jmesPath = new JacksonRuntime();

    /** Runs a named row in a fresh session. A failed step stops the run. */
    public void run(TestCase testCase, String rowName, Map<String, ?> row) {
        execute(testCase, rowName, row).throwIfFailed();
    }

    /** Runs the configured data rows in order, then propagates any failures. */
    public void run(TestCase testCase) {
        if (!testCase.config.hasParameters()) {
            run(testCase, testCase.config.name, Collections.emptyMap());
            return;
        }

        AllureLifecycle lifecycle = new AllureLifecycle();
        CaseResult firstFailure = null;
        int rowIndex = 0;
        for (ParameterRow row : testCase.config.parameterRows()) {
            CaseReport report = CaseReport.standalone(lifecycle, testCase.config.parameterSource() + ":" + rowIndex++);
            CaseResult result = execute(testCase, row.name, row.values, report);
            if (!result.isSuccessful()) {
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
    public CaseResult execute(TestCase testCase, String rowName, Map<String, ?> row) {
        return execute(testCase, rowName, row, CaseReport.current());
    }

    private CaseResult execute(TestCase testCase, String rowName, Map<String, ?> row, CaseReport report) {
        ReportRedaction redaction = new ReportRedaction();
        Map<String, JsonNode> session = new LinkedHashMap<>();
        Throwable failure = null;
        try {
            redaction.rememberFields(JSON.valueToTree(row));
            redaction.rememberFields(JSON.valueToTree(testCase.config.variables));
            report.start(redaction.text(testCase.config.name), redaction.text(rowName));
            session.putAll(Variables.merge(Collections.emptyMap(), row));
            session.forEach(redaction::remember);
            Map<String, JsonNode> defaults = caseDefaults(testCase.config, redaction);
            String baseUrl = new Variables(defaults).resolveText(testCase.config.baseUrl);
            runCase(testCase, defaults, baseUrl, session, report, redaction);
        } catch (RuntimeException | AssertionError error) {
            failure = error;
        } catch (Error error) {
            failure = error;
            throw error;
        } finally {
            report.finish(failure);
        }
        Map<String, JsonNode> exports = new LinkedHashMap<>();
        testCase.config.exports.forEach(name -> export(exports, session, name));
        return new CaseResult(exports, failure);
    }

    private static Map<String, JsonNode> caseDefaults(Config config, ReportRedaction redaction) {
        Map<String, JsonNode> defaults = Variables.merge(Collections.emptyMap(), config.variables);
        defaults.forEach(redaction::remember);
        return defaults;
    }

    private void runCase(TestCase testCase, Map<String, JsonNode> defaults, String baseUrl,
                         Map<String, JsonNode> session, CaseReport report, ReportRedaction redaction) {
        for (Step step : testCase.steps) {
            Runnable execute = () -> {
                Map<String, JsonNode> inherited = new LinkedHashMap<>(defaults);
                inherited.putAll(session);
                Map<String, JsonNode> stepValues = Variables.merge(inherited, step.variables);
                stepValues.forEach(redaction::remember);
                if (step instanceof Step.ReferenceStep) {
                    runReference((Step.ReferenceStep) step, stepValues, session, report, redaction);
                } else {
                    runHttp((Step.HttpStep) step, baseUrl, stepValues, session, report, redaction);
                }
            };
            report.step(redaction.text(step.name), execute);
        }
    }

    private void runReference(Step.ReferenceStep reference, Map<String, JsonNode> inputs,
                              Map<String, JsonNode> parent, CaseReport report, ReportRedaction redaction) {
        Map<String, JsonNode> defaults = caseDefaults(reference.child.config, redaction);
        String baseUrl = new Variables(defaults).resolveText(reference.child.config.baseUrl);
        Map<String, JsonNode> child = new LinkedHashMap<>(inputs);
        try {
            runCase(reference.child, defaults, baseUrl, child, report, redaction);
        } finally {
            reference.child.config.exports.forEach(name -> export(parent, child, name));
            reference.exports.forEach(name -> export(parent, child, name));
        }
    }

    private static void export(Map<String, JsonNode> parent, Map<String, JsonNode> child, String name) {
        parent.put(name, child.getOrDefault(name, NullNode.getInstance()));
    }

    private void runHttp(Step.HttpStep step, String baseUrl, Map<String, JsonNode> stepValues,
                         Map<String, JsonNode> session, CaseReport report, ReportRedaction redaction) {
        Variables variables = new Variables(stepValues);
        Request request = request(step, baseUrl, variables, redaction);
        StringBuilder summary = new StringBuilder(request.method());
        for (String name : request.headers().names()) {
            if (ReportRedaction.isSensitive(name)) {
                summary.append('\n').append(redaction.text(name)).append(": ").append(ReportRedaction.MASK);
            }
        }
        report.attach("HTTP 请求", summary.toString());

        ObjectNode result = JSON.createObjectNode();
        try (Response response = client.newCall(request).execute()) {
            result.put("status_code", BigInteger.valueOf(response.code()));
            report.attach("HTTP 响应", "HTTP " + response.code());
            ObjectNode headers = result.putObject("headers");
            for (int index = 0; index < response.headers().size(); index++) {
                String name = canonicalHeader(response.headers().name(index));
                if (!headers.has(name)) {
                    headers.put(name, response.headers().value(index));
                }
            }
            result.set("body", readBody(response.body()));
        } catch (IOException error) {
            throw new IllegalStateException("HTTP request failed for " + requestTarget(request, redaction)
                    + " (" + error.getClass().getSimpleName() + ")");
        }
        redaction.rememberFields(result);

        Map<String, JsonNode> extracted = new LinkedHashMap<>();
        step.extractions.forEach((name, expression) -> {
            JsonNode value = query(expression, result, variables);
            redaction.remember(name, value);
            extracted.put(name, value);
        });
        session.putAll(extracted);
        extracted.putAll(stepValues);
        Variables validationVariables = new Variables(extracted);
        for (Step.Equality assertion : step.assertions) {
            JsonNode actual = query(assertion.expression, result, validationVariables);
            JsonNode expected = validationVariables.resolve(assertion.expected);
            if (!equal(expected, actual)) {
                boolean sensitive = ReportRedaction.isSensitiveExpression(assertion.expression);
                String expectedText = sensitive ? ReportRedaction.MASK : redaction.value(expected);
                String actualText = sensitive ? ReportRedaction.MASK : redaction.value(actual);
                String detail = "";
                if (!sensitive && expectedText.equals(actualText) && !ReportRedaction.MASK.equals(expectedText)) {
                    if (expected.isTextual() && !actual.isTextual()) {
                        expectedText = JSON.getNodeFactory().textNode(expectedText).toString();
                    } else if (actual.isTextual() && !expected.isTextual()) {
                        actualText = JSON.getNodeFactory().textNode(actualText).toString();
                    } else if (actual.isContainerNode() && expected.toString().equals(actual.toString())) {
                        detail = " (nested JSON value types differ)";
                    }
                }
                throw new AssertionError(redaction.text(step.name) + " / " + redaction.text(assertion.message)
                        + " (" + redaction.text(assertion.expression) + "): expected " + expectedText
                        + ", actual " + actualText + detail);
            }
        }
    }

    private static Request request(Step.HttpStep step, String baseUrl, Variables variables,
                                   ReportRedaction redaction) {
        String path = variables.resolveText(step.path);
        JsonNode body = step.body == null ? NullNode.getInstance() : variables.resolve(step.body);
        redaction.rememberFields(body);
        try {
            HttpUrl url = resolveUrl(baseUrl, path);
            if (url == null) {
                throw new IllegalArgumentException();
            }
            HttpUrl.Builder urlBuilder = url.newBuilder();
            Map<String, JsonNode> parameters = new TreeMap<>();
            step.parameters.forEach((name, expression) ->
                    parameters.put(variables.resolveText(name), variables.resolve(expression)));
            parameters.forEach((name, value) -> urlBuilder.addQueryParameter(name, requestValue(value)));
            Request.Builder request = new Request.Builder().url(urlBuilder.build());
            Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            step.headers.forEach((key, expression) -> {
                String name = variables.resolveText(key);
                JsonNode value = variables.resolve(expression);
                redaction.remember(name, value);
                headers.put(name, requestValue(value));
            });
            headers.forEach(request::header);

            RequestBody requestBody = null;
            if (step.body != null) {
                MediaType contentType = headers.containsKey("Content-Type") ? null : APPLICATION_JSON;
                requestBody = RequestBody.create(body.toString(), contentType);
            } else if ("POST".equals(step.method) || "PUT".equals(step.method) || "PATCH".equals(step.method)) {
                requestBody = RequestBody.create(new byte[0], null);
            }
            return request.method(step.method, requestBody).build();
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Invalid HTTP request configuration");
        }
    }

    private static HttpUrl resolveUrl(String baseUrl, String path) {
        HttpUrl absolute = HttpUrl.parse(path);
        if (absolute != null || baseUrl.isEmpty()) {
            return absolute;
        }
        HttpUrl base = HttpUrl.get(baseUrl);
        if (path.startsWith("//")) {
            return base.resolve(path);
        }
        String prefix = base.encodedPath().replaceAll("/+$", "");
        return base.resolve(prefix + "/" + path.replaceFirst("^/+", ""));
    }

    private static String requestTarget(Request request, ReportRedaction redaction) {
        HttpUrl origin = request.url().newBuilder("/")
                .username("").password("").query(null).fragment(null).build();
        return redaction.text(request.method() + " " + origin);
    }

    private static String canonicalHeader(String name) {
        StringBuilder canonical = new StringBuilder(name.length());
        boolean upper = true;
        for (char character : name.toCharArray()) {
            canonical.append(upper ? Character.toUpperCase(character) : Character.toLowerCase(character));
            upper = character == '-';
        }
        return canonical.toString();
    }

    private static String requestValue(JsonNode value) {
        if (value.isFloatingPointNumber()) {
            // Go request values use float64. Converting first also bounds the expanded decimal string.
            return BigDecimal.valueOf(value.doubleValue()).stripTrailingZeros().toPlainString();
        }
        if (value.isNull()) {
            return "<nil>";
        }
        if (value.isArray()) {
            return StreamSupport.stream(value.spliterator(), false)
                    .map(TestCaseRunner::requestValue).collect(Collectors.joining(" ", "[", "]"));
        }
        if (value.isObject()) {
            return value.properties().stream().sorted(Map.Entry.comparingByKey())
                    .map(field -> field.getKey() + ":" + requestValue(field.getValue()))
                    .collect(Collectors.joining(" ", "map[", "]"));
        }
        return Variables.asText(value);
    }

    private static JsonNode readBody(ResponseBody body) throws IOException {
        if (body == null) {
            return JSON.getNodeFactory().textNode("");
        }
        String content = body.string();
        try {
            JsonNode parsed = RESPONSE_JSON.readTree(content);
            return parsed == null || parsed.isMissingNode() ? JSON.getNodeFactory().textNode(content) : parsed;
        } catch (JsonProcessingException error) {
            return JSON.getNodeFactory().textNode(content);
        }
    }

    private JsonNode query(String expression, JsonNode result, Variables variables) {
        boolean interpolated = expression.indexOf('$') >= 0;
        JsonNode resolved = interpolated ? variables.resolve(expression) : JSON.getNodeFactory().textNode(expression);
        if (!resolved.isTextual()) {
            return resolved;
        }
        expression = resolved.textValue();
        boolean referencesResponse = expression.contains("body") || expression.contains("headers")
                || expression.contains("status_code");
        if (!referencesResponse && (interpolated || expression.matches("[A-Za-z_][A-Za-z_0-9]*"))) {
            return resolved;
        }
        try {
            JsonNode value = jmesPath.compile(expression).search(result);
            return value == null || value.isMissingNode() ? NullNode.getInstance() : value;
        } catch (JmesPathException error) {
            throw new IllegalArgumentException("Invalid JMESPath expression");
        }
    }

    private static boolean equal(JsonNode expected, JsonNode actual) {
        if (expected.isIntegralNumber() && actual.isIntegralNumber()) {
            return expected.bigIntegerValue().equals(actual.bigIntegerValue());
        }
        if (expected.isIntegralNumber() && actual.isFloatingPointNumber()) {
            double value = actual.doubleValue();
            return value >= -0x1.0p63 && value < 0x1.0p63
                    && expected.bigIntegerValue().equals(BigInteger.valueOf((long) value));
        }
        if (expected.isFloatingPointNumber() && actual.isNumber()) {
            return expected.doubleValue() == actual.doubleValue();
        }
        if (expected.isIntegralNumber() && actual.isTextual()) {
            long codePoint = expected.longValue();
            boolean valid = expected.canConvertToLong() && codePoint >= 0 && codePoint <= Character.MAX_CODE_POINT
                    && !(codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE);
            String rune = valid ? new String(Character.toChars((int) codePoint)) : "\uFFFD";
            return rune.equals(actual.textValue());
        }
        return expected.equals(actual);
    }
}
