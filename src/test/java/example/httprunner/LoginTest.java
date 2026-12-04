package example.httprunner;

import io.github.httprunner.Config;
import io.github.httprunner.Step;
import io.github.httprunner.TestCase;
import io.github.httprunner.TestCaseRunner;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.IOException;

import static java.util.Collections.singletonMap;

public class LoginTest {
    private DemoService service;

    @BeforeClass
    void startService() throws IOException {
        service = new DemoService();
    }

    @AfterClass(alwaysRun = true)
    void stopService() {
        if (service != null) {
            service.close();
        }
    }

    @DataProvider
    public TestCase[] loginCases() {
        return new TestCase[] { login() };
    }

    @Test(dataProvider = "loginCases")
    public void loginSuccess(TestCase testCase) {
        new TestCaseRunner().run(testCase, "独立登录", singletonMap("baseUrl", service.baseUrl()));
    }

    static TestCase login() {
        return TestCase.of(
                Config.of("登录成功").baseUrl("$baseUrl").export("token"),
                Step.of("创建会话").post("/sessions")
                        .extract().withJmesPath("body.token", "token")
                        .validate()
                        .assertEqual("status_code", 200, "登录成功")
                        .assertEqual("body.token", "demo-token", "返回预期令牌")
        );
    }
}
