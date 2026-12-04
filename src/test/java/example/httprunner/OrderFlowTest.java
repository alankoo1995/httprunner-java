package example.httprunner;

import io.github.httprunner.Config;
import io.github.httprunner.Step;
import io.github.httprunner.TestCase;
import io.github.httprunner.TestCaseRunner;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Map;

import static java.util.Collections.singletonMap;

class OrderFlowTest {
    private DemoService service;

    @BeforeMethod
    void startService() throws IOException {
        service = new DemoService();
    }

    @AfterMethod(alwaysRun = true)
    void stopService() {
        if (service != null) {
            service.close();
        }
    }

    @Test
    public void runsAllRowsFromTheCaseCsv() throws URISyntaxException {
        Path csv = Paths.get(OrderFlowTest.class.getResource("/examples/orders.csv").toURI());
        TestCase order = placeOrder(Config.of("创建并查询订单")
                .withParametersCsv(csv, "name", "sku", "expectedStatus"));
        new TestCaseRunner().run(order);
    }

    @DataProvider
    public Object[][] orderRows() throws IOException {
        try (CSVParser csv = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get()
                .parse(new InputStreamReader(
                        Objects.requireNonNull(OrderFlowTest.class.getResourceAsStream("/examples/orders.csv")),
                        StandardCharsets.UTF_8))) {
            return csv.stream().map(row -> new Object[] {
                    row.get("name"), row.get("sku"), row.get("expectedStatus")
            }).toArray(Object[][]::new);
        }
    }

    @Test(dataProvider = "orderRows")
    public void runsEachRowAsATestNgInvocation(String name, String sku, String expectedStatus) {
        Map<String, String> inputs = new LinkedHashMap<>();
        inputs.put("sku", sku);
        inputs.put("expectedStatus", expectedStatus);
        new TestCaseRunner().run(placeOrder(Config.of("创建并查询订单")), name, inputs);
    }

    private TestCase placeOrder(Config config) {
        String baseUrl = service.baseUrl();
        return TestCase.of(
                config.baseUrl(baseUrl),
                Step.of("调用登录用例")
                        .withVariables(singletonMap("baseUrl", baseUrl))
                        .callRefCase(() -> {
                            return LoginTest.login();
                        }),
                Step.of("下单").callRefApi(OrderApis.CREATE_ORDER),
                Step.of("查询订单").callRefApi(OrderApis.GET_ORDER)
                        .validate()
                        .assertEqual("body.sku", "$sku", "商品一致")
                        .assertEqual("body.status", "$expectedStatus", "订单状态符合预期")
        );
    }
}
