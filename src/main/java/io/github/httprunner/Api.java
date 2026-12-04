package io.github.httprunner;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

/** A reusable definition of one HTTP request and its response checks. */
public final class Api implements IAPI {
    private final HttpStep definition;

    public Api(HttpStep definition) {
        this.definition = Objects.requireNonNull(definition).copy(definition.name(), definition.variables());
    }

    public Api(HttpStepExtraction definition) {
        this(definition.request);
    }

    public Api(HttpStepValidation definition) {
        this(definition.request);
    }

    /** Loads a reusable API definition from a .yaml, .yml or .json file. */
    public static Api fromPath(Path path) {
        return TestCaseYaml.fileLoader().fileApi(path);
    }

    @Override
    public Api toApi() {
        return this;
    }

    HttpStep step(String name, Map<String, ?> variables) {
        return definition.copy(definition.goWireFormat && name.isEmpty() ? definition.name() : name, variables);
    }
}
