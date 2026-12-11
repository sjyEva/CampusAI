# CampusAI 项目协作指南

## 任务依据

在仓库根目录检查 `git status -sb`、`git remote -v`，更新远程分支并阅读当周计划。团队仓库为 `sjyEva/CampusAI`。`docs/six-week-development-plan.md` 记录六周分工，`docs/run-guide.md` 说明运行环境和登录方式。后续周次查阅最新计划。从最新 `origin/test` 创建任务分支，向 `test` 提交 PR。在 PR 中记录验证命令与结果，检查合并状态和仓库检查结果。开发者验证通过后可自行合并。如需其他成员评审，按下表邀请。

## 成员与代码

| 成员 | GitHub 用户名 | 主责与交接 |
| --- | --- | --- |
| A 思佳怡 | `sjyEva` | 账号、角色、公共授权和全组集成 |
| B 陈用礼 | `Combck` | 课程、选课、章节、资料、收藏、题库与练习，第四周负责统计。交接见 `docs/b-week1.md`、`docs/b-week2.md`、`docs/b-week3.md`。第三周使用 `scripts/verify-b-week3.py` 复验 |
| C 张涵 | `Inkiceee` | `student-miniapp/` 学生端、真实账号下的课程学习流程 |
| D 卢冰玲 | `LLLBlingBling` | `admin-web/` 教师及管理员端 |
| E 杨宇轩 | `yyxdmnd` | 后端资料解析、发布状态、检索与引用。`docs/rag/api.md` 记录接口 |
| F 洪少敏 | `onion-hong` | 数据迁移、测试账号、共享环境和全组验收 |

## PR 评审与通知

所有待评审的 PR 都要在 GitHub 的 **Reviewers** 栏至少指定一位组员。提交人和代开 PR 的 AI 都按下表选择。普通 PR 在创建时或创建后随即发起 Review Request，草稿转为 Ready for review 时发起。先核对 PR 作者账号，排除作者及本次改动的共同作者。已经收到邀请的评审人无需重复邀请。

| 改动范围 | 评审分工 |
| --- | --- |
| 账号、公共授权、课程及其他业务后端 | A、B 互审。由其他成员提交时，请对应的模块负责人评审 |
| 学生端、教师及管理员端 | C、D 互审。由其他成员提交时，请受影响端的负责人评审。跨两端的发布、读取、下架等流程由 C、D 分别操作回签 |
| 资料解析、预览、检索、引用和模型接入 | E 核对。E 提交时请 A 评审，涉及资料业务状态时请 B 复核，涉及独立评估时请 F 复核 |
| 数据库迁移、备份恢复、共享环境 | F 与受影响的模块负责人共同核对。F 提交时请受影响的模块负责人评审，涉及共享数据库或部署基线时请 A 评审 |
| 跨模块验收和验证记录 | 请受测模块的负责人核对各自结果。客户端需要实机走查时，在 PR 正文列出各端的回签人及待验证操作 |

同一 PR 涉及多个模块时，按受影响的职责补充评审人。无法判断归属时由 A 协调，PR 作者是 A 时由 B 协调。账号和分工以上表为准。GitHub Contributors 记录提交贡献，评审候选人的仓库权限以 Collaborators 为准。遇到账号无法邀请时，在交接中写明拟邀请的账号和失败原因，由仓库维护者核对权限。

通过 GitHub 的 Reviewers 栏或工具发起 Review Request。使用本地 Windows PowerShell 和 GitHub CLI 时，下面以 `23` 为示例 PR 编号，提交前换成实际编号及评审账号。

```powershell
gh pr edit 23 --repo sjyEva/CampusAI --add-reviewer Combck
gh pr view 23 --repo sjyEva/CampusAI --json reviewRequests,reviews
```

发起后核对 `reviewRequests` 中有指定账号，已提交的评审可在 `reviews` 中查到。PR 正文列出验证结果、需要评审的重点和待回签事项。GitHub 按评审人的通知设置投递通知和邮件，组员需要收邮件时可在 GitHub Notifications 中为 **Participating** 启用 Email。仓库记录 GitHub 用户名即可。需要另发提醒邮件时，使用组内已确认的工作邮箱，并先取得用户授权。

## 开发与验证

Spring Boot 后端位于 `backend/`。课程可见范围由 `CourseRepository` 查询；资料的 UUID、解析状态、发布状态和文件版本由 `RagMaterialService` 管理。修改业务时，同时核对相关成员尚待合并的分支，沿用已经约定的接口和数据库字段。数据库变更需要兼容已有样例和历史资料。

启动测试时复用[运行指南](docs/run-guide.md)中的现有入口。执行前向用户说明所用脚本或命令、数据库、启动的服务和本次验证范围。

- 长期三端联调使用共享 Supabase 时，在本地 Windows PowerShell 7.4 或以上从仓库根目录运行 `pwsh -File ./scripts/start-campusai.ps1`。脚本从本地 `.env` 读取连接配置，隐藏输入数据库角色密码，启动后端、管理端和微信小程序持续编译。
- 临时验证完整三端时，在独立的本机 PowerShell 会话用默认 H2 环境运行 `mvn.cmd -f backend/pom.xml spring-boot:run`，再分别运行 `npm.cmd --prefix admin-web run dev` 和 `npm.cmd --prefix student-miniapp run dev:mp-weixin`。这三个入口分别启动 H2 内存库后端、管理端和微信小程序持续编译。
- 单独验证 RAG 时，用 `scripts/start-rag-demo.ps1` 启动 H2 文件库后端及 RAG 演示页，默认端口为 18080。结束时用 `scripts/stop-rag-demo.ps1` 停止该演示实例。

在仓库根目录执行 `mvn -f backend/pom.xml test`。按运行指南启动真实后端后，可在独立本机测试库执行 `python scripts/verify-b-week2.py`。涉及章节资料时，核对 E 的第二周接口是否已进入所测版本，再加 `--with-chapter-links`。前端操作、共享环境和本机 HTTP 测试分别记录版本与结果。

提交接口变更时提供请求方法、路径、身份、参数、响应和异常情形，说明接口使用方及验证步骤。检查 HTTP 状态及 JSON 的 `code`。账号密码、令牌、个人 AppID、数据库文件和构建目录保留在本机。
