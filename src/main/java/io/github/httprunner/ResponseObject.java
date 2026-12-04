package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.NumericNode;
import io.burt.jmespath.JmesPathException;
import io.burt.jmespath.jackson.JacksonRuntime;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static io.github.httprunner.Variables.JSON;

final class ResponseObject {
    enum Equality { GO_COMPATIBLE, EXACT }

    interface Selector {
        JsonNode select(String expression, Variables variables, boolean extracting);
    }

    private final String name;
    private final Map<String, String> extractions;
    private final List<StepAssertion> assertions;
    private final Map<String, JsonNode> stepValues;
    private final List<JsonNode> expectedValues;

    ResponseObject(String name, Map<String, String> extractions, List<StepAssertion> assertions,
               Map<String, JsonNode> stepValues) {
        this.name = name;
        this.extractions = extractions;
        this.assertions = assertions;
        this.stepValues = stepValues;
        Variables variables = new Variables(stepValues);
        expectedValues = assertions.stream().map(assertion -> variables.resolve(assertion.expected))
                .collect(Collectors.toList());
    }

    void extractAndValidate(JsonNode result, Map<String, JsonNode> session, Selector selector, Equality equality) {
        Variables variables = new Variables(stepValues);
        Map<String, JsonNode> extracted = new LinkedHashMap<>();
        extractions.forEach((name, expression) -> {
            JsonNode value = selector.select(expression, variables, true);
            extracted.put(name, value);
        });
        session.putAll(extracted);
        extracted.putAll(stepValues);
        Variables validationVariables = new Variables(extracted);
        for (int index = 0; index < assertions.size(); index++) {
            StepAssertion assertion = assertions.get(index);
            JsonNode actual = selector.select(assertion.expression, validationVariables, false);
            JsonNode expected = expectedValues.get(index);
            boolean matches = equality == Equality.EXACT && assertion.comparison == Comparison.EQUAL
                    ? actual.equals(ResponseObject::compareValues, expected) : assertion.comparison.matches(actual, expected);
            if (!matches) {
                throw failure(assertion, actual, expected);
            }
        }
    }

    private static int compareValues(JsonNode left, JsonNode right) {
        if (left instanceof NumericNode && right instanceof NumericNode
                && !((NumericNode) left).isNaN() && !((NumericNode) right).isNaN()) {
            return left.decimalValue().compareTo(right.decimalValue());
        }
        int typeOrder = left.getNodeType().compareTo(right.getNodeType());
        return typeOrder != 0 ? typeOrder : left.toString().compareTo(right.toString());
    }

    private AssertionError failure(StepAssertion assertion, JsonNode actual, JsonNode expected) {
        String expectedText = Variables.asText(expected);
        String actualText = Variables.asText(actual);
        String detail = "";
        if (expectedText.equals(actualText)) {
            if (expected.isTextual() && !actual.isTextual()) {
                expectedText = JSON.getNodeFactory().textNode(expectedText).toString();
            } else if (actual.isTextual() && !expected.isTextual()) {
                actualText = JSON.getNodeFactory().textNode(actualText).toString();
            } else if (actual.isContainerNode() && expected.toString().equals(actual.toString())) {
                detail = " (nested JSON value types differ)";
            }
        }
        String comparison = assertion.comparison == Comparison.EQUAL ? "" : " " + assertion.comparison;
        return new AssertionError(name + " / " + assertion.message
                + " (" + assertion.expression + "): expected " + expectedText
                + ", actual " + actualText + comparison + detail);
    }

    static JsonNode search(JacksonRuntime runtime, String expression, JsonNode result) {
        try {
            JsonNode value = runtime.compile(expression).search(result);
            return value == null || value.isMissingNode() ? NullNode.getInstance() : value;
        } catch (JmesPathException error) {
            throw new IllegalArgumentException("Invalid JMESPath expression");
        }
    }
}
