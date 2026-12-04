# YAML 文件上传示例

在本目录启动使用 httprunner-java 的 Java 程序。运行前，确保本机 8080 端口上的测试服务接受 `POST /upload/`，并在上传成功后返回 HTTP 204。

```java
new TestCaseRunner().runYaml(Paths.get("testcases"));
```

也可以在 Java DSL 中直接引用同一份 API 文件。执行时，用例配置需要提供 `uploadFile` 和 `note`。

```java
HttpStep upload = Step.of("上传报告")
        .callRefApi(Paths.get("apis/upload-document.yaml"));
```

`proj.json` 是项目根目录标记。`api` 引用从项目根目录解析，上传文件从 Java 进程当前目录解析。
