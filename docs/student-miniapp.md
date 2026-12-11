# 学生端运行、接口与演示

学生端使用 uni-app。未登录时进入本机演示，个人中心的「连接后端」可切换到真实学生账号。已登录时，课程及 RAG 请求来自后端。后端失败时页面显示错误，不会将演示课程冒充真实结果。

## 启动

### 微信小程序

在本地 Windows PowerShell 从仓库根目录执行。

```powershell
Set-Location student-miniapp
npm.cmd ci
```

团队 AppID 保存在本机的 `student-miniapp/src/project.config.json`，该文件已加入 Git 忽略规则。首次配置时可使用已有开发产物中的配置作为模板。如果没有产物，先生成一份模板。

```powershell
npm.cmd run build:mp-weixin
Copy-Item -LiteralPath 'dist/build/mp-weixin/project.config.json' -Destination 'src/project.config.json'
```

在 `src/project.config.json` 中将 `appid` 改为团队可用的 AppID，然后启动下面的命令。编译器会将本机配置带入产物。只在 `dist` 中修改 `appid` 的话，重新构建可能将它写回 `touristappid`。

已有本机配置的同学请保留 `appid`，并将 `{ "type": "folder", "value": "components" }` 加到 `packOptions.include`。这样微信开发者工具启用依赖分析时，仍会加载页头、个人侧栏和问答等自定义组件。

```powershell
npm.cmd run dev:mp-weixin
```

使用微信开发者工具导入 `student-miniapp/dist/dev/mp-weixin`。如果后端使用其他端口，设置 `VITE_CAMPUSAI_API_BASE_URL` 后重启构建。

