package io.github.httprunner;

import com.sun.net.httpserver.HttpServer;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

public class YamlPathExecutionTest {
    @Test
    public void runsValidCasesInDirectoryOrderAndSkipsOtherFiles() throws IOException {
        Path root = Files.createTempDirectory("httprunner-batch-");
        try {
            write(root.resolve("01/.nested/visible.yaml"), "config: {name: nested}", "teststeps: []");
            write(root.resolve("03.yaml"), "config: {name: last}", "teststeps: []");
            write(root.resolve("01/nested.json"), "{\"config\":{\"name\":\"first\"},\"teststeps\":[]}");
            write(root.resolve("02.yml"), "config: {name: second}", "teststeps: []");
            write(root.resolve(".hidden/hidden.yaml"), "config: {name: hidden}", "teststeps: []");
            write(root.resolve("broken.yaml"), "teststeps: {");
            write(root.resolve("fake.json"), "config: {name: not-json}", "teststeps: []");
            write(root.resolve("ignored.txt"), "config: {name: ignored}", "teststeps: []");

            List<String> names = new ArrayList<>();
            TestCaseRunner runner = new TestCaseRunner(() -> new Report() {
                @Override
                public void start(String caseName, String rowName) {
                    names.add(caseName);
                }
            });
            runner.runYaml(root);
            assertEquals(names, Arrays.asList("nested", "first", "second", "last"));
            expectThrows(IllegalArgumentException.class, () -> TestCaseYaml.load(root.resolve("ignored.txt")));
            expectThrows(IllegalArgumentException.class, () -> TestCaseYaml.fromYaml(root.resolve("broken.yaml")));
        } finally {
            deleteTree(root);
        }
    }

    @Test
    public void batchStopsAtTheFirstFailedParameterRow() throws IOException {
        AtomicInteger requests = new AtomicInteger();
        HttpServer service = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        service.createContext("/status/", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        service.start();
        Path root = Files.createTempDirectory("httprunner-batch-failure-");
        try {
            write(root.resolve("01.yaml"),
                    "config:",
                    "  base_url: http://127.0.0.1:" + service.getAddress().getPort(),
                    "  parameters: {expected: [201, 204]}",
                    "teststeps:",
                    "- request: {method: GET, url: /status}",
                    "  validate: [{eq: [status_code, $expected]}]");
            write(root.resolve("02.yaml"),
                    "config: {base_url: 'http://127.0.0.1:" + service.getAddress().getPort() + "'}",
                    "teststeps: [{request: {method: GET, url: /status}}]");

            TestCaseRunner runner = new TestCaseRunner(() -> new Report() { });
            expectThrows(AssertionError.class, () -> runner.runYaml(root));
            assertEquals(requests.get(), 1);
        } finally {
            service.stop(0);
            deleteTree(root);
        }
    }

    @Test
    public void uploadsTheSameFileFromYamlAndJavaApiPath() throws IOException {
        Path root = Files.createTempDirectory("httprunner-upload-");
        List<String> bodies = Collections.synchronizedList(new ArrayList<>());
        List<String> types = Collections.synchronizedList(new ArrayList<>());
        HttpServer service = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        service.createContext("/upload/", exchange -> {
            try (InputStream input = exchange.getRequestBody()) {
                bodies.add(readText(input));
                types.add(exchange.getRequestHeaders().getFirst("Content-Type"));
            }
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        service.start();
        try {
            Path payload = root.resolve("source file.txt");
            Files.write(payload, "uploaded bytes".getBytes(StandardCharsets.UTF_8));
            Path api = root.resolve("api.yml");
            write(api, "name: Upload API",
                    "variables: {note: default}",
                    "request:",
                    "  method: POST",
                    "  url: /upload",
                    "  headers: {Content-Type: application/json}",
                    "  body: $missingVariable",
                    "  upload:",
                    "    bin: '  @\"$payload\";type=text/custom;filename=sent.txt  '",
                    "    remark: '\"$note\"'",
                    "    empty: ';filename=empty.txt'",
                    "    literal: '\"@literal\"'",
                    "validate: [{eq: [status_code, 204]}]");
            String base = "http://127.0.0.1:" + service.getAddress().getPort();
            Path yaml = root.resolve("case.yaml");
            write(yaml, "config:",
                    "  base_url: " + base,
                    "  variables:",
                    "    payload: '" + Paths.get("").toAbsolutePath().relativize(payload) + "'",
                    "teststeps:",
                    "- api: api.yml",
                    "  variables: {note: from-yaml}");

            TestCaseRunner runner = new TestCaseRunner();
            runner.run(TestCaseYaml.fromYaml(yaml));
            runner.run(TestCase.of(Config.of("Java API file").baseUrl(base)
                            .withVariables(Collections.singletonMap("payload", payload.toString())),
                    Step.of("upload by path").withVariables(Collections.singletonMap("note", "from-java")).callRefApi(api)));
            assertEquals(bodies.size(), 2);
            assertTrue(bodies.get(0).contains("\r\n\r\nfrom-yaml\r\n"));
            assertTrue(bodies.get(1).contains("\r\n\r\nfrom-java\r\n"));
            for (int index = 0; index < bodies.size(); index++) {
                String body = bodies.get(index);
                String type = types.get(index);
                assertTrue(type.startsWith("multipart/form-data; boundary="), type);
                String boundary = type.substring(type.indexOf("boundary=") + "boundary=".length());
                assertTrue(body.contains("--" + boundary + "--"));
                assertTrue(body.contains("name=\"bin\"; filename=\"sent.txt\""));
                assertTrue(body.contains("Content-Type: text/custom\r\n"));
                assertTrue(body.contains("\r\n\r\nuploaded bytes\r\n"));
                assertTrue(body.contains("name=\"empty\"; filename=\"empty.txt\""));
                assertTrue(body.contains("\r\n\r\n@literal\r\n"));
            }

            IllegalArgumentException error = expectThrows(IllegalArgumentException.class,
                    () -> runner.run(TestCase.of(Config.of("missing upload").baseUrl(base),
                            HttpStep.of("upload").post("/upload/")
                                    .withUpload(Collections.singletonMap("file", "@" + root.resolve("missing.txt"))))));
            assertTrue(error.getMessage().contains("missing.txt"), error.getMessage());
            assertEquals(bodies.size(), 2, "Missing file must fail before sending a request");
        } finally {
            service.stop(0);
            deleteTree(root);
        }
    }

    private static void write(Path path, String... lines) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, Arrays.asList(lines), StandardCharsets.UTF_8);
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) {
                Files.delete(path);
            }
        }
    }

    private static String readText(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int count; (count = input.read(buffer)) != -1; ) {
            output.write(buffer, 0, count);
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }
}
