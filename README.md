# CampusAI

CampusAI 提供教师与管理员 Web 后台、学生 H5 和微信小程序。教师可以管理课程、发布讲义、维护题库和查看学习统计。学生通过加入码选课，阅读资料、检索原文、提问、练习和复习。

## 安装

需要 JDK 17 或 21、Maven 3.9、Node.js 22.12 及以上版本和 npm。设置 `JAVA_HOME`，在源码根目录执行以下命令。Office 文件转 PDF 预览还需要 LibreOffice，后端必须能调用 `soffice`。

```sh
npm ci --prefix admin-web
npm ci --prefix student-miniapp
```

## 使用已有 Supabase 数据库

Windows 下使用 PowerShell 7.4 或更高版本。将 [.env.example](.env.example) 复制为根目录的 `.env`，填写 Session Pooler 的 JDBC 地址和应用角色用户名。使用 `sslmode=verify-full`，确认证书与目标项目匹配。数据库密码在启动时输入。

```powershell
pwsh -File ./scripts/start-campusai.ps1
```

该命令打包并启动后端、管理后台和微信小程序编译服务。另开终端运行 `npm --prefix student-miniapp run dev:h5` 启动学生网页。

已有数据库保持 `SPRING_SQL_INIT_MODE=never`。旧版本缺表时，备份后按需执行 [PDF 首页](backend/deploy/postgresql-pdf-first-page.sql)、[学习记忆](backend/deploy/postgresql-study-memory.sql) 和 [专业术语](backend/deploy/postgresql-material-terms.sql) 迁移。

## 分别启动各服务

在独立终端启动后端。无数据库配置时使用 H2 内存库，重启后数据清空。首次启动前可通过 `CAMPUSAI_DEV_PASSWORD` 指定本机账号 `teacher`、`student`、`admin` 的密码。

```sh
mvn -f backend/pom.xml package
java -jar backend/target/campusai-backend-0.1.0-SNAPSHOT.jar
```

单独连接 PostgreSQL 时，在 Java 进程环境中配置 `SPRING_PROFILES_ACTIVE=postgresql`、`CAMPUSAI_JDBC_URL`、`CAMPUSAI_JDBC_USERNAME` 和 `CAMPUSAI_JDBC_PASSWORD`。新建数据库需由应用角色 `campusai_backend` 拥有 `campusai` schema。仅在空库首次启动时设置 `SPRING_SQL_INIT_MODE=always`，加载[表结构](backend/src/main/resources/db/postgresql/schema.sql)和[初始数据](backend/src/main/resources/data.sql)，完成后改为 `never` 并重启。

后端[就绪检查](http://127.0.0.1:8080/readyz)返回 HTTP 200 后，可按需启动各客户端。

| 客户端 | 启动命令 | 访问方式 |
| --- | --- | --- |
| 教师与管理员 | `npm --prefix admin-web run dev` | [管理后台](http://127.0.0.1:5173/) |
| 学生 H5 | `npm --prefix student-miniapp run dev:h5` | [学生登录](http://127.0.0.1:5174/#/pages/login/index?connect=1) |
| 微信小程序 | `npm --prefix student-miniapp run dev:mp-weixin` | 微信开发者工具导入 `student-miniapp/dist/dev/mp-weixin`，选择有权限的 AppID |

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

## 许可证

[Apache License 2.0](LICENSE) · [后端第三方声明](backend/THIRD-PARTY-NOTICES.md) · [管理端第三方声明](admin-web/THIRD-PARTY-NOTICES.md) · [学生端第三方声明](student-miniapp/THIRD-PARTY-NOTICES.md)
