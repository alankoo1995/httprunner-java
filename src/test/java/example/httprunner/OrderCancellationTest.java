package example.httprunner;

import io.github.httprunner.Config;
import io.github.httprunner.Step;
import io.github.httprunner.TestCase;
import io.github.httprunner.TestCaseRunner;
import io.github.httprunner.TestCaseYaml;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static java.util.Collections.singletonMap;

public class OrderCancellationTest {
    private static final String BASE_URL_PROPERTY = "httprunner.baseUrl";

    private DemoService service;
    private String baseUrl;

    @BeforeClass
    public void configureEndpoint() throws IOException {
        baseUrl = System.getProperty(BASE_URL_PROPERTY, "").trim();
        if (baseUrl.isEmpty()) {
            service = new DemoService();
            baseUrl = service.baseUrl();
        }
    }

    @AfterClass(alwaysRun = true)
    public void stopService() {
        if (service != null) {
            service.close();
        }
    }

    @DataProvider
    public TestCase[] cancellationCases() {
        return new TestCase[] {
                cancelExistingOrder(baseUrl),
                rejectCancellationOfMissingOrder(baseUrl)
        };
    }

    static TestCase cancelExistingOrder(String baseUrl) {
        return TestCase.of(
                Config.of("客户取消已创建的现货订单")
                        .baseUrl(baseUrl)
                        .withVariables(singletonMap("sku", "stock")),

                Step.of("登录并取得令牌")
                        .withVariables(singletonMap("baseUrl", baseUrl))
                        .callRefCase(LoginTest::login),

                Step.of("创建现货订单").callRefApi(OrderApis.CREATE_ORDER)
                        .validate()
                        .assertRegexp("body.id", "^order-.+$", "新订单号符合示例服务的格式"),

                Step.of("确认订单可取消").callRefApi(OrderApis.GET_ORDER)
                        .validate()
                        .assertEqual("body.status", "CREATED", "订单处于已创建状态"),

                Step.of("取消该订单").callRefApi(OrderApis.CANCEL_ORDER)
                        .validate().assertEqual("status_code", 204, "取消请求成功"),

                Step.of("确认同一订单已取消").callRefApi(OrderApis.GET_ORDER)
                        .validate()
                        .assertStartsWith("headers.\"Content-Type\"", "application/json", "查询返回 JSON")
                        .assertEqual("body.id", "$orderId", "查询的是刚才创建的订单")
                        .assertEqual("body.sku", "$sku", "商品与下单时一致")
                        .assertEqual("body.status", "CANCELLED", "订单状态已变为已取消")
        );
    }

    static TestCase rejectCancellationOfMissingOrder(String baseUrl) {
        return TestCase.of(
                Config.of("客户无法取消不存在的订单")
                        .baseUrl(baseUrl)
                        .withVariables(singletonMap("orderId", "missing-order")),

                Step.of("登录并取得令牌")
                        .withVariables(singletonMap("baseUrl", baseUrl))
                        .callRefCase(LoginTest::login),

                Step.of("尝试取消不存在的订单").callRefApi(OrderApis.CANCEL_ORDER)
                        .validate().assertEqual("status_code", 404, "订单不存在")
        );
    }

    @Test
    public void runsTheOrderCancellationFromInlineAndSeparateYaml() throws IOException {
        try (DemoService local = new DemoService()) {
            TestCase source = cancelExistingOrder(local.baseUrl());
            TestCaseRunner runner = new TestCaseRunner();
            runner.run(TestCaseYaml.fromYaml(TestCaseYaml.toYaml(source)));

            Path directory = Files.createTempDirectory("httprunner-yaml-order-");
            Path references = directory.resolve("testcases");
            Path root = directory.resolve("testcase.yaml");
            Path child = references.resolve("ref-1.yaml");
            try {
                Files.createDirectory(references);
                for (Map.Entry<String, String> file : TestCaseYaml.toYamlFiles(source).entrySet()) {
                    Files.write(directory.resolve(file.getKey()), file.getValue().getBytes(StandardCharsets.UTF_8));
                }
                runner.run(TestCaseYaml.fromYaml(root));
            } finally {
                Files.deleteIfExists(child);
                Files.deleteIfExists(root);
                Files.deleteIfExists(references);
                Files.deleteIfExists(directory);
            }
        }
    }

    @Test(dataProvider = "cancellationCases")
    public void verifyOrderCancellation(TestCase testCase) {
        new TestCaseRunner().run(testCase);
    }
}
