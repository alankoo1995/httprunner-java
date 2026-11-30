package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.httprunner.Config.newConfig;
import static io.github.httprunner.Step.newStep;
import static io.github.httprunner.Variables.JSON;
import static java.util.Collections.emptyMap;
import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferenceCaseTest {
    private final List<String> received = Collections.synchronizedList(new ArrayList<>());
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void runsTheSameLoginAloneAndWithTwoParentIdentities() {
        TestCase login = login();
        TestCaseRunner runner = new TestCaseRunner();
        runner.run(login, "单独登录", emptyMap());

        TestCase parent = parent(login, "reviewer");
        runner.run(parent, "两次登录", variables("buyer", "buyer", "role", "parent-input"));

        assertEquals(Arrays.asList(
                "/prepare standalone default", "/login standalone local standalone",
                "/prepare buyer parent-input", "/login buyer local standalone",
                "/prepare reviewer parent-input", "/login reviewer local standalone",
                "/orders Bearer token-reviewer <nil>"
        ), received);
    }

    @Test
    void exportsValuesFromTheFailedLoginAndStopsTheParent() {
        CaseResult result = new TestCaseRunner().execute(parent(login(), "rejected"), "审核员登录失败",
                singletonMap("buyer", "buyer"));

        assertAll(
                () -> assertFalse(result.isSuccessful()),
                () -> assertTrue(result.getFailure() instanceof AssertionError),
                () -> assertTrue(result.getFailure().getMessage().contains("expected 200, actual 403")),
                () -> assertEquals("token-rejected", result.getExportedVariables().get("token").asText()),
                () -> assertEquals("prepared-rejected", result.getExportedVariables().get("prepared").asText()),
                () -> assertTrue(result.getExportedVariables().get("missing").isNull()),
                () -> assertTrue(result.getExportedVariables().get("childOnly").isNull()),
                () -> assertEquals(Arrays.asList(
                        "/prepare buyer parent-default", "/login buyer local standalone",
                        "/prepare rejected parent-default", "/login rejected local standalone"
                ), received)
        );
        if (Boolean.getBoolean("httprunner.failReference")) {
            result.throwIfFailed();
        }
    }

    private TestCase login() {
        return new TestCase(newConfig("登录").setBaseURL(baseUrl)
                .withVariables(variables("buyer", "standalone", "role", "default", "initialBuyer", "$buyer",
                        "childOnly", "default-only"))
                .exportVars("token", "childOnly"), new Step[] {
                newStep("准备登录").POST("/prepare").withBody(variables("buyer", "$buyer", "role", "$role"))
                        .extract().withJmesPath("body.prepared", "prepared"),
                newStep("获取登录令牌").withVariables(singletonMap("role", "local"))
                        .POST("/login").withBody(variables("buyer", "$buyer", "role", "$role", "initial", "$initialBuyer"))
                        .extract().withJmesPath("body.token", "token")
                        .validate().assertEqual("status_code", 200, "登录成功")
        });
    }

    private TestCase parent(TestCase login, String reviewer) {
        return new TestCase(newConfig("双账号登录").setBaseURL(baseUrl)
                .withVariables(variables("buyer", "parent-default", "role", "parent-default"))
                .exportVars("token", "prepared", "missing", "childOnly"), new Step[] {
                newStep("买家登录").callRefCase(login),
                newStep("审核员登录").withVariables(singletonMap("buyer", reviewer))
                        .callRefCase(login).export("prepared", "missing"),
                newStep("使用最后的令牌").GET("/orders")
                        .withHeaders(variables("Authorization", "Bearer $token", "X-Missing", "$missing"))
        });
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
