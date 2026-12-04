package io.github.httprunner;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class StepBuilder {
    private final String name;
    private Map<String, ?> variables = Collections.emptyMap();

    StepBuilder(String name) {
        this.name = Objects.requireNonNull(name);
    }

    public StepBuilder withVariables(Map<String, ?> variables) {
        this.variables = new LinkedHashMap<>(variables);
        return this;
    }

    public HttpStep get(String path) {
        return new HttpStep(name, variables, "GET", path);
    }

    public HttpStep post(String path) {
        return new HttpStep(name, variables, "POST", path);
    }

    public HttpStep put(String path) {
        return new HttpStep(name, variables, "PUT", path);
    }

    public HttpStep patch(String path) {
        return new HttpStep(name, variables, "PATCH", path);
    }

    public HttpStep delete(String path) {
        return new HttpStep(name, variables, "DELETE", path);
    }

    public HttpStep head(String path) {
        return new HttpStep(name, variables, "HEAD", path);
    }

    public HttpStep options(String path) {
        return new HttpStep(name, variables, "OPTIONS", path);
    }

    /**
     * Runs a JDBC query. Parameters bind to {@code ?} in order and may reference session variables.
     * The result contains {@code rows}, an array of objects keyed by JDBC column label.
     */
    public SqlStep sqlQuery(DataSource dataSource, String statement, Object... parameters) {
        return new SqlStep(name, variables, dataSource, SqlStep.Operation.QUERY, statement, parameters);
    }

    /**
     * Runs a JDBC INSERT, UPDATE or DELETE and returns the affected row count as {@code affectedRows}.
     * Each step owns its connection. It commits the statement before extraction and assertions.
     */
    public SqlStep sqlUpdate(DataSource dataSource, String statement, Object... parameters) {
        return new SqlStep(name, variables, dataSource, SqlStep.Operation.UPDATE, statement, parameters);
    }

    public ReferenceStep callRefCase(ITestCase child) {
        return new ReferenceStep(name, variables, child.getTestCase());
    }

    public HttpStep callRefApi(Path path) {
        return callRefApi(Api.fromPath(path));
    }

    public HttpStep callRefApi(IAPI source) {
        return source.toApi().step(name, variables);
    }
}
