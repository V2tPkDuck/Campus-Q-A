# 协作规范（CONTRIBUTING）

本文件规定本组如何提交、审查、合并代码与文档，对应《架构设计后确认与分阶段实现操作指引》第 7 步（小步编码、审查和测试）与第 12 节（最小材料包）。目标是让“谁改了什么、谁审的、测试是否真跑过、文档是否同步”有据可查。

## 1 仓库与目录

| 目录 | 放什么 | 是否提交 |
| --- | --- | --- |
| `server/` | Java 源码、`schema.sql`、`application.yml`、前端静态文件、测试与快照 | 提交 |
| `docx/` | 全部审阅文档：基线索引、系统说明、设计报告、接口说明书、ADR、阶段计划、测试报告、测试用例表、过程记录、核对清单、任务卡 | 提交 |
| `docx/evidence/` | Surefire 原始输出、界面截图、证据索引 | 提交 |
| `docx/media/` | 文档插图（界面截图） | 提交 |
| `app/campus-qa.jar` | 构建产物 | 不提交 |
| `data/`、`server/data/` | 运行期 H2 数据库 | 不提交 |
| `_internal/` | 组内工作稿、重构建议、旧 Word 稿 | 不提交，`.gitignore` 已挡 |

- 审阅入口是 `docx/基线索引.md`；README 只做导航与复现说明。
- 文档只在 `docx/` 维护一份；README、CONTRIBUTING 不重复正文，只链接。
- 旧版 v2.1.1 文档（需求规格、数据库设计、部署说明、数据来源等）的现行口径已合并进 `docx/` 各文档；过时工作稿放 `_internal/`，不要提交。

## 2 分支与合并

- `main` 只通过 Pull Request 合入，禁止直接 push。
- 一人一分支，分支名带任务号：`feat/TASK-02-qa-csrf`、`fix/TASK-05-ticket-rate`、`docs/TASK-07-baseline`。
- 分支从最新 `main` 开出；合并前 `git fetch && git rebase origin/main`。
- 合并一律用 **Squash merge**；`main` 上每个提交对应一个任务。
- 不 force-push 公共分支；需要重做时新开分支。

## 3 提交信息

```text
<范围>: <做了什么>

关联: FR-__ / ADR-__ / Q-__ / issue #__
测试: <实际执行的命令与结果>
```

范围取值：`qa` `kb` `ticket` `stats` `platform` `ui` `schema` `docs` `test` `chore`。

禁止：`update`、`fix bug`、`修改` 这类无法审查的信息；多个不相关任务塞进一个提交；声称跑了测试但没附输出。

## 4 Pull Request 与审查

- 每条 PR 必须填写 `.github/pull_request_template.md`（任务卡 + 审查记录，对应模板 G/H）。
- PR 必须由**另一位成员**审查；审查人不能是实现者；**AI 不能充当审查人**。
- 审查人至少确认：
  1. 没有改变验收预期、没有删除约束、没有加入未批准的功能；
  2. 权限、CSRF、事务、并发、幂等有对应检查；
  3. 测试是真跑的，审查人能按命令复现；
  4. 文档已同步（`docx/` 内对应文件与 `基线索引.md`）。
- 跨切面（权限、CSRF、事务、并发、`schema.sql`、部署）由平台负责人会签。

| 域           | 负责人 |
| ----------- | --- |
| A 问答与安全兜底   | 崔乐天 |
| B 知识库与平台   | 排祖拉 |
| C 工单与前端交互   | 赵晗琪 |
| D 统计导出 + 测试部署 | 鄢凌霄 |

## 5 提交前必须做

```bash
cd server
mvn -B -ntp test
```

- 必须是 `Tests run: 23, Failures: 0, Errors: 0, Skipped: 0`；把真实输出贴进 PR。
- 改前端后按 `Ctrl+F5` 手工走一遍受影响页面；改 `schema.sql` 后删除 `data/` 重启，确认首次建库可用。
- 改接口、状态机、规则参数时，先改 `docx/接口与关键设计说明书.md` 或 `docx/架构确认与决策记录.md`，再改代码，最后同步 `docx/系统说明.md`、测试报告和快照。
- 快照变更必须有意识：`mvn -B -ntp test -Dsnapshot.update=true` 后单独提交，并在 PR 说明“有意的行为变更”。
- 非 GET 请求必须通过 `TestHttp` / 前端 `api()` 自动附带 CSRF 请求头，不要在测试里手写绕过。

## 6 文档变更规则

| 变更类型 | 必须同步 |
| --- | --- |
| 新增/修改接口 | `docx/接口与关键设计说明书.md`；`docx/设计报告.md` §5；快照；测试用例表 |
| 新增/修改 Q 或 ADR | `docx/架构确认与决策记录.md`；`docx/基线索引.md` §4 |
| 新增/修改规则参数 | `docx/系统说明.md` 规则表；`docx/设计报告.md`；测试 |
| 新增/修改测试 | `docx/测试用例表.md`；`docx/校园事务问答系统测试报告.md`；`docx/evidence/` |
| 阶段/任务变化 | `docx/分阶段实现与测试计划.md`；`docx/任务卡.md`；`docx/基线索引.md` |
| 交付物版本变化 | `docx/基线索引.md`；README 的基线信息 |

- 文档中的结论必须可检验：写清楚“谁确认、哪一天、依据是 issue/PR/测试”。
- 不写未决占位；没有决定的事先记为项目组设定，并在 `架构确认与决策记录.md` 留结论。
- 不在多个文档重复同一张表；用链接指向唯一来源。

## 7 不进仓库的东西

| 内容                                     | 原因                  | 处理                          |
| -------------------------------------- | ------------------- | --------------------------- |
| `app/campus-qa.jar`                    | 构建产物，每次打包都会变        | 本地 `mvn package` 生成或由交付包提供 |
| `data/`、`server/data/`                 | 运行期数据库              | 永不提交；重置时删除                  |
| `server/target/`、`.idea/`、`.vscode/`   | 构建/IDE 目录           | `.gitignore` 已挡             |
| `server/test/snapshots/*.actual.json`  | 快照失配时的临时输出          | `.gitignore` 已挡             |
| `_internal/`                           | 组内工作稿、重构建议、旧 Word 稿 | `.gitignore` 已挡             |
| 任何密码 / Token / 私钥 | 安全 | 永不提交（演示账号为公开种子数据，除外） |

## 8 AI 使用约束

- **可以**：生成候选方案、草拟文档与代码、检查影响面、写测试。
- **不可以**：代替人确认业务规则（Q）、代替人做架构取舍（ADR）、代替人审查、宣布阶段验收通过。
- 用 AI 生成的内容，提交者必须先读懂并能解释，否则不要提交。
- 发现 AI 生成内容有错，按“错在哪、怎么发现、怎么修、如何回归”写入 `docx/evidence/ai-corrections/`；这是答辩材料之一。

## 9 交付打包

- 审阅材料：`docx/` 整个目录（含 `evidence/`、`media/`）。
- 系统代码：`server/`；可执行包：`app/campus-qa.jar`（由 `mvn -B -ntp -DskipTests package` 生成，单独放入交付压缩包）。
- 启动脚本：根目录 `启动系统.cmd`（默认 8088，8088 被占自动切 8089；源码 `mvn spring-boot:run` 同为 8088）。
- 提交前按 `docx/核对清单.md` 走一遍；在 `docx/基线索引.md` 记录本次基线与用例数。