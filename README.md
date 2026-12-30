# CampusAI

![Java 17+](docs/showcase/java.svg) ![Spring Boot 3.5.4](docs/showcase/spring.svg) ![Vue 3](docs/showcase/vue.svg) ![PostgreSQL / Supabase](docs/showcase/postgres.svg)

CampusAI 是面向课程教学的学习平台。教师按章节发布讲义和练习，学生在网页或微信小程序里查找原文、提问和复习。每次问答都限定在当前课程的可见资料中，学生可以打开引用核对依据，教师可以从集中出现的疑问和答错较多的题目安排下一次讲解。

[项目展示](#项目展示) · [快速开始](#快速开始) · [系统架构](#系统架构) · [构建与验收](#构建与验收) · [文档索引](docs/README.md)

## 功能

| 使用者 | 主要操作 |
| --- | --- |
| 学生 · H5 和微信小程序 | 用加入码选课，按章节阅读、收藏和检索资料，向课程助手提问，核对引用并向教师反馈。提交练习后查看成绩、解析和错题。 |
| 教师 · Web | 管理课程、章节和加入码，批量上传、预览、发布或下架课件。维护单选题和判断题，回复学生反馈，查看课程访问、资料使用和答题统计。 |
| 教师 · AI 备课 | 汇总课程共性问题，结合讲义组织教学内容，核对来源后演示或导出课件。 |
| 管理员 · Web | 维护用户、角色和账号状态，跨课程查看教学数据及问答记录。 |

**资料问答。** 后端解析 PDF、Word、PowerPoint、Excel 和 UTF-8 文本，保留原文位置。检索按课程权限、发布状态与资料版本筛选。未配置模型时可以直接阅读检索结果。启用模型后，回答附带可核对的来源。

**智能复习。** 学生可按章节整理复习笔记、生成自测题、重练错题，并按天数和每天可用时间制定计划。学习记忆由学生管理。自测错题保存在本机，自测分数不计入教师布置的练习成绩。

**成绩复核。** 学生取题时，后端保存该次练习的题目快照。教师随后修改选项，历史答卷仍按原题核对。重复提交同一次练习会返回已有结果。

## 项目展示

下图来自本地 PostgreSQL 环境。教师发布了[软件工程样例讲义](docs/rag/samples/course-2-evaluation.txt)，学生加入课程并提交练习。

![教师工作台展示课程访问、课堂练习和热门问题](docs/showcase/teacher.png)

| H5 · 按章节查看资料 | H5 · 制定复习计划 | 微信小程序 · 核对作答与解析 |
| :---: | :---: | :---: |
| ![收藏已发布的讲义](docs/showcase/course.png) | ![七天复习计划和每天的任务](docs/showcase/plan.png) | ![软件需求与分析的章节成绩](docs/showcase/wx-answer.png) |

## 快速开始

安装 JDK 17 或 21、Maven 3.9.x 和 Node.js 22.12 及以上版本，设置 `JAVA_HOME`。从仓库根目录运行以下命令。微信小程序还需要微信开发者工具。

### 1. 安装依赖并打包后端

```sh
npm ci --prefix admin-web
npm ci --prefix student-miniapp
mvn -f backend/pom.xml clean package
```

### 2. 启动后端

本机体验可直接使用内置 H2。以下为 PowerShell 7 示例，输入的密码仅用于本次本地样例账号。服务重启后内存数据清空。

```powershell
$env:CAMPUSAI_DEV_PASSWORD = Read-Host "本机样例账号密码" -MaskInput
$env:CAMPUSAI_RAG_STUDY_TOOLS = "true"
java -jar backend/target/campusai-backend-0.1.0-SNAPSHOT.jar
```

打开 [就绪检查](http://127.0.0.1:8080/readyz)。初始账号为 `teacher`、`student` 和 `admin`。其他样例账号与环境变量见[本地运行说明](docs/run-guide.md)。

**连接已有 Supabase 项目。** 使用 PostgreSQL 时，按[数据库部署说明](docs/supabase.md)配置私有 `campusai` schema、应用角色和 TLS 证书。Windows 下可将 [.env.example](.env.example) 复制为 `.env`，填入 Session Pooler 的 JDBC 地址和用户名，运行 `pwsh -File ./scripts/start-campusai.ps1`，按提示输入数据库密码。该脚本同时启动后端、管理端和微信小程序开发编译。已初始化的库保持 `SPRING_SQL_INIT_MODE=never`，使用已有账号。

**新建独立 PostgreSQL 环境。** 为专用登录角色 `campusai_backend` 创建同名角色拥有的 `campusai` schema。设置 `SPRING_PROFILES_ACTIVE=postgresql`、`CAMPUSAI_JDBC_URL`、`CAMPUSAI_JDBC_USERNAME` 和 `CAMPUSAI_JDBC_PASSWORD`。仅在空库首次启动时使用 `SPRING_SQL_INIT_MODE=always` 加载[表结构](backend/src/main/resources/db/postgresql/schema.sql)和[样例数据](backend/src/main/resources/data.sql)，完成后改为 `never` 并重启。旧库升级见[学习记忆](docs/student-web-upgrade.md)、[术语表](docs/rag/material-terms.md)与 [PDF 首页](backend/deploy/postgresql-pdf-first-page.sql)。

### 3. 打开前端

使用独立终端运行需要的客户端。若已使用上面的启动脚本，只需另行启动 H5。

| 入口 | 命令 | 地址或操作 |
| --- | --- | --- |
| 教师和管理员 | `npm --prefix admin-web run dev` | [管理后台](http://127.0.0.1:5173/) |
| 学生 H5 | `npm --prefix student-miniapp run dev:h5` | [连接后端并登录](http://127.0.0.1:5174/#/pages/login/index?connect=1) |
| 微信小程序 | `npm --prefix student-miniapp run dev:mp-weixin` | 导入 `student-miniapp/dist/dev/mp-weixin`，选择有权限的 AppID。[真机与代理配置](docs/student-miniapp.md) |

首次体验时，教师可在“软件工程”生成加入码，上传样例讲义并在解析成功后发布。学生使用加入码进入课程，搜索“功能需求”，打开引用核对原文。Office 文件转 PDF 预览需要安装 LibreOffice，并确保后端可以调用 `soffice`。

### 4. 按需启用 AI

模型参数仅在服务端配置。项目支持 DeepSeek 等兼容 OpenAI Chat Completions 的服务，具体模型由部署者选择。[模型接入说明](docs/rag/deployment.md)

| 环境变量 | 用途 |
| --- | --- |
| `CAMPUSAI_MODEL_BASE_URL`、`CAMPUSAI_MODEL_NAME`、`CAMPUSAI_MODEL_API_KEY` | 配置服务地址、模型名称和密钥 |
| `CAMPUSAI_RAG_STUDY_TOOLS=true` | 开放学生复习工具，已有库需具备学习记忆表 |
| `CAMPUSAI_RAG_SMART_RETRIEVAL=true` | 启用查询改写和结果重排 |
| `CAMPUSAI_RAG_AUTO_TERMS=true` | 解析后异步识别专业术语，支持缩写和中英文名称匹配 |

外部模型可能按调用计费。自动术语识别会发送部分课件文本，包括尚未发布的资料。启用前请确认资料授权范围。

## 系统架构

```mermaid
flowchart TD
    A["学生 H5 · 微信小程序"] --> C["Spring Boot API · 身份与课程权限"]
    B["教师与管理员 Web"] --> C
    C --> D["课程、题库、答卷与统计"]
    C --> E["资料解析与发布"]
    C --> F["检索、引用问答与复习"]
    D --> G[("PostgreSQL / Supabase 或本机 H2")]
    E --> G
    F --> G
    F --> H["Lucene SmartCN · BM25"]
    F -.-> I["可选模型服务"]
    E -.->|术语识别| I
```

| 目录 | 职责与主要技术 |
| --- | --- |
| [backend](backend/) | Java 17、Spring Boot 3.5.4、Spring Security、JDBC。PDFBox 和 Apache POI 处理文件，Lucene SmartCN 进行中文分析。 |
| [admin-web](admin-web/) | Vue 3、Vue Router、Vite 6、Element Plus、PDF.js。教学管理与可视化统计。 |
| [student-miniapp](student-miniapp/) | uni-app、Vue 3、Vite 5。共享课程学习界面与接口，分别编译 H5 和微信小程序。 |
| [scripts](scripts/) | 服务启动、数据库验证、接口验收与检索评估。 |
| [docs](docs/README.md) | 运行手册、接口说明、数据库升级和验收记录。 |

## 构建与验收

后端的 `clean package` 已包含 Maven 测试。安装依赖后，在仓库根目录执行前端检查。

```sh
npm --prefix admin-web test
npm --prefix admin-web run build
npm --prefix student-miniapp test
npm --prefix student-miniapp run build:h5
npm --prefix student-miniapp run build:mp-weixin
```

管理端产物位于 `admin-web/dist`，学生端产物位于 `student-miniapp/dist/build/h5` 和 `student-miniapp/dist/build/mp-weixin`。

数据库复验需要 Python 3.10+ 和本机 PostgreSQL 工具 `initdb`、`pg_ctl`、`psql`。以下命令各自创建独立的本机数据库，参数中的目录须位于仓库外且尚未创建。上传并发用例需要这一步单独执行。

```sh
python scripts/verify-postgres-runtime.py ../campusai-init --jar backend/target/campusai-backend-0.1.0-SNAPSHOT.jar
python scripts/verify-study-upgrade.py ../campusai-upgrade --jar backend/target/campusai-backend-0.1.0-SNAPSHOT.jar
python scripts/verify-postgres-runtime.py ../campusai-upload --upload-concurrency
```

从已合并的 `main` 导出源码，或在 GitHub 切换到该分支后选择 **Code → Download ZIP**。

```sh
git archive --format=zip --prefix=CampusAI/ -o CampusAI-source.zip main
```

## 文档与贡献者

[账号与问答](docs/accounts-qa-api.md) · [课程与章节](docs/b-week1.md) · [选课与收藏](docs/b-week2.md) · [题库与判分](docs/b-week3.md) · [学习统计](docs/course-statistics-api.md) · [RAG 接口](docs/rag/api.md) · [部署与数据库](docs/supabase.md)

| GitHub 账号 | 主要贡献 |
| --- | --- |
| [sjyEva](https://github.com/sjyEva) | 账号、公共授权、服务部署与项目集成 |
| [Combck](https://github.com/Combck) | 课程、章节、收藏、题库、练习后端与课程数据 |
| [Inkiceee](https://github.com/Inkiceee) | 学生 H5 与微信小程序 |
| [LLLBlingBling](https://github.com/LLLBlingBling) | 教师与管理员 Web |
| [yyxdmnd](https://github.com/yyxdmnd) | 资料解析、检索、引用问答与智能复习 |
| [onion-hong](https://github.com/onion-hong) | 数据迁移、备份恢复与综合验收 |

项目采用 [Apache License 2.0](LICENSE)。后端参考 RuoYi-Vue 的接口设计，管理端和学生端分别复用 RuoYi-Vue3、RuoYi-App 的部分模块。具体来源、复用范围和第三方许可见[后端声明](backend/THIRD-PARTY-NOTICES.md)、[管理端声明](admin-web/THIRD-PARTY-NOTICES.md)、[学生端声明](student-miniapp/THIRD-PARTY-NOTICES.md)。
