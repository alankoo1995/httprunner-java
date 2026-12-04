# Java 与 Go 的子用例执行设计

Java 当前由引用步骤发起调用，交给 `TestCaseRunner` 管理子会话。Go 由引用步骤创建并启动子会话，再把导出值作为步骤结果交给父会话执行器。对当前 Java 项目，建议保留现有调度分工。Go 的显式步骤结果可以作为未来统一变量写回规则的参考。

## Java 执行路径

1. `ReferenceStep.execute()` 调用 `context.runChildCase(child, exports)`，传入子用例和调用步骤声明的导出名。
2. `StepContext.runChildCase()` 将调用转给 `childCaseRunner`。这是 `TestCaseRunner` 在创建本步上下文时传入的回调。它捕获本步已合并的变量、父会话变量表和报告。
3. `TestCaseRunner.runChildCase(...)` 解析子配置，用本步变量初始化独立的子会话，然后执行子步骤。
4. 在 `finally` 中，Runner 把子配置和引用步骤声明的导出值写回父会话。若子步骤执行失败，已经取得的值仍可写回。缺失的导出名写为 JSON `null`。

[引用步骤](../src/main/java/io/github/httprunner/ReferenceStep.java#L25) · [步骤上下文](../src/main/java/io/github/httprunner/StepContext.java#L10) · [回调和子会话执行](../src/main/java/io/github/httprunner/TestCaseRunner.java#L131)

## Go 执行路径

1. `StepTestCaseWithOptionalArgs.Run` 复制子用例，合并导出声明，并创建子 `CaseRunner`。创建过程中解析子配置和基础地址。
2. 引用步骤调用 `NewSession()`，再调用 `Start(s.Variables)`。调用步骤的变量此时进入子会话。
3. 引用步骤把子用例导出值放入 `StepResult.ExportVars`。父 `SessionRunner` 收集步骤结果，并统一把导出值写入会话。HTTP 步骤的提取值也走这条写回路径。

因此，Java 的 `childCaseRunner` 对标的是一段调用流程。Go 的 `CaseRunner` 是具体用例的执行对象。在配置解析时机上，Java 允许父输入参与子配置与基础地址解析，Go 在子配置解析后才接收父输入。

[Go 引用步骤](../../httprunner/step_testcase.go#L68) · [Go 配置解析](../../httprunner/runner.go#L454) · [Go 结果收集与写回](../../httprunner/runner.go#L889)

## 架构取舍

| 原则 | 对当前实现的判断 |
| --- | --- |
| 单一职责 | Java 引用步骤声明执行目标和导出名。Runner 集中管理变量传递、子会话和失败后的写回。调整这些规则时，主要改动集中在 Runner。 |
| 最小接口 | Java 引用步骤只需调用 `runChildCase(child, exports)`。Go 把整个 `SessionRunner` 交给 `IStep.Run`，使包外自定义步骤可以读取会话状态并执行步骤。 |
| 显式数据流 | Go 用 `StepResult.ExportVars` 明确表示一步产出的变量，由父 Runner 统一写回。Java 通过回调直接更新父会话。理解写回行为时，需要跟到 `TestCaseRunner` 的回调实现。 |

后续如果需要统一记录每步产出的变量、让 HTTP、SQL 和引用步骤共用失败写回规则，或在写回前集中筛选变量，可以评估引入显式步骤结果。这个改动会涉及现有步骤的执行接口和 Runner 收集流程。
