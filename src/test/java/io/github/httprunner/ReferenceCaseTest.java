package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.httprunner.Variables.JSON;
import static java.util.Collections.emptyMap;
import static java.util.Collections.singletonMap;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

public class ReferenceCaseTest {
    private final List<String> received = Collections.synchronizedList(new ArrayList<>());
    private HttpServer server;
    private String baseUrl;

    @BeforeMethod
    public void startServer() throws IOException {
        received.clear();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterMethod(alwaysRun = true)
    public void stopServer() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    public void runsTheSameLoginAloneAndWithTwoParentIdentities() {
        TestCase login = login();
        TestCaseRunner runner = new TestCaseRunner();
        runner.run(login, "单独登录", emptyMap());

        TestCase parent = parent(login, "reviewer");
        runner.run(parent, "两次登录", variables("buyer", "buyer", "role", "parent-input"));

        assertEquals(received, Arrays.asList(
                "/prepare standalone default", "/login standalone local standalone",
                "/prepare buyer parent-input", "/login buyer local buyer",
                "/prepare reviewer parent-input", "/login reviewer local reviewer",
                "/orders Bearer token-reviewer <nil>"
        ));
    }

    @Test
    public void resolvesTheConfiguredBaseUrlFromCallInputs() {
        TestCase child = TestCase.of(
                Config.of("查询").baseUrl("$endpoint")
                        .withVariables(singletonMap("endpoint", "$target")),
                Step.of("查询订单").get("/orders")
        );
        TestCase parent = TestCase.of(
                Config.of("父用例"),
                Step.of("调用查询").withVariables(singletonMap("target", baseUrl)).callRefCase(child)
        );
        TestCaseRunner runner = new TestCaseRunner();

        runner.run(child, "独立查询", singletonMap("target", baseUrl));
        runner.run(parent);

        assertEquals(received, Arrays.asList("/orders null null", "/orders null null"));
    }

    @Test
    public void exportsValuesFromTheFailedLoginAndStopsTheParent() {
        TestCaseSummary result = new TestCaseRunner().execute(parent(login(), "rejected"), "审核员登录失败",
                singletonMap("buyer", "buyer"));

        assertFalse(result.isSuccessful());
        assertTrue(result.getFailure() instanceof AssertionError);
        assertTrue(result.getFailure().getMessage().contains("expected 200, actual 403"));
        assertEquals(result.getExportedVariables().get("token").asText(), "token-rejected");
        assertEquals(result.getExportedVariables().get("prepared").asText(), "prepared-rejected");
        assertTrue(result.getExportedVariables().get("missing").isNull());
        assertTrue(result.getExportedVariables().get("childOnly").isNull());
        assertEquals(received, Arrays.asList(
                "/prepare buyer parent-default", "/login buyer local buyer",
                "/prepare rejected parent-default", "/login rejected local rejected"
        ));
        if (Boolean.getBoolean("httprunner.failReference")) {
            result.throwIfFailed();
        }
    }

    private TestCase login() {
        return TestCase.of(Config.of("登录").baseUrl(baseUrl)
                .withVariables(variables("buyer", "standalone", "role", "default", "initialBuyer", "$buyer",
                        "childOnly", "default-only"))
                .export("token", "childOnly"),
                Step.of("准备登录").post("/prepare").withBody(variables("buyer", "$buyer", "role", "$role"))
                        .extract().withJmesPath("body.prepared", "prepared"),
                Step.of("获取登录令牌").withVariables(singletonMap("role", "local"))
                        .post("/login").withBody(variables("buyer", "$buyer", "role", "$role", "initial", "$initialBuyer"))
                        .extract().withJmesPath("body.token", "token")
                        .validate().assertEqual("status_code", 200, "登录成功")
        );
    }

    private TestCase parent(TestCase login, String reviewer) {
        return TestCase.of(Config.of("双账号登录").baseUrl(baseUrl)
                .withVariables(variables("buyer", "parent-default", "role", "parent-default"))
                .export("token", "prepared", "missing", "childOnly"),
                Step.of("买家登录").callRefCase(login),
                Step.of("审核员登录").withVariables(singletonMap("buyer", reviewer))
                        .callRefCase(login).export("prepared", "missing"),
                Step.of("使用最后的令牌").get("/orders")
                        .withHeaders(variables("Authorization", "Bearer $token", "X-Missing", "$missing"))
        );
    }

    private void respond(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            JsonNode body = JSON.readTree(exchange.getRequestBody());
            Map<String, String> response = emptyMap();
            int status = 200;
            if ("/prepare".equals(path)) {
                String buyer = body.path("buyer").asText();
                received.add(path + " " + buyer + " " + body.path("role").asText());
                response = singletonMap("prepared", "prepared-" + buyer);
            } else if ("/login".equals(path)) {
                String buyer = body.path("buyer").asText();
                received.add(path + " " + buyer + " " + body.path("role").asText() + " " + body.path("initial").asText());
                response = singletonMap("token", "token-" + buyer);
                status = "rejected".equals(buyer) ? 403 : 200;
            } else {
                received.add(path + " " + exchange.getRequestHeaders().getFirst("Authorization") + " "
                        + exchange.getRequestHeaders().getFirst("X-Missing"));
            }
            byte[] bytes = JSON.writeValueAsBytes(response);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        } finally {
            exchange.close();
        }
    }

    private static Map<String, String> variables(String... entries) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            values.put(entries[index], entries[index + 1]);
        }
        return values;
    }
}
