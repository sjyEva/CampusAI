<h1 align="center">CampusAI</h1>

<p align="center"><strong>向课程讲义提问，带着原文和错题复习。</strong></p>

<p align="center">学生网页 · 微信小程序 · 教师与管理员后台</p>

[项目介绍](#项目介绍) · [主要功能](#主要功能) · [快速开始](#快速开始) · [数据库配置](#数据库配置) · [部署](#部署) · [模型与复习功能](#模型与复习功能)

## 项目介绍

CampusAI 是面向高校课程的开源 AI 教学平台。学生可以在一门课里查讲义、问问题、做练习，教师可以从学生的提问和答题结果中找到下一节课值得重点讲解的内容。

以软件工程课为例，学生问“系统要在两秒内返回结果，为什么属于非功能需求？”时，CampusAI 会在这门课已发布的讲义中检索相关内容。学生可以打开回答中的引用，回到讲义里对照“系统提供什么功能”和“功能需要达到什么性能”这两种表述。还有疑问时，可以把这条问答反馈给任课教师。

## 主要功能

### 1. 可以回到原文的课程问答

教师按章节批量上传课件，预览后发布。学生用加入码选课，在网页或微信小程序中按章节浏览、收藏和搜索资料。平台支持 PDF、Word、PowerPoint、Excel 和文本文件。

提问时，系统只检索当前学生有权阅读的课程资料。回答中的引用保留资料名和原文位置，方便学生核对上下文。再次打开历史问答时，系统会重新检查资料是否仍然可见。教师下架课件后，旧引用也会停止提供原文。

### 2. 按复习时间安排学习任务

学生可以选择章节整理复习笔记，打开笔记中的引用复查讲义，再生成自测题检查掌握情况。答错的自测题保存在本机，可集中重练，也可以只练反复答错的题目。自测不计入课程练习成绩。

准备考试时，可以填写复习天数和每天可用的时间。例如，距离考试还有七天、每天能复习三十分钟，学生可以据此生成每日计划。开启学习记忆后，还可以让助手记住本课程的学习目标和难点，并在设置中查看和修改。

### 3. 可复核的章节练习

教师按章编写单选题和判断题，设置答案与解析。学生交卷后可以查看得分、自己的选择和解题依据，之后从练习记录中重新打开答卷。

系统在学生取题时保存题目快照。即使教师随后调整了选项顺序，学生仍按取题时的版本获得成绩。网络中断后重复提交同一份答卷，也只计入一次统计。

### 4. 从课堂反馈到下一次备课

教师可以查看课程访问、资料使用情况和各题正确率，回复学生针对具体问答提交的反馈。在「AI 备课」中，教师可以查看课程中的共性问题，对照讲义编排讲解内容，编辑后直接演示或导出教案。

管理员通过同一网页后台维护用户、角色和账号状态，并可跨课程查看教学数据。

## 快速开始

本地运行需要 JDK 17 或 21、Maven 3.9、Node.js 22.12 及以上版本和 npm。设置 `JAVA_HOME` 后，在源码根目录安装前端依赖。Office 文件转 PDF 预览还需要 LibreOffice，后端必须能调用 `soffice`。

```sh
npm ci --prefix admin-web
npm ci --prefix student-miniapp
```

已有 Supabase 数据库时，安装依赖后直接前往[数据库配置](#数据库配置)。本地体验可直接使用内置 H2 内存库，后端重启后数据清空。以下 PowerShell 7 命令为本机账号设置密码并开启复习功能。

```powershell
$env:CAMPUSAI_DEV_PASSWORD = Read-Host "本机账号密码" -MaskInput
$env:CAMPUSAI_RAG_STUDY_TOOLS = "true"
mvn -f backend/pom.xml package
java -jar backend/target/campusai-backend-0.1.0-SNAPSHOT.jar
```

后端[就绪检查](http://127.0.0.1:8080/readyz)返回 HTTP 200 后，为需要的客户端各打开一个终端。

| 客户端 | 启动命令 | 访问方式 |
| --- | --- | --- |
| 教师与管理员 | `npm --prefix admin-web run dev` | [管理后台](http://127.0.0.1:5173/) |
| 学生 H5 | `npm --prefix student-miniapp run dev:h5` | [学生登录](http://127.0.0.1:5174/#/pages/login/index?connect=1) |
| 微信小程序 | `npm --prefix student-miniapp run dev:mp-weixin` | 微信开发者工具导入 `student-miniapp/dist/dev/mp-weixin`，选择有权限的 AppID |

### 第一次使用

1. 用 `teacher` 登录管理后台，打开「软件工程」，生成加入码。在「资料管理」中上传一份带有可复制文字的讲义，等待解析成功后发布。
2. 用 `student` 登录学生网页，输入加入码，打开课程，在「课程问答」中询问讲义里的一个概念。未配置模型时，可直接查看检索到的原文。
3. 回到教师后台，在「题库维护」中添加一道章节练习。学生提交后，可在「练习记录」查看解析，教师可在「学习统计」查看答题结果。

本机管理员账号为 `admin`。三个账号都使用启动时输入的密码。

## 数据库配置

### 使用已有 Supabase 数据库

Windows 下使用 PowerShell 7.4 或更高版本。将 [.env.example](.env.example) 复制为根目录的 `.env`，填写 Session Pooler 的 JDBC 地址和应用角色用户名。使用 `sslmode=verify-full`，确认证书与目标项目匹配。数据库密码在启动时输入。

```powershell
pwsh -File ./scripts/start-campusai.ps1
```

该命令打包并启动后端、管理后台和微信小程序编译服务。另开终端运行 `npm --prefix student-miniapp run dev:h5` 启动学生网页。

已有数据库保持 `SPRING_SQL_INIT_MODE=never`。旧版本缺表时，备份后按需执行 [PDF 首页](backend/deploy/postgresql-pdf-first-page.sql)、[学习记忆](backend/deploy/postgresql-study-memory.sql) 和 [专业术语](backend/deploy/postgresql-material-terms.sql) 迁移。

### 新建 PostgreSQL 数据库

1. 创建应用角色 `campusai_backend`，由该角色拥有 `campusai` schema。
2. 在 Java 进程环境中配置 `SPRING_PROFILES_ACTIVE=postgresql`、`CAMPUSAI_JDBC_URL`、`CAMPUSAI_JDBC_USERNAME` 和 `CAMPUSAI_JDBC_PASSWORD`。
3. 仅在空库首次启动时设置 `SPRING_SQL_INIT_MODE=always`，加载[表结构](backend/src/main/resources/db/postgresql/schema.sql)和[初始数据](backend/src/main/resources/data.sql)。完成后改为 `never` 并重启。

## 部署

| 客户端 | 构建命令 | 输出目录 |
| --- | --- | --- |
| 管理后台 | `npm --prefix admin-web run build` | `admin-web/dist` |
| 学生 H5 | `npm --prefix student-miniapp run build:h5` | `student-miniapp/dist/build/h5` |
| 微信小程序 | `npm --prefix student-miniapp run build:mp-weixin` | `student-miniapp/dist/build/mp-weixin` |

Web 站点将 `/api` 请求转发至服务端，转发时移除该前缀。微信真机使用已配置请求域名的 HTTPS 服务，编译前通过 [学生端配置](student-miniapp/.env.example) 设置 `VITE_CAMPUSAI_API_BASE_URL`。后端支持使用 [Dockerfile](backend/Dockerfile) 构建镜像。

## 模型与复习功能

后端通过 `CAMPUSAI_MODEL_BASE_URL`、`CAMPUSAI_MODEL_NAME` 和 `CAMPUSAI_MODEL_API_KEY` 接入兼容 OpenAI Chat Completions 的模型服务。未配置模型时仍可检索讲义原文。密钥仅配置在后端。

- `CAMPUSAI_RAG_STUDY_TOOLS=true` 开启智能复习。
- `CAMPUSAI_RAG_SMART_RETRIEVAL=true` 开启查询改写和结果重排。
- `CAMPUSAI_RAG_AUTO_TERMS=true` 开启术语识别。解析后的部分课件文本会发送至模型服务，包括未发布的资料，启用前请确认授权。

## 开源项目与许可

CampusAI 使用 Spring Boot、Spring Security 和 JDBC 提供后端服务，通过 Apache PDFBox 和 Apache POI 解析课件，使用 Lucene SmartCN 与 BM25 检索中文讲义。管理后台使用 Vue 3 和 Element Plus，学生网页和微信小程序由 uni-app 共同构建。

项目参考了 RuoYi-Vue 的接口设计，并复用了 RuoYi-Vue3 与 RuoYi-App 的部分模块。各模块的来源与授权范围见下方声明。

[Apache License 2.0](LICENSE) · [后端第三方声明](backend/THIRD-PARTY-NOTICES.md) · [管理端第三方声明](admin-web/THIRD-PARTY-NOTICES.md) · [学生端第三方声明](student-miniapp/THIRD-PARTY-NOTICES.md)
