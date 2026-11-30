package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Variables {
    static final ObjectMapper JSON = new ObjectMapper();

    private static final Pattern REFERENCE =
            Pattern.compile("\\$\\$|\\$\\{([A-Za-z_][A-Za-z_0-9]*)\\}|\\$([A-Za-z_][A-Za-z_0-9]*)");

    private final Map<String, JsonNode> values;
    private final Map<String, ?> declarations;
    private final Set<String> resolving = new HashSet<>();

    Variables(Map<String, JsonNode> values) {
        this(values, Collections.emptyMap());
    }

    private Variables(Map<String, JsonNode> defaults, Map<String, ?> declarations) {
        this.values = new LinkedHashMap<>(defaults);
        this.declarations = declarations;
        for (String name : declarations.keySet()) {
            if (!("$" + name).equals(declarations.get(name))
                    && !("${" + name + "}").equals(declarations.get(name))) {
                values.remove(name);
            }
        }
    }

    static Map<String, JsonNode> merge(Map<String, JsonNode> defaults, Map<String, ?> overrides) {
        Variables variables = new Variables(defaults, overrides);
        for (String name : overrides.keySet()) {
            variables.get(name);
        }
        return variables.values;
    }

    private JsonNode get(String name) {
        JsonNode value = values.get(name);
        if (value != null) {
            return value;
        }
        if (!declarations.containsKey(name)) {
            throw new IllegalArgumentException("Missing session variable");
        }
        if (!resolving.add(name)) {
            throw new IllegalArgumentException("Circular session variable reference");
        }
        try {
            value = resolve(declarations.get(name));
            values.put(name, value);
            return value;
        } finally {
            resolving.remove(name);
        }
    }

    JsonNode resolve(Object value) {
        return resolveNode(JSON.valueToTree(value));
    }

    String resolveText(String input) {
        return asText(interpolate(input));
    }

    private JsonNode resolveNode(JsonNode value) {
        if (value.isTextual()) {
            return interpolate(value.textValue());
        }
        if (value.isObject()) {
            ObjectNode object = JSON.createObjectNode();
            value.properties().forEach(field ->
                    object.set(resolveText(field.getKey()), resolveNode(field.getValue())));
            return object;
        }
        if (value.isArray()) {
            ArrayNode array = JSON.createArrayNode();
            value.forEach(item -> array.add(resolveNode(item)));
            return array;
        }
        return value;
    }

    private JsonNode interpolate(String input) {
        Matcher reference = REFERENCE.matcher(input);
        if (reference.matches() && !"$$".equals(input)) {
            return get(variableName(reference));
        }

        reference.reset();
        StringBuffer result = new StringBuffer();
        while (reference.find()) {
            String replacement = "$$".equals(reference.group()) ? "$" : asText(get(variableName(reference)));
            reference.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        reference.appendTail(result);
        return JSON.getNodeFactory().textNode(result.toString());
    }

    private static String variableName(Matcher reference) {
        return reference.group(1) == null ? reference.group(2) : reference.group(1);
    }

    static String asText(JsonNode value) {
        return value.isTextual() ? value.textValue() : value.toString();
    }
}