打开学生端可体验本机演示。真实联调入口位于左上角头像的个人中心，点击「连接后端」。开发账号见[运行指南](run-guide.md#3-启动后端)。

学生端使用 `package-lock.json` 锁定依赖。请使用符合 `package.json` 要求的 Node.js 版本。

开发者工具本机调试可在本地设置中关闭合法域名校验，以连接默认地址 `http://127.0.0.1:8080`。真实设备的 `127.0.0.1` 指设备自身，真机需要配置可达的后端地址及平台允许的请求域名。

在启动小程序构建的终端配置实际服务地址。局域网联调时，后端需设置 `CAMPUSAI_ADDRESS=0.0.0.0` 后重新启动，并确认测试网络可访问该端口。

```powershell
$env:VITE_CAMPUSAI_API_BASE_URL = 'http://192.168.1.10:8080'
npm.cmd run dev:mp-weixin
```

| 操作 | 预期结果 |
| --- | --- |
| 直接进入首页 | 展示演示课程，可操作待办、收起区块及查看个人资料库 |
| 从个人中心连接后端，使用 `student` 登录 | 课程列表只显示 `CS101` |
| 点击课程 | 打开课程资料与课程简介，可调出悬浮问答 |
| 退出并使用 `student2` 登录 | 课程列表只显示 `SE101` |
| 修改详情页路由访问未选课程 ID | 接口拒绝返回该课程信息 |
| 后端停止后重新加载 | 显示连接错误并可重试 |
| 会话失效后请求课程 | 清除失效令牌，显示错误，可重新连接 |
| 演示课程详情 → 课程问答 → 「课件里怎样核对引用？」 | 展示回答与引用，打开原资料后定位到第 2 张幻灯片 |

### H5 浏览器联调入口

同一份学生端代码提供 H5 开发入口，便于在浏览器中检查登录和课程交互。

```powershell
npm.cmd run dev:h5
```

打开 `http://127.0.0.1:5174`。H5 默认使用 `/api` 代理，通过 `CAMPUSAI_BACKEND_URL` 修改目标。使用默认 H5 代理时，先清除仅供小程序使用的绝对地址变量。

```powershell
Remove-Item Env:VITE_CAMPUSAI_API_BASE_URL -ErrorAction SilentlyContinue
$env:CAMPUSAI_BACKEND_URL = 'http://127.0.0.1:8080'
npm.cmd run dev:h5
```

发布构建命令如下，产物分别位于 `dist/build/mp-weixin` 和 `dist/build/h5`。

```powershell
npm.cmd run build:mp-weixin
npm.cmd run build:h5
```

H5 静态部署同样需要 `/api` 代理。

## 操作与演示

首次打开首页时，快速上手提示进入一门课程并查看课件。阅读页的「返回首页」可回到首页，再按头像提示打开个人中心的「使用引导」。暂无课程时，先从加号进入加课表单。快速上手支持跳过。

1. 打开「计算机导论」，在「课程资料」选择「计算机系统基础」，打开讲义。搜索「二进制」并从命中片段进入原文。
2. 展开「课程问答」，选择「计算机系统由什么组成？」后核对引用。问一个无关问题可见「未找到依据」，选择「演示模型超时」可查看只返回原文的回退状态。给回答点「有用」，在浮窗内点「历史」打开本课程记录并确认评价。点「返回问答」回到对话，点浮窗外回到课程页。
3. 在「课后练习」选择章节范围，完成单选和判断题。可选「全部章节」并分别答错两章的题，再在「练习记录」选择一章，核对作答和错题。重新练习并答对后，错题会从列表移除。这部分使用模拟题库和本机判分。
4. 进入另一门课程，分别打开问答历史和练习记录。核对这两个入口都只显示所在课程的内容，练习记录可在「作答记录」和「错题」之间切换。个人中心头像和昵称右侧可退出账号。
5. 联调时使用共享学生账号连接后端，由教师发布一份指定章节讲义。按同一资料 ID 和版本核对章节、预览、引用与收藏。教师下架后重新打开旧引用，返回课程还要确认旧资料行消失。测试账号、加入码及资料 ID 由组内交接提供。
6. 将演示 PDF 翻到第二页，返回课程后点「继续阅读」，确认回到第二页。真实讲义可先向下阅读，再从问答历史返回资料页。临时断网时确认出现重试入口，网络恢复后确认回到原预览位置。
7. 个人中心的「使用引导」可单独演练加课、资料与收藏、问答与引用、练习与错题或教师反馈。演练使用临时数据，支持跳过和重播。

课程列表的加号可加课，放大镜可搜索课程。演示模式可用 `AI2026` 加入人工智能导论，或用 `PM2026` 加入软件项目管理。真实模式使用负责教师发放的加入码。「个人资料库」和「我的收藏」可按课程或关键词筛选。「退出账号」位于个人中心头像和昵称旁。

待办勾选约 3 秒后移入「已完成」。点击完成数可查看该列表，取消勾选可将事项恢复到待办。

微信「导入资料」从会话选择文件，TXT 和 Markdown 也走这个入口。「写笔记」可手动填写。PDF 和 Office 原件由微信文档查看器打开，导出在微信界面完成。课件翻页演示和真实资料的分页文字预览均可恢复上次阅读位置，微信原件查看器的页码由微信管理。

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

当前学生端在 `student-miniapp/src/api/learning.js` 保留本机练习和历史接口，`demo-exercises.js` 保存自编单选题和判断题。页面会标注模拟来源。下表记录 2026 年 12 月 4 日的接入草案。现行后端接口见[练习交接](b-week3.md)和[问答接口](accounts-qa-api.md#课程问答)。

| 前端模拟入口 | 建议 HTTP 契约，待后端确认 | 字段和行为 |
| --- | --- | --- |
| `getPractice(session, course, chapter)` | B `GET /campusai/courses/{courseId}/practice?chapterId=…` | 学生按课程或章节取题。`{ id, courseId, chapter, questions }`，题目含 `id/type/prompt/options`。当前模拟只把选项和题干交给答题页，正式接口需要由服务端持有答案 |
| `submitPractice(session, course, practice, answers)` | B `POST /campusai/courses/{courseId}/practice-attempts` | 请求可用 `{ practiceId, answers }`，答案为题目 ID 到选项下标的映射。答完才能提交，同一练习 ID 重复提交返回原成绩。结果含 `id/courseId/courseName/chapterId/chapterTitle/createdAt/correct/total/score/items`。全部章节练习的 `chapterId` 为 `null`，模拟逐题结果保存 `chapterTitles`、作答、正确项及解析 |
| `listAttempts(session, courseId?)`、`listWrongQuestions(session, courseId?)` | B `GET /campusai/practice-attempts`、`GET /campusai/wrong-questions` | 学生只读本人记录，可传 `courseId`。模拟错题按课程和题号去重，显示最近一次作答错误的题目。当前章节选项复用课程章节接口，客户端也可从历史作答补充章节 |
| `saveQuestion(session, course, question, result)`、`listQuestions(session, courseId?)` | A `GET /campusai/qa-history`、`GET /campusai/qa-history/{id}` | 真实回答仍由 RAG 获取。后端正式接入时应在真实问答成功后为当前账号记录，提供 `id/courseId/courseName/question/status/answer/reason/createdAt/sources/feedback`。来源通过 `chunkId/materialId/version` 复核，失效时拒绝显示相关内容 |
| `saveQuestionFeedback(session, id, feedback)` | A `PUT /campusai/qa-history/{id}/feedback` | 学生更新本人问答的 `{ feedback }`，取 `helpful` 或 `unhelpful`，同一记录保留最后一次选择。反馈暂保存在本机 |

练习和问答历史按本机后端地址及学生账号区分，演示模式使用单独存储。学生端查询问答、作答或错题列表时会传入所在课程的 `courseId`。题目抽取、成绩与问答评价目前依赖设备存储。教师后台看不到这些记录，清理小程序数据或更换设备也不会带过去。真实历史记录仅保存回答和引用标识，原文片段在每次打开详情时从接口重新读取。

## 历史联调交接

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

## 复验命令

在 `student-miniapp` 运行 `npm.cmd test`、`npm.cmd run build:mp-weixin` 和 `npm.cmd run build:h5`。用微信开发者工具或手机再次检查文件选择、打开原件和导出。浏览器页可验证试题、问答和列表状态，文件操作仍走各平台的原生入口。

## 历史验收记录

### 第一周验收

2026 年 11 月 25 日在 `feat/student-miniapp` 分支验收。微信开发者工具使用已导入的 `dist/dev/mp-weixin` 项目，H5 使用 `http://127.0.0.1:5176`，两端连接 `http://127.0.0.1:8080` 的 Spring Boot 后端和 H2 内存样例库。

| 检查项 | 实际结果 |
| --- | --- |
| 依赖与发布构建 | 隔离目录中 `npm.cmd ci` 和 `npm.cmd ls --depth=0` 均通过，`@dcloudio/types` 与锁文件均为 `3.4.31`。微信和 H5 发布构建均成功 |
| 错误密码 | 微信模拟器和 H5 均提示“账号或密码错误” |
| 学生登录与课程详情 | 两端均验证 `student` 只看到 `CS101`，可查看计算机导论详情 |
| 退出后切换学生 | 两端均返回登录页，`student2` 登录后只看到 `SE101`，可查看软件工程详情 |
| 问答原型 | 微信模拟器及 H5 均验证从课程详情进入、发送示例问题及展开原文。H5 另验证收起原文和非示例问题提示 |
| 真实 HTTP 接口 | `scripts/verify-api.ps1` 通过。学生课程范围、跨课程拒绝和退出后令牌失效均符合预期 |
| 合并预检 | 基于 `605725b`，H5 和微信发布构建通过，课程详情保留章节与问答入口。后端 116 项测试和含章节的真实 HTTP 检查均通过 |

本次覆盖学生登录、我的课程和课程详情，以及微信模拟器断开后重试连接的操作。微信真机待验。

### 12 月 4 至 5 日本机复验

| 检查 | 2026 年 12 月 4 日结果 |
| --- | --- |
| 学生端单元测试 | 7 项通过，覆盖练习和历史记录、课程选项、演示引用、网关错误、登录过期和首次引导记忆 |
| 编译 | 微信小程序与 H5 构建均通过 |
| 320px、375px 和 390px 的 H5 | 退出确认、返回按钮、模拟检索和引用、作答成绩、错题详情、问答回退与评价通过浏览器操作验证 |
| 学习记录筛选 | 在 H5 为两门课程生成问答及练习记录，核对三个标签按所选课程显示，能切回全部课程，也能从课程入口预选相应课程 |
| 收藏与资料库筛选 | H5 验证课程与关键词可以组合筛选，未归入课程的资料可以单独查看。测试接口验证从课程详情侧栏也能筛选其他课程的服务端收藏 |
| 加课与使用引导 | 320px 和 390px H5 验证了定位入口、收起状态下加课、无效码提示、重复加入、跳过与重播。真实请求路径通过本机模拟后端验证 |
| 隔离的本机 H2 后端 | 新学生通过 H5 完成注册、登录和加课。教师经资料接口上传并发布带章节的讲义，学生看到同一份资料并检索到原文。下架后，旧入口拒绝访问，返回课程列表时清除旧资料，问答历史不再显示已失效内容 |
| 后端回归 | 166 项通过 |

2026 年 12 月 5 日复验通过了 9 项学生端单元测试、166 项后端测试和两端构建。320px 与 390px H5 验证了六步导览、跳过和重播、44px 触控目标与演示 PDF 续读。本机模拟后端还验证了预览分页、弱网重试恢复阅读位置，以及资料下架后隐藏旧内容。

交互导览升级后，在 320px 和 390px H5 分别走完了模拟加课、预览与收藏、追溯问答引用、作答、反馈和记录回看。模拟过程使用临时数据，完成、跳过、重玩与正常加课均已复验。

原位引导演练在 320px 和 390px H5 复验了每步高亮区可点击、暗区遮挡操作、跳过后恢复页面，以及全程无业务接口请求和课程数据写入。同期验证了待办默认收起、图标搜索、课程详情字级、普通加课及微信构建。

记录入口归入课程后，在 320px 和 390px H5 分别为计算机导论和软件工程生成问答及作答。复验了两门课程的问答历史、作答记录和错题各自显示，详情可回看，演练走对应的新入口。9 项学生端单元测试、166 项后端测试及微信与 H5 构建通过。
