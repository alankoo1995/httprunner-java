package io.github.httprunner;

import io.qameta.allure.Allure;
import io.qameta.allure.AllureLifecycle;
import io.qameta.allure.model.Status;
import io.qameta.allure.model.StepResult;
import io.qameta.allure.model.TestResult;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static io.qameta.allure.util.ResultsUtils.createParameter;
import static io.qameta.allure.util.ResultsUtils.createSuiteLabel;
import static io.qameta.allure.util.ResultsUtils.getStatus;
import static io.qameta.allure.util.ResultsUtils.getStatusDetails;
import static io.qameta.allure.util.ResultsUtils.md5;

final class CaseReport {
    private final AllureLifecycle lifecycle;
    private final String rowIdentity;
    private String uuid;

    private CaseReport(AllureLifecycle lifecycle, String rowIdentity) {
        this.lifecycle = lifecycle;
        this.rowIdentity = rowIdentity;
    }

    static CaseReport current() {
        AllureLifecycle lifecycle = Allure.getLifecycle();
        return new CaseReport(lifecycle.getCurrentTestCase().isPresent() ? lifecycle : null, null);
    }

    static CaseReport standalone(AllureLifecycle lifecycle, String rowIdentity) {
        return new CaseReport(lifecycle, rowIdentity);
    }

    void start(String caseName, String rowName) {
        if (lifecycle == null) {
            return;
        }
        if (rowIdentity == null) {
            lifecycle.updateTestCase(result -> {
                result.setName(caseName);
                result.getParameters().add(createParameter("数据行", rowName));
            });
            return;
        }

        uuid = UUID.randomUUID().toString();
        String fullName = caseName + " / " + rowName;
        TestResult result = new TestResult().setUuid(uuid).setName(fullName).setFullName(fullName)
                .setHistoryId(md5(fullName + "\n" + rowIdentity))
                .setTestCaseId(md5(caseName));
        result.getLabels().add(createSuiteLabel(caseName));
        result.getParameters().add(createParameter("数据行", rowName));
        lifecycle.scheduleTestCase(result);
        lifecycle.startTestCase(uuid);
    }

    void finish(Throwable failure) {
        if (uuid != null) {
            lifecycle.updateTestCase(uuid, result -> result
                    .setStatus(failure == null ? Status.PASSED : getStatus(failure).orElse(Status.BROKEN))
                    .setStatusDetails(getStatusDetails(failure).orElse(null)));
            lifecycle.stopTestCase(uuid);
            lifecycle.writeTestCase(uuid);
        }
    }

    void step(String name, Runnable execute) {
        if (lifecycle == null) {
            execute.run();
            return;
        }
        String stepId = UUID.randomUUID().toString();
        lifecycle.startStep(stepId, new StepResult().setName(name));
        try {
            execute.run();
            lifecycle.updateStep(stepId, result -> result.setStatus(Status.PASSED));
        } catch (RuntimeException | Error failure) {
            lifecycle.updateStep(stepId, result -> result.setStatus(getStatus(failure).orElse(Status.BROKEN))
                    .setStatusDetails(getStatusDetails(failure).orElse(null)));
            throw failure;
        } finally {
            lifecycle.stopStep(stepId);
        }
    }

    void attach(String name, String content) {
        attach(name, "text/plain", ".txt", content);
    }

    void attachJson(String name, String content) {
        attach(name, "application/json", ".json", content);
    }

    private void attach(String name, String type, String extension, String content) {
        if (lifecycle != null) {
            lifecycle.addAttachment(name, type, extension, content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
