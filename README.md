# 宁事通 · 校园事务问答系统（Java 版）

宁波大学 基线小队：崔乐天、排祖拉、赵晗琪、鄢凌霄  
版本：2.2.0（Spring Boot 重构版，2026-12-17）  
代码基线：`main` 分支；Maven 构建，23 个测试 + 102 份路由快照  
上一版本：2.1.1（纯 `com.sun.net.httpserver` + SQLite 版，已归档在旧仓库历史）

> **审阅入口：`docx/基线索引.md`。** 所有需要审阅的文档都在 `docx/`；源码在 `server/`；测试证据在 `docx/evidence/`。

---

## 一、五份交付物

| 交付物 | 位置 | 说明 |
| --- | --- | --- |
| 系统代码 | `server/` | Java 17 + Spring Boot 3.5.16 + Spring Security + Spring JDBC + H2；`mvn -B -ntp test` 23 个测试全绿 |
| 系统说明 | [docx/系统说明.md](docx/系统说明.md) | 运行、范围、架构、规则、测试与演示 |
| 测试脚本 | `server/test/campusqa/` + `.github/workflows/ci.yml` | 4 个测试类 + 102 份快照；CI 在 PR/main 上执行 |
| 测试文档 | [docx/校园事务问答系统测试报告.md](docx/校园事务问答系统测试报告.md)、[docx/测试用例表.md](docx/测试用例表.md) | 23 个测试方法（含 102 个快照场景）的执行记录 |
| 设计报告 | [docx/设计报告.md](docx/设计报告.md) | 架构、数据、状态机、模块、接口概览、需求追踪 |

---

## 二、快速开始（从源码复现）

### 1. 环境

| 项目    | 要求                               |
| ----- | -------------------------------- |
| JDK   | 17 或以上（CI 使用 Temurin 17） |
| Maven | 3.9.x                            |
| 数据库   | H2 2.x 内嵌，无需安装                   |
| 端口    | 源码启动 8088；启动脚本 8088（被占切 8089）              |

不需要 Node.js、npm、MySQL 或 Docker。

### 2. 启动

```bat
cd /d <仓库路径>\server
mvn -B -ntp spring-boot:run
```

源码启动默认打开 `http://localhost:8088`。也可以双击项目根目录的 `启动系统.cmd`（需先把 jar 放进 `app/`，见第 4 节）。首次启动会在 `server/data/campus-qa.mv.db` 创建 H2 文件库，初始化 68 条知识、12 个分类、7 个演示账号和 5 张演示工单。

### 3. 演示账号

| 角色  | 账号         | 密码     | 姓名 / 单位 |
| --- | ---------- | ------ | --- |
| 学生  | `20230001` | `123456` | 张小满 / 信息科学与工程学院 |
| 学生  | `20230002` | `123456` | 林清和 / 商学院 |
| 学生  | `20230003` | `123456` | 周予安 / 海洋学院（梅山校区） |
| 业务老师（教务处） | `jwc01`    | `123456` | 王老师 / 教务处学籍科 |
| 业务老师（学生处） | `xsc01`    | `123456` | 陈老师 / 学生发展与服务处 |
| 审核专家（政策） | `review01` | `123456` | 李老师 / 学校办公室（政策审核） |
| 审核专家（业务） | `review02` | `123456` | 赵老师 / 学生发展与服务处（业务审核） |

学生自助注册不在本期范围；账号由种子数据 `SeedData` 初始化。

### 4. 直接运行发布包（推荐）

1. 把 `campus-qa.jar` 放进项目的 `app/` 目录（没有 `app/` 就新建一个），最终路径为 `campus-qa/app/campus-qa.jar`。
2. 双击项目根目录的 `启动系统.cmd`；或在项目根目录执行：

   ```bat
   java -jar app\campus-qa.jar
   ```

3. 浏览器打开 `http://localhost:8088`（`启动系统.cmd` 默认端口）；直接 `java -jar` 时默认也是 `http://localhost:8088`。

只需要 JDK 17 或以上，不需要 Maven、MySQL、Node.js 或 Docker。首次启动会创建 `data/campus-qa.mv.db`（在启动目录下；用 `启动系统.cmd` 时为仓库根目录的 `data/`），删除 `data/` 即可重置。

### 5. 从源码打包（可选）

需要自己构建 jar 时：

```bat
cd /d <仓库路径>\server
mvn -B -ntp -DskipTests package
copy target\campus-qa.jar ..\app\
cd ..
启动系统.cmd
```

### 6. 复跑测试

```bat
cd /d <仓库路径>\server
mvn -B -ntp test
```

预期：

