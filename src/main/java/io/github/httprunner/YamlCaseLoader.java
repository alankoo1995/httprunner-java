package io.github.httprunner;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.MissingNode;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

final class YamlCaseLoader implements TestCaseYamlLoader {
    private static final Logger LOG = Logger.getLogger(YamlCaseLoader.class.getName());
    private final ObjectReader reader;

    YamlCaseLoader(ObjectReader reader) {
        this.reader = reader;
    }

    @Override
    public TestCase fromYaml(String yaml) {
        return new Load(projectRoot(Paths.get("").toAbsolutePath())).testCase(parse(yaml, "YAML", reader, "YAML"), "YAML");
    }

    @Override
    public TestCase fromYaml(Path path) {
        return fromYaml(path, null);
    }

    TestCase fromYaml(Path path, DataSource dataSource) {
        Path absolute = path.toAbsolutePath().normalize();
        return new Load(projectRoot(absolute.getParent()), dataSource).fileCase(absolute);
    }

    List<TestCase> load(Path... paths) {
        List<TestCase> cases = new ArrayList<>();
        for (Path path : paths) {
            discover(path, cases, true);
        }
        if (cases.isEmpty()) {
            throw invalid("test cases", "no valid .yaml, .yml or .json cases found");
        }
        return Collections.unmodifiableList(cases);
    }

