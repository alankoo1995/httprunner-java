package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.httprunner.Config.newConfig;
import static io.github.httprunner.Step.newStep;
import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpCaseTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TOKEN = "fixture-http-authorization";
    private static final String PASSWORD = "fixture-http-password";

    @Test
    @DisplayName("查询 HTTP 状态码、响应头和 JSON 正文")
    void queriesStatusHeadersAndJsonBody() throws IOException {
        HttpServer service = startResponseService();
        try {
            TestCase testCase = new TestCase(newConfig("查询 HTTP 响应").setBaseURL(baseUrl(service)), new Step[] {
                    newStep("读取响应").GET("/response")
                            .extract().withJmesPath("headers.\"X-Request-Id\"", "requestId")
                            .validate().assertEqual("status_code", 207.0, "状态码数值相等")
                            .assertEqual("headers.\"Content-Type\"", "application/json", "按原版格式查询响应头")
                            .assertEqual("$requestId", "req-first", "使用同一步提取的首个响应头值")
                            .assertEqual("body.items[0].id", "first", "查询 JSON 数组成员")
                            .assertEqual("body.items[0].price", 12.75, "比较小数")
                            .assertEqual("body.items[0].price", 12, "按原版规则转换为期望的整数类型")
                            .assertEqual("body.items[0].grade", 65, "按原版规则将整数作为 Unicode 字符比较")
                            .assertEqual("body.items[0].missing", null, "缺失的响应字段为 null")
                            .assertEqual("ready", "ready", "裸文本与原版一样按字面量比较")
            });

            new TestCaseRunner().run(testCase, "响应样例", Collections.emptyMap());
        } finally {
            service.stop(0);
        }
    }

    @Test
    @DisplayName("相等断言区分字符串与状态码整数")
    void rejectsNumericStringAsStatusCode() throws IOException {
        HttpServer service = startResponseService();
        try {
            TestCase testCase = new TestCase(newConfig("状态码类型").setBaseURL(baseUrl(service)), new Step[] {
                    newStep("检查状态码类型").GET("/response")
                            .validate().assertEqual("status_code", "207", "字符串状态码应失败")
            });

            AssertionError failure = assertThrows(AssertionError.class,
                    () -> new TestCaseRunner().run(testCase, "状态码类型样例", Collections.emptyMap()));

            assertTrue(failure.getMessage().contains("expected \"207\", actual 207"), failure::getMessage);
        } finally {
            service.stop(0);
        }
    }

    @Test
    void keepsJsonNumberTypesInsideObjects() throws IOException {
        HttpServer service = startResponseService();
        try {
            TestCase testCase = new TestCase(newConfig("复合响应比较").setBaseURL(baseUrl(service)), new Step[] {
                    newStep("检查 JSON 对象").GET("/response")
                            .extract().withJmesPath("body.items[0].details", "details")
                            .validate().assertEqual("body.items[0].details", "$details", "相同响应对象比较")
                            .assertEqual("body.items[0].details", singletonMap("count", 1), "JSON 数字与 Java 整数")
            });

            AssertionError failure = assertThrows(AssertionError.class,
                    () -> new TestCaseRunner().run(testCase, "复合响应样例", Collections.emptyMap()));

            assertTrue(failure.getMessage().contains("JSON 数字与 Java 整数"), failure::getMessage);
            assertTrue(failure.getMessage().contains("nested JSON value types differ"), failure::getMessage);
        } finally {
            service.stop(0);
        }
    }

    @Test
    void rejectsAnOutOfRangeNumberBeforeForwardingIt() throws IOException {
        HttpServer service = startResponseService();
        try {
            TestCase testCase = new TestCase(newConfig("检查请求参数范围").setBaseURL(baseUrl(service)), new Step[] {
                    newStep("提取过大的数值").GET("/response").extract().withJmesPath("body.large", "large"),
                    newStep("使用响应数值发请求").GET("/response").withParameters(singletonMap("value", "$large"))
            });

            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                    () -> new TestCaseRunner().run(testCase, "数值超出范围", Collections.emptyMap()));

            assertEquals("Invalid HTTP request configuration", failure.getMessage());
        } finally {
            service.stop(0);
        }
    }

    @Test
    @DisplayName("本地服务实际收到七种 HTTP 请求")
    void sendsSupportedHttpRequests() throws IOException {
        List<Received> requests = Collections.synchronizedList(new ArrayList<>());
        HttpServer service = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        service.createContext("/", exchange -> {
            try {
                requests.add(new Received(exchange));
                exchange.sendResponseHeaders(204, -1);
            } finally {
                exchange.close();
            }
        });
        service.start();
        try {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("number", "$number");
            params.put("$queryName", "a b&?+");
            params.put("parts", Arrays.asList("alpha", "$item"));
            params.put("enabled", true);
            TestCase testCase = new TestCase(newConfig("HTTP 方法").setBaseURL(baseUrl(service) + "/api/"), new Step[] {
                    newStep("查询条目").GET("/items/$item?source=url&number=old")
                            .withParameters(params).withHeaders(singletonMap("$tenantHeader", "$item")),
                    newStep("创建条目").POST("/items").withBody(singletonMap("name", "$item")),
                    newStep("替换条目").PUT("/items/$item")
                            .withHeaders(singletonMap("Content-Type", "application/vnd.catalog+json"))
                            .withBody(singletonMap("name", "replacement")),
                    newStep("更新条目").PATCH("/items/$item").withBody(singletonMap("number", "$number")),
                    newStep("删除条目").DELETE("/items/$item").withBody(singletonMap("reason", "retired")),
                    newStep("读取头信息").HEAD("/items/$item")
                            .validate().assertEqual("status_code", 204, "服务已处理 HEAD")
                            .assertEqual("body", "", "HEAD 响应正文为空字符串"),
                    newStep("查看可用方法").OPTIONS("/items")
            });
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("item", "item-1");
            row.put("number", 12.5);
            row.put("queryName", "search");
            row.put("tenantHeader", "X-Tenant");

            new TestCaseRunner().run(testCase, "HTTP 方法样例", row);

            List<Received> received = new ArrayList<>(requests);
            List<String> routes = new ArrayList<>();
            for (Received request : received) {
                routes.add(request.route);
            }
            assertEquals(Arrays.asList("GET /api/items/item-1", "POST /api/items", "PUT /api/items/item-1",
                    "PATCH /api/items/item-1", "DELETE /api/items/item-1", "HEAD /api/items/item-1",
                    "OPTIONS /api/items"), routes);
            assertEquals(Arrays.asList("source=url", "number=old", "enabled=true", "number=12.5",
                    "parts=[alpha item-1]", "search=a b&?+"),
                    received.get(0).query);
            assertEquals("item-1", received.get(0).tenant);
            assertEquals(JSON.readTree("{\"name\":\"item-1\"}"), received.get(1).body);
            assertEquals(JSON.readTree("{\"name\":\"replacement\"}"), received.get(2).body);
            assertEquals(JSON.readTree("{\"number\":12.5}"), received.get(3).body);
            assertEquals(JSON.readTree("{\"reason\":\"retired\"}"), received.get(4).body);
            assertEquals("application/vnd.catalog+json", received.get(2).contentType);
            for (int index : new int[] { 1, 3, 4 }) {
                assertEquals("application/json; charset=utf-8", received.get(index).contentType, routes.get(index));
            }
            for (int index : new int[] { 0, 5, 6 }) {
                assertTrue(received.get(index).body.isMissingNode(), routes.get(index));
            }
        } finally {
            service.stop(0);
        }
    }

    @Test
    @DisplayName("请求异常保留方法和服务地址并隐藏凭据")
    void diagnosesUnreachableRequestWithoutCredentials() throws IOException {
        try (Socket unavailable = new Socket()) {
            unavailable.bind(new InetSocketAddress("127.0.0.1", 0));
            IllegalStateException failure = assertThrows(IllegalStateException.class,
                    () -> requestUnavailablePort(unavailable.getLocalPort()));

            String message = failure.getMessage();
            assertTrue(message.contains("HTTP request failed"), "诊断应标记请求失败");
            assertTrue(message.contains("POST"), "诊断应标明请求方法");
            assertTrue(message.contains("127.0.0.1:" + unavailable.getLocalPort()), "诊断应标明服务地址");
            assertTrue(message.contains("ConnectException"), "诊断应标明连接异常类型");
            assertFalse(message.contains(TOKEN), "诊断不能包含授权值");
            assertFalse(message.contains(PASSWORD), "诊断不能包含凭据");
            assertNull(failure.getCause(), "原始网络错误可能包含凭据");
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "httprunner.unreachableRequest", matches = "true")
    @DisplayName("验收 Maven 和 Allure 中的不可达请求")
    void reportsUnreachableRequestAsFailure() throws IOException {
        try (Socket unavailable = new Socket()) {
            unavailable.bind(new InetSocketAddress("127.0.0.1", 0));
            requestUnavailablePort(unavailable.getLocalPort());
        }
    }

    private static void requestUnavailablePort(int port) {
        TestCase testCase = new TestCase(
                newConfig("不可达的本地 HTTP 地址").setBaseURL("http://127.0.0.1:" + port), new Step[] {
                newStep("联系不可达本地服务").POST("/sessions/$password?credential=$password")
                        .withHeaders(singletonMap("Authorization", "$authorization"))
                        .withBody(singletonMap("password", "$password"))
        });
        Map<String, String> row = new LinkedHashMap<>();
        row.put("authorization", "Bearer " + TOKEN);
        row.put("password", PASSWORD);
        new TestCaseRunner().run(testCase, "连接失败样例", row);
    }

    private static String baseUrl(HttpServer service) {
        return "http://127.0.0.1:" + service.getAddress().getPort();
    }

    private static HttpServer startResponseService() throws IOException {
        HttpServer service = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        service.createContext("/response", HttpCaseTest::sendResponse);
        service.start();
        return service;
    }

    private static void sendResponse(HttpExchange exchange) throws IOException {
        String body = "{\"items\":[{\"id\":\"first\",\"price\":12.75,\"grade\":\"A\",\"details\":{\"count\":1}}],"
                + "\"large\":1e400}";
        byte[] json = body.getBytes(StandardCharsets.UTF_8);
        try {
            exchange.getResponseHeaders().set("content-type", "application/json");
            exchange.getResponseHeaders().add("x-request-id", "req-first");
            exchange.getResponseHeaders().add("x-request-id", "req-second");
            exchange.sendResponseHeaders(207, json.length);
            exchange.getResponseBody().write(json);
        } finally {
            exchange.close();
        }
    }

    private static final class Received {
        private final String route;
        private final List<String> query = new ArrayList<>();
        private final String tenant;
        private final String contentType;
        private final JsonNode body;

        private Received(HttpExchange exchange) throws IOException {
            route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            String rawQuery = exchange.getRequestURI().getRawQuery();
            if (rawQuery != null) {
                for (String parameter : rawQuery.split("&")) {
                    query.add(URLDecoder.decode(parameter, "UTF-8"));
                }
            }
            tenant = exchange.getRequestHeaders().getFirst("X-Tenant");
            contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            body = JSON.readTree(exchange.getRequestBody());
        }
    }
}
