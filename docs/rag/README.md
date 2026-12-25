# 资料解析、检索与引用问答

本模块对应六周计划中的 E 职责，基于现有 Spring Boot 后端、账号认证和课程权限运行。包含 PDF、DOCX、TXT、PPT/PPTX、XLS/XLSX 解析、带位置的片段、中文 BM25、可配置的模型适配、引用校验、故障回退、固定题集和独立演示页。上传、发布等入口供 A/B 业务及 C/D 页面复用。

[上传时提取课程术语](material-terms.md)说明了自动提取、版本隔离及按原文核对的方法。

[第四周问答时序与验证](week4/README.md)记录了引用中的数值核对、切分与候选筛选、前后对比和接入注意事项。[参考项目与设计取舍](week4/research.md)列出调研来源。前一版检索优化与真实 HTTP 评估见[第三周说明](week3/README.md)。

[接口约定](api.md) · [实际验证记录](verification.md) · [固定评估](evaluation/README.md)

第二周增加可选章节归属、章节资料筛选和受版本约束的分页文本预览，继续复用同一份资料 UUID、解析状态和发布状态。[第二周交接](week2/README.md)包含 B/C/D/F 的接入点、自编三格式样例和无模型调用的 HTTP 验收脚本。旧资料不会被重新编号或自动分配章节。

