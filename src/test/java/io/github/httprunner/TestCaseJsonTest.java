package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import org.testng.annotations.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.testng.Assert.assertEquals;

public class TestCaseJsonTest {
    @Test
    public void writesTheSameCaseDefinitionAsYaml() throws Exception {
        TestCase child = TestCase.of(Config.of("登录").export("token"),
                Step.of("创建会话").post("/sessions").extract().withJmesPath("body.token", "token"));
        TestCase parent = TestCase.of(Config.of("下单").baseUrl("https://example.test"),
                Step.of("登录后下单").callRefCase(child),
                Step.of("下单").post("/orders").validate().assertEqual("status_code", 201, "已创建"),
                FunctionStep.of("回调", () -> {
                    throw new AssertionError("Export must not execute the case");
                }));

        String json = TestCaseJson.toJson(parent);
        JsonNode definition = new ObjectMapper().readTree(json);
        assertEquals(definition, new YAMLMapper().readTree(TestCaseYaml.toYaml(parent)));
        assertEquals(definition.at("/teststeps/0/testcase/config/name").asText(), "登录");
        assertEquals(definition.at("/teststeps/1/validate/0/eq/1").asInt(), 201);

        Path target = Files.createTempFile("httprunner-case-", ".json");
        try {
            TestCaseJson.dumpToJson(parent, target);
            assertEquals(new String(Files.readAllBytes(target), StandardCharsets.UTF_8), json);
        } finally {
            Files.deleteIfExists(target);
        }
    }
}
