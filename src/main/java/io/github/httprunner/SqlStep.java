package io.github.httprunner;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** A JDBC step whose result can be used for extraction and validation. */
public final class SqlStep implements Step {
    public static SqlStep.Builder of(String name) {
        return new SqlStep.Builder(name);
    }

    private static final SqlStepExecutor EXECUTOR = new SqlStepExecutor();

    enum Operation { AUTO, QUERY, UPDATE }

    public static final class Builder {
        private final StepBuilder step;

        Builder(String name) {
            step = new StepBuilder(name);
        }

        public Builder withVariables(Map<String, ?> variables) {
            step.withVariables(variables);
            return this;
        }

        /** Runs a query using the case data source. The result contains a rows array. */
        public SqlStep query(String statement, Object... parameters) {
            return step.sqlQuery(null, statement, parameters);
        }

        /** Runs INSERT, UPDATE or DELETE using the case data source and returns affectedRows. */
        public SqlStep update(String statement, Object... parameters) {
            return step.sqlUpdate(null, statement, parameters);
        }
    }

    final String name;
    final Map<String, ?> variables;
    final DataSource dataSource;
    final Operation operation;
    final String statement;
    final Object[] parameters;
    final Map<String, String> extractions = new LinkedHashMap<>();
    final List<StepAssertion> assertions = new ArrayList<>();

    SqlStep(String name, Map<String, ?> variables, DataSource dataSource, Operation operation,
            String statement, Object[] parameters) {
        this.name = name;
        this.variables = variables;
        this.dataSource = dataSource;
        this.operation = operation;
        this.statement = Objects.requireNonNull(statement, "statement");
        this.parameters = parameters == null ? new Object[] { null } : parameters.clone();
    }

    @Override
    public void execute(StepContext context) {
        EXECUTOR.run(this, context.dataSource, context.stepVariables, context.sessionVariables,
                context.report);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Map<String, ?> variables() {
        return variables;
    }

    public Extraction extract() {
        extractions.clear();
        return new Extraction(this);
    }

    public Validation validate() {
        return new Validation(this);
    }

    public static final class Extraction implements Step {
        final SqlStep sql;

        private Extraction(SqlStep sql) {
            this.sql = sql;
        }

        @Override
        public void execute(StepContext context) {
            sql.execute(context);
        }

        @Override
        public String name() {
            return sql.name();
        }

        @Override
        public Map<String, ?> variables() {
            return sql.variables();
        }

        public Extraction withJmesPath(String expression, String variable) {
            sql.extractions.put(variable, expression);
            return this;
        }

        public Validation validate() {
            return sql.validate();
        }
    }

    public static final class Validation implements Step {
        final SqlStep sql;

        private Validation(SqlStep sql) {
            this.sql = sql;
        }

        @Override
        public void execute(StepContext context) {
            sql.execute(context);
        }

        @Override
        public String name() {
            return sql.name();
        }

        @Override
        public Map<String, ?> variables() {
            return sql.variables();
        }

        public Validation assertEqual(String expression, Object expected, String message) {
            sql.assertions.add(new StepAssertion(Comparison.EQUAL, expression, expected, message));
            return this;
        }

        public Validation assertLengthEqual(String expression, Object expected, String message) {
            sql.assertions.add(new StepAssertion(Comparison.LENGTH_EQUAL, expression, expected, message));
            return this;
        }
    }
}
