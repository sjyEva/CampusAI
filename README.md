# 校园 AI 课程知识助手 | Campus AI Course Assistant

[中文](#中文说明) · [English](#english)

## 中文说明

校园 AI 课程知识助手是面向本校大学生的软件工程课程项目。学生可以通过微信小程序或 H5 查阅课程资料、检索原文、查看问答引用。教师和管理员可在 Web 后台管理课程、资料与题库，并查看问答与学习统计。

| 目录 | 内容 |
| --- | --- |
| `backend/` | Spring Boot 接口、课程权限、资料解析、BM25 检索和引用问答 |
| `admin-web/` | Vue 3、Vite 和 Element Plus 管理后台 |
| `student-miniapp/` | uni-app 微信小程序与 H5 联调入口 |
| `scripts/` | 本机启动、构建、接口复验及数据库维护脚本 |
| `docs/` | 运行、接口、部署、开发计划和历周验收 |

### 运行与接入

**Windows 三端联调连接 Supabase 时**，在仓库根目录用 PowerShell 7.4 或以上运行下列命令。脚本读取本地 `.env` 的连接配置，在提示时隐藏输入数据库角色密码，并启动后端、管理端和微信小程序持续编译。首次配置及微信开发者工具导入步骤见[本地运行指南](docs/run-guide.md)。

```powershell
pwsh -File ./scripts/start-campusai.ps1
```

- 临时本机测试使用 H2 内存库。后端与两个前端的独立启动命令见[本地运行指南](docs/run-guide.md)。
- [文档索引](docs/README.md)汇总各端接入说明、共享部署和历周交付。
- 有资料管理权限的教师及管理员可通过后端获取 DOCX、PPT、PPTX 的 PDF 预览。管理端弹窗可按 [Office 预览接口](docs/rag/api.md#管理端-office-原版式预览)接入。Docker 安装及中文字体配置见[部署说明](docs/supabase.md#部署共享-java-后端)。
- [RAG 模块](docs/rag/README.md)说明资料发布、检索、原文引用和模型配置。模型未配置时，服务端可返回课程检索原文。

账号、模型及数据库的真实凭据通过本机环境或部署环境配置。账号与权限约定、任务分支和 PR 评审流程见 [AGENTS.md](AGENTS.md)。

## English

Campus AI Course Assistant is a software engineering course project for university students. The WeChat mini-program and H5 client provide course material access, search, and cited answers. The Vue administration app supports courses, materials, question banks, and learning statistics.

The Spring Boot backend uses H2 for local development. Its Office preview API converts DOCX, PPT, and PPTX files to PDF for authorized teachers and administrators. The backend Docker image includes LibreOffice and CJK fonts.

- For shared Supabase integration on Windows, run `pwsh -File ./scripts/start-campusai.ps1` from the repository root to start the backend, admin Web app, and WeChat mini-program compiler. [Setup and mini-program import](docs/run-guide.md)
- [Setup and verification](docs/run-guide.md)
- [Documentation index](docs/README.md)
- [Material and RAG API](docs/rag/api.md)
- [Shared deployment](docs/supabase.md)
- [Contribution and review workflow](AGENTS.md)
