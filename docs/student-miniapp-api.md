# 学生小程序接口与演示数据

学生端使用 uni-app。未登录时进入本机演示，个人中心的「连接后端」可切换到真实学生账号。已登录时，课程及 RAG 请求来自后端。后端失败时页面显示错误，不会将演示课程冒充真实结果。

## 微信开发者工具

在仓库根目录执行以下命令，导入 `student-miniapp/dist/dev/mp-weixin`。团队 AppID 通过本机忽略文件 `student-miniapp/src/project.config.json` 配置。设置方法见 [运行指南](run-guide.md#51-微信小程序)。

```powershell
Set-Location student-miniapp
npm.cmd ci
npm.cmd run dev:mp-weixin
```

- 默认首页提供 7 门自编课程，并带待办、笔记、收藏和反馈样例。软件工程包含需求分析笔记、PDF 与 PPT/PPTX 课件，问答中的示例「课件里怎样核对引用？」会打开第 2 张幻灯片。
- 首次打开首页时，引导从课程列表的加号和加课表单开始。每步高亮当前控件，压暗周围页面，并给出一句操作提示。用户可演练加课、阅读、收藏、问答引用与历史、练习与错题、教师反馈。演练使用临时示例数据，完成或跳过后会在本机记住引导状态。个人中心可再次打开「使用引导」。
- 待办在首页新打开时默认收起。课程列表的加号打开加课表单，放大镜展开白底搜索框，课程行显示课程名、编号和教师。
- 课程列表收起时仍可点「添加课程」。演示模式可用 `AI2026` 加入人工智能导论，或用 `PM2026` 加入软件项目管理。真实模式使用负责教师生成的加入码。加课成功后展开课程列表，真实模式重新查询课程，重复加入会显示提示。
- 个人中心头像和昵称右侧提供「退出账号」。确认退出后回到登录入口，可选「重新进入演示」或「登录学生账号」。退出复用 `/logout`。编辑个人信息仍提供模拟改密，初始演示密码为 `Demo12345`，退出演示账号后恢复。
- 「我的收藏」打开时查询服务端课程资料，同时显示本机的个人资料收藏。课程资料按 UUID 收藏，同一资料重新发布后使用最新版本，已下架的资料从列表隐藏。
- 「个人资料库」和「我的收藏」都支持课程与关键词组合筛选。可选「全部课程」，也可用「未归入课程」查看未关联课程的个人资料或笔记。
- 连接真实后端时，可使用 [运行指南中的学生账号](run-guide.md#3-启动后端)。课程资料须由有权限的教师或管理员发布后才可见。
- 课程详情的「课程资料」可以按章节筛选。「全部章节」也显示没有分配章节的资料。原文搜索在真实模式调用 RAG，演示模式检索随包提供的样例并标注「模拟检索」。
- 「课后练习」使用模拟题库和本机判分。提交后可看成绩与解析，从这里打开「练习记录」可按章节查看本课程作答和错题。作答记录按练习覆盖的章节筛选，错题逐题按所属章节筛选。两个标签共用当前所选章节。重新答对同一题会从错题列表移除。
- 在课程问答浮窗内点「历史」可搜索和打开本课程的问答记录，点「返回问答」可继续提问。点「收起」或浮窗外可关闭浮窗。问答历史和「有用 / 无用」保存于本机。真实问答调用 `POST /ask`，回看历史回答时检查课程权限和引用版本，资料不可用时隐藏回答与原文。
- 微信「导入资料」从聊天会话选择文件，TXT 和 Markdown 同样由此导入。「写笔记」用于手动填写。PDF、Office 原件使用微信的文档查看器，导出文件由用户在微信界面完成。文件选择、原件查看和导出在真机上的可用性由微信客户端决定。
- 演示 PDF/PPT/PPTX 可在资料页翻阅，真实课程资料使用同页文本预览，支持悬浮问答。引用跳转到资料页时，会展示对应的页、幻灯片、表格或段落及原文片段；查看文件版式可另开原件。
- 课程详情的「继续阅读」按当前账号、课程和资料版本记录本机预览位置。演示课件恢复到上次的页，真实文本预览用原接口的分页偏移恢复。微信原件查看器的页码由微信管理。
- HTTP 408、429、5xx 和网络异常可在资料页重试。返回真实资料时，如权限或版本复查遇到暂时故障，保留阅读位置，复查成功后恢复预览。失权、下架或版本变化会停止展示旧资料。
- 真实设备需配置可达的服务地址和合规域名。构建时以 `VITE_CAMPUSAI_API_BASE_URL` 指定地址，开发者工具本机默认使用 `http://127.0.0.1:8080`。

## HTML 原型

从仓库根目录运行 `node prototypes/student-miniapp/serve.mjs`，在浏览器打开 `http://127.0.0.1:5180/`。演示模式可直接查看手机布局。启用原型内的后端联调时，预览服务默认转发至本机 `http://127.0.0.1:8080`。

## 已接入的 HTTP 接口

登录接口遵循 [共同接口约定](run-guide.md#63-共同接口约定)，RAG 接口遵循 [RAG 接口文档](rag/api.md)。除公开登录相关接口外，请求带 `Authorization: Bearer <token>`。客户端校验 HTTP 状态和 JSON 业务码。JSON 成功响应的业务码为 200。原文件下载成功返回二进制，错误返回 JSON。

| 方法和路径 | 用途与关键字段 |
| --- | --- |
| `GET /captchaImage`、`POST /login`、`GET /getInfo`、`POST /logout` | 登录、校验学生角色和退出 |
| `POST /register` | 注册学生账号，发送 `{ username, password, nickName }`，成功后返回登录页 |
| `GET /campusai/profile`、`PUT /campusai/profile` | 打开编辑页时读取当前昵称，保存时发送 `{ nickName }`。头像继续使用各设备的本地选图 |
| `GET /campusai/courses` | 已选课程列表，字段为 `id/courseCode/name/description` |
| `GET /campusai/courses/{courseId}` | 校验课程可见范围并读取课程简介 |
| `GET /campusai/courses/{courseId}/chapters` | 复用已有章节接口，读取 `id/title/sortOrder` |
| `POST /campusai/courses/join` | 学生提交 `{ "joinCode": "…" }`，成功返回 `data.course` 和 `data.alreadyJoined`。无效码返回 404，重复有效加入返回 200 |
| `GET /campusai/courses/{courseId}/rag/materials` | 当前课程已发布且 READY 的资料。可传 `?chapterId=102` 筛选，未归入章节的资料返回 `chapterId: null` |
| `GET /campusai/courses/{courseId}/rag/materials/{id}` | 检查资料状态及版本 |
| `GET /campusai/courses/{courseId}/rag/materials/{id}/preview` | 复用 E 的第二周实现，按文档顺序分页返回解析片段 |
| `GET /campusai/courses/{courseId}/rag/materials/{id}/file?version=1` | 读取具有访问权限且版本匹配的原文件 |
| `GET /campusai/courses/{courseId}/rag/search?q=…` | 检索整个当前课程，读取 `data.status` 和 `data.hits[].source`，从命中项打开资料阅读页 |
| `POST /campusai/courses/{courseId}/rag/ask` | 提交 `{ "question": "…" }`，区分生成回答、仅检索、无证据及资料变更 |
| `GET /campusai/courses/{courseId}/rag/sources/{chunkId}` | 点开引用时重新校验片段权限，核对资料 ID 和版本 |
| `PUT`、`DELETE /campusai/courses/{courseId}/materials/{materialId}/favorite` | 学生收藏或取消已发布资料，无请求体，成功返回 200。越权或资料不可用返回 404 |
| `GET /campusai/favorites` | 当前学生可访问的课程收藏，字段为 `courseId/materialId/filename/version`，空列表返回 `[]` |

加课和收藏示例见 [B 的第二周交接](b-week2.md#张涵可以怎样接入)。本机测试时加载 `data.sql` 和 `b-week2-local.sql`，用 `student` 凭 `SE101LOCAL` 加入课程 2，再用同一码复测重复加入。发布一份讲义后验证收藏、重新登录、取消和下架隐藏。旧版本仅保存在本机的课程资料收藏可以在新版重新收藏以同步到账号。

### 资料内容预览

请求参数 `version` 为正整数、必填。`offset` 首次为 0，之后直接使用上一页的 `nextOffset`。`limit` 默认 12，范围 1–30。响应 `data.sources` 是按文档顺序排列的 [Source](rag/api.md#数据结构) 数组，读完时 `data.nextOffset` 为 `null`。

例如 `GET /campusai/courses/2/rag/materials/{id}/preview?version=1&offset=0&limit=12`。

```json
{
  "code": 200,
  "msg": "操作成功",
  "data": {
    "sources": [
      {
        "chunkId": "片段UUID",
        "materialId": "资料UUID",
        "courseId": 2,
        "version": 1,
        "filename": "需求讲义.pdf",
        "text": "响应时间约束描述系统的性能。",
        "pageNumber": 2
      }
    ],
    "nextOffset": null
  }
}
```

参数非法返回 400，课程无权、资料不存在或未发布返回 404，已发布资料版本不符返回 409。阅读页打开及重新显示时核对权限和版本。翻页或下载遇到 401、403、404 或 409 时，清除已读正文和引用并提示重新打开。位置按格式显示，PDF 使用页码，DOCX 使用段落，TXT 使用行号。

## 本地模拟接口

下表是小程序内的 JS 接口，定义于 `student-miniapp/src/api/workspace.js`。它们使用已校验身份的 `session`，以 `CampusAI-Workspace-v1:{owner}` 为本机存储键。演示身份和每个真实学生分别存储。同步写入接口返回更新后的工作区，失败时抛出带可读消息的 `Error`。

| 方法 | 参数与行为 |
| --- | --- |
| `getWorkspace(session)` | 读取 `profile/todos/collapsed/library/favorites/feedback` |
| `setSection(session, section, collapsed)` | 保存 `todo/courses` 的收起状态 |
| `saveTodo(session, { id?, text?, done? })` | 无 ID 新建，有 ID 更新内容或勾选，正文 1–64 字。新勾选时记录本机完成时间，首页延迟 3 秒归档 |
| `moveTodo(session, id, direction)`、`removeTodo(session, id)` | 按 `-1/1` 在待办列表中上下移动，移除指定待办 |
| `saveProfile(session, { nickname, avatar })` | 保存 1–20 字昵称和本机头像 |
| `joinDemoCourse(session, joinCode)` | 演示模式校验加入码，返回 `{ course, alreadyJoined, workspace }`。已加入的课程 ID 保存在演示工作区，重复提交只保留一条记录 |
| `savePersonalEntry(session, form, picked?)` | 异步新增或编辑资料。`form` 含 `id?/updatedAt?/kind/name/courseId/courseName/category/text?`，导入或替换时传已选文件。返回保存记录，编辑保留 ID，并检查 `updatedAt` |
| `setFavorite(session, entry, enabled)` | 用于演示和个人资料收藏。演示资料按 ID 及版本去重，个人资料始终读取最新本机记录 |
| `submitFeedback(session, course, kind, content)` | 保存 8–500 字的课程反馈，个人中心可查看历史详情 |

导入的数据与反馈目前仅保存在设备端。教师管理端不会收到本机反馈，个人导入文件也不会进入课程的 RAG 索引。暂不需要后端表或网络上传接口，正式同步可在这组契约基础上对接业务服务。

`changeDemoPassword(session, { oldPassword, newPassword, confirmPassword })` 只接受演示会话，校验旧密码、新密码 8–64 个字符、两次输入一致以及新旧不同。结果只在小程序进程内保存，表单内容在退出改密页时清空。

### 练习、学习记录与问答反馈

截至 2026 年 12 月 4 日，最新学生端基线为 `729b4fb`，教师端 `e881a08` 已接章节绑定、课程维护和加入码读取。A、B 仍待交付下表服务。`student-miniapp/src/api/learning.js` 提供本机模拟接口，`demo-exercises.js` 保存自编的单选题和判断题。页面标注模拟来源，真实课程授权失败时会显示错误。

| 前端模拟入口 | 建议 HTTP 契约，待后端确认 | 字段和行为 |
| --- | --- | --- |
| `getPractice(session, course, chapter)` | B `GET /campusai/courses/{courseId}/practice?chapterId=…` | 学生按课程或章节取题。`{ id, courseId, chapter, questions }`，题目含 `id/type/prompt/options`。当前模拟只把选项和题干交给答题页，正式接口需要由服务端持有答案 |
| `submitPractice(session, course, practice, answers)` | B `POST /campusai/courses/{courseId}/practice-attempts` | 请求可用 `{ practiceId, answers }`，答案为题目 ID 到选项下标的映射。答完才能提交，同一练习 ID 重复提交返回原成绩。结果含 `id/courseId/courseName/chapterId/chapterTitle/createdAt/correct/total/score/items`。全部章节练习的 `chapterId` 为 `null`，模拟逐题结果保存 `chapterTitles`、作答、正确项及解析 |
| `listAttempts(session, courseId?)`、`listWrongQuestions(session, courseId?)` | B `GET /campusai/practice-attempts`、`GET /campusai/wrong-questions` | 学生只读本人记录，可传 `courseId`。模拟错题按课程和题号去重，显示最近一次作答错误的题目。当前章节选项复用课程章节接口，客户端也可从历史作答补充章节 |
| `saveQuestion(session, course, question, result)`、`listQuestions(session, courseId?)` | A `GET /campusai/qa-history`、`GET /campusai/qa-history/{id}` | 真实回答仍由 RAG 获取。后端正式接入时应在真实问答成功后为当前账号记录，提供 `id/courseId/courseName/question/status/answer/reason/createdAt/sources/feedback`。来源通过 `chunkId/materialId/version` 复核，失效时拒绝显示相关内容 |
| `saveQuestionFeedback(session, id, feedback)` | A `PUT /campusai/qa-history/{id}/feedback` | 学生更新本人问答的 `{ feedback }`，取 `helpful` 或 `unhelpful`，同一记录保留最后一次选择。反馈暂保存在本机 |

练习和问答历史按本机后端地址及学生账号区分，演示模式使用单独存储。学生端查询问答、作答或错题列表时会传入所在课程的 `courseId`。题目抽取、成绩与问答评价目前依赖设备存储。教师后台看不到这些记录，清理小程序数据或更换设备也不会带过去。真实历史记录仅保存回答和引用标识，原文片段在每次打开详情时从接口重新读取。

## 第二周联调交接

### RAG 合并说明

合入 E 的 `feat/yang-week2-rag` 提交 `d8873f9`。三处冲突采用该分支的版本。

- `RagController.java` 的 `/preview` 交给 `RagPreviewService`。它在读取后复查权限、发布状态和版本，响应携带 `Cache-Control: no-store`。上一版重复的预览查询已移除。学生端继续使用相同的路径、参数及 `sources/nextOffset`。
- `docs/rag/api.md` 采用第二周的章节、预览、检索和流式问答约定。学生端问答继续使用兼容的 `POST /ask`。
- `.gitignore` 沿用更新规则，保留原小程序本机配置的忽略项，补充另一处本机 AppID 配置和 Python 缓存的忽略项。

共享部署应先按 [RAG 第二周交接](rag/week2/README.md#迁移与兼容) 确认章节关联表已迁移，再用其中的样例课程和固定问题联调。TXT 样例固定使用 LF 换行，确保 Windows 拉取后仍通过脚本的文件校验。

本机验证通过微信小程序和 H5 构建、155 项后端测试及 127 项 RAG HTTP 检查。学生端请求复核覆盖章节筛选、检索命中和无结果、原文预览及下架后拒绝访问。共享环境与微信真机仍待验收。

### 待接入接口

| 负责人 | 需要确认的接口 | 学生端需要的字段和场景 |
| --- | --- | --- |
| A 账号 | 建议 `PATCH /campusai/me/password`，请求 `{ oldPassword, newPassword }`。退出复用 `POST /logout` | 密码规则、旧密码不正确的业务码、成功后的会话处理。登录过期继续使用 `401` |

F 的共享部署版本为 `e4e2e89`，包含 B 的加课与服务端收藏、E 的章节资料和九表结构。后端根地址、独立学生账号及课程 2 的加入码以 F 的交接单为准。临时 HTTPS 地址变更后，用新地址重新构建小程序。H5 开发预览使用 `CAMPUSAI_BACKEND_URL` 并重启 Vite。账号凭据走组内约定的私聊渠道。 [共享环境说明](week2-f/README.md#版本与连接)

2026 年 12 月 3 日，学生端在微信开发者工具中使用 F 的共享环境验证了凭码加入软件工程。共享接口也验证了两名学生登录、按章节读取和预览讲义，以及收藏后查询、取消并恢复初始状态。

复验首次加课时，使用尚未加入软件工程的测试学生账号。用已在软件工程的 `student2` 可复验重复加入。首次加课会改变共享账号的选课范围，应先做两名学生各读一门课的权限验证。收藏后可重新登录查询，再取消收藏。D 发布时记录同一课程、章节、资料 ID 和版本供两端核对。

## 样例来源

课程、待办、反馈与纯文本笔记为演示数据。PDF、PPT、PPTX、DOCX 原件来自项目的 [RAG 自编资料](rag/samples/README.md)，翻页图由其中的 PDF/PPT/PPTX 转换。演示文件与真实课程权限互相隔离。

## 学生端演示与复验

启动、学生演示流程和联调用例见[学生端操作与演示脚本](student-miniapp-demo.md)。
