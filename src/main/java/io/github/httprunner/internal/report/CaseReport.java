package io.github.httprunner.internal.report;

import io.github.httprunner.Report;
import io.qameta.allure.Allure;
import io.qameta.allure.AllureLifecycle;
import io.qameta.allure.model.Attachment;
import io.qameta.allure.model.Status;
import io.qameta.allure.model.StepResult;
import io.qameta.allure.model.TestResult;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static io.qameta.allure.util.ResultsUtils.createParameter;
import static io.qameta.allure.util.ResultsUtils.createSuiteLabel;
import static io.qameta.allure.util.ResultsUtils.getStatus;
import static io.qameta.allure.util.ResultsUtils.getStatusDetails;
import static io.qameta.allure.util.ResultsUtils.md5;

/** Internal Allure reporting for a case run. */
public final class CaseReport implements Report {
    private final AllureLifecycle lifecycle;
    private final String rowIdentity;
    private String uuid;

    private CaseReport(AllureLifecycle lifecycle, String rowIdentity) {
        this.lifecycle = lifecycle;
        this.rowIdentity = rowIdentity;
    }

    public static CaseReport current() {
        AllureLifecycle lifecycle = Allure.getLifecycle();
        return new CaseReport(lifecycle.getCurrentTestCase().isPresent() ? lifecycle : null, null);
    }

    public static void withStandaloneRows(Consumer<Function<String, CaseReport>> executeRows) {
        AllureLifecycle lifecycle = Allure.getLifecycle();
        Function<String, CaseReport> createRowReport = rowIdentity -> new CaseReport(lifecycle, rowIdentity);
        if (!lifecycle.getCurrentTestCaseOrStep().isPresent()) {
            executeRows.accept(createRowReport);
            return;
        }

        // Starting or stopping a test clears Allure's context for that thread, including any outer steps.
        // TODO: Run parameter rows on the caller's thread and write independent Allure results separately.
        try {
            CompletableFuture.runAsync(() -> executeRows.accept(createRowReport),
                    task -> new Thread(task, "httprunner-allure-rows").start()).join();
        } catch (CompletionException error) {
            Throwable cause = error.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw error;
        }
    }

    @Override
    public void start(String caseName, String rowName) {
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

    @Override
    public void finish(Throwable failure) {
        if (uuid != null) {
            lifecycle.updateTestCase(uuid, result -> result
                    .setStatus(failure == null ? Status.PASSED : getStatus(failure).orElse(Status.BROKEN))
                    .setStatusDetails(getStatusDetails(failure).orElse(null)));
            lifecycle.stopTestCase(uuid);
            lifecycle.writeTestCase(uuid);
        }
    }

    @Override
    public void step(String name, Runnable execute) {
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

    @Override
    public void attach(String name, String content) {
        attach(name, "text/plain", ".txt", content);
    }

    @Override
    public void attachJson(String name, String content) {
        attach(name, "application/json", ".json", content);
    }

    public void attachTestCaseYaml(Supplier<String> snapshot) {
        if (lifecycle == null) {
            return;
        }
        String content;
        try {
            content = snapshot.get();
        } catch (IllegalArgumentException error) {
            attachToTestCase("YAML 导出失败", "text/plain", ".txt", "无法导出此用例的 YAML 定义");
            return;
        }
        attachToTestCase("testcase.yaml", "application/yaml", ".yaml", content);
    }

    private void attachToTestCase(String name, String type, String extension, String content) {
        String source = UUID.randomUUID() + "-attachment" + extension;
        lifecycle.writeAttachment(source, new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
        lifecycle.updateTestCase(result -> result.getAttachments()
                .add(new Attachment().setName(name).setType(type).setSource(source)));
    }

    private void attach(String name, String type, String extension, String content) {
        if (lifecycle != null) {
            lifecycle.addAttachment(name, type, extension, content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
