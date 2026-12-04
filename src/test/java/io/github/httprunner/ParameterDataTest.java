package io.github.httprunner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.qameta.allure.Allure;
import io.qameta.allure.AllureLifecycle;
import io.qameta.allure.FileSystemResultsWriter;
import io.qameta.allure.model.TestResult;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.util.Collections.singletonList;
import static java.util.Collections.singletonMap;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

class ParameterDataTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<String> receivedSkus = Collections.synchronizedList(new ArrayList<>());
    private HttpServer server;

    private Path tempDir;

    @BeforeMethod
    void startShop() throws IOException {
        receivedSkus.clear();
        tempDir = Files.createTempDirectory("httprunner-parameters-");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/orders", exchange -> {
            try {
                receivedSkus.add(JSON.readTree(exchange.getRequestBody()).path("sku").textValue());
                exchange.sendResponseHeaders(204, -1);
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    @AfterMethod(alwaysRun = true)
    void stopShop() throws IOException {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (tempDir != null) {
            List<Path> entries;
            try (Stream<Path> paths = Files.walk(tempDir)) {
                entries = paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
            }
            for (Path entry : entries) {
                Files.delete(entry);
            }
            tempDir = null;
        }
    }

    @DataProvider
    static Object[][] parameterSources() {
        return new Object[][] { { true }, { false } };
    }

    @DataProvider
    static Object[][] invalidRecordWidths() {
        return new Object[][] { { "预订,002" }, { "预订,002,PENDING,extra" } };
    }

    @DataProvider
    static Object[][] invalidQuotes() {
        return new Object[][] { { "现货,00\"1,CREATED" }, { "现货,\"001\" ,CREATED" } };
    }

    @Test
    void rejectsCsvMissingASelectedColumnBeforeSendingAnyRequest() throws IOException {
        assertRejectedCsv("rowName,sku,status\n现货,001,CREATED\n", "Missing CSV column: expectedStatus");
    }

    @Test(dataProvider = "parameterSources")
    void rejectsConfiguredEmptyParametersBeforeSendingAnyRequest(boolean csv) throws IOException {
        Config config = Config.of("缺少订单数据")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        if (csv) {
            config.withParametersCsv(writeCsv("rowName,sku\n"), "rowName");
        } else {
            config.withParameters();
        }
        TestCase testCase = TestCase.of(config,
                Step.of("发订单请求").post("/orders").withBody(singletonMap("sku", "001"))
        );

        IllegalArgumentException failure = expectThrows(IllegalArgumentException.class,
                () -> new TestCaseRunner().run(testCase));

        assertEquals(failure.getMessage(), "No parameter rows in " + (csv ? "csv" : "inline") + " data source");
        assertTrue(receivedSkus.isEmpty());
    }

    @Test(dataProvider = "invalidRecordWidths")
    void rejectsCsvWithAnInvalidRecordWidthBeforeRunningEvenItsValidRows(String invalidRow) throws IOException {
        assertRejectedCsv("rowName,sku,expectedStatus\n现货,001,CREATED\n" + invalidRow + "\n",
                "CSV record 3 has");
    }

    @Test(dataProvider = "invalidQuotes")
    void rejectsInvalidCsvQuotesBeforeSendingAnyRequest(String invalidRow) throws IOException {
        assertRejectedCsv("rowName,sku,expectedStatus\n" + invalidRow + "\n", "Invalid parameter CSV quote");
    }

    @Test
    void sendsTheLastDuplicateColumnWithEscapedQuotesAndNormalizedLineBreaks() throws IOException {
        Path csv = writeCsv("rowName,sku,sku\r\n现货,unused,\"00\"\"1\r\nnext\"\r\n");

        new TestCaseRunner().run(orderCase(csv));

        assertEquals(receivedSkus, singletonList("00\"1\nnext"));
    }

    @Test
    void preservesBareCarriageReturnsBeforeTheEndOfTheRecord() throws IOException {
        Path csv = writeCsv("rowName,sku\n现货,a\rb\0r\n预订,\"last\"\r");

        new TestCaseRunner().run(orderCase(csv));

        assertEquals(receivedSkus, Arrays.asList("a\rb\0r", "last"));
    }

    @Test
    void reportsCsvRowsThroughTheConfiguredWriterAndPreservesTheOuterStep() throws IOException {
        Path results = Files.createDirectory(tempDir.resolve("allure"));
        TestCase testCase = orderCase(writeCsv("rowName,sku\n现货,001\n预订,002\n"));
        AllureLifecycle previous = Allure.getLifecycle();
        AllureLifecycle lifecycle = new AllureLifecycle(new FileSystemResultsWriter(results));
        Allure.setLifecycle(lifecycle);
        try {
            lifecycle.scheduleTestCase(new TestResult().setUuid("outer").setName("外层用例"));
            lifecycle.startTestCase("outer");
            Allure.step("外层步骤", () -> {
                String outerStep = lifecycle.getCurrentTestCaseOrStep().get();

                new TestCaseRunner().run(testCase);

                assertEquals(lifecycle.getCurrentTestCase().orElse(null), "outer");
                assertEquals(lifecycle.getCurrentTestCaseOrStep().orElse(null), outerStep);
            });
        } finally {
            Allure.setLifecycle(previous);
        }

        List<String> names = new ArrayList<>();
        try (DirectoryStream<Path> reports = Files.newDirectoryStream(results, "*-result.json")) {
            for (Path report : reports) {
                names.add(JSON.readTree(report.toFile()).path("name").asText());
            }
        }
        Collections.sort(names);
        assertEquals(names, Arrays.asList("CSV 订单 / 现货", "CSV 订单 / 预订"));
    }

    private void assertRejectedCsv(String content, String expectedMessage) throws IOException {
        TestCase testCase = orderCase(writeCsv(content), "sku", "expectedStatus");

        IllegalArgumentException failure = expectThrows(IllegalArgumentException.class,
                () -> new TestCaseRunner().run(testCase));

        assertTrue(failure.getMessage().contains(expectedMessage), failure.getMessage());
        assertTrue(receivedSkus.isEmpty());
    }

    @Test(dataProvider = "parameterSources")
    void resolvesDataRowValuesFromCaseConfiguration(boolean csv) throws IOException {
        Config config = Config.of("参数引用配置")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .withVariables(singletonMap("defaultSku", "001"));
        if (csv) {
            config.withParametersCsv(writeCsv("rowName,sku\n现货,$defaultSku\n"), "rowName");
        } else {
            config.withParameters(ExecutionParameters.named("现货").with("sku", "$defaultSku"));
        }
        TestCase testCase = TestCase.of(config,
                Step.of("发订单请求").post("/orders").withBody(singletonMap("sku", "$sku"))
        );

        new TestCaseRunner().run(testCase);

        assertEquals(receivedSkus, singletonList("001"));
    }

    private Path writeCsv(String content) throws IOException {
        return Files.write(tempDir.resolve("orders.csv"), content.getBytes(StandardCharsets.UTF_8));
    }

    private TestCase orderCase(Path csv, String... columns) {
        Config config = Config.of("CSV 订单")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .withParametersCsv(csv, "rowName", columns);
        return TestCase.of(config,
                Step.of("发订单请求").post("/orders").withBody(singletonMap("sku", "$sku"))
        );
    }
}
