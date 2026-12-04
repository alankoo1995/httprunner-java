package io.github.httprunner;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.burt.jmespath.jackson.JacksonRuntime;
import okhttp3.Cookie;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.IOException;
import java.math.BigInteger;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static io.github.httprunner.Variables.JSON;

final class HttpStepExecutor {
    private static final MediaType APPLICATION_JSON = MediaType.get("application/json; charset=utf-8");
    // Go converts numbers returned directly by a query, while numbers inside a JSON object stay JSON values.
    private static final ObjectReader RESPONSE_JSON = JSON.reader().with(
            DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_INTEGER_FOR_INTS,
            DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final OkHttpClient client = new OkHttpClient();
    private final JacksonRuntime jmesPath = new JacksonRuntime();

    void run(HttpStep step, String baseUrl, Map<String, JsonNode> stepValues,
             Map<String, JsonNode> session, Report report) {
        Variables variables = new Variables(stepValues);
        ResponseObject responseObject = new ResponseObject(step.name, step.extractions, step.assertions, stepValues);
        String path = variables.resolveText(step.path);
        JsonNode requestBody = step.body == null ? null : variables.resolve(step.body);
        Request request = request(step, baseUrl, variables, path, requestBody);
        report.attachJson("HTTP 请求", HttpReportDetails.request(request, requestBody));

        ObjectNode result = JSON.createObjectNode();
        ObjectNode responseDetails = null;
        try {
            try (Response received = client.newCall(request).execute()) {
                responseDetails = HttpReportDetails.response(received);
                result.put("status_code", BigInteger.valueOf(received.code()));
                result.put("proto", responseProtocol(received.protocol().toString()));
                ObjectNode headers = result.putObject("headers");
                for (int index = 0; index < received.headers().size(); index++) {
                    String name = HttpReportDetails.canonicalHeader(received.headers().name(index));
                    if (!headers.has(name)) {
                        headers.put(name, received.headers().value(index));
                    }
                }
                ObjectNode cookies = result.putObject("cookies");
                for (Cookie cookie : Cookie.parseAll(received.request().url(), received.headers())) {
                    cookies.put(cookie.name(), cookie.value());
                }
                result.set("body", readBody(received.body()));
            } catch (IOException error) {
                throw new IllegalStateException("HTTP request failed for " + request.method() + " " + request.url()
                        + " (" + error.getClass().getSimpleName() + ")", error);
            }
            responseObject.extractAndValidate(result, session, (expression, values, extracting) -> query(expression, result, values),
                    ResponseObject.Equality.GO_COMPATIBLE);
        } finally {
            if (responseDetails != null) {
                if (result.has("body")) {
                    responseDetails.set("body", result.get("body"));
                }
                report.attachJson("HTTP 响应", responseDetails.toPrettyString());
            }
        }
    }

    private static Request request(HttpStep step, String baseUrl, Variables variables,
                                   String path, JsonNode body) {
        try {
            HttpUrl url = resolveUrl(baseUrl, path);
            if (url == null) {
                throw new IllegalArgumentException();
            }
            HttpUrl.Builder urlBuilder = url.newBuilder();
            Map<String, JsonNode> parameters = new TreeMap<>();
            step.parameters.forEach((name, expression) ->
                    parameters.put(variables.resolveText(name), variables.resolve(expression)));
            parameters.forEach((name, value) -> urlBuilder.addQueryParameter(name, Variables.formatGoValue(value)));
            Request.Builder request = new Request.Builder().url(urlBuilder.build());
            Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            step.headers.forEach((key, expression) -> {
                String name = variables.resolveText(key);
                JsonNode value = variables.resolve(expression);
                headers.put(name, Variables.formatGoValue(value));
            });
            headers.forEach(request::header);

            RequestBody requestBody = null;
            if (body != null) {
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

    private static String responseProtocol(String protocol) {
        switch (protocol) {
            case "http/1.0": return "HTTP/1.0";
            case "http/1.1": return "HTTP/1.1";
            case "h2": case "h2_prior_knowledge": return "HTTP/2.0";
            case "h3": return "HTTP/3.0";
            default: return protocol;
        }
    }

    private static JsonNode readBody(ResponseBody body) throws IOException {
        if (body == null) {
            return JSON.getNodeFactory().textNode("");
        }
        String content = body.string();
        try (JsonParser tokens = JSON.createParser(content)) {
            // Go rejects overflow during decoding, even when a later duplicate key replaces the number.
            while (tokens.nextToken() != null) {
                if (tokens.currentToken().isNumeric() && !Double.isFinite(tokens.getDoubleValue())) {
                    return JSON.getNodeFactory().textNode(content);
                }
            }
            JsonNode parsed = RESPONSE_JSON.readTree(content);
            return parsed == null || parsed.isMissingNode() ? JSON.getNodeFactory().textNode(content) : parsed;
        } catch (JsonProcessingException error) {
            return JSON.getNodeFactory().textNode(content);
        }
    }

    private JsonNode query(String expression, JsonNode result, Variables variables) {
        boolean regexp = expression.contains("(.*)");
        boolean interpolated = expression.indexOf('$') >= 0;
        JsonNode resolved = interpolated ? variables.resolve(expression) : JSON.getNodeFactory().textNode(expression);
        if (!resolved.isTextual()) {
            return resolved;
        }
        expression = resolved.textValue();
        if (regexp) {
            return queryRegexp(expression, result.path("body"), resolved);
        }
        boolean referencesResponse = expression.contains("body") || expression.contains("headers")
                || expression.contains("status_code") || expression.contains("proto")
                || expression.contains("cookies");
        if (!referencesResponse && (interpolated || expression.matches("[A-Za-z_][A-Za-z_0-9]*"))) {
            return resolved;
        }
        return ResponseObject.search(jmesPath, expression, result);
    }

    private static JsonNode queryRegexp(String expression, JsonNode body, JsonNode fallback) {
        if (body.isTextual()) {
            try {
                Matcher matcher = Pattern.compile(expression).matcher(body.textValue());
                if (matcher.find() && matcher.groupCount() > 0) {
                    String captured = matcher.group(1);
                    return JSON.getNodeFactory().textNode(captured == null ? "" : captured);
                }
            } catch (PatternSyntaxException error) {
                return fallback;
            }
        }
        return fallback;
    }
}
