package io.github.httprunner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static io.github.httprunner.Config.newConfig;
import static io.github.httprunner.Step.newStep;
import static java.util.Collections.singletonList;
import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParameterDataTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<String> receivedSkus = Collections.synchronizedList(new ArrayList<>());
    private HttpServer server;

    @TempDir
    Path tempDir;

    @BeforeEach
    void startShop() throws IOException {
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

    @AfterEach
    void stopShop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void rejectsCsvMissingASelectedColumnBeforeSendingAnyRequest() throws IOException {
        assertRejectedCsv("rowName,sku,status\n现货,001,CREATED\n", "Missing CSV column: expectedStatus");
    }

    @ParameterizedTest
    @ValueSource(strings = {"预订,002", "预订,002,PENDING,extra"})
    void rejectsCsvWithAnInvalidRecordWidthBeforeRunningEvenItsValidRows(String invalidRow) throws IOException {
        assertRejectedCsv("rowName,sku,expectedStatus\n现货,001,CREATED\n" + invalidRow + "\n",
                "CSV record 3 has");
    }

    @ParameterizedTest
    @ValueSource(strings = {"现货,00\"1,CREATED", "现货,\"001\" ,CREATED"})
    void rejectsInvalidCsvQuotesBeforeSendingAnyRequest(String invalidRow) throws IOException {
        assertRejectedCsv("rowName,sku,expectedStatus\n" + invalidRow + "\n", "Invalid parameter CSV quote");
    }

    @Test
    void sendsTheLastDuplicateColumnWithEscapedQuotesAndNormalizedLineBreaks() throws IOException {
        Path csv = writeCsv("rowName,sku,sku\r\n现货,unused,\"00\"\"1\r\nnext\"\r\n");

        new TestCaseRunner().run(orderCase(csv));

        assertEquals(singletonList("00\"1\nnext"), receivedSkus);
    }

    @Test
    void preservesBareCarriageReturnsBeforeTheEndOfTheRecord() throws IOException {
        Path csv = writeCsv("rowName,sku\n现货,a\rb\0r\n预订,\"last\"\r");

        new TestCaseRunner().run(orderCase(csv));

        assertEquals(Arrays.asList("a\rb\0r", "last"), receivedSkus);
    }

    private void assertRejectedCsv(String content, String expectedMessage) throws IOException {
        TestCase testCase = orderCase(writeCsv(content), "sku", "expectedStatus");

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> new TestCaseRunner().run(testCase));

        assertTrue(failure.getMessage().contains(expectedMessage), failure::getMessage);
        assertTrue(receivedSkus.isEmpty());
    }

    private Path writeCsv(String content) throws IOException {
        return Files.write(tempDir.resolve("orders.csv"), content.getBytes(StandardCharsets.UTF_8));
    }

    private TestCase orderCase(Path csv, String... columns) {
        Config config = newConfig("CSV 订单")
                .setBaseURL("http://127.0.0.1:" + server.getAddress().getPort())
                .withParametersCsv(csv, "rowName", columns);
        return new TestCase(config, new Step[] {
                newStep("发订单请求").POST("/orders").withBody(singletonMap("sku", "$sku"))
        });
    }
}
