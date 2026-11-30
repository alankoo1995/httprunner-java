package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static io.github.httprunner.Variables.JSON;
import static io.github.httprunner.Variables.asText;

final class ReportRedaction {
    static final String MASK = "[REDACTED]";
    private static final Pattern SENSITIVE = Pattern.compile(
            ".*(?:authorization|cookie|credential|passwd|password|passphrase|pwd|token|secret|apikey|privatekey)s?$");
    private static final Pattern EXPRESSION_DELIMITER = Pattern.compile("[^a-zA-Z0-9_-]+");

    private final Set<String> secrets = new TreeSet<>(
            Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()));
    private Pattern secretPattern;

    static boolean isSensitive(String name) {
        String key = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return SENSITIVE.matcher(key).matches();
    }

    static boolean isSensitiveExpression(String expression) {
        return EXPRESSION_DELIMITER.splitAsStream(expression).anyMatch(ReportRedaction::isSensitive);
    }

    void remember(String name, JsonNode value) {
        if (isSensitive(name)) {
            rememberValue(value);
        } else {
            rememberFields(value);
        }
    }

    void rememberFields(JsonNode value) {
        value.properties().forEach(field -> remember(field.getKey(), field.getValue()));
        if (value.isArray()) {
            value.forEach(this::rememberFields);
        }
    }

    private void rememberValue(JsonNode value) {
        if (value.isContainerNode()) {
            value.forEach(this::rememberValue);
        } else if (!value.isNull()) {
            String secret = asText(value);
            if (!secret.isEmpty() && secrets.add(secret)) {
                secretPattern = null;
            }
        }
    }

    String text(String text) {
        if (secrets.isEmpty()) {
            return text;
        }
        if (secretPattern == null) {
            String alternatives = secrets.stream().map(Pattern::quote).collect(Collectors.joining("|"));
            secretPattern = Pattern.compile(alternatives);
        }
        return secretPattern.matcher(text).replaceAll(MASK);
    }

    String value(JsonNode value) {
        return asText(redact(value));
    }

    private JsonNode redact(JsonNode value) {
        if (value.isObject()) {
            ObjectNode safe = JSON.createObjectNode();
            value.properties().forEach(field -> {
                if (isSensitive(field.getKey())) {
                    safe.put(text(field.getKey()), MASK);
                } else {
                    safe.set(text(field.getKey()), redact(field.getValue()));
                }
            });
            return safe;
        }
        if (value.isArray()) {
            ArrayNode safe = JSON.createArrayNode();
            value.forEach(item -> safe.add(redact(item)));
            return safe;
        }
        String original = asText(value);
        String safe = text(original);
        return original.equals(safe) ? value : JSON.getNodeFactory().textNode(safe);
    }
}
