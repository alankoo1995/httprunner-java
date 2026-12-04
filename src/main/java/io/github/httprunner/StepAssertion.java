package io.github.httprunner;

final class StepAssertion {
    final Comparison comparison;
    final String expression;
    final Object expected;
    final String message;

    StepAssertion(Comparison comparison, String expression, Object expected, String message) {
        this.comparison = comparison;
        this.expression = expression;
        this.expected = expected;
        this.message = message;
    }
}
