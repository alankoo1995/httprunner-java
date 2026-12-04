package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class HttpStep implements Step {
    public static HttpStep.Builder of(String name) {
        return new HttpStep.Builder(name);
    }

    private static final HttpStepExecutor EXECUTOR = new HttpStepExecutor();

    public static final class Builder {
        private final StepBuilder step;

        Builder(String name) {
            step = new StepBuilder(name);
        }

        public Builder withVariables(Map<String, ?> variables) {
            step.withVariables(variables);
            return this;
        }

        public HttpStep get(String path) {
            return step.get(path);
        }

        public HttpStep post(String path) {
            return step.post(path);
        }

        public HttpStep put(String path) {
            return step.put(path);
        }

        public HttpStep patch(String path) {
            return step.patch(path);
        }

        public HttpStep delete(String path) {
            return step.delete(path);
        }

        public HttpStep head(String path) {
            return step.head(path);
        }

        public HttpStep options(String path) {
            return step.options(path);
        }

        public HttpStep callRefApi(Path path) {
            return step.callRefApi(path);
        }

        public HttpStep callRefApi(IAPI source) {
            return step.callRefApi(source);
        }
    }

    final String name;
    final Map<String, ?> variables;
    final String method;
    final String path;
    Map<String, ?> parameters = Collections.emptyMap();
    Map<String, String> headers = Collections.emptyMap();
    Object body;
    Map<String, ?> upload = Collections.emptyMap();
    Map<String, String> cookies = Collections.emptyMap();
    Map<String, ?> apiVariables = Collections.emptyMap();
    boolean goWireFormat;
    long timeoutMillis;
    final Map<String, String> extractions = new LinkedHashMap<>();
    final List<StepAssertion> assertions = new ArrayList<>();

    HttpStep(String name, Map<String, ?> variables, String method, String path) {
        this.name = name;
        this.variables = variables;
        this.method = method;
        this.path = Objects.requireNonNull(path);
    }

    HttpStep copy(String name, Map<String, ?> overrides) {
        Map<String, Object> variables = new LinkedHashMap<>(this.variables);
        variables.putAll(overrides);
        HttpStep copy = new HttpStep(name, variables, method, path);
        copy.withParameters(parameters).withHeaders(headers).withBody(body).withUpload(upload);
        copy.apiVariables = new LinkedHashMap<>(apiVariables);
        copy.cookies = new LinkedHashMap<>(cookies);
        copy.goWireFormat = goWireFormat;
        copy.timeoutMillis = timeoutMillis;
        copy.extractions.putAll(extractions);
        copy.assertions.addAll(assertions);
        return copy;
    }

    @Override
    public void execute(StepContext context) {
        Map<String, JsonNode> inputs = apiVariables.isEmpty() ? context.stepVariables
                : Variables.resolveChildConfig(apiVariables, context.stepVariables);
        EXECUTOR.run(this, context.baseUrl, inputs, context.sessionVariables, context.report, context.cookies);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Map<String, ?> variables() {
        return variables;
    }

    public HttpStep withParameters(Map<String, ?> parameters) {
        this.parameters = new LinkedHashMap<>(parameters);
        return this;
    }

    public HttpStep withHeaders(Map<String, String> headers) {
        this.headers = new LinkedHashMap<>(headers);
        return this;
    }

    /** Adds or replaces one header. HTTP header names are case-insensitive. */
    public HttpStep withHeader(String name, String value) {
        Objects.requireNonNull(name, "name");
        Map<String, String> updated = new LinkedHashMap<>(headers);
        updated.keySet().removeIf(name::equalsIgnoreCase);
        updated.put(name, value);
        headers = updated;
        return this;
    }

    public HttpStep withBody(Object body) {
        this.body = body;
        return this;
    }

    /** Sets multipart fields. Prefix file paths with @ to send them as files. */
    public HttpStep withUpload(Map<String, ?> fields) {
        upload = new LinkedHashMap<>(fields);
        return this;
    }

    public HttpStepExtraction extract() {
        extractions.clear();
        return new HttpStepExtraction(this);
    }

    public HttpStepValidation validate() {
        return new HttpStepValidation(this);
    }
}
