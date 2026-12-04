package io.github.httprunner;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/** File representation shared by the JSON and YAML exporters. */
final class TestCaseDefinition {
    public final ConfigDefinition config;
    public final List<StepDefinition> teststeps = new ArrayList<>();

    TestCaseDefinition(TestCase testCase, Function<TestCase, Object> reference) {
        config = new ConfigDefinition(testCase.config.get());
        for (Step step : testCase.steps) {
            teststeps.add(new StepDefinition(unwrap(step), reference));
        }
    }

    static TestCaseDefinition inline(TestCase testCase) {
        return new TestCaseDefinition(testCase, TestCaseDefinition::inline);
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private static final class ConfigDefinition {
        @JsonInclude(JsonInclude.Include.ALWAYS)
        public final String name;
        @JsonProperty("base_url")
        @JsonInclude(JsonInclude.Include.ALWAYS)
        public final String baseUrl;
        public final Map<String, ?> variables;
        @JsonProperty("export")
        public final List<String> exports;
        public final String parameterSource;
        public final Boolean dataSourceOmitted;

        ConfigDefinition(Config config) {
            name = config.name;
            baseUrl = config.baseUrl;
            variables = config.variables;
            exports = config.exports;
            parameterSource = config.parameterSource();
            dataSourceOmitted = config.dataSource == null ? null : true;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private static final class StepDefinition {
        @JsonInclude(JsonInclude.Include.ALWAYS)
        public final String name;
        public final Map<String, ?> variables;
        public RequestDefinition request;
        public Map<String, Object> api;
        public Object testcase;
        @JsonProperty("export")
        public List<String> exports;
        public Map<String, String> extract;
        public List<Map<String, List<Object>>> validate;
        public String type;
        public String operation;
        public String statement;
        public Object[] parameters;
        public Boolean dataSourceOmitted;
        public Boolean functionOmitted;
        public Boolean implementationOmitted;

        StepDefinition(Step step, Function<TestCase, Object> reference) {
            name = step.name();
            variables = step.variables();
            if (step instanceof HttpStep) {
                HttpStep http = (HttpStep) step;
                if (http.apiVariables.isEmpty()) {
                    request = new RequestDefinition(http);
                } else {
                    api = new LinkedHashMap<>();
                    api.put("variables", http.apiVariables);
                    api.put("request", new RequestDefinition(http));
                }
                extract = http.extractions;
                validate = validators(http.assertions);
            } else if (step instanceof ReferenceStep) {
                ReferenceStep ref = (ReferenceStep) step;
                testcase = reference.apply(ref.child);
                exports = ref.exports;
            } else if (step instanceof SqlStep) {
                SqlStep sql = (SqlStep) step;
                type = "sql";
                operation = sql.operation.name();
                statement = sql.statement;
                parameters = sql.parameters;
                dataSourceOmitted = sql.dataSource == null ? null : true;
                extract = sql.extractions;
                validate = validators(sql.assertions);
            } else if (step instanceof FunctionStep) {
                type = "function";
                functionOmitted = true;
            } else {
                type = "custom";
                implementationOmitted = true;
            }
        }
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private static final class RequestDefinition {
        public final String method;
        @JsonInclude(JsonInclude.Include.ALWAYS)
        public final String url;
        public final Map<String, String> headers;
        public final Map<String, ?> params;
        public final Map<String, String> cookies;
        public final Map<String, ?> upload;
        public final BigDecimal timeout;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public final Object body;

        RequestDefinition(HttpStep request) {
            method = request.method;
            url = request.path;
            headers = request.headers;
            params = request.parameters;
            cookies = request.cookies;
            upload = request.upload;
            timeout = request.timeoutMillis == 0 ? null : BigDecimal.valueOf(request.timeoutMillis, 3);
            body = request.body;
        }
    }

    private static Step unwrap(Step step) {
        if (step instanceof HttpStepExtraction) {
            return ((HttpStepExtraction) step).request;
        }
        if (step instanceof HttpStepValidation) {
            return ((HttpStepValidation) step).request;
        }
        if (step instanceof SqlStep.Extraction) {
            return ((SqlStep.Extraction) step).sql;
        }
        if (step instanceof SqlStep.Validation) {
            return ((SqlStep.Validation) step).sql;
        }
        return step;
    }

    private static List<Map<String, List<Object>>> validators(List<StepAssertion> assertions) {
        List<Map<String, List<Object>>> checks = new ArrayList<>();
        for (StepAssertion assertion : assertions) {
            List<Object> operands = new ArrayList<>();
            operands.add(assertion.expression);
            operands.add(assertion.expected);
            if (assertion.message != null) {
                operands.add(assertion.message);
            }
            checks.add(Collections.singletonMap(goAssertionName(assertion.comparison), operands));
        }
        return checks;
    }

    static String goAssertionName(Comparison comparison) {
        switch (comparison) {
            case EQUAL: return "eq";
            case NOT_EQUAL: return "ne";
            case GREATER: return "gt";
            case LESS: return "lt";
            case GREATER_OR_EQUAL: return "ge";
            case LESS_OR_EQUAL: return "le";
            case CONTAINS: return "contains";
            case CONTAINED_BY: return "contained_by";
            case TYPE_MATCH: return "type_match";
            case REGEXP: return "regex_match";
            case STARTS_WITH: return "startswith";
            case ENDS_WITH: return "endswith";
            case STRING_EQUAL: return "str_eq";
            case EQUAL_FOLD: return "equal_fold";
            case LENGTH_EQUAL: return "len_eq";
            case LENGTH_LESS: return "len_lt";
            case LENGTH_LESS_OR_EQUAL: return "len_le";
            case LENGTH_GREATER: return "len_gt";
            case LENGTH_GREATER_OR_EQUAL: return "len_ge";
            default: throw new AssertionError(comparison);
        }
    }

}
