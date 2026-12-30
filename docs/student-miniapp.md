# 学生端运行与接口

## 启动

在仓库根目录使用 Node.js 22.12 及以上版本，执行 `npm ci --prefix student-miniapp`。后端启动方法见[项目首页](../README.md#快速开始)。调试时，确认页面显示“已连接后端”。

| 平台 | 开发命令 | 访问方式 |
| --- | --- | --- |
| H5 | `npm --prefix student-miniapp run dev:h5` | 打开 [登录页](http://127.0.0.1:5174/#/pages/login/index?connect=1)，通过 Vite 将 `/api` 转发到后端 |
| 微信小程序 | `npm --prefix student-miniapp run dev:mp-weixin` | 微信开发者工具导入 `student-miniapp/dist/dev/mp-weixin`，选择自己有权限的 AppID |

如需调整地址，复制 [学生端环境变量示例](../student-miniapp/.env.example) 为同目录下的 `.env.local`，修改后重启编译。

- H5 开发代理读取 `CAMPUSAI_BACKEND_URL`，默认目标为 `http://127.0.0.1:8080`。部署 H5 时在站点为 `/api` 配置反向代理，转发时移除该前缀。
- 微信模拟器默认访问本机 8080 端口。真机使用手机能访问的 HTTPS 地址，并在微信后台配置请求域名。通过 `VITE_CAMPUSAI_API_BASE_URL` 指定完整的接口根地址，该值在编译时写入客户端，也会覆盖 H5 默认值。
- 两个平台的生产命令是 `npm --prefix student-miniapp run build:h5` 和 `npm --prefix student-miniapp run build:mp-weixin`。产物分别在 `dist/build/h5` 与 `dist/build/mp-weixin`。

## 课程学习流程

1. 使用学生账号登录。点击课程列表的加号，输入教师生成的加入码，确认新课程出现。学生只可读取已加入课程的内容。
2. 打开课程，按章节查看已发布资料，收藏一份讲义。搜索关键词并打开原文，核对资料名和引用位置。教师下架后，学生无法继续打开该资料。
3. 在“课后练习”完成答题。提交后查看分数与解析，在练习记录中核对章节和成绩。教师在“学习统计”核对提交次数。
4. 在“智能复习”选择复习笔记、自测、错题精练或计划。连接真实服务时，后端需要开启学习工具，课程需要有已发布且可检索的内容。学生可以在“记忆设置”管理个人学习目标。

| 调用场景 | 主要接口 | 说明 |
| --- | --- | --- |
| 登录和身份 | `POST /login`、`GET /getInfo` | [账号接口](accounts-qa-api.md) |
| 课程及资料 | `GET /campusai/courses`、`POST /campusai/courses/join` | [加入课程与收藏](b-week2.md) |
| 检索与问答 | 课程下的 `/rag/search`、`/rag/ask` | [检索、来源与问答](rag/api.md) |
| 练习与成绩 | 课程下的 `/practice`、`/practice-attempts` | [请求格式与计分规则](b-week3.md) |

## 历史验收记录

[学生端初次构建](week1-f/README.md) · [课程联调](week2-f/README.md) · [综合验收](f-acceptance/README.md) · [学习工具升级验证](student-web-upgrade.md)
