# 执行 YAML 用例

`TestCaseYaml.fromYaml(Path)` 读取一个文件并返回 Java `TestCase`。加载器解析配置、步骤和引用。请求由已有的 `TestCaseRunner` 发送。也可用 `TestCaseYaml.fromYaml(String)` 加载文本。

```java
TestCase testCase = TestCaseYaml.fromYaml(Paths.get("testcases/order.yaml"));
new TestCaseRunner().run(testCase);
```

## 批量加载、API 文件和上传

```java
List<TestCase> cases = TestCaseYaml.load(Paths.get("testcases"));
new TestCaseRunner().runYaml(Paths.get("testcases"), Paths.get("smoke.yml"));

HttpStep step = Step.of("查询订单").callRefApi(Paths.get("apis/get-order.yaml"));
Api reusable = Api.fromPath(Paths.get("apis/get-order.yaml"));
```

批量加载按输入顺序处理文件或目录。每个目录按路径名递归扫描。和 Go 一样，批量入口跳过扫描根目录下以点开头的子目录。其他扩展名和无效用例也会被跳过。无效用例会写入日志。没有可执行用例时，加载失败。直接读取一个文件时，会立即报告其解析错误。`runYaml` 在首个失败数据行停止，并为每个执行的数据行生成独立的 Allure 结果。

```yaml
request:
  method: POST
  url: /upload
  upload:
    document: '@"$file";type=text/plain;filename=report.txt'
    note: 'test run'
```

`upload` 可以同时包含文本和文件。以 `@` 开头的值指向文件。支持 `type` 指定媒体类型和 `filename` 覆盖文件名。值可使用用例变量。和 Go 一样，相对上传路径从进程当前目录解析，`upload` 自行生成 multipart 正文和 Content-Type。Java DSL 可用 `HttpStep.withUpload(Map)` 声明同样的字段。OkHttp 不支持为 GET 或 HEAD 携带 multipart 正文，加载后执行这类请求时会报错。

## 与 Go 版的对应关系

| Go 实现 | Java 加载与执行行为 |
| --- | --- |
| [loader.go](../../httprunner/loader.go) 的 `LoadTestCases`、`LoadFileObject` | 支持批量发现和读取 UTF-8 用例，处理 BOM，识别 `.yaml`、`.yml` 和 `.json`。 |
| [testcase.go](../../httprunner/testcase.go) 的 `GetTestCase`、`loadISteps` | 读取 `config` 和有序的 `teststeps`。API 和子用例可内嵌，也可通过路径引用。循环引用会产生加载错误。 |
| [plugin.go](../../httprunner/plugin.go) 的 `GetProjectRootDirPath` | 向上寻找项目标记。找不到标记时，文件入口以入口文件所在目录为根，文本入口以当前目录为根。 |
| [compat.go](../../httprunner/compat.go) 的正文和断言转换 | `body` 优先于旧字段 `json` 和 `data`。支持 `{check, assert, expect, msg}` 和 `{断言名: [表达式, 期望值, 消息]}`，也转换 Go 处理的连字符字段名。 |
| [parser.go](../../httprunner/parser.go) 的 URL 构建、API 合并 | 使用 `base_url` 拼接相对路径。URL 无查询串时补尾斜杠。有查询串时保留请求路径。调用方可覆盖 API 的变量、提取器和同表达式断言。 |
| [step_request.go](../../httprunner/step_request.go) 的请求准备 | 支持变量替换、请求头、参数、Cookie、JSON、文本和表单正文，以及请求超时。跨步骤保留服务器返回的 Cookie。 |
| [step_api.go](../../httprunner/step_api.go) 的 `APIPath.ToAPI` | YAML 的 `api` 字段和 Java 的 `Api.fromPath` 共用 API 文件加载逻辑。 |
| [internal/builtin/function.go](../../httprunner/internal/builtin/function.go) 的 `multipartEncoder` | `upload` 读取文件并发送 multipart 文本和文件字段。 |
| [parameters.go](../../httprunner/parameters.go) 的 `ConvertParameters` 和顺序迭代 | 支持标量、元组、映射和 `${parameterize(file.csv)}`。独立参数组生成笛卡尔积。`limit` 控制执行次数。步骤也可配置参数和 `loops`。 |
| [step_testcase.go](../../httprunner/step_testcase.go) 的子用例执行 | 执行器为子用例建立独立会话，并将声明的导出值写回父会话。 |

Java 加载器目前覆盖 HTTP 回归用例。`.env`、插件函数、钩子、其他类型的步骤、随机参数策略以及 Go 的 TLS 和 HTTP/2 配置属于未移植范围。遇到未知字段时，加载错误会指出字段位置。`allow_redirects` 可作为兼容字段读取，运行时采用客户端默认的重定向行为。含 Java 回调、SQL 或自定义步骤的导出文件仍可用于审阅，其快照无法恢复 Java 实现。
