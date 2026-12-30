# CampusAI 文档索引

## 运行与部署

| 阅读目的 | 文档 |
| --- | --- |
| 启动三端、选择数据库和判断旧脚本能否清理 | [启动入口与清理判断](run-guide.md#启动入口与清理判断) · [本地运行与验证](run-guide.md) |
| 使用微信小程序或 H5，核对学生端接口及演示流程 | [学生端运行与接口](student-miniapp.md) |
| 接入共享 PostgreSQL 或构建 Render 后端镜像 | [Supabase 与共享部署](supabase.md) |
| 已有数据库升级与权限检查 | [学习记忆](student-web-upgrade.md) · [专业术语](rag/material-terms.md) · [PDF 首页](../backend/deploy/postgresql-pdf-first-page.sql) |
| 配置问答模型及本机公网联调 | [RAG 模型部署](rag/deployment.md) |

## 接口与业务

| 模块 | 文档 |
| --- | --- |
| 课程资料、Office PDF 预览、检索及引用问答 | [RAG 模块](rag/README.md) · [接口](rag/api.md) · [开发样例](rag/samples/README.md) |
| 课程问答历史、学生反馈和后台账号管理 | [账号与问答接口](accounts-qa-api.md) |
| 课程访问、题目正确率和资料使用统计 | [课程统计接口](course-statistics-api.md) |
| 课程、章节、加课、收藏、练习 | [第一周](b-week1.md) · [第二周](b-week2.md) · [第三周](b-week3.md) |

## 计划与验收记录

| 主题 | 文档 |
| --- | --- |
| 项目周次与分工 | [六周开发计划](six-week-development-plan.md) · [第二周联调计划](week2-integration-plan.md) |
| 基线联调与会话修复 | [主分支检查记录](main-integration-checklist.md) · [PR #3 会话验证](session-fix-pr3-verification.md) |
| 数据库、接口验收及恢复 | [第一周交付](week1-f/README.md) · [第二周交付](week2-f/README.md) · [第三至六周验收](f-acceptance/README.md) |
| 解析和检索评估 | [第二周交接](rag/week2/README.md) · [第三周复核](rag/week3/README.md) · [开发评估](rag/evaluation/README.md) |
