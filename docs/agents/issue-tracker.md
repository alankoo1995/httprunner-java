# 问题跟踪

使用本地 Markdown。每项工作使用 `.scratch/<主题>/`。

- 规格存放在 `spec.md`。发布规格时，在对应主题目录创建或更新此文件。
- 问题存放在 `issues/<两位编号>-<简名>.md`。每个问题使用一个文件，编号从 `01` 开始。读取问题时，打开对应文件。
- 给实施票分流时，用 `Label:` 记录类别 `bug` 或 `enhancement`，用 `Status:` 记录分流状态。状态名称见 [分流标签](triage-labels.md)。
- 把评论和历史追加到文件末尾的 `## Comments`。

## Wayfinder

1. 把地图存放在 `map.md`。把决策票存放在同一主题的 `issues/`。
2. 用 `Type:` 记录 `research`、`prototype`、`grilling` 或 `task`。用 `Status:` 记录 `open`、`claimed` 或 `resolved`。
3. 用 `Blocked by:` 记录阻塞票编号，以逗号分隔。按编号选择首张 `open` 且阻塞票都已 `resolved` 的票。
4. 开始处理前，把该票的状态改成 `claimed` 并保存。
5. 解决时，把答案追加到 `## Answer`，把状态改成 `resolved`。在地图的 `Decisions so far` 添加票的链接和一行结论。