    private void discover(Path path, List<TestCase> cases, boolean root) {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            List<Path> children = new ArrayList<>();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
                stream.forEach(children::add);
            } catch (IOException | DirectoryIteratorException error) {
                throw new IllegalArgumentException("Cannot list test cases in " + path, error);
            }
            Collections.sort(children);
            for (Path child : children) {
                if (!root || !child.getFileName().toString().startsWith(".")
                        || !Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                    discover(child, cases, false);
                }
            }
        } else if (isDefinition(path)) {
            try {
                cases.add(fromYaml(path));
            } catch (IllegalArgumentException error) {
                LOG.warning("Skipping test case " + path + ": " + error.getMessage());
            }
        }
    }

    Api fileApi(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        JsonNode definition = new Load(projectRoot(absolute.getParent())).read(absolute);
        return new Api(apiStep(definition, MissingNode.getInstance(), "", Collections.emptyMap(),
                Collections.emptyMap(), 0, absolute.toString(), absolute.toString()));
    }

    private static boolean isDefinition(Path path) {
        Path filename = path.getFileName();
        if (filename == null) {
            return false;
        }
        String name = filename.toString();
        return name.endsWith(".yaml") || name.endsWith(".yml") || name.endsWith(".json");
    }

    private static JsonNode parse(String content, String location, ObjectReader reader, String format) {
        try {
            return object(reader.readTree(content.startsWith("\ufeff") ? content.substring(1) : content), location);
        } catch (IOException error) {
            throw new IllegalArgumentException(location + ": invalid " + format, error);
        }
    }

    private static Path projectRoot(Path directory) {
        for (Path parent = directory; parent != null; parent = parent.getParent()) {
            if (Files.isRegularFile(parent.resolve("proj.json"))
                    || Files.isRegularFile(parent.resolve("debugtalk.py"))
                    || Files.isRegularFile(parent.resolve("debugtalk.go"))
                    || Files.isRegularFile(parent.resolve("debugtalk.bin"))) {
                return parent;
            }
        }
        return directory;
    }

    private final class Load {
        private final Path root;
        private final DataSource dataSource;
        private final Set<Path> activeFiles = new LinkedHashSet<>();

        Load(Path root) {
            this(root, null);
        }

        Load(Path root, DataSource dataSource) {
            this.root = root;
            this.dataSource = dataSource;
        }

        TestCase fileCase(Path path) {
            Path file;
            try {
                file = path.toRealPath();
            } catch (IOException error) {
                throw new IllegalArgumentException("Cannot read test case " + path, error);
            }
            if (!activeFiles.add(file)) {
                throw invalid(file.toString(), "cyclic testcase reference " + activeFiles);
            }
            try {
                return testCase(read(file), file.toString());
            } finally {
                activeFiles.remove(file);
            }
        }

        private JsonNode read(Path file) {
            if (!isDefinition(file)) {
                throw invalid(file.toString(), "expected .yaml, .yml or .json");
            }
            try {
                String content = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                if (file.getFileName().toString().endsWith(".json")) {
                    return parse(content, file.toString(),
                            Variables.JSON.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS), "JSON");
                }
                return parse(content, file.toString(), reader, "YAML");
            } catch (IOException error) {
                throw new IllegalArgumentException("Cannot read " + file, error);
            }
        }

        TestCase testCase(JsonNode document, String location) {
            fields(document, location, "config", "teststeps");
            JsonNode configNode = document.path("config");
            if (!configNode.isMissingNode() && !configNode.isNull()) {
                fields(configNode, location + ".config", "name", "base_url", "headers", "variables", "environs",
                        "export", "parameters", "parameters_setting", "request_timeout", "path", "weight", "dataSourceOmitted");
            }
            Config config = config(configNode, location + ".config");
            Map<String, String> headers = strings(configNode.path("headers"), location + ".config.headers");
            long requestTimeout = timeout(configNode.path("request_timeout"), location + ".config.request_timeout");
            JsonNode definitions = array(document.path("teststeps"), location + ".teststeps");
            List<Step> steps = new ArrayList<>(definitions.size());
            for (int index = 0; index < definitions.size(); index++) {
                String stepLocation = location + ".teststeps[" + index + "]";
                JsonNode definition = definitions.get(index);
                Step step = step(definition, headers, requestTimeout, stepLocation);
                addExecutions(steps, step, definition, config.variables, stepLocation);
            }
            return TestCase.of(config, steps.toArray(new Step[0]));
        }

        private Config config(JsonNode node, String location) {
            String name = optionalText(node.path("name"), "please input testcase name", location + ".name");
            String base = optionalText(node.path("base_url"), "", location + ".base_url");
            Map<String, Object> variables = values(node.path("variables"), location + ".variables");
            Map<String, String> environs = strings(node.path("environs"), location + ".environs");
            if (!environs.getOrDefault("base_url", "").isEmpty()) {
                base = environs.get("base_url");
            } else if (!base.isEmpty()) {
                environs.put("base_url", base);
            }
            variables.putAll(environs);
            Config config = Config.of(name).baseUrl(base).withVariables(variables)
                    .export(names(node.path("export"), location + ".export"));
            if (dataSource != null) {
                config.withDataSource(dataSource);
            }
            YamlCaseParameters.configure(config, node, root, location);
            return config;
        }

        private Step step(JsonNode node, Map<String, String> headers, long requestTimeout, String location) {
            object(node, location);
            if (node.has("sql") || "sql".equals(node.path("type").asText())) {
                return sqlStep(node, location);
            }
            fields(node, location, "name", "variables", "request", "api", "testcase", "extract", "validate", "export",
                    "parameters", "parameters_setting", "loops");
            String name = optionalText(node.path("name"), "", location + ".name");
            Map<String, Object> variables = values(node.path("variables"), location + ".variables");
            if (node.hasNonNull("api")) {
                JsonNode api = reference(node.get("api"), location + ".api");
                return apiStep(api, node, name, variables, headers, requestTimeout, location + ".api", location);
            }
            if (node.hasNonNull("testcase")) {
                if (node.hasNonNull("extract") || node.hasNonNull("validate")) {
                    throw invalid(location, "use extract and validate inside the referenced testcase");
                }
                JsonNode ref = node.get("testcase");
                TestCase child = ref.isTextual()
                        ? fileCase(root.resolve(ref.textValue()))
                        : testCase(object(ref, location + ".testcase"), location + ".testcase");
                String stepName = name.isEmpty() ? child.config.get().name : name;
                return new ReferenceStep(stepName, variables, child).export(names(node.path("export"), location + ".export"));
            }
            HttpStep request = request(name, variables, node.path("request"), headers, requestTimeout, location + ".request");
            request.extractions.putAll(extractions(node, location));
            request.assertions.addAll(YamlCaseAssertions.read(node.path("validate"), location + ".validate"));
            return request;
        }

        private void addExecutions(List<Step> steps, Step step, JsonNode definition, Map<String, ?> configVariables,
                                   String location) {
            JsonNode loops = definition.path("loops");
            if (!loops.isMissingNode() && !loops.isNull() && (!loops.isIntegralNumber() || !loops.canConvertToInt())) {
                throw invalid(location + ".loops", "expected an integer");
            }
            int repetitions = Math.max(1, loops.asInt(1));
            Map<String, Object> variables = new LinkedHashMap<>(configVariables);
            variables.putAll(step.variables());
            List<Map<String, Object>> rows = step instanceof SqlStep ? Collections.emptyList()
                    : YamlCaseParameters.combinations(definition, variables, root, location);
            if (rows.isEmpty() && repetitions == 1) {
                steps.add(step);
                return;
            }
            if (rows.isEmpty()) {
                rows = Collections.singletonList(Collections.emptyMap());
            }
            if ((long) repetitions * rows.size() + steps.size() > Integer.MAX_VALUE) {
                throw invalid(location, "too many executions after expanding loops and parameters");
            }
            for (int repetition = 0; repetition < repetitions; repetition++) {
                int loopNumber = repetition + 1;
                for (Map<String, Object> row : rows) {
                    String name = step.name();
                    if (!row.isEmpty()) {
                        String loop = repetitions > 1 ? "loop_" + loopNumber + "_" : "";
                        name += " [" + loop + "params_" + YamlCaseParameters.label(row) + "]";
                    } else if (repetitions > 1) {
                        name += "_loop_" + loopNumber;
                    }
                    if (step instanceof HttpStep) {
                        steps.add(((HttpStep) step).copy(name, row));
                    } else if (step instanceof SqlStep) {
                        SqlStep original = (SqlStep) step;
                        SqlStep repeated = new SqlStep(name, original.variables, original.dataSource,
                                original.operation, original.statement, original.parameters);
                        repeated.extractions.putAll(original.extractions);
                        repeated.assertions.addAll(original.assertions);
                        steps.add(repeated);
                    } else {
                        ReferenceStep reference = (ReferenceStep) step;
                        Map<String, Object> overrides = new LinkedHashMap<>(reference.variables);
                        overrides.putAll(row);
                        steps.add(new ReferenceStep(name, overrides, reference.child)
                                .export(reference.exports.toArray(new String[0])));
                    }
                }
            }
        }

        private JsonNode reference(JsonNode node, String location) {
            return node.isTextual() ? read(root.resolve(node.textValue())) : object(node, location);
        }
    }

    private static SqlStep sqlStep(JsonNode node, String location) {
        SqlStep.Operation kind = SqlStep.Operation.AUTO;
        String sql;
        if (node.has("sql")) {
            fields(node, location, "name", "sql", "variables", "parameters", "extract", "validate",
                    "dataSourceOmitted", "loops");
            sql = text(node.get("sql"), location + ".sql");
        } else {
            fields(node, location, "name", "type", "variables", "operation", "statement", "parameters", "extract",
                    "validate", "dataSourceOmitted", "loops");
            switch (text(node.path("operation"), location + ".operation").toUpperCase(Locale.ROOT)) {
                case "QUERY": kind = SqlStep.Operation.QUERY; break;
                case "UPDATE": kind = SqlStep.Operation.UPDATE; break;
                default: throw invalid(location + ".operation", "expected QUERY or UPDATE");
            }
            sql = text(node.path("statement"), location + ".statement");
        }
        String name = optionalText(node.path("name"), "SQL", location + ".name");
        List<JsonNode> parameters = new ArrayList<>();
        if (node.hasNonNull("parameters")) {
            array(node.get("parameters"), location + ".parameters").forEach(parameters::add);
        }
        SqlStep step = new SqlStep(name, values(node.path("variables"), location + ".variables"), null, kind,
                sql, parameters.toArray());
        step.extractions.putAll(extractions(node, location));
        step.assertions.addAll(YamlCaseAssertions.read(node.path("validate"), location + ".validate"));
        return step;
    }

    private static HttpStep apiStep(JsonNode api, JsonNode overrides, String name, Map<String, Object> variables,
                                    Map<String, String> headers, long requestTimeout, String location, String callLocation) {
        fields(api, location, "name", "variables", "request", "extract", "validate", "export", "path");
        String stepName = name.isEmpty() ? optionalText(api.path("name"), "", location + ".name") : name;
        HttpStep request = request(stepName, variables, api.path("request"), headers, requestTimeout, location + ".request");
        request.apiVariables = values(api.path("variables"), location + ".variables");
        request.extractions.putAll(extractions(api, location));
        request.extractions.putAll(extractions(overrides, callLocation));
        YamlCaseAssertions.merge(request, overrides, api, callLocation, location);
        return request;
    }

    private static HttpStep request(String name, Map<String, Object> variables, JsonNode node,
                                    Map<String, String> headers, long requestTimeout, String location) {
        fields(node, location, "method", "url", "params", "headers", "cookies", "body", "json", "data", "timeout",
                "allow_redirects", "upload");
        String method = text(node.path("method"), location + ".method").toUpperCase(Locale.ROOT);
        switch (method) {
            case "GET": case "HEAD": case "POST": case "PUT": case "DELETE": case "OPTIONS": case "PATCH":
                break;
            default:
                throw invalid(location + ".method", "unsupported HTTP method " + method);
        }
        JsonNode redirects = node.path("allow_redirects");
        if (!redirects.isMissingNode() && !redirects.isNull() && !redirects.isBoolean()) {
            throw invalid(location + ".allow_redirects", "expected a boolean");
        }
        String url = text(node.path("url"), location + ".url");
        HttpStep request = new HttpStep(name.isEmpty() ? method + " " + url : name, variables, method, url);
        request.goWireFormat = true;
        request.withHeaders(headers);
        strings(node.path("headers"), location + ".headers").forEach(request::withHeader);
        request.cookies = strings(node.path("cookies"), location + ".cookies");
        request.withParameters(values(node.path("params"), location + ".params"));
        Map<String, Object> upload = values(node.path("upload"), location + ".upload");
        upload.replaceAll((field, value) -> value instanceof String ? ((String) value).trim() : value);
        request.withUpload(upload);
        request.timeoutMillis = timeout(node.path("timeout"), location + ".timeout");
        if (request.timeoutMillis == 0) {
            request.timeoutMillis = requestTimeout;
        }
        JsonNode body = node.path("body");
        if (body.isMissingNode() || body.isNull()) {
            if (node.hasNonNull("json")) {
                request.withHeader("Content-Type", "application/json; charset=utf-8");
                body = node.get("json");
            } else {
                body = node.path("data");
            }
        }
        if (!body.isMissingNode() && !body.isNull()) {
            request.withBody(body);
        }
        return request;
    }

    private static Map<String, String> extractions(JsonNode node, String location) {
        Map<String, String> expressions = strings(node.path("extract"), location + ".extract");
        expressions.replaceAll((name, expression) -> YamlCaseAssertions.expression(expression));
        return expressions;
    }

    private static long timeout(JsonNode node, String location) {
        if (node.isMissingNode() || node.isNull()) {
            return 0;
        }
        if (!node.isNumber() || node.doubleValue() < 0 || node.doubleValue() > Integer.MAX_VALUE / 1000.0) {
            throw invalid(location, "expected a non-negative timeout in seconds");
        }
        return node.decimalValue().movePointRight(3).longValue();
    }

    static void fields(JsonNode node, String location, String... supported) {
        object(node, location).fieldNames().forEachRemaining(name -> {
            for (String field : supported) {
                if (field.equals(name)) {
                    return;
                }
            }
            throw invalid(location + "." + name, "unsupported field");
        });
    }

    static JsonNode object(JsonNode node, String location) {
        if (node == null || !node.isObject()) {
            throw invalid(location, "expected a mapping");
        }
        return node;
    }

    static JsonNode array(JsonNode node, String location) {
        if (!node.isArray()) {
            throw invalid(location, "expected a sequence");
        }
        return node;
    }

    static String text(JsonNode node, String location) {
        if (!node.isTextual()) {
            throw invalid(location, "expected a string");
        }
        return node.textValue();
    }

    static String optionalText(JsonNode node, String fallback, String location) {
        return node.isMissingNode() || node.isNull() ? fallback : text(node, location);
    }

    private static String[] names(JsonNode node, String location) {
        if (node.isMissingNode() || node.isNull()) {
            return new String[0];
        }
        String[] names = new String[array(node, location).size()];
        for (int index = 0; index < names.length; index++) {
            names[index] = text(node.get(index), location + "[" + index + "]");
        }
        return names;
    }

    private static Map<String, Object> values(JsonNode node, String location) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (!node.isMissingNode() && !node.isNull()) {
            object(node, location).properties().forEach(field -> values.put(field.getKey(), field.getValue().isTextual() ? field.getValue().textValue() : field.getValue()));
        }
        return values;
    }

    private static Map<String, String> strings(JsonNode node, String location) {
        Map<String, String> values = new LinkedHashMap<>();
        if (!node.isMissingNode() && !node.isNull()) {
            object(node, location).properties().forEach(field -> {
                JsonNode value = field.getValue();
                if (!value.isValueNode() || value.isNull()) {
                    throw invalid(location + "." + field.getKey(), "expected a scalar");
                }
                values.put(field.getKey(), Variables.asText(value));
            });
        }
        return values;
    }

    static IllegalArgumentException invalid(String location, String message) {
        return new IllegalArgumentException(location + ": " + message);
    }
}
