# 证据索引

> 本目录保存测试执行与界面截图索引，供《校园事务问答系统测试报告.md》§3/§6、《测试用例表.md》与《过程记录.md》引用。每条证据都能对应到提交、命令和用例编号。

## 1 目录

| 目录 | 内容 | 对应基线 | 测试规模 |
| --- | --- | --- | --- |
| `2026-12-17-refactor-v2.2.0/` | 4 个测试类的 Surefire XML 与文本输出 + Maven 完整日志 | `refactor/spring-boot-layout`（合并入 `main` 的 v2.2.0） | 23 个测试方法 / 102 个快照场景 |
| `ai-corrections/` | AI 纠错案例汇总（错在哪、怎么发现、怎么修、如何回归） | v2.2.0 及文档整理过程 | 5 个案例，对应 `CONTRIBUTING.md` §8、操作指引 §12 |
| `../media/` | 8 张界面截图（登录、问答命中/未命中、我的工单、工单处理、知识库维护、运行数据、待审核） | v2.1.1 演示界面（页面结构与 v2.2.0 一致） | TC-U-01～U-08 |

## 2 复跑方法

```bash
cd server
mvn -B -ntp clean test
```

Surefire 报告会重新生成到 `server/target/surefire-reports/`；本目录保留的是对应基线的原始输出，用于答辩时对照，不随每次运行覆盖。

## 3 证据与用例的对应

| 证据 | 覆盖范围 | 对应文档 |
| --- | --- | --- |
| `2026-12-17-refactor-v2.2.0/TEST-campusqa.WorkflowIntegrationTest.xml` | 10 个端到端 HTTP 用例（TC-A-01～A-10） | 测试报告 §3.2；`测试用例表.md` §1 |
| `2026-12-17-refactor-v2.2.0/TEST-campusqa.ContentRegressionTest.xml` | 5 个检索与安全规则回归（TC-B-01～B-05） | 测试报告 §3.3；`测试用例表.md` §1 |
| `2026-12-17-refactor-v2.2.0/TEST-campusqa.RequestValidationTest.xml` | 7 个 MockMvc 校验用例（TC-C-01～C-07） | 测试报告 §3.4；`测试用例表.md` §1 |
| `2026-12-17-refactor-v2.2.0/TEST-campusqa.RouteSnapshotTest.xml` | 1 个快照比对方法，覆盖 102 个场景（TC-D-01） | 测试报告 §3.5；`测试用例表.md` §1/§2 |
| `2026-12-17-refactor-v2.2.0/mvn-test-output.txt` | 完整 `mvn -B -ntp -o clean test` 日志 | 测试报告 §3.1、§6 |
| `ai-corrections/README.md` | AI 辅助产物的 5 个纠错案例（响应字段读法、权限文案、规则话术、排序缺陷、临时 workflow 缩进） | 过程记录 §2、§5；`CONTRIBUTING.md` §8 |
| `../media/01-登录页.png` | 登录页品牌栏与表单 | TC-U-01 |
| `../media/02-学生问答命中.png` | 学生命中问答 | TC-U-02 |
| `../media/03-学生问答未命中.png` | 学生未命中与相近问题 | TC-U-03 |
| `../media/04-学生我的工单.png` | 学生我的工单与超时提示 | TC-U-04 |
| `../media/05-工单处理.png` | 老师工单处理列表 | TC-U-05 |
| `../media/06-知识库维护.png` | 老师知识库列表 | TC-U-06 |
| `../media/07-运行数据.png` | 运行数据页 | TC-U-07 |
| `../media/08-待审核.png` | 专家待审核页 | TC-U-08 |

## 4 说明

- `2026-12-17-refactor-v2.2.0/` 的 XML/txt 均为 `mvn -B -ntp -o clean test` 的 Surefire 原生输出，未手工修改；本地构建使用 JDK 18.0.2 运行、字节码目标 Java 17，与 CI Temurin 17 一致。
- 结果摘要：`Tests run: 23, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。
- 快照基线文件在 `server/test/snapshots/`（102 份 `.json`，无 `.actual.json`），随源码提交，不在本目录重复存放。
- 截图只用于界面文案与流程的人工验收，不替代接口断言；接口与页面数据行为以快照为准。
- 快照测试使用固定时钟 `2026-10-29T01:00:00Z`（Asia/Shanghai 09:00），因此证据中的时间为该固定时间而非运行当天。