```text
Tests run: 23, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

原始输出见 `docx/evidence/`，用例明细见 `docx/测试用例表.md`。快照基线位于 `server/test/snapshots/`（102 份）；有意的行为变更用 `mvn -B -ntp test -Dsnapshot.update=true` 重录并单独提交。

---

## 三、目录结构

```text
campus-qa/
├─ 启动系统.cmd                 # 双击启动（需 app/ 下已有 jar）
├─ app/campus-qa.jar            # 构建产物，仓库不提交
├─ docx/                        # 全部审阅文档
│  ├─ 基线索引.md               # 审阅入口
│  ├─ 系统说明.md
│  ├─ 设计报告.md
│  ├─ 接口与关键设计说明书.md
│  ├─ 架构确认与决策记录.md
│  ├─ 分阶段实现与测试计划.md
│  ├─ 校园事务问答系统测试报告.md
│  ├─ 测试用例表.md
│  ├─ 过程记录.md
│  ├─ 核对清单.md
│  ├─ 任务卡.md
│  ├─ media/                    # 界面截图
│  └─ evidence/                 # Surefire 输出与证据索引
├─ server/
│  ├─ pom.xml
│  ├─ resources/                # application.yml、schema.sql、static/
│  ├─ src/campusqa/             # platform / qa / kb / ticket / stats
│  └─ test/campusqa/            # 4 个测试类 + 102 份快照
├─ README.md
└─ CONTRIBUTING.md
```

- 源码包名是短名 `campusqa`，不是 `edu/campus/...`。
- 后端按 `platform`、`qa`、`kb`、`ticket`、`stats` 五个包组织；前端是 `index.html`、`login.html`、`assets/app.css`、`assets/app.js`（无构建原生 JS）。
- 测试类：`WorkflowIntegrationTest`、`ContentRegressionTest`、`RequestValidationTest`、`RouteSnapshotTest`。

---

## 四、文档地图

| 文档 | 用途 |
| --- | --- |
| `docx/基线索引.md` | 材料包入口：资产、版本、确认人、Q/ADR 结论 |
| `docx/系统说明.md` | 运行、范围、架构、规则、测试与演示 |
| `docx/设计报告.md` | 架构、数据、状态机、模块、接口概览、需求追踪 |
| `docx/接口与关键设计说明书.md` | 接口契约与关键写接口详述 |
| `docx/架构确认与决策记录.md` | Q 与 ADR 结论、旧架构到 Spring Boot 的迁移决策 |
| `docx/分阶段实现与测试计划.md` | 阶段划分、风险与退出条件 |
| `docx/校园事务问答系统测试报告.md` | 23 个测试方法、102 个快照场景的执行记录 |
| `docx/测试用例表.md` | 关键用例的场景、预期与证据 |
| `docx/过程记录.md` | 交叉审查与验收记录 |
| `docx/核对清单.md` | 答辩前手工核对步骤 |
| `docx/任务卡.md` | 已执行任务的模板 G 记录 |

---

## 五、已实现范围

- 学生：登录、提问（命中/未命中/高风险兜底）、我的提问与反馈、热门问题、知识库浏览/收藏、提交工单、取消工单、工单评价。
- 业务老师：知识条目新建/编辑/提交审核/归档/恢复、知识库 CSV 导出、工单受理/答复/关闭/沉淀为知识、运行数据。
- 审核专家：待审核队列、交叉审核（不能审核自己创建的条目）、通过/驳回、运行数据与未命中清单导出。
- 规则：检索阈值 0.45、最多返回 5 条；5 类高风险问题命中即兜底、不检索；知识四态（草稿/待审核/已发布/归档）+ 版本号 + 乐观并发；工单五态（待受理/已受理/已答复/已关闭/已取消）；48 小时未受理/未答复提示；登录限流 429；CSRF 校验。

范围外：真正的大模型生成回答、校园统一身份认证、短信/邮件通知、多租户、学生自助注册、后台管理界面独立拆分。详见 `docx/系统说明.md`。

---

## 六、常见问题

| 现象 | 处理 |
| --- | --- |
| 8088 被占用 | 用 `启动系统.cmd 8089`，或设置 `SERVER_PORT=8089` 后重启 |
| `mvn` 找不到 | 安装 Maven 3.9+，或在 IDEA 的 Maven 面板执行 |
| 双击启动提示缺少 jar | 先按第 5 节生成 `app/campus-qa.jar` |
| 登录失败 | 确认首次启动已初始化账号；删除 `data/` 后重启可重置；连续输错会触发限流，等待后重试 |
| 页面 401/403 | 会话过期或角色不符；重新登录；非 GET 请求需先取 `/api/auth/csrf` 并带 `X-CSRF-TOKEN` 头（前端已自动处理） |
| 修改代码后页面没变 | 重启服务；前端按 `Ctrl+F5` 强制刷新 |
| 测试数据污染 | 测试使用 H2 内存库，不影响 `data/`；手工演示数据可删 `data/` 重置 |