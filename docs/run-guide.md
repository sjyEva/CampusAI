# CampusAI 本地运行与验证

学生小程序、H5 与教师及管理员 Web 后台共用 Spring Boot 后端。开发环境默认使用 H2 内存样例库和 30 分钟的内存会话。后端重启后需重新登录，内存库中的资料也会清空。共享 PostgreSQL 联调见[部署说明](supabase.md)。

## 1 仓库结构与复用范围

| 目录 | 内容 |
| --- | --- |
| `backend/` | Spring Boot 3.5.4、Spring Security、JDBC、样例数据库、角色与课程权限 |
| `admin-web/` | Vue 3、Vue Router、Vite，教师和管理员登录、课程与账号页面 |
| `student-miniapp/` | uni-app Vue 3，微信小程序与 H5 入口、登录及课程页面 |
| `scripts/verify-api.ps1` | 真实 HTTP 接口冒烟验证 |
| `docs/run-guide.md` | 三端启动、配置和验证 |
| `docs/six-week-development-plan.md` | 已有六周人员计划 |

三个上游采用选定模块和接口适配的方式集成到本仓库，后续修改在对应目录中协作。每个模块保留来源与 MIT 许可说明。

| 上游仓库 | 当前复用及适配范围 | 来源记录 |
| --- | --- | --- |
| [RuoYi-Vue Spring Boot 3](https://gitee.com/y_project/RuoYi-Vue/tree/springboot3) | 登录、用户信息、菜单与统一响应约定，连接 CampusAI 账号和课程权限 | `backend/THIRD-PARTY-NOTICES.md` |
| [RuoYi-Vue3](https://github.com/yangzongzhuan/RuoYi-Vue3) | 登录、用户信息和退出 API 封装，连接 CampusAI 路由与后台页面 | `admin-web/THIRD-PARTY-NOTICES.md` |
| [RuoYi-App](https://github.com/yangzongzhuan/RuoYi-App) | 登录 API、令牌存取和 uni.request 封装，增加 CLI 构建及课程页面 | `student-miniapp/THIRD-PARTY-NOTICES.md` |

## 2 环境准备

| 工具 | 版本或要求 |
| --- | --- |
| JDK | 17 或 21，设置 `JAVA_HOME` 并加入 PATH |
| Maven | 3.9.x |
| Node.js | 22 LTS，至少 22.12.0 |
| npm | 随 Node.js 安装 |
| PowerShell | 7，Supabase 统一启动和 RAG 演示启停脚本要求 7.4 或以上 |
| 微信开发者工具 | 小程序调试使用，需要团队可用的 AppID 或测试账号 |

首次安装需要能访问 Maven Central 和 npm registry。Windows 下若 `npm.ps1` 被执行策略拦截，可使用下文的 `npm.cmd`。macOS、Linux 使用 `npm` 执行同名命令。

在仓库根目录检查本机工具版本。

```powershell
java -version
mvn -version
node --version
npm.cmd --version
```

### 统一启动三端（本机 Windows PowerShell）

首次在仓库根目录安装两个前端的依赖，再创建本地配置。已有 `.env` 时直接编辑该文件。

```powershell
npm.cmd --prefix admin-web ci
npm.cmd --prefix student-miniapp ci
if (-not (Test-Path -LiteralPath .env)) {
    Copy-Item -LiteralPath .env.example -Destination .env
}
```

按 [Supabase 连接说明](supabase.md#连接已有联调库)填写 `.env` 中的 `CAMPUSAI_JDBC_URL` 和 `CAMPUSAI_JDBC_USERNAME`。JDBC 地址使用 Session Pooler 和 `sslmode=verify-full`，启动脚本默认使用仓库提供的根证书。`.env` 由 Git 忽略，后端数据库角色的密码在启动提示中隐藏输入。

```powershell
pwsh -File ./scripts/start-campusai.ps1
```

脚本打包并启动 Spring Boot，使用 `postgresql` profile 连接已初始化的 Supabase。后端就绪后，脚本启动管理端和微信小程序持续编译。

- 后端就绪地址是 [http://127.0.0.1:8080/readyz](http://127.0.0.1:8080/readyz)，管理端地址是 [http://127.0.0.1:5173](http://127.0.0.1:5173)。
- 按[学生端说明](student-miniapp.md#启动)配置团队 AppID。首次编译完成后，在微信开发者工具中导入 `student-miniapp/dist/dev/mp-weixin`。
- 保持启动窗口打开。按 `Ctrl+C` 停止本次启动的三端。端口冲突、打包失败或就绪超时时，按终端提示检查 `backend/target/local-dev/` 下的对应日志。浏览器联调学生端可以使用下方的 H5 单端命令。

### 启动入口与清理判断

| 入口 | 实际用途 | 保留判断 |
| --- | --- | --- |
| `pwsh -File ./scripts/start-campusai.ps1` | 连接共享 Supabase，同时启动后端、管理端和微信小程序持续编译。 | Windows 本机三端联调入口。 |
| `mvn.cmd -f backend/pom.xml spring-boot:run` | 启动 Java 后端，默认端口 8080。未指定 profile 和 JDBC 配置时使用 H2，`postgresql` profile 用于直连 Supabase。 | 日常开发及共享库联调入口。`backend/mvnw.cmd` 和 `backend/mvnw` 是对应平台的 Maven Wrapper，也供构建脚本使用。 |
| `npm.cmd --prefix admin-web run dev` | 启动管理端 Web，默认端口 5173，`/api` 转发给 Java 后端。 | 保留，命令由管理端 `package.json` 定义。 |
| `npm.cmd --prefix student-miniapp run dev:mp-weixin` 或 `npm.cmd --prefix student-miniapp run dev:h5` | 分别编译微信小程序开发产物或启动默认端口为 5174 的学生 H5。 | 保留，按联调平台选择。[学生端操作](student-miniapp.md#启动) |
| `scripts/start-rag-demo.ps1` | 启动 RAG 后端和 `/rag-demo.html`，默认端口 18080，使用 `backend/data/` 中的 H2 文件库。`-Background` 让后端在后台运行，`-SkipBuild` 复用已有 JAR。 | 保留，供本机 RAG 演示使用。 |
| `scripts/stop-rag-demo.ps1` | 按记录的进程及端口停止 RAG 演示后端和配套隧道。自定义启动端口时，停止命令传同一个 `-Port`。 | 与 `start-rag-demo.ps1` 配套保留。 |
| `scripts/rag-processes.ps1` | 为 RAG 启停脚本提供进程识别、状态写入和启动锁等公共函数。 | 启停脚本共同依赖，随调用方维护。 |
| `scripts/start-rag-public.ps1` | 在已用 `start-rag-demo.ps1 -PublicAccess -Background` 启动演示后端后，接入临时公网入口。 | 仍需要临时公网演示时保留。确认退役后与看护脚本、部署文档一起处理。[公网联调说明](rag/deployment.md#启动与停止) |
| `scripts/watch-rag-public.ps1` | 由 `start-rag-public.ps1` 内部启动，演示后端退出时收尾对应的公网进程。 | 与 `start-rag-public.ps1` 配套保留。 |
| `scripts/set-rag-model.ps1` | 保存本机 RAG 模型配置，由演示启动脚本读取。 | 仍需用本机配置调用模型时保留。 |
| `backend/Dockerfile` | 构建并启动 Java 容器，供 Render 等 Docker 部署使用。运行环境通过 profile 选择数据库。 | 部署入口，保留。 |
| `node prototypes/student-miniapp/serve.mjs` | 在默认端口 5180 提供学生端 HTML 原型，可转发到已运行的后端。 | 课程仍需展示或复核该原型时保留。 |

历史三端脚本 `scripts/start-local-demo.ps1` 见维护者本机 Git 提交 `4f75aa2`。它一次启动 H2 内存库后端、管理端和学生 H5，占用 8080、5173、5174，支持 `-CheckOnly`、`-SkipBuild` 和 `-Stop`。这份脚本用于本地展示，可保留在本地 Git 历史中。

`backend/target/` 中的 JAR 是构建产物，`main-http-verification.ps1`、`office-preview-evidence/verify-container.ps1` 等属于本机验收。旧副本与日志可在确认相关进程已结束、验收结果已归档后清理。保留运行中的 JAR、RAG 的 PID 与状态文件，以及 `backend/data/` 中需要保留的 H2 数据。仓库中的 `verify-*.ps1`、`verify-postgres-runtime.py` 和 `rehearse-f-release.py` 分别用于接口验证、独立 PostgreSQL 验证和恢复演练，按对应复验用途保留。

## 3 启动后端

需要单独启动后端连接共享数据库时，参考[本机 Java 直连 Supabase](supabase.md)。以下命令用于 H2 本机样例和日常单机开发。

在第一个终端执行。

```powershell
Set-Location backend
mvn spring-boot:run
```

后端默认地址为 `http://127.0.0.1:8080`。首次启动自动执行 `src/main/resources/schema.sql` 和 `data.sql`，无需单独安装数据库。

开发账号统一密码为 `CampusAI-Dev-2026`。在启动后端前设置 `CAMPUSAI_DEV_PASSWORD` 可修改开发密码，验证脚本使用相同值。

| 账号 | 角色 | 可见课程 | 课程数据库 ID |
| --- | --- | --- | --- |
| `admin` | 管理员 | `CS101`、`SE101` | 1、2 |
| `teacher` | 教师 | `CS101`、`SE101`，均为该教师负责 | 1、2 |
| `teacher2` | 教师 | 默认样例库未分配课程 | — |
| `student` | 学生 | `CS101` | 1 |
| `student2` | 学生 | `SE101` | 2 |

五个预置测试账号和注册账号都通过数据库中的 BCrypt 哈希登录。启动时会为缺少密码哈希的预置账号初始化密码，已有哈希会保留。

如需更改端口，在启动后端的终端中设置环境变量，并同步修改两个前端的代理目标或小程序服务地址。

```powershell
$env:CAMPUSAI_PORT = '8081'
$env:CAMPUSAI_DEV_PASSWORD = 'your-local-demo-password'
mvn spring-boot:run
```

后端读取系统环境变量。前端 `.env.local` 中的配置由 Vite 加载。真实凭证应保存在本地环境变量或被忽略的配置中。

## 4 启动教师与管理员后台

在第二个终端从仓库根目录执行。

```powershell
Set-Location admin-web
npm.cmd ci
npm.cmd run dev
```

打开终端显示的地址，默认 `http://127.0.0.1:5173`。后台使用 `/api` 开发代理访问后端，请求会被转为例如 `http://127.0.0.1:8080/login`。

登录后默认进入工作台。侧栏按角色显示菜单，账号在左下角。开发密码默认为 `CampusAI-Dev-2026`。

| 操作 | 预期结果 |
| --- | --- |
| 使用 `admin` 登录 | 左下角为系统管理员，侧栏包含「用户与角色」 |
| 打开「课程与章节」，点击一门课程的「章节」 | 列表显示真实课程和编号，弹窗按顺序显示该课程的章节 |
| 打开资料、题库、问答、统计 | 按当前账号的课程范围读取后端数据 |
| 直接访问 `#/users` | 管理员可以打开；教师回到工作台并提示没有权限 |
| 刷新页面 | 通过当前令牌重新读取用户信息并恢复登录 |
| 退出后使用 `teacher` 登录 | 显示教师身份，侧栏没有「用户与角色」 |
| 使用 `student` 登录后台 | 显示教师及管理员权限提示 |
| 输入错误密码 | 显示错误信息，保留在登录页 |
| 退出后访问 `#/overview` | 返回登录页 |

业务接口见[文档索引](README.md#接口与业务)。资料原件下载见[RAG 接口](rag/api.md)，Office PDF 预览的管理端接入见[预览接口](rag/api.md#管理端-office-原版式预览)。

可以复制 `admin-web/.env.example` 为 `.env.local`，或在该终端设置代理目标后重启 Vite。

```powershell
$env:CAMPUSAI_BACKEND_URL = 'http://127.0.0.1:8081'
npm.cmd run dev
```

生产构建检查与本机产物预览如下。预览地址以终端输出为准，默认端口为 4173。

```powershell
npm.cmd run build
npm.cmd run preview
```

正式部署时，由 Web 服务器配置 `/api` 反向代理到后端。Vite 开发及预览命令提供本地验证入口。

## 5 启动学生端

微信开发者工具的 AppID 配置、H5 代理及构建命令统一见[学生端运行与接口](student-miniapp.md#启动)。

## 6 自动验证

### 6.1 后端集成测试

从仓库根目录执行。测试在 Spring 应用内部执行认证、数据库和权限链路，使用隔离的内存样例库。

```powershell
mvn -f backend/pom.xml test
```

构建可执行 JAR 并启动的方式如下。

```powershell
mvn -f backend/pom.xml package
java -jar backend/target/campusai-backend-0.1.0-SNAPSHOT.jar
```

### 6.2 真实 HTTP 接口验证

保持后端运行，在仓库根目录另开终端执行。

```powershell
pwsh -NoProfile -File ./scripts/verify-api.ps1
```

自定义端口时传入 `-BaseUrl`。自定义密码时，在脚本终端设置与后端相同的 `CAMPUSAI_DEV_PASSWORD`，或使用脚本的 `-DemoPassword` 参数。

```powershell
pwsh -NoProfile -File ./scripts/verify-api.ps1 -BaseUrl http://127.0.0.1:8081
```

脚本检查匿名访问、错误密码、四个账号登录与角色、课程列表、课程详情及章节的权限范围、章节顺序、学生后台权限及退出后的令牌失效。每项通过输出 `PASS`，任一失败以非零状态结束。

### 6.3 共同接口约定

| 方法与路径 | 认证 | 返回或行为 |
| --- | --- | --- |
| `GET /captchaImage` | 公开 | `captchaEnabled=false`，供学生端登录页初始化 |
| `POST /register` | 公开 | JSON `username`、`password`、`nickName`，成功后用 `POST /login` 登录 |
| `POST /login` | 公开 | JSON `username`、`password`，响应顶层 `token` |
| `GET /getInfo` | Bearer | 顶层 `user`、`roles`、`permissions` |
| `GET /campusai/profile` | Bearer | `data` 包含本人的 `userId/userName/nickName/avatar` |
| `PUT /campusai/profile` | Bearer | JSON `{"nickName":"新昵称"}`，更新令牌对应的账号，返回更新后的 `data` |
| `GET /getRouters` | 教师、管理员 | 顶层 `data` 包含课程菜单 |
| `GET /campusai/courses` | Bearer | `data` 为可访问课程数组 |
| `GET /campusai/courses/{id}` | Bearer | `data` 为可访问课程详情 |
| `GET /campusai/courses/{id}/chapters` | Bearer | `data` 为可访问课程的章节数组，按 `sortOrder`、`id` 排序。权限、样例数据和本地数据库配置见 [B 部分交接](b-week1.md) |
| `POST /logout` | Bearer | 撤销当前会话 |

受保护请求使用 `Authorization: Bearer <token>`。客户端同时检查 HTTP 状态及若依风格的 JSON `code`。成功业务码为 200，错误信息在 `msg` 中。课程字段统一为 `id`、`courseCode`、`name`、`description`，详情使用数据库 `id`。

注册固定创建学生账号。账号使用 3 至 32 位英文字母、数字或下划线，去掉首尾空白并转成小写。已注册、演示预留或已有历史选课和收藏记录的账号返回业务码 409。昵称去掉首尾空白后为 1 至 20 字。密码至少 8 个字符且 UTF-8 编码后最多 72 字节，按原值校验并以 BCrypt 哈希落库。注册无需验证码。个人资料目前支持修改昵称，`/getInfo` 会读取同一份昵称。

注册使用滚动窗口。同一规范化用户名默认 10 分钟内最多提交 5 次，同一来源 IP 默认最多 600 次。提交成功和业务校验失败均占用配额。超限请求在计算密码哈希和写库前返回，等待时间同时在 `Retry-After` 和 JSON 的 `retryAfterSeconds` 中以秒给出。

登录使用独立的滚动窗口，默认 5 分钟内同一规范化用户名最多尝试 20 次，同一来源 IP 最多 600 次。登录成功和失败均占用额度，超限在密码验证前返回。可通过 `CAMPUSAI_LOGIN_WINDOW`、`CAMPUSAI_LOGIN_ATTEMPTS_PER_USERNAME` 和 `CAMPUSAI_LOGIN_ATTEMPTS_PER_IP` 调整。额度保存在进程内，来源 IP 取后端识别的客户端地址。使用反向代理时，通过可信代理配置传递客户端地址，否则同一代理下的请求共用 IP 额度。

在后端启动环境中使用 `CAMPUSAI_REGISTRATION_ATTEMPTS_PER_USERNAME`、`CAMPUSAI_REGISTRATION_ATTEMPTS_PER_IP` 和 `CAMPUSAI_REGISTRATION_WINDOW` 调整两个额度和时间窗口，修改后重启生效。计数保存在当前后端进程中。多实例部署需在可信入口统一限流。

IP 取自服务端识别的连接来源。有反向代理时，应由 Tomcat 的原生转发支持接收可信代理覆盖后的客户端地址。将 `server.forward-headers-strategy` 设为 `native`，`server.tomcat.remoteip.remote-ip-header` 设为代理实际提供的地址头，并用 `server.tomcat.remoteip.internal-proxies` 仅匹配即时代理。现有本机公网演示启动器已为回环 Cloudflare 代理配置 `CF-Connecting-IP`。直连场景沿用直接连接的地址。

本地 H2 或 MySQL 空库用 [H2/MySQL 建表基线](../backend/src/main/resources/schema.sql) 和样例数据初始化。H2 内存库随进程退出清空，需要保留注册和资料时可使用 H2 文件库。已完成迁移的 [Supabase PostgreSQL](supabase.md#初始化和迁移) 沿用现有表，默认关闭 SQL 初始化。

第三周问答历史、课程反馈及后台账号管理见 [接口与迁移说明](accounts-qa-api.md)。

### 6.4 错误码与客户端处理

读取 JSON 接口时，HTTP 为 2xx 且 `code=200` 表示成功。服务端错误响应包含整数 `code` 和可展示的 `msg`。受保护接口先检查登录态，排查路由和请求格式时请使用有效会话。

| HTTP | JSON `code` | 触发条件 | 客户端处理 |
| --- | --- | --- | --- |
| 200 | 400 | 缺少参数、JSON 或参数类型有误、问题超长、上传空文件或文件过大 | 提示修改输入，再次提交 |
| 200 | 401 | `POST /login` 的账号或密码错误，返回“账号或密码错误”，无 `token` | 在登录页展示提示，允许重新输入 |
| 200 | 401 | 受保护请求缺少有效令牌，包括过期或已退出，返回“请先登录” | 若失败请求仍属于当前会话，清除该会话并重新登录 |
| 200 | 403 | 当前角色无权执行操作 | 提示权限不足，保留登录态 |
| 200 | 404 | 课程、资料或引用不存在，或对当前用户不可见 | 提示资源不可用，返回列表或刷新来源 |
| 200 | 409 | 注册账号重复或已预留 | 提示更换账号，允许重新提交 |
| 429 | 429 | 登录或注册的用户名或来源 IP 达到各自窗口额度 | 等待 `Retry-After` 指示的秒数后重试 |
| 200 | 409 | 资料版本冲突或解析状态不允许发布 | 刷新资料，核对版本或解析状态后再操作 |
| 404 | 404 | 请求的接口或静态资源路径不存在 | 核对接口地址 |
| 405 | 405 | 已有接口不支持当前 HTTP 方法 | 核对方法，可查看响应头 `Allow` |
| 415 | 415 | 接口不支持请求的 `Content-Type` | 例如登录发送 JSON，资料上传发送 multipart 表单 |
| 500 | 500 | 认证服务、数据库或业务代码抛出未预期异常 | 展示“服务暂时不可用，请稍后重试”。服务端日志记录异常原因及调用栈 |

例如，错误密码返回 HTTP 200 和 `{"code":401,"msg":"账号或密码错误"}`。内部故障返回 HTTP 500 和 `{"code":500,"msg":"服务暂时不可用，请稍后重试"}`。资料解析结果由 `parseStatus` 表示；问答无依据、模型回退等结果由 `data.status` 表示。

在仓库根目录运行 `mvn.cmd -f backend/pom.xml -Dtest=CourseAccessTest test` 可复验上述认证、路由和内部错误场景。启动开发后端后，运行 `pwsh -File ./scripts/verify-api.ps1` 可再通过真实 HTTP 核对错误密码、课程权限和退出后的令牌。

在本地 Windows PowerShell 的仓库根目录运行 `mvn.cmd -f backend/pom.xml -Dtest=AccountApiTest test`，可复验注册、登录、本人昵称修改、账号冲突和新账号加课。小程序可从登录页进入「注册学生账号」，随后登录并在「个人中心 → 编辑个人信息」保存昵称。

## 7 历史验证与计划

第一周的后端、数据库及两端构建证据见[首周实测报告](week1-f/03_验收与证据/首周实测报告.md)，学生端记录见[学生端历史验收](student-miniapp.md#历史验收记录)。后续交付与分工见[文档索引](README.md#计划与验收记录)。
