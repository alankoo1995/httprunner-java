package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NumericNode;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

enum Comparison {
    EQUAL, NOT_EQUAL, GREATER, LESS, GREATER_OR_EQUAL, LESS_OR_EQUAL,
    CONTAINS, CONTAINED_BY, TYPE_MATCH, REGEXP, STARTS_WITH, ENDS_WITH, STRING_EQUAL, EQUAL_FOLD,
    LENGTH_EQUAL, LENGTH_LESS, LENGTH_LESS_OR_EQUAL, LENGTH_GREATER, LENGTH_GREATER_OR_EQUAL;

    boolean matches(JsonNode actual, JsonNode expected) {
        switch (this) {
            case EQUAL: return equal(expected, actual);
            case NOT_EQUAL: return !sameValue(actual, expected);
            case CONTAINS: return contains(actual, expected);
            case CONTAINED_BY: return contains(expected, actual);
            case TYPE_MATCH:
                return actual.getNodeType() == expected.getNodeType()
                        && (!actual.isNumber() || actual.isIntegralNumber() == expected.isIntegralNumber());
            case REGEXP: return matchesRegexp(actual, expected);
            case STARTS_WITH:
                return bothText(actual, expected) && actual.textValue().startsWith(expected.textValue());
            case ENDS_WITH:
                return bothText(actual, expected) && actual.textValue().endsWith(expected.textValue());
            case EQUAL_FOLD:
                return bothText(actual, expected) && actual.textValue().equalsIgnoreCase(expected.textValue());
            case STRING_EQUAL: return asString(actual).equals(asString(expected));
            case GREATER: case GREATER_OR_EQUAL: case LESS: case LESS_OR_EQUAL:
                return ordered(actual, expected);
            case LENGTH_EQUAL: case LENGTH_LESS: case LENGTH_LESS_OR_EQUAL:
            case LENGTH_GREATER: case LENGTH_GREATER_OR_EQUAL:
                return compareLength(actual, expected);
            default: throw new AssertionError(this);
        }
    }

    private boolean ordered(JsonNode actual, JsonNode expected) {
        if (actual.isNumber() && expected.isNumber()) {
            return acceptsOrder(actual.decimalValue().compareTo(expected.decimalValue()));
        }
        if (bothText(actual, expected)) {
            return acceptsOrder(actual.textValue().compareTo(expected.textValue()));
        }
        return false;
    }

    private boolean compareLength(JsonNode actual, JsonNode expected) {
        if (!expected.isNumber() || !(actual.isContainerNode() || actual.isTextual())) {
            return false;
        }
        int length = actual.isTextual() ? actual.textValue().getBytes(StandardCharsets.UTF_8).length : actual.size();
        return acceptsOrder(Long.compare(length, expected.longValue()));
    }

    private boolean acceptsOrder(int order) {
        switch (this) {
            case GREATER: case LENGTH_GREATER: return order > 0;
            case GREATER_OR_EQUAL: case LENGTH_GREATER_OR_EQUAL: return order >= 0;
            case LESS: case LENGTH_LESS: return order < 0;
            case LESS_OR_EQUAL: case LENGTH_LESS_OR_EQUAL: return order <= 0;
            case LENGTH_EQUAL: return order == 0;
            default: throw new AssertionError(this);
        }
    }

    private static boolean bothText(JsonNode actual, JsonNode expected) {
        return actual.isTextual() && expected.isTextual();
    }

    private static boolean equal(JsonNode expected, JsonNode actual) {
        if (expected instanceof NumericNode && actual instanceof NumericNode
                && !((NumericNode) expected).isNaN() && !((NumericNode) actual).isNaN()) {
            return expected.decimalValue().compareTo(actual.decimalValue()) == 0;
        }
        if (expected.isIntegralNumber() && actual.isTextual()) {
            long codePoint = expected.longValue();
            boolean valid = expected.canConvertToLong() && codePoint >= 0 && codePoint <= Character.MAX_CODE_POINT
                    && !(codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE);
            String rune = valid ? new String(Character.toChars((int) codePoint)) : "\uFFFD";
            return rune.equals(actual.textValue());
        }
        return expected.equals(actual);
    }

    private static boolean sameValue(JsonNode actual, JsonNode expected) {
        if (actual.isIntegralNumber() && expected.isIntegralNumber()) {
            return actual.bigIntegerValue().equals(expected.bigIntegerValue());
        }
        if (actual.isFloatingPointNumber() && expected.isFloatingPointNumber()) {
            return actual.doubleValue() == expected.doubleValue();
        }
        return actual.equals(expected);
    }

    private static boolean contains(JsonNode container, JsonNode value) {
        if (container.isTextual()) {
            return value.isTextual() && container.textValue().contains(value.textValue());
        }
        if (container.isObject()) {
            return value.isTextual() && container.has(value.textValue());
        }
        if (container.isArray()) {
            for (JsonNode item : container) {
                if (sameValue(item, value)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesRegexp(JsonNode actual, JsonNode expected) {
        if (!expected.isTextual()) {
            return false;
        }
        try {
            return Pattern.compile(expected.textValue()).matcher(asString(actual)).find();
        } catch (PatternSyntaxException error) {
            return false;
        }
    }

    private static String asString(JsonNode value) {
        return Variables.formatGoValue(value);
    }
}
