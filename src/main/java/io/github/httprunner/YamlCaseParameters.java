package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.github.httprunner.YamlCaseLoader.*;

final class YamlCaseParameters {
    private static final Pattern CSV = Pattern.compile("\\$\\{parameterize\\(([^)]+)\\)\\}");

    private YamlCaseParameters() {
    }

    static void configure(Config config, JsonNode definition, Path root, String location) {
        List<Map<String, Object>> combinations = combinations(definition, config.variables, root, location);
        if (combinations.isEmpty()) {
            return;
        }
        ExecutionParameters[] rows = new ExecutionParameters[combinations.size()];
        for (int index = 0; index < rows.length; index++) {
            ExecutionParameters row = ExecutionParameters.named("row " + (index + 1));
            combinations.get(index).forEach(row::with);
            rows[index] = row;
        }
        config.withParameters(rows);
    }

    static List<Map<String, Object>> combinations(JsonNode definition, Map<String, ?> variables,
                                                   Path root, String location) {
        JsonNode parameters = definition.path("parameters");
        if (parameters.isMissingNode() || parameters.isNull()) {
            return Collections.emptyList();
        }
        object(parameters, location + ".parameters");
        if (parameters.isEmpty()) {
            return Collections.emptyList();
        }

        int limit = iterationLimit(definition.path("parameters_setting"), location + ".parameters_setting");
        List<List<Map<String, ?>>> groups = new ArrayList<>();
        long combinations = 1;
        for (Map.Entry<String, JsonNode> parameter : parameters.properties()) {
            String key = parameter.getKey();
            String source = location + ".parameters." + key;
            String[] names = key.split("-", -1);
            List<Map<String, ?>> group = rows(names, parameter.getValue(), variables, root, source);
            if (group.isEmpty()) {
                throw invalid(source, "expected at least one parameter row");
            }
            groups.add(group);
            combinations = Math.min(combinations * group.size(), (long) Integer.MAX_VALUE + 1);
        }
        if (limit <= 0 && combinations > Integer.MAX_VALUE) {
            throw invalid(location + ".parameters", "too many combinations; set parameters_setting.limit");
        }

        int count = limit > 0 ? limit : (int) combinations;
        List<Map<String, Object>> rows = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int position = (int) (index % combinations);
            Map<String, Object> values = new LinkedHashMap<>();
            for (int groupIndex = groups.size() - 1; groupIndex >= 0; groupIndex--) {
                List<Map<String, ?>> group = groups.get(groupIndex);
                values.putAll(group.get(position % group.size()));
                position /= group.size();
            }
            rows.add(values);
        }
        return rows;
    }

    static String label(Map<String, Object> parameters) {
        return new TreeMap<>(parameters).values().stream()
                .map(value -> Variables.formatGoValue(Variables.JSON.valueToTree(value)))
                .collect(Collectors.joining("-"));
    }

    private static int iterationLimit(JsonNode settings, String location) {
        if (settings.isMissingNode() || settings.isNull()) {
            return 0;
        }
        fields(settings, location, "pick_order", "limit");
        String order = optionalText(settings.path("pick_order"), "", location + ".pick_order");
        if (!order.isEmpty() && !"sequential".equals(order)) {
            throw invalid(location + ".pick_order", "only sequential iteration is supported");
        }
        JsonNode limit = settings.path("limit");
        if (limit.isMissingNode() || limit.isNull()) {
            return 0;
        }
        if (!limit.isIntegralNumber() || !limit.canConvertToInt()) {
            throw invalid(location + ".limit", "expected an integer");
        }
        return limit.intValue();
    }

    private static List<Map<String, ?>> rows(String[] names, JsonNode group, Map<String, ?> variables,
                                              Path root, String location) {
        List<Map<String, ?>> rows = new ArrayList<>();
        if (group.isTextual()) {
            Matcher csv = CSV.matcher(group.textValue());
            if (!csv.matches()) {
                throw invalid(location, "expected a sequence or ${parameterize(file.csv)}");
            }
            String path = csv.group(1).trim();
            if (path.indexOf('$') >= 0) {
                path = new Variables(Variables.resolveConfig(variables, Collections.emptyMap())).resolveText(path);
            }
            for (ExecutionParameters row : ParameterCsv.read(root.resolve(path), names[0], names)) {
                rows.add(row.values);
            }
            return rows;
        }
        array(group, location);
        for (int index = 0; index < group.size(); index++) {
            JsonNode row = group.get(index);
            String rowLocation = location + "[" + index + "]";
            Map<String, Object> values = new LinkedHashMap<>();
            if (row.isObject()) {
                for (String name : names) {
                    if (!row.has(name)) {
                        throw invalid(rowLocation, "missing parameter " + name);
                    }
                    values.put(name, row.get(name));
                }
            } else if (row.isArray() && row.size() == names.length) {
                for (int column = 0; column < names.length; column++) {
                    values.put(names[column], row.get(column));
                }
            } else if (!row.isArray() && names.length == 1) {
                values.put(names[0], row);
            } else {
                throw invalid(rowLocation, "parameter count must match the column names");
            }
            rows.add(values);
        }
        return rows;
    }
}
