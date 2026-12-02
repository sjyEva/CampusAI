# CampusAI 项目协作指南

## 任务依据

在仓库根目录检查 `git status -sb`、`git remote -v`，更新远程分支并阅读当周计划。团队仓库为 `sjyEva/CampusAI`。`docs/six-week-development-plan.md` 记录六周分工，`docs/CampusAI-Week2-Plan.md` 规定第二周的交接和验收，`docs/run-guide.md` 说明运行环境和登录方式。后续周次查阅当时最新的计划。使用任务分支提交 PR，由其他成员评审合并。

## 成员与代码

| 成员 | 主责与交接 |
| --- | --- |
| A 思佳怡 | 账号、角色、公共授权和全组集成 |
| B 陈用礼 | 课程、选课、章节、资料业务和收藏，后续按计划负责练习及统计。首周交接见 `docs/b-week1.md`，第二周见 `docs/b-week2.md` |
| C 张涵 | `student-miniapp/` 学生端、真实账号下的课程学习流程 |
| D 卢冰玲 | `admin-web/` 教师及管理员端 |
| E 杨宇轩 | 后端资料解析、发布状态、检索与引用。`docs/rag/api.md` 记录接口 |
| F 洪少敏 | 数据迁移、测试账号、共享环境和全组验收 |

## 开发与验证

Spring Boot 后端位于 `backend/`。课程可见范围由 `CourseRepository` 查询；资料的 UUID、解析状态、发布状态和文件版本由 `RagMaterialService` 管理。修改业务时，同时核对相关成员尚待合并的分支，沿用已经约定的接口和数据库字段。数据库变更需要兼容已有样例和历史资料。

在仓库根目录执行 `mvn -f backend/pom.xml test`。按运行指南启动真实后端后，可在独立本机测试库执行 `python scripts/verify-b-week2.py`。涉及章节资料时，核对 E 的第二周接口是否已进入所测版本，再加 `--with-chapter-links`。前端操作、共享环境和本机 HTTP 测试分别记录版本与结果。

提交接口变更时提供请求方法、路径、身份、参数、响应和异常情形，说明接口使用方及验证步骤。检查 HTTP 状态及 JSON 的 `code`。账号密码、令牌、个人 AppID、数据库文件和构建目录保留在本机。
