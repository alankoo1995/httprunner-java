package example.httprunner;

import io.github.httprunner.Config;
import io.github.httprunner.Step;
import io.github.httprunner.TestCase;
import io.github.httprunner.TestCaseRunner;
import org.testng.annotations.Test;

import java.io.IOException;

import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

class HealthCheckTest {
    @Test
    void readsServiceHealth() throws IOException {
        try (DemoService service = new DemoService()) {
            TestCase healthCheck = TestCase.of(Config.of("服务健康检查").baseUrl(service.baseUrl()),
                    Step.of("读取服务状态").get("/health").validate()
                            .assertEqual("status_code", 200, "请求成功")
                            .assertEqual("body.status", "UP", "服务正常")
            );

            new TestCaseRunner().run(healthCheck);
        }
    }

    @Test
    void demonstratesUnexpectedResponseBody() throws IOException {
        try (DemoService service = new DemoService()) {
            TestCase healthCheck = TestCase.of(Config.of("演示：响应正文断言失败").baseUrl(service.baseUrl()),
                    Step.of("检查服务状态").get("/health").validate()
                            .assertEqual("status_code", 200, "请求成功")
                            .assertEqual("body.status", "DOWN", "故意使用不匹配的预期值")
            );

            AssertionError failure = expectThrows(AssertionError.class, () -> new TestCaseRunner().run(healthCheck));
            assertTrue(failure.getMessage().contains("(body.status): expected DOWN, actual UP"),
                    failure.getMessage());
        }
    }
}
