# AI 纠错案例

> 对应 `CONTRIBUTING.md` §8 与《架构设计后确认与分阶段实现操作指引（学生版）》§12 最小材料包第 5 项“AI 纠错案例”。  
> 说明：AI 仅用于资料整理、脚手架、测试草稿与文档草稿；所有决定、修复和复核均由项目组成员完成。本目录保留“错在哪、怎么发现、怎么修、如何回归”的摘要，原始测试输出见 `../2026-12-17-refactor-v2.2.0/`。

## 案例 1：快照测试误读 CSV 响应字段

| 项 | 内容 |
| --- | --- |
| 错在哪 | AI 辅助生成的快照测试辅助方法 `textOf()` 从 `body.data.text` 读取 CSV 文本，实际统一信封下 CSV 文本在响应对象顶层 `text` 字段 |
| 怎么发现 | 首次录制快照后测试失败，人工对照 `RouteSnapshotTest` 与响应结构 |
| 怎么修 | 将 `textOf()` 改为读取顶层 `text` 字段；业务代码未改 |
| 如何回归 | `mvn -B -ntp clean test` 全绿；快照 113/115 断言通过；连续两次只比对一致 |
| 证据 | `../2026-12-17-refactor-v2.2.0/TEST-campusqa.RouteSnapshotTest.xml`；`../../校园事务问答系统测试报告.md` §5 第 2 项 |

## 案例 2：学生导出权限错误文案写错

| 项 | 内容 |
| --- | --- |
| 错在哪 | AI 草拟测试预期时按“权限前置拦截”猜测文案，实际为服务层文案「只有业务老师或审核专家可以维护知识库」 |
| 怎么发现 | 首次 `mvn test` 中 `RequestValidationTest.knowledgeValidation` 失败；人工核对 `KbService` 业务口径 |
| 怎么修 | 按真实业务文案修正测试期望，没有为迎合测试改业务代码 |
| 如何回归 | `RequestValidationTest` 7 个方法通过；证据中 V-05 通过 |
| 证据 | `../2026-12-17-refactor-v2.2.0/TEST-campusqa.RequestValidationTest.xml`；`../../校园事务问答系统测试报告.md` §5 第 3 项 |

## 案例 3：高风险规则测试话术不在规则内

| 项 | 内容 |
| --- | --- |
| 错在哪 | AI 生成的人身安全用例「室友被人威胁了怎么办」不含规则关键词「威胁我」，按 `Safety` 规则本不应命中，AI 误当成应命中样本 |
| 怎么发现 | 首次 `mvn test` 中 `ContentRegressionTest.highRiskRules` 失败；人工对照 `Safety` 规则与人工确认话术 |
| 怎么修 | 改用真实触发话术「有人威胁我，还说要尾随我」；业务规则未改 |
| 如何回归 | `ContentRegressionTest` 5 个方法通过；`WorkflowIntegrationTest.safetyFallback` 通过 |
| 证据 | `../2026-12-17-refactor-v2.2.0/TEST-campusqa.ContentRegressionTest.xml`；`../../校园事务问答系统测试报告.md` §5 第 4 项 |

## 案例 4：列表同分排序不稳定（真实业务缺陷）

| 项 | 内容 |
| --- | --- |
| 错在哪 | 迁移时沿用旧 SQL，`hotQuestions` 等列表只按计数排序，缺少 `id` 次序键；同一分数/时间的条目顺序不稳定（AI 未主动指出） |
| 怎么发现 | 连续第二次只比对模式快照失配 `25-学生-热门问题`（id 37/45 顺序互换）；人工定位为真实缺陷而非偶发环境问题 |
| 怎么修 | `QaService.hotQuestions` 及同类相关/知识列表/书签/工单/统计 Top6 查询全部补 `id` 次序键；重录快照 |
| 如何回归 | `mvn -B -ntp test` 连续两次只比对模式全绿；102 份快照一致、无 `.actual.json` |
| 证据 | `../../校园事务问答系统测试报告.md` §5 第 1 项；`../2026-12-17-refactor-v2.2.0/mvn-test-output.txt` |

## 案例 5：文档整理临时工作流 YAML 缩进错误

| 项 | 内容 |
| --- | --- |
| 错在哪 | AI 辅助生成临时 GitHub Actions 工作流时，Python 多行字符串在 YAML 块标量中缩进不足，工作流未按预期执行，`main` 仍停留在旧提交 |
| 怎么发现 | 人工核验 GitHub `main` 提交记录与 `docx/` 目录，发现未产生预期提交；没有把“已提交 workflow”误报为“已更新” |
| 怎么修 | 把变换逻辑拆为独立 `.github/apply_restructure.py` + 精简 workflow；脚本校验 20 份 Markdown SHA256 后重建单一 `refactor` 提交并强推；临时脚本/workflow 从最终树移除 |
| 如何回归 | `main` 历史显示单一 `refactor` 提交（`8f569c6eef76c48503622a9d508b4c924c12c026`）；`.github/workflows/` 仅保留 `ci.yml`；`docx/` 四文件夹结构核验通过 |
| 证据 | GitHub 提交记录；`../../基线索引.md` §1、§3；`../../04-过程协作/过程记录.md` §2 第 7 项 |

## 复核结论

以上案例均由项目组成员人工发现、判断、修复并复核；未使用 AI 代替业务确认或审查。后续 AI 辅助产出需遵守：先读任务与基线、发现未决规则先提问、完成后提供 diff 摘要与真实测试结果、不伪造运行结果/截图/提交号。