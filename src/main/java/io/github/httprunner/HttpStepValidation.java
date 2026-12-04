package io.github.httprunner;

import java.util.Map;

/** Adds assertions in the final stage of an HTTP step. */
public final class HttpStepValidation implements Step {
    final HttpStep request;

    HttpStepValidation(HttpStep request) {
        this.request = request;
    }

    @Override
    public void execute(StepContext context) {
        request.execute(context);
    }

    @Override
    public String name() {
        return request.name();
    }

    @Override
    public Map<String, ?> variables() {
        return request.variables();
    }

    public HttpStepValidation assertEqual(String expression, Object expected, String message) {
        return addAssertion(Comparison.EQUAL, expression, expected, message);
    }

    public HttpStepValidation assertNotEqual(String expression, Object expected, String message) {
        return addAssertion(Comparison.NOT_EQUAL, expression, expected, message);
    }

    public HttpStepValidation assertGreater(String expression, Object expected, String message) {
        return addAssertion(Comparison.GREATER, expression, expected, message);
    }

    public HttpStepValidation assertLess(String expression, Object expected, String message) {
        return addAssertion(Comparison.LESS, expression, expected, message);
    }

    public HttpStepValidation assertGreaterOrEqual(String expression, Object expected, String message) {
        return addAssertion(Comparison.GREATER_OR_EQUAL, expression, expected, message);
    }

    public HttpStepValidation assertLessOrEqual(String expression, Object expected, String message) {
        return addAssertion(Comparison.LESS_OR_EQUAL, expression, expected, message);
    }

    public HttpStepValidation assertContains(String expression, Object expected, String message) {
        return addAssertion(Comparison.CONTAINS, expression, expected, message);
    }

    public HttpStepValidation assertTypeMatch(String expression, Object expected, String message) {
        return addAssertion(Comparison.TYPE_MATCH, expression, expected, message);
    }

    public HttpStepValidation assertRegexp(String expression, Object expected, String message) {
        return addAssertion(Comparison.REGEXP, expression, expected, message);
    }

    public HttpStepValidation assertStartsWith(String expression, Object expected, String message) {
        return addAssertion(Comparison.STARTS_WITH, expression, expected, message);
    }

    public HttpStepValidation assertEndsWith(String expression, Object expected, String message) {
        return addAssertion(Comparison.ENDS_WITH, expression, expected, message);
    }

    public HttpStepValidation assertLengthEqual(String expression, Object expected, String message) {
        return addAssertion(Comparison.LENGTH_EQUAL, expression, expected, message);
    }

    public HttpStepValidation assertContainedBy(String expression, Object expected, String message) {
        return addAssertion(Comparison.CONTAINED_BY, expression, expected, message);
    }

    public HttpStepValidation assertLengthLessThan(String expression, Object expected, String message) {
        return addAssertion(Comparison.LENGTH_LESS, expression, expected, message);
    }

    public HttpStepValidation assertStringEqual(String expression, Object expected, String message) {
        return addAssertion(Comparison.STRING_EQUAL, expression, expected, message);
    }

    public HttpStepValidation assertEqualFold(String expression, Object expected, String message) {
        return addAssertion(Comparison.EQUAL_FOLD, expression, expected, message);
    }

    public HttpStepValidation assertLengthLessOrEquals(String expression, Object expected, String message) {
        return addAssertion(Comparison.LENGTH_LESS_OR_EQUAL, expression, expected, message);
    }

    public HttpStepValidation assertLengthGreaterThan(String expression, Object expected, String message) {
        return addAssertion(Comparison.LENGTH_GREATER, expression, expected, message);
    }

    public HttpStepValidation assertLengthGreaterOrEquals(String expression, Object expected, String message) {
        return addAssertion(Comparison.LENGTH_GREATER_OR_EQUAL, expression, expected, message);
    }

    private HttpStepValidation addAssertion(Comparison comparison, String expression, Object expected, String message) {
        request.assertions.add(new StepAssertion(comparison, expression, expected, message));
        return this;
    }
}
