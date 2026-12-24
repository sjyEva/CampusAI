# CampusAI 学生复习与课程追问

开发分支为 `feat/yang-study-assistant`。功能入口在学生端的课程详情页。语音、正式题库写入、线上数据迁移均不在本次改动内。

[学生学习记忆和教师周报](study-memory.md) 包含使用路径、接口、隐私设置及可选数据库准备。

## 本机试用

在 Windows PowerShell 7.4 及以上版本的仓库根目录运行以下命令。依赖 JDK 17、Node.js 和 npm。首次构建会读取 Maven 和 npm 依赖。

```powershell
pwsh -NoProfile -File ./scripts/start-study-demo.ps1
```

脚本只监听回环地址，使用独立 H2 内存库。用隐私窗口打开 [学生端](http://127.0.0.1:5174/#/pages/login/index)，以 `student2` 和窗口中的临时密码登录。每次启动都会重新创建软件工程课、两份自编 TXT 和一条答错的练习。关闭脚本后测试库释放，浏览器中的个人笔记按原有规则保存在本机。

- 已在本机配置模型的开发者可加 `-UseModel`。此模式会将所选课程片段和相关问题发送给配置的模型提供方，试用时请用自编示例。密钥仅由本机后端读取。
- `-VerifyOnly` 自动跑通登录、上传和发布、H5 代理、问答、追问、提纲、笔记、自测、错题及计划，完成后退出。此模式关闭外部模型。
- `-SkipBuild` 复用已有 JAR。改动后端后应重新打包。按 Ctrl+C 或在另一个终端运行 `pwsh -File ./scripts/start-study-demo.ps1 -Stop` 结束演示。

建议先问“软件需求的验收标准应写明什么？”，点击“接着追问”输入“能举一个不允许访问的例子吗？”。核对引文后点“整理成笔记”，确认保存。再到“智能复习”切换章节，检查提纲和自测，故意选错一道题查看原文。最后在错题中查看正式练习的解析，尝试安排 3 天、每天 30 分钟的计划。自测默认只在本地对照，学生可主动将单题结果记入个人记忆，不改变正式练习和错题记录。

## 服务端开关

| 环境变量 | 默认值 | 生效范围 |
| --- | --- | --- |
| `CAMPUSAI_RAG_STUDY_TOOLS` | false | 启用复习接口，在 capabilities 中增加 studyTools，学生端显示入口 |
| `CAMPUSAI_RAG_SMART_RETRIEVAL` | false | 有模型配置时允许额外一次查询改写或候选重排 |

两个开关均由启动脚本在独立后端中开启。无模型时可用 BM25、摘录、挖空自测、原题解析和个人计划。普通问答、流式问答、检索仍可独立使用。旧请求省略 `parentQuestionId` 时按单轮处理。未开启复习工具时 capabilities 保留原两个字段。启用记忆需准备独立的 campus_study_memory 表，不新增模型密钥。

## 接口与数据范围

沿用 Bearer 登录和 `/campusai/courses/{courseId}/rag` 前缀，响应要同时检查 HTTP 状态和 JSON 的 `code`。复习接口均为已选课的学生本人发起的 POST，传 JSON 对象，成功读取 `data`。课程内只允许使用当前版本的已发布资料。

| 路径 | 输入 | 主要结果 |
| --- | --- | --- |
| `/ask`、`/ask/stream` | 原有 question、requestId，另可带 parentQuestionId | 只回溯本人同课最近两次提问。重新检索当前资料，返回 questionId、回答、原文与引用 |
| `/study/outline` | 可选 chapterId、materialId | topics 按章节或资料分组，每条有标题、摘要、原句与来源 |
| `/study/notes` | 同上，或单独传 questionId | title 和 notes 草稿。确认保存前，学生端逐条核对引用 |
| `/study/quiz` | 可选 chapterId、materialId | 至多五道单选填空题。correct 从 0 开始，学生作答后显示解析和出处 |
| `/study/mistakes` | `{}` | items 含本人当前错题的 key 和 prompt |
| `/study/mistake` | 单个 key | 本人选择、题库正确答案、分析及建议。有依据时返回原句和来源 |
| `/study/plan` | days 为 1 到 14，minutesPerDay 为 10 到 240，goal 选填且不超过 100 字 | 按目标、每题最近作答和章节练习覆盖安排任务，逐日分钟数之和等于预算 |

同一 requestId 绑定原始问题和父问题，冲突时返回业务码 409。身份失效为 401、身份不符为 403、课程或记录不可见为 404，参数不合法为 400。生成期间资料状态变动、上文失效或错题已订正时需刷新。原问答还会通过 sources_changed 表示来源失效。

- 查询改写和模型重排合计每次最多一次辅助调用，最长 6 秒。只允许从本课程候选中重排，返回的序号必须恰好覆盖候选。辅助模型超时、乱序号、丢失必要条件时保留原检索。BM25 分数仍表示词项匹配程度。
- 生成提纲和笔记时，每次最多抽取 10 个片段，每段取前 1,200 字内至多 12 个有效原句。大课可指定章节或单份讲义，partial 提示采样。模型只能选择本次输入中的原句编号，后端从原句重建来源，检查摘要量值。摘要仍需读者结合原文确认。
- 自测由服务端挖空原句，检查正确项唯一、答案可逐字复原。题目不足时使用资料术语补充。generated 表示使用了模型结果，extractive 表示资料摘录或原题解析，personalized 表示基于个人记录，no_evidence 表示没有可用依据。
- 正式错题分析读取个人练习快照。答错后重做答对，即使没有匹配讲义，正在生成的旧分析也会失效。

## 回归与排查

每次向个人分支推送代码会触发 [CampusAI study regression](https://github.com/sjyEva/CampusAI/actions/workflows/study-regression.yml)。检查包含后端 Maven 测试、一次性 PostgreSQL 并发测试、固定检索题集、学生端组件测试和 H5、微信小程序构建。工作流没有部署步骤，不读取 Supabase 配置或模型密钥。只有推送才会触发，未提交的改动需在本地运行以下命令。

```powershell
mvn -f backend/pom.xml test
npm.cmd --prefix student-miniapp test
npm.cmd --prefix student-miniapp run build:h5
npm.cmd --prefix student-miniapp run build:mp-weixin
pwsh -File ./scripts/start-study-demo.ps1 -VerifyOnly
```

本机已安装 PostgreSQL 命令行工具时，使用 `python scripts/verify-postgres-runtime.py <仓库外新目录> --upload-concurrency` 复验并发。脚本新建并关闭独立回环实例。默认 Maven 测试跳过这 9 项。

### 固定题集与资料交接

最新 TXT 解析保留物理行，历史分片哈希已发生变化。旧版三方对照会拒绝不同分片的结果。使用 `python scripts/rag-benchmark/run.py --current-only --v3 HEAD --out <新文件>` 单独核对当前提交，再用 `python scripts/rag-benchmark/verify.py <新文件>` 校验。此项只测检索和三个受控引用场景，不代表模型答题准确率。

| 复核项 | 复现与检查 |
| --- | --- |
| #52、#53，1000100 | MaterialHandoffTest 在独立库复验课程锁、章节删除、旧 TXT 重处理、重新发布及第 9 行定位。真实旧资料须由教师按版本号逐份重处理并确认后发布 |
| 1000099、1000098 | 受控 Office 转换进程测试转换失败、超时和授权。实际 POI 测试 XLS/XLSX 多表、公式缓存、长单元格跨页，不替代服务器 LibreOffice 或微信真机验收 |
| 1000097 | 本机将 SE01 软件工程 PPT 与第 3 章结构化分析 PPT 一起解析，133 个片段里“软件由哪三部分组成”命中第 41、28 张。另以合成定义和无关章节验证 search、ask、下架后无结果。12 月 24 日完成[原件复测](https://github.com/sjyEva/CampusAI/commit/9f3bd8f5b62f36ac232a356e17e71ff2383d74f6)。第 1 至 3 章 PDF 在本机 H2 重建 204 个片段，普通及流式问答都只引用第 1 章第 5 页，DeepSeek 回答包含程序、数据和文档。模拟 503 时仅展示该页原文，撤下本地第 1 章后无依据，旧来源返回 404 |
