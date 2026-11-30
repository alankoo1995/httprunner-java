package io.github.httprunner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public abstract class Step {
    final String name;
    final Map<String, ?> variables;

    private Step(Draft draft) {
        name = draft.name;
        variables = draft.variables;
    }

    public static Draft newStep(String name) {
        return new Draft(name);
    }

    public static final class Draft {
        private final String name;
        private Map<String, ?> variables = Collections.emptyMap();

        private Draft(String name) {
            this.name = Objects.requireNonNull(name);
        }

        public Draft withVariables(Map<String, ?> variables) {
            this.variables = new LinkedHashMap<>(variables);
            return this;
        }

        public HttpStep GET(String path) {
            return new HttpStep(this, "GET", path);
        }

        public HttpStep POST(String path) {
            return new HttpStep(this, "POST", path);
        }

        public HttpStep PUT(String path) {
            return new HttpStep(this, "PUT", path);
        }

        public HttpStep PATCH(String path) {
            return new HttpStep(this, "PATCH", path);
        }

        public HttpStep DELETE(String path) {
            return new HttpStep(this, "DELETE", path);
        }

        public HttpStep HEAD(String path) {
            return new HttpStep(this, "HEAD", path);
        }

        public HttpStep OPTIONS(String path) {
            return new HttpStep(this, "OPTIONS", path);
        }

        public ReferenceStep callRefCase(TestCase child) {
            return new ReferenceStep(this, child);
        }
    }

    public static final class HttpStep extends Step {
        final String method;
        final String path;
        Map<String, ?> parameters = Collections.emptyMap();
        Map<String, String> headers = Collections.emptyMap();
        Object body;
        final Map<String, String> extractions = new LinkedHashMap<>();
        final List<Equality> assertions = new ArrayList<>();

        private HttpStep(Draft draft, String method, String path) {
            super(draft);
            this.method = method;
            this.path = Objects.requireNonNull(path);
        }

        public HttpStep withParameters(Map<String, ?> parameters) {
            this.parameters = new LinkedHashMap<>(parameters);
            return this;
        }

        public HttpStep withHeaders(Map<String, String> headers) {
            this.headers = new LinkedHashMap<>(headers);
            return this;
        }

        public HttpStep withBody(Object body) {
            this.body = body;
            return this;
        }

        public HttpStep extract() {
            return this;
        }

        public HttpStep withJmesPath(String expression, String variable) {
            extractions.put(variable, expression);
            return this;
        }

        public HttpStep validate() {
            return this;
        }

        public HttpStep assertEqual(String expression, Object expected, String message) {
            assertions.add(new Equality(expression, expected, message));
            return this;
        }
    }

    public static final class ReferenceStep extends Step {
        final TestCase child;
        List<String> exports = Collections.emptyList();

        private ReferenceStep(Draft draft, TestCase child) {
            super(draft);
            this.child = Objects.requireNonNull(child);
        }

        public ReferenceStep export(String... names) {
            exports = Arrays.asList(names.clone());
            return this;
        }
    }

    static final class Equality {
        final String expression;
        final Object expected;
        final String message;

        private Equality(String expression, Object expected, String message) {
            this.expression = expression;
            this.expected = expected;
            this.message = message;
        }
    }
}
