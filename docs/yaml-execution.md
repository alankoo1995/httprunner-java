# 执行 YAML 用例

`TestCaseYaml.fromYaml(Path)` 读取一个文件并返回 Java `TestCase`。加载器解析配置、步骤和引用。请求由已有的 `TestCaseRunner` 发送。也可用 `TestCaseYaml.fromYaml(String)` 加载文本。

```java
TestCase testCase = TestCaseYaml.fromYaml(Paths.get("testcases/order.yaml"));
new TestCaseRunner().run(testCase);
```

## 与 Go 版的对应关系

| Go 实现 | Java 加载与执行行为 |
| --- | --- |
| [loader.go](../../httprunner/loader.go) 的 `LoadFileObject` | 读取 UTF-8 文件，处理 BOM，识别 `.yaml`、`.yml` 和引用中的 `.json`。 |
| [testcase.go](../../httprunner/testcase.go) 的 `GetTestCase`、`loadISteps` | 读取 `config` 和有序的 `teststeps`。API 和子用例可内嵌，也可通过路径引用。循环引用会产生加载错误。 |
| [plugin.go](../../httprunner/plugin.go) 的 `GetProjectRootDirPath` | 向上寻找项目标记。找不到标记时，文件入口以入口文件所在目录为根，文本入口以当前目录为根。 |
| [compat.go](../../httprunner/compat.go) 的正文和断言转换 | `body` 优先于旧字段 `json` 和 `data`。支持 `{check, assert, expect, msg}` 和 `{断言名: [表达式, 期望值, 消息]}`，也转换 Go 处理的连字符字段名。 |
| [parser.go](../../httprunner/parser.go) 的 URL 构建、API 合并 | 使用 `base_url` 拼接相对路径。URL 无查询串时补尾斜杠。有查询串时保留请求路径。调用方可覆盖 API 的变量、提取器和同表达式断言。 |
| [step_request.go](../../httprunner/step_request.go) 的请求准备 | 支持变量替换、请求头、参数、Cookie、JSON、文本和表单正文，以及请求超时。跨步骤保留服务器返回的 Cookie。 |
| [parameters.go](../../httprunner/parameters.go) 的 `ConvertParameters` 和顺序迭代 | 支持标量、元组、映射和 `${parameterize(file.csv)}`。独立参数组生成笛卡尔积。`limit` 控制执行次数。步骤也可配置参数和 `loops`。 |
| [step_testcase.go](../../httprunner/step_testcase.go) 的子用例执行 | 执行器为子用例建立独立会话，并将声明的导出值写回父会话。 |

Java 加载器目前覆盖 HTTP 回归用例。目录批量发现、`.env`、插件函数、钩子、其他类型的步骤、随机参数策略以及 Go 的 TLS 和 HTTP/2 配置属于未移植范围。遇到未知字段时，加载错误会指出字段位置。`allow_redirects` 可作为兼容字段读取，运行时采用客户端默认的重定向行为。含 Java 回调、SQL 或自定义步骤的导出文件仍可用于审阅，其快照无法恢复 Java 实现。
