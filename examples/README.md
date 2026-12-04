# HttpRunner Java 示例

这些示例使用 TestNG。每个测试类管理自己的本地示例服务，运行无需访问业务环境。
## 运行示例

先安装 JDK 8 和 Maven。将 `JAVA_HOME` 指向 JDK 8，并用 `mvn -version` 确认 Maven 使用 Java 1.8。macOS 可以使用以下命令。

```sh
export JAVA_HOME="$(/usr/libexec/java_home -F -v 1.8)"
export PATH="$JAVA_HOME/bin:$PATH"
mvn -version
```

在 HttpRunner Java 仓库根目录执行下列命令。

```sh
mvn test
```

只运行示例时，从仓库根目录执行。

```sh
mvn '-Dtest=example.httprunner.*Test' test
```

从仓库根目录安装当前版本后，也可以用独立示例 POM 运行。

```sh
mvn -DskipTests install
mvn -f examples/pom.xml test
```

## 先读一个业务流程

[OrderCancellationTest.java](../src/test/java/example/httprunner/OrderCancellationTest.java) 展示用户登录、创建订单、确认订单状态、取消订单，再查询最终状态。`cancellationCases()` 列出用例。打开 `cancelExistingOrder()` 或 `rejectCancellationOfMissingOrder()` 即可按顺序阅读对应流程。`@DataProvider` 提供这份用例，`@Test` 负责执行。

- `Config.of(...)` 集中声明环境地址和业务输入 `sku`。
- `callRefCase(...)` 复用可单独运行的登录用例。登录导出的 `token` 和创建订单提取的 `orderId` 通过变量传给后续步骤。登录引用的 `withVariables(...)` 提供 `baseUrl`，子用例的 `Config.baseUrl("$baseUrl")` 直接使用它。
- 每个步骤把请求、提取和断言写在一起。最后一步同时核对订单号和 `CANCELLED` 状态。

```sh
mvn -Dtest=OrderCancellationTest test
```

上面的命令会启动本地示例服务。已有兼容本示例 API 和测试数据的远程测试环境时，可以显式指定地址。此用例会创建和取消订单。

```sh
mvn -Dtest=OrderCancellationTest -Dhttprunner.baseUrl=https://qa.example.com test
```


## 编写用例

- [HealthCheckTest.java](../src/test/java/example/httprunner/HealthCheckTest.java) 发出一个 GET 请求，检查 HTTP 状态码和 JSON 正文。可以用它作为首个用例的模板。
  同一个测试类也保留了一个断言失败示例。服务实际返回 `UP`，用例故意断言 `body.status` 为 `DOWN`。TestNG 验证收到这条断言错误，所以测试整体通过。展开 Allure 中的「演示：响应正文断言失败」，可以看到失败步骤以及预期值和实际值。
- [LoginTest.java](../src/test/java/example/httprunner/LoginTest.java) 通过 `@DataProvider` 返回 `TestCase[]`。TestNG 将每个用例作为单个参数传给 `loginSuccess(TestCase)`。
- [OrderFlowTest.java](../src/test/java/example/httprunner/OrderFlowTest.java) 引用登录用例，用 JMESPath（查询 JSON 的表达式）提取令牌。父用例使用令牌下单，再提取订单号并查询订单。
- [orders.csv](../src/test/resources/examples/orders.csv) 有两行数据。首列 `name` 为报告中的行名。后两列 `sku` 和 `expectedStatus` 提供步骤中的 `$sku` 和 `$expectedStatus`。现货应返回 `CREATED`，预订应返回 `PENDING`。用例配置中的 CSV 至少要有一行数据。只有表头时，HttpRunner 会在执行步骤前报错。

订单示例用同一流程演示两种数据驱动方式。`run(testCase)` 由 HttpRunner 读取整份 CSV。`@DataProvider` 模式由 TestNG 对每行调用一次测试，测试再通过 `run(testCase, name, inputs)` 执行当前行。订单通过 `withVariables(...).callRefCase(() -> { return LoginTest.login(); })` 复用独立登录测试的用例定义。

## 执行 SQL 用例

[SqlOrderTest.java](../src/test/java/example/httprunner/SqlOrderTest.java) 分别用 Java 定义和 [sql-order.yaml](../src/test/resources/examples/sql-order.yaml) 执行同一流程。两种方式都在 H2 内存数据库中创建一条订单，查询并提取订单号，再用该订单号更新和核对状态，最后删除订单并查询确认。SQL 用 `?` 绑定参数。写入通过 `affectedRows` 检查受影响的行数，查询通过 `rows` 读取结果。用例运行无需数据库账号或外部服务。

```sh
mvn -Dtest=SqlOrderTest test
```

## 查看结果

Surefire 将 TestNG 测试结果写入 `target/surefire-reports/`。Allure 将原始结果写入 `target/allure-results/`。在用例详情中下载 `testcase.yaml` 可以查看用例定义。在各 HTTP 步骤中展开请求和响应附件可以查看实际数据。附件和断言诊断保留原值。

从仓库根目录运行测试并生成单文件 Allure 报告。

```sh
mvn test allure:report
```

在浏览器中直接打开 `target/site/allure-maven-plugin/index.html`。测试数据已嵌入 HTML，打开报告无需启动服务。测试已经运行过时，可以直接运行 `mvn allure:report`，复用 `target/allure-results/` 中的结果。

使用独立示例 POM 时，运行 `mvn -f examples/pom.xml test allure:report`，然后打开 `examples/target/site/allure-maven-plugin/index.html`。
