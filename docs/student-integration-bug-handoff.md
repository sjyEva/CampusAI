# 12 月 19 日联调缺陷修复、前端优化与接口交接

本次学生端修复基于 `test` 的 `b9baf84`（PR #50 已合入），对应 TAPD 1000094—1000112。学生端负责的 7 项已完成代码修改，并补充前端性能与交互优化。本次代码范围为 `student-miniapp/`，后端、教师管理端及数据库问题由对应负责人复验和处理。

## 学生端已完成的工作

- 修复首次使用引导的遮罩定位、窄屏适配及完成后返回首页的流程；统一页面和模块内返回箭头、登录输入框对齐。
- 改善章节选择与练习记录筛选，长章节名称完整展示，按实际章节 ID 匹配；从练习记录返回现有课程页面。
- 增加 PDF/PPT 页码跳转和越界校验，优化引用定位、预览失败后的重试、TXT 分片去重及 XLS/XLSX 单元格展示。页码输入和跳转按钮使用紧凑的辅助文字样式，预览加载提示统一为“正在加载中”。
- 合并同一会话的并发读取；课程列表基础信息短时缓存 15 秒，加课成功后主动刷新；问答超时配置短时缓存 60 秒。资料内容继续核对访问权限和版本。
- 问答历史按 20 条分页，练习记录和错题按类别请求，前端分批渲染长列表。资料列表初次显示 30 条，问答对话显示最近 20 条，可继续展开。
- PDF 预览仅请求所需页，翻页时保留已成功展示的页面，退出预览时取消过时读取。H5 直接用临时图片对象地址显示预览，减少本机文件读写。
- 将资料预览、个人资料编辑及练习记录划入小程序分包，演示文件与预览图片随资料分包下载，Wi-Fi 下进入课程时预下载常用分包。正式微信构建的主包原始文件体积约由 536.1 KiB 降至 299.6 KiB（约减少 44.1%），实际启动及网络耗时需在同设备、同网络复测。

## 共享环境复验 · F 洪少敏

**优先级高，关联 1000109、1000108、1000098、1000094。**

12 月 20 日早些时候，本机访问 `https://api.campusai.ltd/api/captchaImage` 时，DNS 解析和 TCP 连接完成，Windows 系统 curl 在 HTTPS 阶段报告 `Recv failure: Connection was reset`，没有收到 HTTP 响应。后续在微信开发者工具中已成功连接共享环境，读取软件工程课程资料并打开真实 PDF 的第 2 页（共 37 页）。仍需复验服务稳定性和实际部署版本。

请提供一组正常的已选课学生账号及包含长章节、PPT/PPTX、TXT、XLS/XLSX 样例的课程 ID、章节 ID 和资料 ID/版本，便于联调。不要在 TAPD 中填写密码或令牌。

建议在同一环境记录以下请求的首次、重复请求耗时及返回码，定位网络、数据库查询和文件转换分别占用的时间。

- `GET /captchaImage`
- `GET /campusai/courses`、`GET /campusai/courses/{courseId}`、`PUT /campusai/courses/{courseId}/visits/{visitId}`
- `GET /campusai/courses/{courseId}/chapters`
- `GET /campusai/courses/{courseId}/rag/materials`
- `GET /campusai/courses/{courseId}/rag/materials/{materialId}/pdf-pages/1?version={version}`
- `GET /campusai/courses/{courseId}/rag/materials/{materialId}/preview?version={version}&offset=0`

学生端已把独立读取并行发起，现有内容及时显示，资料分页读取失败可重试。仍需要真实环境的基准耗时才能量化优化效果。

## 账号修改密码 · A 思佳怡

**优先级高，关联 1000094（原需求 1000091）。**

仓库当前已存在 `PUT /campusai/profile/password`，Bearer 学生/教师身份，JSON 请求参数为 `oldPassword`、`newPassword`。学生端已接入该路径。本地账号修改密码的自动化测试通过，包括成功后清除失效会话、错误处理、超时不自动重试以及密码长度校验。

请和 F 核对部署版本、`/api` 代理前缀及该路由的实际返回。用临时测试账号验证改密成功后旧令牌失效、新密码可登录，错误旧密码有明确业务错误提示。双端登录账号的真实密码本次没有修改。

## 资料解析、预览、问答 · E 杨宇轩（F 协助部署）

**优先级高，关联 1000100、1000099、1000098、1000097。**

