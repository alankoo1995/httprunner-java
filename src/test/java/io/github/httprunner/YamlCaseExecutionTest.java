package io.github.httprunner;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

public class YamlCaseExecutionTest {
    @Test
    public void runsGoStyleApiWithParameterGroupsAndLegacyFormBody() throws IOException {
        List<String> calls = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", request -> echo(request, calls));
        server.start();
        try {
            String yaml = String.join("\n",
                    "config:",
                    "  name: Go compatible request",
                    "  base_url: http://127.0.0.1:" + server.getAddress().getPort(),
                    "  headers: {X-Mode: global}",
                    "  variables: {format: 'from config'}",
                    "  parameters:",
                    "    account-pin: [[alice, '123'], {account: bob, pin: '456'}]",
                    "    region: ['east coast', west]",
                    "  parameters_setting: {pick_order: sequential, limit: 3}",
                    "teststeps:",
                    "- api:",
                    "    name: echo form",
                    "    variables: {format: plain}",
                    "    request:",
                    "      method: post",
                    "      url: /echo",
                    "      headers: {X-Mode: local, Content-Type: application/x-www-form-urlencoded}",
                    "      params: {region: $region}",
                    "      cookies: {session: $pin}",
                    "      data: {account: $account, format: $format}",
                    "    validate:",
                    "    - {check: status_code, assert: equal, expect: 404}",
                    "    - {check: headers.Content-Type, assert: startswith, expect: text/plain}",
                    "  validate:",
                    "  - equals: [status_code, 200]",
                    "  - regex_match: [body, '^account=.*&format=from[+]config$']");
            new TestCaseRunner().run(TestCaseYaml.fromYaml(yaml));
            assertEquals(calls, Arrays.asList(
                    "region=east+coast local session=123 account=alice&format=from+config",
                    "region=west local session=123 account=alice&format=from+config",
                    "region=east+coast local session=456 account=bob&format=from+config"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void carriesCookiesAcrossStepsAndExpandsCsvRowsAndLoops() throws IOException {
        List<String> paths = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/login/", exchange -> {
            exchange.getResponseHeaders().add("Set-Cookie", "session=accepted; Path=/");
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.createContext("/check/", exchange -> {
            paths.add(exchange.getRequestURI().getRawPath());
            int status = "session=accepted".equals(exchange.getRequestHeaders().getFirst("Cookie")) ? 204 : 401;
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        Path directory = Files.createTempDirectory("httprunner-parameter-yaml-");
        Path data = directory.resolve("rows.csv");
        Path yaml = directory.resolve("testcase.yaml");
        try {
            Files.write(data, Arrays.asList("sku", "one", "two"), StandardCharsets.UTF_8);
            Files.write(yaml, Arrays.asList(
                    "config:",
                    "  base_url: http://127.0.0.1:" + server.getAddress().getPort(),
                    "  variables: {file: rows.csv}",
                    "teststeps:",
                    "- request: {method: GET, url: /login}",
                    "  validate: [{eq: [status_code, 204]}]",
                    "- request: {method: GET, url: /check/$sku}",
                    "  parameters: {sku: '${parameterize($file)}'}",
                    "  loops: 2",
                    "  validate: [{eq: [status_code, 204]}]"), StandardCharsets.UTF_8);
            new TestCaseRunner().run(TestCaseYaml.fromYaml(yaml));
            assertEquals(paths, Arrays.asList("/check/one/", "/check/two/", "/check/one/", "/check/two/"));
        } finally {
            server.stop(0);
            Files.deleteIfExists(yaml);
            Files.deleteIfExists(data);
            Files.deleteIfExists(directory);
        }
    }

    @Test
    public void rejectsReferenceCyclesAndUnsupportedOperations() throws IOException {
        Path file = Files.createTempFile("httprunner-cycle-", ".yml");
        try {
            Files.write(file, ("teststeps:\n- testcase: " + file.getFileName() + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            IllegalArgumentException cycle = expectThrows(IllegalArgumentException.class, () -> TestCaseYaml.fromYaml(file));
            assertTrue(cycle.getMessage().contains("cyclic testcase reference"), cycle.getMessage());
        } finally {
            Files.delete(file);
        }
        IllegalArgumentException operation = expectThrows(IllegalArgumentException.class,
                () -> TestCaseYaml.fromYaml("teststeps:\n- shell: {command: echo unused}\n"));
        assertTrue(operation.getMessage().contains("teststeps[0].shell"), operation.getMessage());
    }

    private static void echo(HttpExchange request, List<String> calls) throws IOException {
        byte[] body;
        try (InputStream input = request.getRequestBody(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[256];
            for (int size; (size = input.read(buffer)) != -1;) {
                output.write(buffer, 0, size);
            }
            body = output.toByteArray();
        }
        calls.add(request.getRequestURI().getRawQuery() + " " + request.getRequestHeaders().getFirst("X-Mode")
                + " " + request.getRequestHeaders().getFirst("Cookie") + " " + new String(body, StandardCharsets.UTF_8));
        request.getResponseHeaders().set("Content-Type", "text/plain");
        request.sendResponseHeaders(200, body.length);
        try (OutputStream output = request.getResponseBody()) {
            output.write(body);
        }
    }
}
