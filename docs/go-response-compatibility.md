# Java 与 Go 的响应提取和断言对照

Go 基准为 `47996ed22fb19dd911e382002cceb898a2897f06`，Java 以当前实现为准。下文的“一致”只适用于该行列出的条件。“不同”表示用例结果、后续步骤的输入或报告存在可见差异。

## 断言的声明与执行

| 行为 | Go 原版 | Java 版 | 最终效果 |
| --- | --- | --- | --- |
| 声明断言 | `Validate()` 返回单独的构建类型。该类型仍可调用 `Extract()`。执行时检查列表元素类型，再按操作名查找断言函数。 | `validate()` 进入单向链的最后一个阶段。此阶段可以继续添加断言，不能回到提取或请求配置。各 `assert…()` 方法在构建时绑定 `Comparison`。 | **顺序声明的执行一致，链式 API 不同。** 两边都提供 18 种公开断言。Go 允许写完断言再回到提取，Java 要求先声明请求和提取，再声明断言。两边运行时都先提取，再断言。 |
| 解析期望值 | 请求前解析一次，响应提取后又在 `Validate()` 中解析一次。 | 只在请求前解析一次。 | **有条件一致。** 直接引用已存在的变量时一致。首次解析后仍含变量语法的字符串，Go 可能再次解释，Java 保留首次解析结果。请求前就缺失的直接引用，两边都会提前失败。 |
| 读取实际值 | 响应提取后，用合并了步骤变量和提取结果的映射查找实际值。 | 同样在提取后查找。原有步骤变量优先于同名提取值。 | **普通调用一致。** 同一步的断言可以读取本步提取结果，已有同名步骤变量时仍读取原有值。 |
| 处理断言失败 | 标记测试失败，并从第一条失败断言返回错误。 | 第一条失败断言抛出 `AssertionError`。 | **通过或失败一致，错误形式不同。** 后续断言都停止。Java 的 Allure 步骤保留期望值和实际值。 |
| 记录逐条结果 | 为已执行的每条断言写入 `ValidationResult`，包括成功断言，并将列表放入请求结果。 | Allure 记录步骤状态和失败详情。 | **报告不同。** 只看步骤是否通过时效果相同。查看已执行断言列表时，Java 没有与 Go 一一对应的记录。 |

源码：[Go 请求执行](../../httprunner/step_request.go#L422)、[Go 请求前解析](../../httprunner/runner.go#L1030)、[Go 响应校验](../../httprunner/step_request_response.go#L163)、[Java 步骤 DSL](../src/main/java/io/github/httprunner/HttpStepValidation.java#L28)、[Java 请求执行](../src/main/java/io/github/httprunner/HttpStepExecutor.java#L45)。

## 响应查找与提取

| 场景 | 最终效果 |
| --- | --- |
| 普通 JMESPath，如 `body.items[0].id` | **通常一致。** 两边都能查询正文、状态码、响应头、协议和 Cookie。匹配不到普通字段时返回空值，可用于断言缺失。 |
| 文本正文的 `order=(.*);state=` | **常见写法一致。** 两边都取第一个捕获组。无匹配或正文是 JSON 对象时，这条正则表达式会作为文本返回。 |
| 正则引擎 | **不同。** Go 用 `regexp`，Java 用 `Pattern`。例如 Java 的前瞻 `state=(?=READY)` 可以匹配，Go 不接受该语法。断言可能从通过变成失败。 |
| 不含响应字段标记的表达式 | **不同。** Go 将 `length(@)` 作为文本。Java 会把未插值的该表达式交给 JMESPath，可能返回响应对象的字段数量。 |
| 无效 JMESPath，如 `body[` | **不同。** Go 记录查询错误并返回表达式字符串，后续仍可能使用它。Java 抛出 `IllegalArgumentException`，当前步骤停止。 |
| 查找表达式里的变量缺失 | **不同。** Go 记录解析错误，并继续使用解析返回值。Java 在查找时直接抛出异常。此处指提取表达式或断言左侧的变量，与请求前解析期望值的失败是两个场景。 |
| 同一步的提取之间引用 | **一致。** 每个提取使用进入该步骤时的变量。提取结果合并后才供断言和后续步骤读取。 |

源码：[Go 字段查找与提取](../../httprunner/step_request_response.go#L123)、[Go 正则查找](../../httprunner/step_request_response.go#L249)、[Java 查找与提取](../src/main/java/io/github/httprunner/HttpStepExecutor.java#L83)、[Java 表达式求值](../src/main/java/io/github/httprunner/HttpStepExecutor.java#L214)。

## 比较本身的边界

| 场景 | 最终效果 |
| --- | --- |
| 字符串前缀、后缀，字符串包含，对象键包含 | **普通 JSON 输入一致。** 容器包含的比较规则会影响数组中的数值和复合对象。 |
| 字符串、数组和对象长度 | **普通输入一致。** 字符串长度按 UTF-8 字节数计算，数组和对象按元素或键数量计算。 |
| 类型匹配 | **不同。** Go 比较运行时具体类型，Java 比较 JSON 类型，并区分整数和小数。Go 可能区分 `int` 和 `int64`，Java 不区分这两种整数表示。 |
| HTTP 标量数值相等 | **不同。** Java 按十进制数值比较，`1.0` 等于 `1`，`1.9` 不等于 `1`。Go 的 `EqualValues` 可以把 `1.9` 转成整数 `1` 后比较。 |
| 数值排序和数组成员比较 | **边界不同。** Java 对数值排序使用十进制值，并在数组成员比较中统一整数表示。Go 的断言受实际运行时类型影响。大整数也可能因 Go 的响应解码或标量转换改变比较结果。 |
| Unicode 忽略大小写 | **普通 ASCII 一致。** Go 用 `strings.EqualFold`，Java 用 `equalsIgnoreCase`。特殊 Unicode 字符可能得到不同结果。 |

源码：[Go 内置断言](../../httprunner/internal/builtin/assertion.go#L11)、[Go 响应标量转换](../../httprunner/step_request_response.go#L236)、[Java 比较操作](../src/main/java/io/github/httprunner/Comparison.java#L9)。

## 验证依据

Java 已有端到端用例覆盖 18 种断言、文本正则提取、协议和 Cookie，以及缺少期望值变量时请求前失败。上表中的边界差异来自源码对照，未逐条执行 Go 与 Java 的对照测试。[Java HTTP 回归](../src/test/java/io/github/httprunner/HttpCaseTest.java#L42)
