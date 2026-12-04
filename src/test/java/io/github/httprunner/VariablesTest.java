package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import org.testng.annotations.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.expectThrows;
import static org.testng.Assert.assertTrue;

public class VariablesTest {
    @Test
    public void interpolatesMixedReferencesAndKeepsTypedValues() {
        Map<String, Object> declarations = new LinkedHashMap<>();
        declarations.put("number", 7);
        declarations.put("dollar", "$$");
        declarations.put("literal", "$${number}");
        declarations.put("forward", "$number");
        Variables variables = new Variables(Variables.merge(Collections.emptyMap(), declarations));

        JsonNode number = variables.resolve("${forward}");
        assertTrue(number.isIntegralNumber());
        assertEquals(number.intValue(), 7);
        assertEquals(variables.resolveText("price=${dollar}${number}/$$$number/$literal"),
                "price=$7/$7/${number}");
        assertEquals(variables.resolveText("keep ${invalid-name}"), "keep ${invalid-name}");
        IllegalArgumentException failure = expectThrows(IllegalArgumentException.class,
                () -> variables.resolveText("value=${unknown}"));
        assertEquals(failure.getMessage(), "Missing session variable");
    }
}
