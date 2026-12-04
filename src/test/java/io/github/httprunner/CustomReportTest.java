package io.github.httprunner;

import org.testng.annotations.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.expectThrows;

public class CustomReportTest {
    @Test
    public void reportsEachRowAndPreservesTheExecutionFailure() {
        List<String> events = new ArrayList<>();
        AssertionError executionFailure = new AssertionError("test failure");
        TestCaseRunner runner = new TestCaseRunner(() -> {
            events.add("new report");
            return new Report() {
                @Override
                public void start(String caseName, String rowName) {
                    events.add(caseName + "/" + rowName);
                }

                @Override
                public void finish(Throwable failure) {
                    assertSame(failure, executionFailure);
                    events.add("finished");
                }
            };
        });
        Step failingStep = FunctionStep.of("check", () -> {
            events.add("ran step");
            throw executionFailure;
        });
        TestCase singleRow = TestCase.of(Config.of("case"), failingStep);
        assertSame(runner.execute(singleRow, "direct", Collections.emptyMap()).getFailure(), executionFailure);

        TestCase configuredRow = TestCase.of(
                Config.of("case").withParameters(ExecutionParameters.named("configured")), failingStep);
        assertSame(expectThrows(AssertionError.class, () -> runner.run(configuredRow)), executionFailure);
        assertEquals(events, Arrays.asList(
                "new report", "case/direct", "ran step", "finished",
                "new report", "case/configured", "ran step", "finished"));
    }
}