演示页现支持真实流式问答：新增 `/ask/stream` 使用提供方 `stream:true`，收到模型文字后立即显示待校验草稿，最终统一核对引用后替换为完整结果。原 `/ask` 的 JSON 接口保留；正式前端可按[流式协议](api.md#流式问答)接入，失败或断流时应清除未完成草稿。

2026-11-23 后续已完成本机 DeepSeek 实际接入，使用 `deepseek-flash` 的非思考模式和 JSON 输出；真实授权问答已返回通过引文检查的 `generated`，资料不足场景返回 `no_evidence/insufficient_evidence`。仓库默认仍不带模型密钥，未配置的开发环境继续返回原文。[私有配置与公网联调](deployment.md)说明本机加密配置和团队访问方式。

## 运行和演示

需要 Java 17 或 21。后端目录中的 Maven Wrapper 可在没有全局 Maven 时下载并使用 Maven，首次运行需要联网。

```powershell
# 在仓库根目录执行
Set-Location backend
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

打开 <http://127.0.0.1:8080/rag-demo.html>。也可以在仓库根目录运行 `./scripts/start-rag-demo.ps1`，默认使用 18080 端口和 H2 文件库，保留本次演示上传的资料。账号和登录令牌仍沿用项目开发配置，服务重启后需重新登录。

演示步骤：

1. 用 `teacher` 登录，默认密码 `CampusAI-Dev-2026`；如果配置了 `CAMPUSAI_DEV_PASSWORD`，输入该值。
2. 选择“计算机导论”，上传 [parsing-demo.txt](samples/parsing-demo.txt)、[parsing-demo.docx](samples/parsing-demo.docx) 或 [parsing-demo.pdf](samples/parsing-demo.pdf)。页面显示解析结果；解析成功后点击发布。
3. 用 `student` 登录，选择“计算机导论”，询问样例中的问题，例如“模型服务不可用时系统如何处理”。核对返回原文、文件名、页或段落范围，并打开来源或下载原文件。
4. 当前未配置实际模型时显示“仅返回课程原文”。这是实际检索回退，不是假造的模型回答。英文 PDF 可询问 `How does BM25 rank text?`。
5. 用 `teacher` 下架资料，再次查询/打开旧来源应失败；替换文件后必须重新发布，旧引用失效。用 `student2` 登录只能访问软件工程课程，不能读取计算机导论资料。

PPT 与 Excel 可使用 [Office 演示样例](samples/README.md)。上传、发布和提问流程相同，来源分别显示幻灯片序号、工作表名和单元格范围。Excel 片段还保留逐单元格地址。

负责课程的教师和管理员可通过后端接口获取 DOCX、PPT、PPTX 的原版式 PDF。管理端弹窗可按[预览契约](api.md#管理端-office-原版式预览)接入。文字预览、引用定位和原件下载各自沿用现有入口。LibreOffice、字体和 Docker 构建见[部署说明](../supabase.md#部署共享-java-后端)。

`scripts/verify-rag.ps1` 会通过实际 HTTP 上传自编文本并检查发布、检索、来源、课程隔离、替换和删除。脚本只清理自己创建的资料，密码可从同一环境变量读取。

```powershell
.\scripts\verify-rag.ps1 -BaseUrl http://127.0.0.1:18080
```

## 模块结构与交接

| 类或文件 | 职责 |
| --- | --- |
| `DocumentParser` | 文件解析、文本规范化、700 字符分片和来源位置 |
| `RagMaterialService` | 最小入库适配；事务内替换片段、失败状态、重处理、发布及失效 |
| `OfficePdfConverter` | 使用独立工作目录及 LibreOffice 配置生成原版式 PDF，限制并发与转换时间 |
| `RagRepository` | `rag_material` / `rag_chunk` / `rag_chunk_location` 持久化及当前可检索片段查询 |
| `Bm25Engine` | SmartChineseAnalyzer 中文分词、BM25 打分、词项覆盖率过滤 |
| `RagService` | 课程权限、搜索、模型编排、调用后再次核对来源资格 |
| `ModelGateway` | OpenAI 兼容协议、结构化声明及引用校验、超时和故障处理 |
| `RagController` | `/campusai/courses/{courseId}/rag` 下的真实接口 |
| `static/rag-demo.*` | 独立模块演示页，直接调用上述接口 |

学生问答由 `RagAsk` 调用 RAG 并保存历史。问答记录、反馈及返回的 `questionId` 见[账号与问答接口](../accounts-qa-api.md#课程问答)。

B 可调用 `RagMaterialService` 接入资料业务。现有适配器返回 UUID `materialId`；若业务另有资料 ID，应显式建立映射。**发布状态必须只有一个权威来源**：现阶段是 `rag_material.published`，不应复制第二份不联动的状态。后续整合到 B 的主资料表时，将当前 SQL 的状态/版本判断一起迁移或在同一事务内同步，不能只异步删除索引。

H2/MySQL 本机库通过 [schema.sql](../../backend/src/main/resources/schema.sql) 初始化资料、片段和位置表。PostgreSQL 空库及共享库按 [Supabase 接入说明](../supabase.md#初始化和迁移)配置。资料原件保存在数据库中，统一通过授权下载接口读取。

C/D 的上传控件增加 `.ppt,.pptx,.xls,.xlsx` 即可沿用单文件接口；来源展示按 [接口约定](api.md) 读取可选的 `slideNumber/sheetName/cellRange`，PDF 和段落字段保持不变。批量选择、菜单交互和管理后台的统一视觉样式由正式前端继续完成，本轮仅补演示页文件类型和定位展示。

## 解析、索引与状态

单文件上限 10 MB；PDF 最多 200 页；总提取文本最多 100 万字符。TXT 严格要求 UTF-8，支持 BOM；每一物理行作为段落，空行仍占编号。DOCX 按正文、表格行及单元格顺序编号，识别 Heading/标题样式；页眉、页脚、批注、文本框不在当前提取范围。PDF 使用真实页码，不跨页合并；DOCX/TXT 使用段落范围，不承诺页码。

按段落/句子优先切分，最长 700 个 Java UTF-16 字符，不拆开 Unicode 代理对；合并片段保留覆盖的段落范围和标题。PDF 扫描件、加密件、损坏或格式不符文件会返回失败；不执行 OCR。DOCX 同时有解压大小、内部文件数和嵌套深度限制。

PPT/PPTX 提取可见幻灯片正文中的文本框、表格和分组形状，不读取备注，不对图片做 OCR；不跨幻灯片合并片段，返回实际从 1 开始的 `slideNumber`，隐藏或空白页仍占原文件页序。Excel 的 XLS/XLSX 按工作表、实际行列顺序读取可见单元格，不跨工作表合并；`sheetName` 保留原名，`cellRange` 是片段所含单元格的 A1 包围范围，范围内可能包含未提取的空白或隐藏单元格，准确来源以正文的逐单元格地址为准；长单元格的后续片段通过单一 `cellRange` 指明原格，不与后续单元格合并。

Excel 使用单元格显示格式读取数字、日期、百分比及已保存的公式结果，不执行公式或外部链接。公式缓存可能已过时；上传前应在 Excel/WPS 中重新计算并保存。XLSX 公式缺失缓存时会明确解析失败，而不是当作 0。旧版 XLS 总是存有公式结果，无法可靠区分未重算的 0 与真实的 0，因此按已存缓存读取。空白或纯图片表格不能产生可检索文本。单文件最多 200 张幻灯片或 50 张工作表，Excel 最多 50,000 个物理行和 100,000 个物理单元格；仍受 10 MB 文件、100 万字符、700 字符片段及 OOXML 解压限制。超限、加密、损坏和格式不符会返回失败原因。

```mermaid
flowchart LR
  U[负责课程的教师上传] --> P[解析并保留页/段落/幻灯片/单元格位置]
  P --> V[检查可分词文本]
  V --> T[同一事务保存版本和片段]
  T --> D[READY 草稿]
  D --> B[教师发布]
  B --> Q[每次查询当前发布且版本一致的片段]
  Q --> I[中文分词与 BM25]
  P -->|失败| F[FAILED 未发布且无片段]
```

处理状态 `PROCESSING/READY/FAILED` 与 `published` 分开。新建上传同步返回解析结果。文件解析在事务外完成，随后在同一事务中提交资料、章节关联和分块。上传提交与课程删除按课程行锁排序。替换和重处理也在事务外解析，写入前复核课程管理权限和当前资料版本。失败保留错误信息，不留可检索半成品。对已成功解析的同一资料重传相同文件名、内容摘要和解析版本，或成功后的重处理，是幂等操作，片段编号和版本不变；FAILED 重试会重新处理并递增版本。每次新建上传会创建独立资料，客户端不应把重复 POST 当作重试原资料。

内容或文件名变化会递增版本、撤下资料并删除旧片段，新内容需重新发布。下架、删除及更新通过数据库当前状态立即影响下一次查询。相同资料的重处理/发布/删除使用行锁串行化，避免互相覆盖。源码 `PARSER_VERSION` 表示解析/分词契约版本，改变切分或词项策略时应递增，再调用重处理入口。

TXT 使用 `txt-v4-smartcn-v1`，其余格式使用 `office-v3-smartcn-v1`。升级后不自动修改历史资料。教师对旧版资料主动重处理，或通过 PUT 替换为同名同内容文件，都会重建片段、递增版本并撤下，核对后需重新发布。对当前版的同名同内容成功记录重复操作仍保持幂等。

片段保存在数据库。为了让课程范围小、资料量有限的演示可复现，每次搜索从当前授权片段重建内存词频统计，没有额外的异步磁盘索引。服务重启不依赖遗留缓存；内存 H2 默认会丢数据，文件 H2 或数据库配置才可保留。资料量显著增大时应改为持久索引并继续保留数据库资格校验，当前实现不声称大规模检索性能。

## BM25 参数和评估

使用 Apache Lucene `SmartChineseAnalyzer`，NFKC 规范化及小写化，移除常见问句虚词。文档词频保留重复次数，问题词项去重。BM25 参数 `k1=1.2`、`b=0.75`；IDF 为 `ln(1+(N-df+0.5)/(df+0.5))`。N 是当前课程中有有效词项的片段数，长度和平均长度均按分词后的词项数计算。

额外词项覆盖门槛默认 `0.5`，定义为“命中的不同问题词项数 / 问题的不同词项总数”。它减少弱匹配，但不是答案置信度，也不能证明原文支持答案。BM25 分数不应跨问题比较；词面相近但答案缺失仍会误召回。最多 500 字符、64 个不同问题词项，topK 为 1–10；问答固定取前 3 条。

固定数据、首次逐题结果和已知误召回见 [evaluation/README.md](evaluation/README.md)。题集由开发侧自编并固定，尚未由 F 独立保管/复核，因此不能当作独立盲测或真实课程效果。后续改进对已见题集进行回归，明确记录其局限。当前支持可选的查询改写、模型重排及连续追问。向量混合检索和 OCR 未接入。

后续改进加入[显式技术标识符匹配](evaluation/identifier-improvement.md)：查询点名 `MC/DC`、`BM25`、`C++` 等标识时，候选原文必须包含该标识，减少分词拆散后的误召回。该规则仍是词面过滤，可能漏掉尚未登记别名、只写中文全称的资料，也不能判断“资料不介绍某概念”等否定语义。原始 40 题与首次结果保留，后续比较明确标为已知样例回归，不能再次当作未见验收。

12 月 10 日增加经审核的 `CPU` 与“中央处理器”别名：查询、原文分词和标识检查共用规范化，支持双向写法及大小写、全角输入。只替换术语，不改动原文与引用位置；未知标识、`GPU`、`VCPU` 和 `CPU2` 不会被视为同一名称。修复与回归记录见 [F-A02 漏召回复验](week3/fa02-followup-20261210.md)。

## 模型配置及返回边界

后端直接读取环境变量；不会自动加载 `.env` 文件。没有密钥也可运行解析和检索。模型请求发生时，问题和最多三个授权片段会发送到所配置的服务。

| 环境变量 | 示例/默认值 |
| --- | --- |
| `CAMPUSAI_MODEL_BASE_URL` | `https://your-provider.example/v1`，程序追加 `/chat/completions` |
| `CAMPUSAI_MODEL_API_KEY` | 本机环境变量中的凭证；本地无认证服务可为空 |
| `CAMPUSAI_MODEL_NAME` | 提供方支持的模型名 |
| `CAMPUSAI_MODEL_TIMEOUT_SECONDS` | `10`，允许 1–60，包含读取完整响应体 |
| `CAMPUSAI_MODEL_JSON_MODE` | 默认 `false`；DeepSeek 配置启用 JSON object 输出 |
| `CAMPUSAI_MODEL_DISABLE_THINKING` | 默认 `false`；DeepSeek 配置启用后发送 `thinking.type=disabled` |
| `CAMPUSAI_RAG_MINIMUM_COVERAGE` | `0.5`，允许大于 0 且不超过 1 |

远程服务要求 HTTPS，回环本地服务允许 HTTP；关闭重定向。响应上限 128 KiB，不对用户暴露服务商错误正文或密钥。输入资料以不可信数据发送；模型只能输出结构化 `claims`，每条含说明、授权片段 ID 和逐字引文。服务端检查 ID 属于本次候选、引文至少四个 Unicode 码点且确实出现在片段内，并生成 `[1]` 等编号。不接受虚构 ID、无引文、损坏 JSON、截断输出、工具调用或模型自造引用编号。

已校验引文及 UTF-16 位置随每条声明返回，页面可逐条核对并在重新授权的原文中高亮。下载和资料操作携带页面所见版本，版本冲突返回 409 并刷新，不自动覆盖或发布未看过的新版。页面从能力接口读取配置状态与问答等待上限，避免前端 45 秒超时截断后端允许的 60 秒模型请求；“已配置”不等于实际服务可用。

**引用存在、引文相符，不等于生成说明必然正确。** 当前没有语义蕴含判定器，真实模型的答案质量仍需人工核查。初始验证使用本地受控 HTTP 服务；后续 DeepSeek 实际接入已验证正常回答及依据不足场景，详见验证记录。少量真实调用不构成完整模型效果评估，也不替代固定检索评估。

```mermaid
sequenceDiagram
  actor Student as 学生
  participant API as RagService
  participant DB as 课程与资料
  participant BM as BM25
  participant LM as 配置的模型服务
  Student->>API: 课程内提问
  API->>DB: 校验选课/角色并读取发布的当前版本
  API->>BM: 排序授权片段
  BM-->>API: 前3条候选及分数
  alt 没有匹配依据
    API-->>Student: no_evidence
  else 有候选
    API->>LM: 问题、原文和允许引用的ID
    LM-->>API: 结构化声明或超时/错误
    API->>API: 检查引用ID及逐字引文
    API->>DB: 再次检查课程权限和当前来源
    API-->>Student: generated / retrieval_only / no_evidence / sources_changed
  end
```

## 集成与验收

管理端与学生端联调时，使用同一个部署版本和资料版本核对发布、文字预览、引用与原件下载。Office PDF 弹窗需要管理端接入验收。检索开发评估和独立题集结果见[第三周复核](week3/README.md)。
