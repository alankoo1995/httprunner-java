package io.github.httprunner;

import java.util.Map;

/** Adds response extractions before optional validation. */
public final class HttpStepExtraction implements Step {
    final HttpStep request;

    HttpStepExtraction(HttpStep request) {
        this.request = request;
    }

    public HttpStepExtraction withJmesPath(String expression, String variable) {
        request.extractions.put(variable, expression);
        return this;
    }

    public HttpStepValidation validate() {
        return request.validate();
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

}
