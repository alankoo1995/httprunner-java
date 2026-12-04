package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import org.testng.annotations.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.Map;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;

public class TestCaseYamlTest {
    @Test
    public void exportsOrderedStepsWithoutRunningThem() throws Exception {
        TestCase child = TestCase.of(Config.of("登录"), Step.of("提交").post("/login"));
        TestCase testCase = TestCase.of(Config.of("订单").baseUrl("$baseUrl"),
                Step.of("调用登录").callRefCase(child).export("token"),
                Step.of("提交订单").post("/orders")
                        .withBody(Collections.singletonMap("note", "true: #literal"))
                        .extract().withJmesPath("body.id", "id")
                        .validate().assertEqual("status_code", 201, "created"),
                FunctionStep.of("Java 回调", () -> {
                    throw new AssertionError("Export must not execute the case");
                }));

        TestCaseYamlExporter exporter = TestCaseYaml.exporter();
        JsonNode snapshot = new YAMLMapper().readTree(exporter.toYaml(testCase));
        assertEquals(snapshot.path("config").path("name").asText(), "订单");
        assertEquals(snapshot.path("config").path("base_url").asText(), "$baseUrl");
        JsonNode steps = snapshot.path("teststeps");
        assertEquals(steps.size(), 3);
        assertEquals(steps.at("/0/testcase/config/name").asText(), "登录");
        assertEquals(steps.at("/0/testcase/teststeps/0/request/url").asText(), "/login");
        assertEquals(steps.at("/0/export/0").asText(), "token");
        assertEquals(steps.at("/1/request/method").asText(), "POST");
        assertEquals(steps.at("/1/request/body/note").asText(), "true: #literal");
        assertEquals(steps.at("/1/extract/id").asText(), "body.id");
        assertEquals(steps.at("/1/validate/0/eq/1").asInt(), 201);
        assertEquals(steps.at("/2/name").asText(), "Java 回调");
        assertTrue(steps.at("/2/functionOmitted").asBoolean());
    }

    @Test
    public void writesOneYamlFileWithAnInlineReference() throws Exception {
        TestCase child = TestCase.of(Config.of("登录"));
        TestCase parent = TestCase.of(Config.of("订单"), Step.of("调用登录").callRefCase(child));
        Path target = Files.createTempFile("httprunner-case-", ".yaml");
        try {
            TestCaseYaml.dumpToYaml(parent, target);
            String yaml = new String(Files.readAllBytes(target), StandardCharsets.UTF_8);
            assertEquals(yaml, TestCaseYaml.toYaml(parent));
            assertEquals(new YAMLMapper().readTree(yaml)
                    .at("/teststeps/0/testcase/config/name").asText(), "登录");
        } finally {
            Files.deleteIfExists(target);
        }
    }

    @Test
    public void exportsRepeatedReferencesAsOneSeparateFile() throws Exception {
        TestCase child = TestCase.of(Config.of("登录"));
        TestCase parent = TestCase.of(Config.of("订单"),
                Step.of("首次登录").callRefCase(child), Step.of("再次登录").callRefCase(child));

        Map<String, String> files = TestCaseYaml.toYamlFiles(parent);
        YAMLMapper mapper = new YAMLMapper();
        JsonNode steps = mapper.readTree(files.get("testcase.yaml")).path("teststeps");
        String childPath = steps.at("/0/testcase").asText();
        assertEquals(files.size(), 2);
        assertEquals(childPath, "testcases/ref-1.yaml");
        assertEquals(steps.at("/1/testcase").asText(), childPath);
        assertEquals(mapper.readTree(files.get(childPath)).at("/config/name").asText(), "登录");
    }

    @Test
    public void exportsSqlAndDescribesCsvWithoutReadingIt() throws Exception {
        TestCase testCase = TestCase.of(
                Config.of("查询").withParametersCsv(Paths.get("missing.csv"), "name"),
                SqlStep.of("查询订单").query("select id from orders where id = ?", "$id")
                        .extract().withJmesPath("rows[0].id", "orderId"));

        JsonNode snapshot = new YAMLMapper().readTree(TestCaseYaml.toYaml(testCase));
        assertEquals(snapshot.at("/config/parameterSource").asText(), "csv");
        JsonNode sqlStep = snapshot.at("/teststeps/0");
        assertEquals(sqlStep.path("sql").asText(), "select id from orders where id = ?");
        assertTrue(sqlStep.path("type").isMissingNode());
        assertTrue(sqlStep.path("operation").isMissingNode());
        assertTrue(sqlStep.path("statement").isMissingNode());
        assertEquals(snapshot.at("/teststeps/0/parameters/0").asText(), "$id");
        assertEquals(snapshot.at("/teststeps/0/extract/orderId").asText(), "rows[0].id");
    }
}
