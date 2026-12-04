package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.testng.SkipException;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.IOException;
import java.math.BigDecimal;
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
import java.util.concurrent.atomic.AtomicInteger;

import static java.util.Collections.singletonMap;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

class HttpCaseTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TOKEN = "fixture-http-authorization";
    private static final String PASSWORD = "fixture-http-password";

    @Test
    void validatesResponseComparisonsAndExtractsTheFirstTextCapture() throws IOException {
        HttpServer service = startResponseService();
        service.createContext("/text", exchange -> sendResponse(exchange, "order=ORD-7;state=READY"));
        try {
            TestCase testCase = TestCase.of(Config.of("响应比较").baseUrl(baseUrl(service)),
                    Step.of("提取文本").get("/text").extract().withJmesPath("order=(.*);state=", "order")
                            .validate().assertEqual("$order", "ORD-7", "首个捕获组")
                            .assertRegexp("body", "state=[A-Z]+", "正文匹配")
                            .assertStartsWith("$order", "ORD-", "编号前缀")
                            .assertEndsWith("$order", "7", "编号后缀")
                            .assertEqualFold("$order", "ord-7", "忽略大小写")
                            .assertContainedBy("$order", "prefix ORD-7 suffix", "反向包含")
                            .assertNotEqual("$order", "ORD-8", "不同编号"),
                    Step.of("比较响应字段").get("/response").validate()
                            .assertEqual("proto", "HTTP/1.1", "协议版本")
                            .assertEqual("cookies.theme", "dark", "响应 Cookie")
                            .assertGreater("status_code", 200, "状态码下限")
                            .assertLess("status_code", 300, "状态码上限")
                            .assertGreaterOrEqual("status_code", 207, "包含下限")
                            .assertLessOrEqual("status_code", 207, "包含上限")
                            .assertStringEqual("status_code", "207", "转成文本")
                            .assertContains("body.items[0]", "id", "对象包含键")
                            .assertTypeMatch("body.items", Collections.emptyList(), "类型为数组")
                            .assertLengthEqual("body.items", 1, "数组数量")
                            .assertLengthLessThan("body.items", 2, "数量小于")
                            .assertLengthLessOrEquals("body.items", 1, "数量不超过")
                            .assertLengthGreaterThan("body.items", 0, "数量大于")
                            .assertLengthGreaterOrEquals("body.items", 1, "数量至少为")
            );
            new TestCaseRunner().run(testCase);
        } finally {
            service.stop(0);
        }
    }

    @Test
    void executesACaseAndReferencedApiThroughTheirSourceInterfaces() throws IOException {
        HttpServer service = startResponseService();
        try {
            IConfig config = () -> Config.of("接口来源").baseUrl(baseUrl(service));
            Api api = new Api(Step.of("共用请求").withVariables(singletonMap("path", "/missing"))
                    .get("$path").validate().assertEqual("status_code", 207, "请求成功"));
            IAPI apiSource = () -> api;
            ITestCase child = () -> TestCase.of(config,
                    Step.of("引用 API").withVariables(singletonMap("path", "/response")).callRefApi(apiSource)
            );
            ITestCase parent = () -> TestCase.of(config,
                    Step.of("引用子用例").callRefCase(child)
            );

            new TestCaseRunner().run(parent);
        } finally {
            service.stop(0);
        }
    }

    @Test(description = "查询 HTTP 状态码、响应头和 JSON 正文")
    void queriesStatusHeadersAndJsonBody() throws IOException {
        HttpServer service = startResponseService();
        try {
            TestCase testCase = TestCase.of(Config.of("查询 HTTP 响应").baseUrl(baseUrl(service)),
                    Step.of("读取响应").get("/response")
                            .extract().withJmesPath("headers.\"X-Request-Id\"", "requestId")
                            .validate().assertEqual("status_code", 207.0, "状态码数值相等")
                            .assertEqual("headers.\"Content-Type\"", "application/json", "按原版格式查询响应头")
                            .assertEqual("$requestId", "req-first", "使用同一步提取的首个响应头值")
                            .assertEqual("body.items[0].id", "first", "查询 JSON 数组成员")
                            .assertEqual("body.items[0].price", 12.75, "比较小数")
                            .assertEqual("body.items[0].grade", 65, "按原版规则将整数作为 Unicode 字符比较")
                            .assertEqual("body.items[0].missing", null, "缺失的响应字段为 null")
                            .assertEqual("ready", "ready", "裸文本与原版一样按字面量比较")
            );

            new TestCaseRunner().run(testCase, "响应样例", Collections.emptyMap());
        } finally {
            service.stop(0);
        }
    }

    @Test
    void rejectsFractionalResponseWhenAnIntegerWasExpected() throws IOException {
        HttpServer service = startResponseService();
        try {
            TestCase testCase = TestCase.of(Config.of("比较价格").baseUrl(baseUrl(service)),
                    Step.of("读取响应").get("/response").validate()
                            .assertEqual("body.items[0].price", 12, "价格必须等于 12")
            );

            AssertionError failure = expectThrows(AssertionError.class,
                    () -> new TestCaseRunner().run(testCase));

            assertTrue(failure.getMessage().contains("expected 12, actual 12.75"), failure.getMessage());
        } finally {
            service.stop(0);
        }
    }

    @Test(description = "相等断言区分字符串与状态码整数")
    void rejectsNumericStringAsStatusCode() throws IOException {
        HttpServer service = startResponseService();
        try {
            TestCase testCase = TestCase.of(Config.of("状态码类型").baseUrl(baseUrl(service)),
                    Step.of("检查状态码类型").get("/response")
                            .validate().assertEqual("status_code", "207", "字符串状态码应失败")
            );

            AssertionError failure = expectThrows(AssertionError.class,
                    () -> new TestCaseRunner().run(testCase, "状态码类型样例", Collections.emptyMap()));

            assertTrue(failure.getMessage().contains("expected \"207\", actual 207"), failure.getMessage());
        } finally {
            service.stop(0);
        }
    }

    @Test
    void rejectsAnUndefinedExpectedValueBeforeSendingTheRequest() throws IOException {
        AtomicInteger requests = new AtomicInteger();
        HttpServer service = startResponseService();
        service.createContext("/items", exchange -> {
            requests.incrementAndGet();
            sendResponse(exchange);
        });
        try {
            TestCase testCase = TestCase.of(Config.of("断言期望值").baseUrl(baseUrl(service)),
                    Step.of("检查条目").get("/items").extract().withJmesPath("body.items[0].id", "id")
                            .validate().assertEqual("body.items[0].id", "$id", "期望值须来自请求前的变量")
            );

            IllegalArgumentException failure = expectThrows(IllegalArgumentException.class,
                    () -> new TestCaseRunner().run(testCase));

            assertEquals(failure.getMessage(), "Missing session variable");
            assertEquals(requests.get(), 0);
        } finally {
            service.stop(0);
        }
    }

    @Test
    void keepsJsonNumberTypesInsideObjects() throws IOException {
        HttpServer service = startResponseService();
        try {
            TestCase testCase = TestCase.of(Config.of("复合响应比较").baseUrl(baseUrl(service)),
                    Step.of("读取 JSON 对象").get("/response")
                            .extract().withJmesPath("body.items[0].details", "details"),
                    Step.of("检查 JSON 对象").get("/response")
                            .validate().assertEqual("body.items[0].details", "$details", "相同响应对象比较")
                            .assertEqual("body.items[0].details", singletonMap("count", 1), "JSON 数字与 Java 整数")
            );

            AssertionError failure = expectThrows(AssertionError.class,
                    () -> new TestCaseRunner().run(testCase, "复合响应样例", Collections.emptyMap()));

            assertTrue(failure.getMessage().contains("JSON 数字与 Java 整数"), failure.getMessage());
            assertTrue(failure.getMessage().contains("nested JSON value types differ"), failure.getMessage());
        } finally {
            service.stop(0);
        }
    }

    @DataProvider
    static Object[][] overflowingJsonNumbers() {
        return new Object[][] {
                {"{\"items\":[{\"id\":\"first\",\"large\":1e400}]}"},
                {"{\"count\":1e400,\"count\":1}"}
        };
    }

    @Test(dataProvider = "overflowingJsonNumbers")
    void keepsResponseAsTextWhenAJsonNumberOverflows(String content) throws IOException {
        HttpServer service = startResponseService();
        service.createContext("/large", exchange -> sendResponse(exchange, content));
        try {
            TestCase testCase = TestCase.of(Config.of("越界响应正文").baseUrl(baseUrl(service)),
                    Step.of("读取越界数值响应").get("/large")
                            .validate().assertEqual("body", content, "保留整份响应原文")
            );

            new TestCaseRunner().run(testCase);
        } finally {
            service.stop(0);
        }
    }

    @Test
    void rejectsAnOutOfRangeNumberBeforeForwardingIt() throws IOException {
        HttpServer service = startResponseService();
        try {
            TestCase testCase = TestCase.of(Config.of("检查请求参数范围").baseUrl(baseUrl(service)),
                    Step.of("使用过大的数值发请求").get("/response")
                            .withParameters(singletonMap("value", "$large"))
            );

            IllegalArgumentException failure = expectThrows(IllegalArgumentException.class,
                    () -> new TestCaseRunner().run(testCase, "数值超出范围",
                            singletonMap("large", new BigDecimal("1e400"))));

            assertEquals(failure.getMessage(), "Invalid HTTP request configuration");
        } finally {
            service.stop(0);
        }
    }

    @Test(description = "本地服务实际收到七种 HTTP 请求")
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
            TestCase testCase = TestCase.of(Config.of("HTTP 方法").baseUrl(baseUrl(service) + "/api/"),
                    Step.of("查询条目").get("/items/$item?source=url&number=old")
                            .withParameters(params).withHeader("$tenantHeader", "$item"),
                    HttpStep.of("创建条目").post("/items")
                            .withBody(JSON.readTree("{\"name\":\"$item\"}")),
                    Step.of("替换条目").put("/items/$item")
                            .withHeader("Content-Type", "application/vnd.catalog+json")
                            .withBody(singletonMap("name", "replacement")),
                    Step.of("更新条目").patch("/items/$item").withBody(singletonMap("number", "$number")),
                    Step.of("删除条目").delete("/items/$item").withBody(singletonMap("reason", "retired")),
                    Step.of("读取头信息").head("/items/$item")
                            .validate().assertEqual("status_code", 204, "服务已处理 HEAD")
                            .assertEqual("body", "", "HEAD 响应正文为空字符串"),
                    Step.of("查看可用方法").options("/items")
            );
            Map<String, Object> inputVariables = new LinkedHashMap<>();
            inputVariables.put("item", "item-1");
            inputVariables.put("number", 12.5);
            inputVariables.put("queryName", "search");
            inputVariables.put("tenantHeader", "X-Tenant");

            new TestCaseRunner().run(testCase, "HTTP 方法样例", inputVariables);

            List<Received> received = new ArrayList<>(requests);
            List<String> routes = new ArrayList<>();
            for (Received request : received) {
                routes.add(request.route);
            }
            assertEquals(routes, Arrays.asList("GET /api/items/item-1", "POST /api/items", "PUT /api/items/item-1",
                    "PATCH /api/items/item-1", "DELETE /api/items/item-1", "HEAD /api/items/item-1",
                    "OPTIONS /api/items"));
            assertEquals(received.get(0).query, Arrays.asList("source=url", "number=old", "enabled=true", "number=12.5",
                    "parts=[alpha item-1]", "search=a b&?+"));
            assertEquals(received.get(0).tenant, "item-1");
            assertEquals(received.get(1).body, JSON.readTree("{\"name\":\"item-1\"}"));
            assertEquals(received.get(2).body, JSON.readTree("{\"name\":\"replacement\"}"));
            assertEquals(received.get(3).body, JSON.readTree("{\"number\":12.5}"));
            assertEquals(received.get(4).body, JSON.readTree("{\"reason\":\"retired\"}"));
            assertEquals(received.get(2).contentType, "application/vnd.catalog+json");
            for (int index : new int[] { 1, 3, 4 }) {
                assertEquals(received.get(index).contentType, "application/json; charset=utf-8", routes.get(index));
            }
            for (int index : new int[] { 0, 5, 6 }) {
                assertTrue(received.get(index).body.isMissingNode(), routes.get(index));
            }
        } finally {
            service.stop(0);
        }
    }

    @Test(description = "请求异常保留方法、完整地址和原始原因")
    void diagnosesUnreachableRequestWithFullTarget() throws IOException {
        try (Socket unavailable = new Socket()) {
            unavailable.bind(new InetSocketAddress("127.0.0.1", 0));
            IllegalStateException failure = expectThrows(IllegalStateException.class,
                    () -> requestUnavailablePort(unavailable.getLocalPort()));

            String message = failure.getMessage();
            assertTrue(message.contains("HTTP request failed"), "诊断应标记请求失败");
            assertTrue(message.contains("POST"), "诊断应标明请求方法");
            assertTrue(message.contains("127.0.0.1:" + unavailable.getLocalPort()), "诊断应标明服务地址");
            assertTrue(message.contains("ConnectException"), "诊断应标明连接异常类型");
            assertTrue(message.contains("credential=" + PASSWORD), "诊断应包含原始查询参数");
            assertTrue(failure.getCause() instanceof java.net.ConnectException, "应保留原始网络错误");
        }
    }

    @Test(description = "验收 Maven 和 Allure 中的不可达请求")
    void reportsUnreachableRequestAsFailure() throws IOException {
        if (!"true".equals(System.getProperty("httprunner.unreachableRequest"))) {
            throw new SkipException("Set httprunner.unreachableRequest=true to run this acceptance test");
        }
        try (Socket unavailable = new Socket()) {
            unavailable.bind(new InetSocketAddress("127.0.0.1", 0));
            requestUnavailablePort(unavailable.getLocalPort());
        }
    }

    private static void requestUnavailablePort(int port) {
        TestCase testCase = TestCase.of(
                Config.of("不可达的本地 HTTP 地址").baseUrl("http://127.0.0.1:" + port),
                Step.of("联系不可达本地服务").post("/sessions/$password?credential=$password")
                        .withHeader("Authorization", "$authorization")
                        .withBody(singletonMap("password", "$password"))
        );
        Map<String, String> inputVariables = new LinkedHashMap<>();
        inputVariables.put("authorization", "Bearer " + TOKEN);
        inputVariables.put("password", PASSWORD);
        new TestCaseRunner().run(testCase, "连接失败样例", inputVariables);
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
        String body = "{\"items\":[{\"id\":\"first\",\"price\":12.75,\"grade\":\"A\",\"details\":{\"count\":1}}]}";
        sendResponse(exchange, body);
    }

    private static void sendResponse(HttpExchange exchange, String body) throws IOException {
        byte[] json = body.getBytes(StandardCharsets.UTF_8);
        try {
            exchange.getResponseHeaders().set("content-type", "application/json");
            exchange.getResponseHeaders().add("x-request-id", "req-first");
            exchange.getResponseHeaders().add("x-request-id", "req-second");
            exchange.getResponseHeaders().add("Set-Cookie", "theme=dark");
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
