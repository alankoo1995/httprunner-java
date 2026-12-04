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

## 使用 JDBC 执行 SQL 步骤

[sql-order.yaml](../src/test/resources/examples/sql-order.yaml) 通过 `sql` 声明 SQL 步骤。JDBC 返回结果集时，用 `rows` 提取和校验。返回更新计数时，用 `affectedRows` 校验。在 YAML 中可写成 `eq: [affectedRows, 1]`。`parameters` 按顺序绑定 SQL 中的 `?`。

```java
new TestCaseRunner().run(TestCaseYaml.fromYaml(Paths.get("sql-order.yaml"), dataSource));
```

调用方提供 JDBC 数据源，YAML 文件声明 SQL 步骤和参数。

## SQL 断言的类型与转换边界

SQL 执行器用 JDBC 的 `ResultSet.getObject()` 读取列值，再转成内存中的 JSON 树。SQL 与 HTTP 共用 JMESPath、`extract` 和 `validate`。SQL 的 `eq` 有自己的数值比较规则。

| 实际值与期望值 | 当前 SQL `eq` 行为 |
| --- | --- |
| 数字 `42` 与字符串 `"42"` | 失败。带前导零的标识符应写成字符串，例如 `"0042"`。 |
| 布尔值 `true` 与字符串 `"true"` | 失败。布尔值和字符串在 JSON 中是不同类型。 |
| 整数 `1` 与小数 `1.00` | 通过。数字按数值比较，数组和对象内的数字也遵循这一规则。 |
| 缺失字段与 `null` | 通过。JMESPath 查询将缺失字段和显式 `null` 都交给断言器作为 `null`。 |

已知边界：

- JDBC 返回的日期和时间对象通过 `toString()` 转成字符串。SQL 列原本是 `DATE` 还是 `TIMESTAMP`，不会保留在该字符串的类型中。
- `eq` 不检查小数位数。`type_match` 能区分 JSON 整数节点与小数节点，无法区分原始 JDBC 列类型，例如 `INT` 与 `BIGINT`。YAML 加载器未显式要求把小数解析为 `BigDecimal`，因此高精度小数的期望值可能在进入断言前失去精度。
- SQL 的 `ne` 仍使用通用比较规则。实际值为整数 `1`、期望值为小数 `1.0` 时，当前实现可能同时通过 `eq` 和 `ne`。HTTP 的 `eq` 另有 Go 兼容规则，例如期望整数 `65` 可以匹配实际字符串 `"A"`。

如果必须确认列存在且值为 `null`，分别断言整行包含列名，以及该列值为 `null`。

```yaml
validate:
  - contains: ["rows[0]", "note"]
  - eq: ["rows[0].note", null]
```

Java 加载器覆盖 HTTP 和 SQL 回归用例。`.env`、插件函数、钩子、其他类型的步骤、随机参数策略以及 Go 的 TLS 和 HTTP/2 配置属于未移植范围。遇到未知字段时，加载错误会指出字段位置。`allow_redirects` 可作为兼容字段读取，运行时采用客户端默认的重定向行为。含 Java 回调或自定义步骤的导出文件仍可用于审阅，其快照无法恢复 Java 实现。