1. TXT 正文重复（Bug 11A）。截图中标为第 9 行的预览文字重复。请对同一资料 UUID 和版本比较 `GET /rag/materials/{materialId}/file?version={version}` 的原件内容与 `GET /rag/materials/{materialId}/preview?version={version}&offset=0` 的 `sources[].text`、`paragraphStart`、`paragraphEnd`。上述路径均位于 `/campusai/courses/{courseId}` 下。学生端已对分页返回的相同 `chunkId` 去重，不会删除不同来源位置的同文片段。若解析响应本身在一个片段内重复，需要在解析层核对。
2. Office/PPT 版式预览（Bug 2、12）。现有学生授权接口是 `GET /campusai/courses/{courseId}/rag/materials/{materialId}/pdf-pages/{page}?version={version}`，成功为 JPEG、`X-Pdf-Page-Count` 和 `X-Material-Version`。请提供 PPT/PPTX/DOCX 的真实样例并检查 LibreOffice 转换依赖、并发限制、缓存和业务 503/504 的实际原因。学生端已支持页码直接跳转、引用按 `slideNumber` 定位和失败后保留上一页再重试。
3. Excel 展示（Bug 11B）。学生端已使用现有 `/preview` 响应的 `sheetName`、`cellRange` 及带地址的正文把 XLS/XLSX 内容还原为可横向滑动的单元格表格。现有接口返回解析文本，合并单元格、公式样式、空白区域与原版式未完整供给。请用实际 XLS/XLSX 样例验证公式缓存值、多工作表、长单元格拆分及文本分页；如果验收要求完整表格原版式或精确单元格边界，可进一步提供结构化单元格数组（工作表名、行号、列号、显示值）或 Excel 转 PDF 的页面预览接口。
4. AI 问答（Bug 13）。请使用软件工程课程验证 `GET /campusai/courses/{courseId}/rag/search?q=软件由哪三部分组成` 和 `POST /campusai/courses/{courseId}/rag/ask`。测试预期为“程序、数据、文档”，核对第 1 章讲义第 5 页的依据，避免返回无关第 3 章或错误的无依据结果。请分别记录召回的来源、回答状态和引用位置。学生端仍遵循真实接口返回及其状态。

## 课程与练习数据 · B 陈用礼

**关联 1000105、1000103、1000104、1000102。**

- Bug 6。`GET /campusai/courses/{courseId}/chapters` 现有 `id/title/sortOrder`；请确认长标题和同名章节的 ID 稳定，`GET /campusai/courses/{courseId}/rag/materials?chapterId={chapterId}` 与 `GET /campusai/courses/{courseId}/practice?chapterId={chapterId}` 按实际 ID 筛选。学生端已改为 ID 选择和完整文字换行。整门课作答记录的 `items[].chapterTitles` 目前只有章节名称快照，遇到同名或改名时不一定能唯一区分。建议补充 `items[].chapterIds`，前端已经兼容 ID 优先、完整标题回退。
- Bug 7 和 8。`PATCH /campusai/courses/{courseId}/chapters/{chapterId}` 可更新 `sortOrder`。`DELETE /campusai/courses/{courseId}/chapters/{chapterId}` 会一并删除本章资料和题库题目，保留练习快照及其他章节的顺序。D、C 请按[章节删除接口与复测步骤](chapter-deletion.md)核对两端刷新结果。
- Bug 9。现有单份资料发布及下架接口为 `PATCH /campusai/courses/{courseId}/rag/materials/{materialId}/publication`，删除为 `DELETE /campusai/courses/{courseId}/rag/materials/{materialId}?version={version}`。D 可以组合已有单条接口完成多选的批量发布、下架、删除，逐项显示成功和失败；如需要服务端支持一次原子提交，再与 B、E 约定批量接口。

## 双端联调 · D 卢冰玲

教师端独立修复项仍由 D 负责，包括管理端指定页码跳转、加载速度、章节多文件上传及进度、章节排序、资料批量操作与题库列表精简。学生端可在 D 发布课件、调整章节顺序、维护题库之后，用同一课程和同一份资料版本复验读取、章节筛选、课后练习和引用。章节多文件上传当前仓库已有多选及逐文件上传，应先核对部署后的实际行为。

## 本次学生端验证结果

- `npm.cmd test` 的 29 项 Node 自动化测试通过，包含联调缺陷及请求合并、缓存、分页、取消读取的 10 项新增回归测试。
- `npm.cmd run build:mp-weixin` 和 `npm.cmd run build:h5` 构建通过。开发编译目录为 `student-miniapp/dist/dev/mp-weixin`，已设置共享 API 根地址 `https://api.campusai.ltd/api`。
- H5 演示实际走查了首次引导三步、资料按章节筛选、PPT 跳页及越界提示、模拟练习提交与记录详情返回、个人中心练习与错题模块演练。Excel 样例单元格坐标、多工作表和长文本分片、320/390/430px 引导几何均已通过回归测试。
- 微信开发者工具已实际走查共享环境课程列表和真实 PDF 预览，以及本地演示 PDF 的紧凑跳页控件。完整双端发布、下架、真实练习成绩、密码修改和不同 iOS/Android 实机的复验仍待进行。

参考：[RAG 数据和预览接口](rag/api.md)、[练习接口](b-week3.md)、[运行与认证接口](run-guide.md)。
