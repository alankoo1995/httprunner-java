package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.h2.jdbcx.JdbcDataSource;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.httprunner.ExecutionParameters.named;
import static java.util.Collections.singletonMap;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.expectThrows;
import static org.testng.Assert.assertTrue;

public class OrderFlowTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STOCK_SKU = "001";
    private static final String PREORDER_SKU = "0002, blue";
    private static final String TOKEN = "fixture-token-secret";
    private static final String PASSWORD = "fixture-login-secret";
    private static final String WRONG_PASSPHRASE = "fixture-wrong-passphrase";
    private static final String CONFIG_SECRET = "fixture-config-secret";
    private final List<RecordedRequest> requests = Collections.synchronizedList(new ArrayList<>());
    private final JdbcDataSource database = new JdbcDataSource();
    private Connection databaseKeeper;
    private HttpServer shop;
    private String baseUrl;
    private TestCase sharedOrder;

    @BeforeClass
    public void startShop() throws IOException, SQLException {
        database.setURL("jdbc:h2:mem:" + UUID.randomUUID());
        databaseKeeper = database.getConnection();
        try (Statement statement = databaseKeeper.createStatement()) {
            statement.execute("CREATE TABLE orders (order_id VARCHAR PRIMARY KEY, sku VARCHAR NOT NULL, status VARCHAR NOT NULL)");
        }
        shop = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        shop.createContext("/", this::handleRequest);
        shop.start();
        baseUrl = "http://127.0.0.1:" + shop.getAddress().getPort();
        sharedOrder = placeOrder(orderConfig());
    }

    @BeforeMethod
    public void resetShop() throws SQLException {
        requests.clear();
        try (Statement statement = databaseKeeper.createStatement()) {
            statement.executeUpdate("DELETE FROM orders");
        }
    }

    @AfterClass(alwaysRun = true)
    public void stopShop() throws SQLException {
        if (shop != null) {
            shop.stop(0);
        }
        if (databaseKeeper != null) {
            databaseKeeper.close();
        }
    }

    @Test
    public void referenceStepCanOverrideVariablesAndExportItsHttpResult() {
        Step loginStep = Step.of("登录").withVariables(singletonMap("buyer", "reference-buyer"))
                .callRefCase(login());
        TestCase testCase = TestCase.of(orderConfig().export("token"), loginStep);
        TestCaseSummary result = new TestCaseRunner().execute(testCase, "组合步骤", singletonMap("password", PASSWORD));

        result.throwIfFailed();
        assertEquals(result.getExportedVariables().get("token").asText(), TOKEN);
        assertEquals(requests.size(), 1);
        assertEquals(requests.get(0).route, "POST /sessions");
        assertEquals(requests.get(0).body.path("buyer").asText(), "reference-buyer");
    }

    @Test
    public void verifiesPreorderWithTheBuiltInSqlStep() {
        Step verifyStoredOrder = SqlStep.of("核对预订订单入库")
                .query("SELECT sku AS \"sku\", status AS \"status\" FROM orders WHERE order_id = ?",
                        "$orderId")
                .extract().withJmesPath("rows[0].status", "storedStatus").validate()
                .assertLengthEqual("rows", 1, "找到一条订单")
                .assertEqual("rows[0].sku", "$sku", "入库 SKU")
                .assertEqual("$storedStatus", "$expectedStatus", "入库订单状态");
        TestCase order = placeOrder(orderConfig().withDataSource(database).export("storedStatus"), verifyStoredOrder);

        TestCaseSummary result = new TestCaseRunner().execute(order, "预订订单入库", orderValues(PREORDER_SKU, "PENDING"));

        result.throwIfFailed();
        assertEquals(result.getExportedVariables().get("storedStatus").asText(), "PENDING");
        assertRequestsFor(PREORDER_SKU);
    }

    @Test(description = "P0 下单并查询")
    public void passesLoginAndOrderValuesThroughTheRequests() {
        Map<String, Object> inputVariables = new LinkedHashMap<>();
        inputVariables.put("sku", "SKU-PREORDER");
        inputVariables.put("expectedStatus", Boolean.getBoolean("httprunner.wrongExpected") ? "CREATED" : "PENDING");
        inputVariables.put("password", PASSWORD);

        new TestCaseRunner().run(sharedOrder, "预订订单", inputVariables);

        List<RecordedRequest> received = new ArrayList<>(requests);
        List<String> routes = new ArrayList<>();
        for (RecordedRequest request : received) {
            routes.add(request.route);
        }
        assertEquals(routes, Arrays.asList("POST /sessions", "POST /orders", "GET /orders/ORD-73"));
        assertEquals(received.get(0).body.path("buyer").asText(), "p0-buyer");
        assertTrue(PASSWORD.equals(received.get(0).body.path("password").asText()), "登录请求应包含当前行的凭据");
        assertEquals(received.get(1).body.path("sku").asText(), "SKU-PREORDER");
        assertTrue(received.get(1).hasLoginToken, "创建订单应使用登录令牌");
        assertTrue(received.get(2).hasLoginToken, "查询订单应使用登录令牌");
    }

    @Test
    public void showsOriginalValuesInFailedAssertions() {
        Config config = Config.of("凭据断言 " + CONFIG_SECRET).baseUrl(baseUrl)
                .withVariables(singletonMap("password", CONFIG_SECRET));
        TestCase testCase = TestCase.of(config,
                Step.of("验证登录凭据").post("/sessions").validate()
                        .assertEqual("body.passphrases[0]", WRONG_PASSPHRASE, "凭据校验")
        );

        AssertionError failure = expectThrows(AssertionError.class,
                () -> new TestCaseRunner().run(testCase, "凭据样例 " + CONFIG_SECRET, Collections.emptyMap()));

        assertTrue(failure.getMessage().contains("expected " + WRONG_PASSPHRASE + ", actual " + PASSWORD),
                "失败断言应显示期望值和实际值");
    }

    @Test(dataProvider = "orderRows")
    public void runsTheSameOrderWithTestNgParameters(String rowName, String sku, String expectedStatus) {
        new TestCaseRunner().run(sharedOrder, rowName, orderValues(sku, expectedStatus));
        assertRequestsFor(sku);
    }

    @DataProvider
    public static Object[][] orderRows() {
        String preorderStatus = Boolean.getBoolean("httprunner.failJunit") ? "CREATED" : "PENDING";
        return new Object[][] {
                {"现货订单", STOCK_SKU, "CREATED"},
                {"预订订单", PREORDER_SKU, preorderStatus}
        };
    }

    @DataProvider
    public static Object[][] orderSources() {
        return new Object[][] { {"inline"}, {"csv"} };
    }

    @Test(dataProvider = "orderSources")
    public void runsOrderRowsFromFrameworkConfiguration(String source) throws IOException {
        String preorderStatus = Boolean.getBoolean("httprunner.fail." + source) ? "CREATED" : "PENDING";
        Config config = orderConfig();
        if ("inline".equals(source)) {
            config.withParameters(
                    named("现货订单").with("sku", STOCK_SKU).with("expectedStatus", "CREATED"),
                    named("预订订单").with("sku", PREORDER_SKU).with("expectedStatus", preorderStatus));
            new TestCaseRunner().run(placeOrder(config));
        } else {
            Path csv = Files.createTempFile("orders-", ".csv");
            try {
                Files.write(csv, Arrays.asList("name,expectedStatus,sku",
                        "现货订单,CREATED," + STOCK_SKU, "预订订单," + preorderStatus + ",\"" + PREORDER_SKU + "\""),
                        StandardCharsets.UTF_8);
                config.withParametersCsv(csv, "name", "sku", "expectedStatus");
                new TestCaseRunner().run(placeOrder(config));
            } finally {
                Files.deleteIfExists(csv);
            }
        }
        assertRequestsFor(STOCK_SKU, PREORDER_SKU);
    }

    private void assertRequestsFor(String... skus) {
        assertEquals(requests.size(), skus.length * 3);
        for (int index = 0; index < skus.length; index++) {
            RecordedRequest login = requests.get(index * 3);
            RecordedRequest create = requests.get(index * 3 + 1);
            RecordedRequest query = requests.get(index * 3 + 2);
            String sku = skus[index];
            assertEquals(login.route, "POST /sessions");
            assertEquals(create.route, "POST /orders");
            assertEquals(query.route, "GET /orders/" + orderId(sku));
            assertEquals(create.body.path("sku").asText(), sku);
            assertEquals(create.previousOrder, "unassigned", "这一行开始时，订单号应为配置默认值");
            assertTrue(create.hasLoginToken && query.hasLoginToken, "订单请求应携带登录令牌");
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
        return Config.of("P0 下单并查询").baseUrl(baseUrl).withVariables(defaults);
    }

    private TestCase placeOrder(Config config, Step... afterCreate) {
        List<Step> steps = new ArrayList<>(Arrays.asList(
                Step.of("登录")
                    .withVariables(singletonMap("buyer", "p0-buyer"))
                    .callRefCase(login())
                    .export("token"),
                Step.of("创建订单")
                    .post("/orders")
                    .withHeaders(createOrderHeaders())
                    .withBody(singletonMap("sku", "$sku"))
                    .extract().withJmesPath("body.id", "orderId")
                    .validate().assertEqual("status_code", 201, "订单创建成功")));
        Collections.addAll(steps, afterCreate);
        steps.add(Step.of("查询订单并验证状态")
                    .get("/orders/$orderId")
                    .withHeader("Authorization", "Bearer $token")
                    .validate()
                    .assertEqual("status_code", 200, "订单查询成功")
                    .assertEqual("body.id", "$orderId", "订单号符合预期")
                    .assertEqual("body.status", "$expectedStatus", "订单状态符合预期"));
        return TestCase.of(config, steps.toArray(new Step[0]));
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
        return TestCase.of(
                Config.of("登录").baseUrl(baseUrl)
                        .withVariables(singletonMap("buyer", "standalone-buyer"))
                        .export("token"),
                Step.of("获取登录令牌")
                        .post("/sessions")
                        .withBody(credentials)
                        .extract().withJmesPath("body.token", "token")
                        .validate().assertEqual("status_code", 200, "登录成功")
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
                    String sku = body.path("sku").asText();
                    String id = orderId(sku);
                    persistOrder(id, sku);
                    sendJson(exchange, 201, singletonMap("id", id));
                    return;
                case "GET /orders/ORD-74":
                    sendJson(exchange, 200, orderDetails("ORD-74", "CREATED"));
                    return;
                case "GET /orders/ORD-73":
                    sendJson(exchange, 200, orderDetails("ORD-73", "PENDING"));
                    return;
                default:
                    sendJson(exchange, 404, singletonMap("error", "unknown route"));
            }
        } finally {
            exchange.close();
        }
    }

    private void persistOrder(String id, String sku) throws IOException {
        try (Connection connection = database.getConnection();
             PreparedStatement statement = connection.prepareStatement("INSERT INTO orders (order_id, sku, status) VALUES (?, ?, ?)")) {
            statement.setString(1, id);
            statement.setString(2, sku);
            statement.setString(3, STOCK_SKU.equals(sku) ? "CREATED" : "PENDING");
            statement.executeUpdate();
        } catch (SQLException error) {
            throw new IOException("Could not persist fixture order", error);
        }
    }

    private static Map<String, String> orderDetails(String id, String status) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("id", id);
        details.put("status", status);
        return details;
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
