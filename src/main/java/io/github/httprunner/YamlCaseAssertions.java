package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.github.httprunner.YamlCaseLoader.*;

final class YamlCaseAssertions {
    private static final Map<String, Comparison> NAMES = new HashMap<>();

    static {
        for (Comparison comparison : Comparison.values()) {
            NAMES.put(TestCaseDefinition.goAssertionName(comparison), comparison);
        }
        aliases(Comparison.EQUAL, "equal", "equals");
        aliases(Comparison.NOT_EQUAL, "not_equal");
        aliases(Comparison.LESS, "less_than");
        aliases(Comparison.LESS_OR_EQUAL, "less_or_equals");
        aliases(Comparison.GREATER, "greater_than");
        aliases(Comparison.GREATER_OR_EQUAL, "greater_or_equals");
        aliases(Comparison.LENGTH_EQUAL, "length_equals", "length_equal");
        aliases(Comparison.LENGTH_LESS, "count_lt", "length_less_than");
        aliases(Comparison.LENGTH_LESS_OR_EQUAL, "count_le", "length_less_or_equals");
        aliases(Comparison.LENGTH_GREATER, "count_gt", "length_greater_than");
        aliases(Comparison.LENGTH_GREATER_OR_EQUAL, "count_ge", "length_greater_or_equals");
        aliases(Comparison.STRING_EQUAL, "string_equals");
    }

    private YamlCaseAssertions() {
    }

    private static void aliases(Comparison comparison, String... names) {
        for (String name : names) {
            NAMES.put(name, comparison);
        }
    }

    static List<StepAssertion> read(JsonNode node, String location) {
        List<StepAssertion> assertions = new ArrayList<>();
        if (node.isMissingNode() || node.isNull()) {
            return assertions;
        }
        array(node, location);
        for (int index = 0; index < node.size(); index++) {
            assertions.add(assertion(node.get(index), location + "[" + index + "]"));
        }
        return assertions;
    }

    static void merge(HttpStep request, JsonNode step, JsonNode api, String stepLocation, String apiLocation) {
        List<StepAssertion> overrides = read(step.path("validate"), stepLocation + ".validate");
        List<StepAssertion> defaults = read(api.path("validate"), apiLocation + ".validate");
        if (!step.hasNonNull("validate") || !api.hasNonNull("validate")) {
            request.assertions.addAll(overrides);
            request.assertions.addAll(defaults);
            return;
        }
        Set<String> checks = new HashSet<>();
        overrides.addAll(defaults);
        for (StepAssertion assertion : overrides) {
            if (checks.add(assertion.expression)) {
                request.assertions.add(assertion);
            }
        }
    }

    private static StepAssertion assertion(JsonNode node, String location) {
        object(node, location);
        if (node.has("check") && node.has("assert") && node.has("expect")) {
            return assertion(text(node.get("assert"), location + ".assert"), node.get("check"),
                    node.get("expect"), node.path("msg"), location);
        }
        if (node.size() == 1) {
            Map.Entry<String, JsonNode> entry = node.properties().iterator().next();
            JsonNode args = array(entry.getValue(), location + "." + entry.getKey());
            if (args.size() == 2 || args.size() == 3) {
                return assertion(entry.getKey(), args.get(0), args.get(1), args.path(2), location);
            }
        }
        throw invalid(location, "expected {check, assert, expect} or {assertion: [check, expect, message?]}");
    }

    private static StepAssertion assertion(String name, JsonNode check, JsonNode expected, JsonNode message,
                                           String location) {
        Comparison comparison = NAMES.get(name);
        if (comparison == null) {
            throw invalid(location, "unknown assertion " + name);
        }
        return new StepAssertion(comparison, expression(text(check, location + ".check")), expected,
                optionalText(message, "", location + ".msg"));
    }

    static String expression(String expression) {
        if (expression.contains("(.*)")) {
            return expression;
        }
        String[] parts = expression.split("\\.", -1);
        for (int index = 0; index < parts.length; index++) {
            String part = parts[index].replaceAll("^\"+|\"+$", "");
            String lower = part.toLowerCase(Locale.ROOT);
            if (lower.startsWith("content-") || lower.equals("user-agent")) {
                parts[index] = "\"" + part + "\"";
            }
        }
        return String.join(".", parts);
    }
}
