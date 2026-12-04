package io.github.httprunner.extension;

import io.github.httprunner.Config;
import io.github.httprunner.FunctionStep;
import io.github.httprunner.Step;
import io.github.httprunner.StepContext;
import io.github.httprunner.TestCase;
import io.github.httprunner.TestCaseRunner;
import io.github.httprunner.TestCaseSummary;

import org.testng.annotations.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static java.util.Collections.emptyMap;
import static java.util.Collections.singletonMap;
import static org.testng.Assert.assertEquals;

public class StepTest {
    @Test
    public void runsNamedFunctionsInTheCurrentCase() {
        AtomicInteger calls = new AtomicInteger();
        TestCase testCase = TestCase.of(Config.of("函数步骤"),
                FunctionStep.of("运行函数", calls::incrementAndGet)
        );

        new TestCaseRunner().run(testCase);

        assertEquals(calls.get(), 1);
    }

    @Test
    public void runsAnAdditionalStepAndExportsItsResult() {
        Step step = new Step() {
            @Override
            public String name() {
                return "记录查询结果";
            }

            @Override
            public Map<String, ?> variables() {
                return singletonMap("lookupKey", "$orderId");
            }

            @Override
            public void execute(StepContext context) {
                context.exportVariable("lookupResult", context.getVariable("lookupKey"));
            }
        };
        TestCase testCase = TestCase.of(Config.of("扩展步骤")
                .withVariables(singletonMap("orderId", 73)).export("lookupResult"), step);

        TestCaseSummary result = new TestCaseRunner().execute(testCase, "订单", emptyMap());

        result.throwIfFailed();
        assertEquals(result.getExportedVariables().get("lookupResult").intValue(), 73);
    }
}
