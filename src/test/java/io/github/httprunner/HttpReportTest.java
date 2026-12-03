package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import io.qameta.allure.Allure;
import io.qameta.allure.AllureLifecycle;
import io.qameta.allure.FileSystemResultsWriter;
import io.qameta.allure.model.TestResult;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static io.github.httprunner.Variables.JSON;

class HttpReportTest {
    @Test
    void attachesRequestAndResponseJsonToTheFailedHttpStep() throws IOException {
        Path results = Files.createTempDirectory("httprunner-http-report");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/orders", exchange -> {
            byte[] body = ("{\"order\":{\"id\":42,\"token\":\"response-secret\"},"
                    + "\"echo\":\"response-secret bearer-secret request-cookie second-cookie\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add("Set-Cookie", "session=first-cookie");
            exchange.getResponseHeaders().add("Set-Cookie", "session=second-cookie");
            exchange.sendResponseHeaders(201, body.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        AllureLifecycle previous = Allure.getLifecycle();
        AllureLifecycle lifecycle = new AllureLifecycle(new FileSystemResultsWriter(results));
        Allure.setLifecycle(lifecycle);
        try {
            lifecycle.scheduleTestCase(new TestResult().setUuid("http-report"));
            lifecycle.startTestCase("http-report");
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Authorization", "Bearer bearer-secret");
            headers.put("Cookie", "session=request-cookie");
            TestCase testCase = new TestCase(Config.newConfig("HTTP report").setBaseURL(baseUrl), new Step[] {
                    Step.newStep("order response").POST("/orders?apiToken=query-secret")
                            .withHeaders(headers)
                            .withBody(Collections.singletonMap("sku", "SKU-42"))
                            .validate().assertEqual("body.echo", "expected echo", "expected failure")
            });
            assertThrows(AssertionError.class, () -> new TestCaseRunner().run(testCase, "row", Collections.emptyMap()));
            lifecycle.stopTestCase("http-report");
            lifecycle.writeTestCase("http-report");

            JsonNode step = JSON.readTree(results.resolve("http-report-result.json").toFile()).path("steps").get(0);
            check("failed", step.path("status").asText());
            String maskedEcho = "[REDACTED] [REDACTED] [REDACTED] [REDACTED]";
            check(true, step.path("statusDetails").path("message").asText().contains(maskedEcho));
            JsonNode request = attachment(results, step, "HTTP 请求");
            check("POST", request.path("method").asText());
            check(baseUrl + "/orders", request.path("url").asText());
            check("[REDACTED]", request.path("query").path("apiToken").asText());
            check("SKU-42", request.path("body").path("sku").asText());
            JsonNode response = attachment(results, step, "HTTP 响应");
            check(201, response.path("status_code").asInt());
            check("application/json", response.path("headers").path("Content-Type").asText());
            check("[REDACTED]", response.path("headers").path("Set-Cookie").asText());
            check(42, response.path("body").path("order").path("id").asInt());
            check("[REDACTED]", response.path("body").path("order").path("token").asText());
            check(maskedEcho, response.path("body").path("echo").asText());
        } finally {
            Allure.setLifecycle(previous);
            server.stop(0);
            try (DirectoryStream<Path> files = Files.newDirectoryStream(results)) {
                for (Path file : files) {
                    Files.delete(file);
                }
            }
            Files.delete(results);
        }
    }

    private static JsonNode attachment(Path results, JsonNode step, String name) throws IOException {
        for (JsonNode attachment : step.path("attachments")) {
            if (name.equals(attachment.path("name").asText())) {
                check("application/json", attachment.path("type").asText());
                String source = attachment.path("source").asText();
                check(true, source.endsWith(".json"));
                return JSON.readTree(results.resolve(source).toFile());
            }
        }
        throw new AssertionError("Missing attachment: " + name);
    }

    private static void check(Object expected, Object actual) {
        assertEquals(expected, actual);
    }
}
