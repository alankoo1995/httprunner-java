package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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
import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderFlowTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TOKEN = "fixture-token-secret";
    private static final String PASSWORD = "fixture-login-secret";
    private static final String WRONG_PASSPHRASE = "fixture-wrong-passphrase";
    private static final String CONFIG_SECRET = "fixture-config-secret";
    private final List<RecordedRequest> requests = Collections.synchronizedList(new ArrayList<>());
    private HttpServer shop;
    private String baseUrl;

    @BeforeEach
    void startShop() throws IOException {
        shop = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        shop.createContext("/", this::handleRequest);
        shop.start();
        baseUrl = "http://127.0.0.1:" + shop.getAddress().getPort();
    }

    @AfterEach
    void stopShop() {
        if (shop != null) {
            shop.stop(0);
        }
    }

    @Test
    @DisplayName("P0 下单并查询")
    void passesLoginAndOrderValuesThroughTheRequests() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sku", "SKU-PREORDER");
        row.put("expectedStatus", Boolean.getBoolean("httprunner.wrongExpected") ? "CREATED" : "PENDING");
        row.put("password", PASSWORD);

        new TestCaseRunner().run(placeOrder(), "预订订单", row);

        List<RecordedRequest> received = new ArrayList<>(requests);
        List<String> routes = new ArrayList<>();
        for (RecordedRequest request : received) {
            routes.add(request.route);
        }
        assertEquals(Arrays.asList("POST /sessions", "POST /orders", "GET /orders/ORD-73"), routes);
        assertAll(
                () -> assertEquals("p0-buyer", received.get(0).body.path("buyer").asText()),
                () -> assertTrue(PASSWORD.equals(received.get(0).body.path("password").asText()),
                        "登录请求应包含当前行的凭据"),
                () -> assertEquals("SKU-PREORDER", received.get(1).body.path("sku").asText()),
                () -> assertTrue(received.get(1).hasLoginToken, "创建订单应使用登录令牌"),
                () -> assertTrue(received.get(2).hasLoginToken, "查询订单应使用登录令牌")
        );
    }

    @Test
    void redactsCredentialsInFailedAssertions() {
        Config config = newConfig("凭据断言 " + CONFIG_SECRET).setBaseURL(baseUrl)
                .withVariables(singletonMap("password", CONFIG_SECRET));
        TestCase testCase = new TestCase(config, new Step[] {
                newStep("验证登录凭据").POST("/sessions").validate()
                        .assertEqual("body.passphrases[0]", WRONG_PASSPHRASE, "凭据校验")
        });

        AssertionError failure = assertThrows(AssertionError.class,
                () -> new TestCaseRunner().run(testCase, "过滤样例 " + CONFIG_SECRET, Collections.emptyMap()));

        assertTrue(failure.getMessage().contains("expected [REDACTED], actual [REDACTED]"),
                "失败断言应隐藏期望凭据和实际凭据");
    }

    private TestCase placeOrder() {
        return new TestCase(
                newConfig("P0 下单并查询").setBaseURL(baseUrl),
                new Step[] {
                        newStep("登录")
                                .withVariables(singletonMap("buyer", "p0-buyer"))
                                .callRefCase(login())
                                .export("token"),
                        newStep("创建订单")
                                .POST("/orders")
                                .withHeaders(singletonMap("Authorization", "Bearer $token"))
                                .withBody(singletonMap("sku", "$sku"))
                                .extract().withJmesPath("body.id", "orderId")
                                .validate().assertEqual("status_code", 201, "订单创建成功"),
                        newStep("查询订单并验证状态")
                                .GET("/orders/$orderId")
                                .withHeaders(singletonMap("Authorization", "Bearer $token"))
                                .validate()
                                .assertEqual("status_code", 200, "订单查询成功")
                                .assertEqual("body.status", "$expectedStatus", "订单状态符合预期")
                }
        );
    }

    private TestCase login() {
        Map<String, String> credentials = new LinkedHashMap<>();
        credentials.put("buyer", "$buyer");
        credentials.put("password", "$password");
        return new TestCase(
                newConfig("登录").setBaseURL(baseUrl)
                        .withVariables(singletonMap("buyer", "standalone-buyer"))
                        .exportVars("token"),
                new Step[] {
                        newStep("获取登录令牌")
                                .POST("/sessions")
                                .withBody(credentials)
                                .extract().withJmesPath("body.token", "token")
                                .validate().assertEqual("status_code", 200, "登录成功")
                }
        );
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        try {
            String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            JsonNode body = JSON.readTree(exchange.getRequestBody());
            boolean hasLoginToken = ("Bearer " + TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization"));
            requests.add(new RecordedRequest(route, body, hasLoginToken));
            switch (route) {
                case "POST /sessions":
                    Map<String, Object> session = new LinkedHashMap<>();
                    session.put("token", TOKEN);
                    session.put("passphrases", Collections.singletonList(PASSWORD));
                    sendJson(exchange, 200, session);
                    return;
                case "POST /orders":
                    sendJson(exchange, 201, singletonMap("id", "ORD-73"));
                    return;
                case "GET /orders/ORD-73":
                    sendJson(exchange, 200, singletonMap("status", "PENDING"));
                    return;
                default:
                    sendJson(exchange, 404, singletonMap("error", "unknown route"));
            }
        } finally {
            exchange.close();
        }
    }

    private static void sendJson(HttpExchange exchange, int status, Map<String, ?> body) throws IOException {
        byte[] response = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, response.length);
        exchange.getResponseBody().write(response);
    }

    private static final class RecordedRequest {
        private final String route;
        private final JsonNode body;
        private final boolean hasLoginToken;

        private RecordedRequest(String route, JsonNode body, boolean hasLoginToken) {
            this.route = route;
            this.body = body;
            this.hasLoginToken = hasLoginToken;
        }
    }
}
