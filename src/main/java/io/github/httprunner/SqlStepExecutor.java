package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.burt.jmespath.jackson.JacksonRuntime;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.temporal.TemporalAccessor;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static io.github.httprunner.Variables.JSON;

final class SqlStepExecutor {
    private final JacksonRuntime jmesPath = new JacksonRuntime();

    void run(SqlStep step, DataSource defaultDataSource, Map<String, JsonNode> stepValues, Map<String, JsonNode> session,
             Report report) {
        ResponseObject response = new ResponseObject(step.name, step.extractions, step.assertions, stepValues);
        DataSource dataSource = step.dataSource == null ? defaultDataSource : step.dataSource;
        if (dataSource == null) {
            throw new IllegalStateException("Configure a JDBC data source with Config.withDataSource");
        }
        ObjectNode result = execute(step, dataSource, new Variables(stepValues));
        String summary = result.has("rows")
                ? "返回行数 " + result.get("rows").size() : "受影响行数 " + result.get("affectedRows").intValue();
        report.attach("SQL 响应", summary);
        response.extractAndValidate(result, session, (expression, values, extracting) -> select(expression, result, values, extracting),
                ResponseObject.Equality.EXACT);
    }

    private JsonNode select(String expression, JsonNode result, Variables variables, boolean extracting) {
        if (!extracting && expression.startsWith("$")) {
            return variables.resolve(expression);
        }
        return ResponseObject.search(jmesPath, variables.resolveText(expression), result);
    }

    private static ObjectNode execute(SqlStep step, DataSource dataSource, Variables variables) {
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            try {
                ObjectNode result = execute(connection, step, variables);
                if (!autoCommit) {
                    connection.commit();
                }
                return result;
            } catch (RuntimeException | SQLException error) {
                rollback(connection, autoCommit, error);
                throw error;
            }
        } catch (SQLException error) {
            throw sqlFailure(step.operation.name(), error);
        }
    }

    private static ObjectNode execute(Connection connection, SqlStep step, Variables variables) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(step.statement)) {
            bind(statement, step.parameters, variables);
            ObjectNode result = JSON.createObjectNode();
            switch (step.operation) {
                case QUERY:
                    readRows(statement.executeQuery(), result.putArray("rows"));
                    break;
                case UPDATE:
                    result.put("affectedRows", statement.executeUpdate());
                    break;
                case AUTO:
                    if (statement.execute()) {
                        readRows(statement.getResultSet(), result.putArray("rows"));
                    } else {
                        result.put("affectedRows", statement.getUpdateCount());
                    }
                    break;
                default:
                    throw new AssertionError(step.operation);
            }
            return result;
        }
    }

    private static void rollback(Connection connection, boolean autoCommit, Exception failure) {
        if (!autoCommit) {
            try {
                connection.rollback();
            } catch (SQLException error) {
                failure.addSuppressed(sqlFailure("ROLLBACK", error));
            }
        }
    }

    private static IllegalStateException sqlFailure(String operation, SQLException error) {
        return new IllegalStateException("SQL " + operation + " failed (SQLState " + error.getSQLState()
                + ", vendor code " + error.getErrorCode() + ")", error);
    }

    private static void bind(PreparedStatement statement, Object[] parameters, Variables variables)
            throws SQLException {
        for (int index = 0; index < parameters.length; index++) {
            Object parameter = parameters[index];
            if (parameter instanceof String || parameter instanceof JsonNode) {
                parameter = jdbcValue(variables.resolve(parameter));
            }
            statement.setObject(index + 1, parameter);
        }
    }

    private static Object jdbcValue(JsonNode value) {
        if (value.isNull()) {
            return null;
        }
        if (value.isNumber()) {
            return value.numberValue();
        }
        if (value.isBoolean()) {
            return value.booleanValue();
        }
        return Variables.asText(value);
    }

    private static void readRows(ResultSet result, ArrayNode rows) throws SQLException {
        try (ResultSet openResult = result) {
            ResultSetMetaData metadata = openResult.getMetaData();
            String[] labels = new String[metadata.getColumnCount()];
            Set<String> seen = new HashSet<>();
            for (int index = 0; index < labels.length; index++) {
                labels[index] = metadata.getColumnLabel(index + 1);
                if (!seen.add(labels[index])) {
                    throw new IllegalArgumentException("SQL query column labels must be unique; use AS aliases");
                }
            }
            while (openResult.next()) {
                ObjectNode row = rows.addObject();
                for (int index = 0; index < labels.length; index++) {
                    row.set(labels[index], columnValue(openResult.getObject(index + 1)));
                }
            }
        }
    }

    private static JsonNode columnValue(Object value) {
        if (value instanceof java.util.Date || value instanceof TemporalAccessor) {
            return JSON.getNodeFactory().textNode(value.toString());
        }
        try {
            return JSON.valueToTree(value);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Unsupported SQL column value type " + value.getClass().getSimpleName());
        }
    }
}
