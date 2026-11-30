package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static io.github.httprunner.Config.newConfig;
import static io.github.httprunner.ParameterRow.row;
import static io.github.httprunner.Step.newStep;
import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OrderFlowTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STOCK_SKU = "001";
    private static final String PREORDER_SKU = "0002, blue";
    private static final String TOKEN = "fixture-token-secret";
    private static final String PASSWORD = "fixture-login-secret";
    private static final String WRONG_PASSPHRASE = "fixture-wrong-passphrase";
    private static final String CONFIG_SECRET = "fixture-config-secret";
    private final List<RecordedRequest> requests = Collections.synchronizedList(new ArrayList<>());
    private HttpServer shop;
    private String baseUrl;
    private TestCase sharedOrder;

    @BeforeAll
    void startShop() throws IOException {
        shop = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        shop.createContext("/", this::handleRequest);
        shop.start();
        baseUrl = "http://127.0.0.1:" + shop.getAddress().getPort();
        sharedOrder = placeOrder(orderConfig());
    }

    @BeforeEach
    void clearRequests() {
        requests.clear();
    }

    @AfterAll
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

        new TestCaseRunner().run(sharedOrder, "预订订单", row);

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

    @ParameterizedTest(name = "{0}")
    @MethodSource("orderRows")
    void runsTheSameOrderWithJunitParameters(String rowName, String sku, String expectedStatus) {
        assertAll(
                () -> new TestCaseRunner().run(sharedOrder, rowName, orderValues(sku, expectedStatus)),
                () -> assertRequestsFor(sku));
    }

    static Stream<Arguments> orderRows() {
        String preorderStatus = Boolean.getBoolean("httprunner.failJunit") ? "CREATED" : "PENDING";
        return Stream.of(
                Arguments.of("现货订单", STOCK_SKU, "CREATED"),
                Arguments.of("预订订单", PREORDER_SKU, preorderStatus));
    }

    @ParameterizedTest(name = "订单数据源 {0}")
    @ValueSource(strings = {"inline", "csv"})
    void runsOrderRowsFromFrameworkConfiguration(String source, @TempDir Path directory) throws IOException {
        String preorderStatus = Boolean.getBoolean("httprunner.fail." + source) ? "CREATED" : "PENDING";
        Config config = orderConfig();
        if ("inline".equals(source)) {
            config.withParameters(
                    row("现货订单").with("sku", STOCK_SKU).with("expectedStatus", "CREATED"),
                    row("预订订单").with("sku", PREORDER_SKU).with("expectedStatus", preorderStatus));
        } else {
            Path csv = directory.resolve("orders.csv");
            Files.write(csv, Arrays.asList("name,expectedStatus,sku",
                    "现货订单,CREATED," + STOCK_SKU, "预订订单," + preorderStatus + ",\"" + PREORDER_SKU + "\""),
                    StandardCharsets.UTF_8);
            config.withParametersCsv(csv, "name", "sku", "expectedStatus");
        }

        assertAll(
                () -> new TestCaseRunner().run(placeOrder(config)),
                () -> assertRequestsFor(STOCK_SKU, PREORDER_SKU));
    }

    private void assertRequestsFor(String... skus) {
        assertEquals(skus.length * 3, requests.size());
        for (int index = 0; index < skus.length; index++) {
            RecordedRequest login = requests.get(index * 3);
            RecordedRequest create = requests.get(index * 3 + 1);
            RecordedRequest query = requests.get(index * 3 + 2);
            String sku = skus[index];
            assertAll(
                    () -> assertEquals("POST /sessions", login.route),
                    () -> assertEquals("POST /orders", create.route),
                    () -> assertEquals("GET /orders/" + orderId(sku), query.route),
                    () -> assertEquals(sku, create.body.path("sku").asText()),
                    () -> assertEquals("unassigned", create.previousOrder,
                            "这一行开始时，订单号应为配置默认值"),
                    () -> assertTrue(create.hasLoginToken && query.hasLoginToken, "订单请求应携带登录令牌")
            );
        }
    }

    private static Map<String, Object> orderValues(String sku, String expectedStatus) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("sku", sku);
        values.put("expectedStatus", expectedStatus);
        return values;
    }

    private Config orderConfig() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("password", PASSWORD);
        defaults.put("orderId", "unassigned");
        return newConfig("P0 下单并查询").setBaseURL(baseUrl).withVariables(defaults);
    }

    private TestCase placeOrder(Config config) {
        return new TestCase(
                config,
                new Step[] {
                        newStep("登录")
                                .withVariables(singletonMap("buyer", "p0-buyer"))
                                .callRefCase(login())
                                .export("token"),
                        newStep("创建订单")
                                .POST("/orders")
                                .withHeaders(createOrderHeaders())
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

    private static Map<String, String> createOrderHeaders() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer $token");
        headers.put("X-Previous-Order", "$orderId");
        return headers;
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
            requests.add(new RecordedRequest(route, body, hasLoginToken,
                    exchange.getRequestHeaders().getFirst("X-Previous-Order")));
            switch (route) {
                case "POST /sessions":
                    Map<String, Object> session = new LinkedHashMap<>();
                    session.put("token", TOKEN);
                    session.put("passphrases", Collections.singletonList(PASSWORD));
                    sendJson(exchange, 200, session);
                    return;
                case "POST /orders":
                    sendJson(exchange, 201, singletonMap("id", orderId(body.path("sku").asText())));
                    return;
                case "GET /orders/ORD-74":
                    sendJson(exchange, 200, singletonMap("status", "CREATED"));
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

    private static String orderId(String sku) {
        return STOCK_SKU.equals(sku) ? "ORD-74" : "ORD-73";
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
        private final String previousOrder;

        private RecordedRequest(String route, JsonNode body, boolean hasLoginToken, String previousOrder) {
            this.route = route;
            this.body = body;
            this.hasLoginToken = hasLoginToken;
            this.previousOrder = previousOrder;
        }
    }
}
