# RAG 接口约定

所有业务接口前缀为 `/campusai/courses/{courseId}/rag`，请求头使用 `Authorization: Bearer <token>`；令牌从现有 `POST /login` 获取。普通接口沿用 JSON 包装 `{code,msg,data}`，业务错误通常仍是 HTTP 200，调用者必须检查 `code`。文件下载成功返回二进制，流式问答成功返回 SSE；建立流之前的错误仍返回 JSON。所有授权判断由服务端执行。

## 端点

| 方法/相对路径 | 输入 | 返回 data / 权限 |
| --- | --- | --- |
| `GET /capabilities` | 无 | 当前课程授权下的模型配置状态、问答等待上限；不返回密钥/模型名/服务地址 |
| `POST /teaching-weekly` | 空对象 `{}` | 负责本课的教师或管理员获取本周共性问题，供管理端「AI 备课」选题 |
| `GET /materials` | 可选 `chapterId` | 资料数组；学生只见 READY 且已发布资料，管理者见全部；章节必须属于当前课程 |
| `GET /materials/{id}` | 无 | 资料状态；同上 |
| `GET /materials/{id}/terms` | 必填正整数 `version` | 负责本课的教师或管理员查看该版的 `version / status / terms`。学生 403，不可见课程或资料 404，版本冲突 409 |
| `POST /materials` | multipart `file`，可选 `chapterId` | 新建并同步解析；仅负责课程的教师/管理员；无效章节拒绝且不创建资料 |
| `PATCH /materials/{id}/chapter` | `{"chapterId":102,"expectedVersion":1}`；两字段必填，`chapterId:null` 清除关联 | 同课程章节归属；仅管理者；保留资料 UUID、内容版本和引用 |
| `PUT /materials/{id}` | multipart `file`；query `version` | 替换内容；变更后须重新发布；仅管理者 |
| `POST /materials/{id}/reprocess` | query `version` | 重处理保存的文件，当前解析版本且同内容成功时幂等；仅管理者 |
| `PATCH /materials/{id}/publication` | `{"published":true,"expectedVersion":1}`，严格布尔值和正整数 | 发布/下架后资料状态；仅管理者 |
| `DELETE /materials/{id}` | query `version` | 删除资料与片段；仅管理者 |
| `GET /materials/{id}/file` | query `version`，可选请求头 `Range` | 完整附件返回 200，单字节范围返回 206。学生只能访问当前已发布且 READY 的资料 |
| `HEAD /materials/{id}/file` | query `version` | 查询原件总大小、版本与范围读取能力，无正文，不计访问 |
| `GET /materials/{id}/first-page` | 必填 query `version`，可选 `eventId` | 返回该版本的 PDF 首页 JPEG，已授权但无首页图时返回 204。学生只能访问当前已发布且 READY 的资料 |
| `GET /materials/{id}/file-preview` | 必填 query `version` | 负责课程的教师或管理员预览 DOCX、PPT、PPTX，成功返回内联 PDF |
| `GET /materials/{id}/pdf-pages/{page}` | 页码从 1 开始，必填 `version`，可选 `eventId` | 从 PDF、DOCX、PPT 或 PPTX 渲染当前页，返回 JPEG。学生只能访问当前已发布且 READY 的资料 |
| `GET /materials/{id}/preview` | 必填 `version`，可选 `offset=0&limit=12`；limit 1–30 | `{sources: Source[], nextOffset: number|null}`；所有角色均只读取当前已发布且 READY 版本；响应 `no-store` |
| `GET /search?q=...&topK=3` | q 非空、最多 500 字符；topK 1–10 | `SearchResult` |
| `GET /sources/{chunkId}` | 无 | 当前可见来源；失效、越权、旧版本均 code404 |
| `POST /ask` | `{"question":"残差连接有什么作用？"}`，严格字符串，可选 UUID `requestId` | `Answer`，学生响应额外返回 `questionId` |
| `POST /ask/stream` | 同 `/ask`；`Accept: text/event-stream` | SSE：状态、实时文本增量、最终 `Answer` 或错误。学生的 `done` 含 `questionId` |

`courseId` 使用当前课程表的数值 ID；`materialId/chunkId` 是不透明 UUID 字符串，不能猜测文件路径。即使 UUID 正确，也不能通过另一课程入口读取。

学生端对 PDF、DOCX、PPT、PPTX 请求 `/pdf-pages/{page}?version=…`，可从引用页或上次阅读页开始。成功响应为 HTTP 200 和 `image/jpeg`，携带 `X-Pdf-Page-Count`、`X-Material-Version` 和 `Cache-Control: no-store`。首次图片请求及同一次打开的正文回退使用同一个 `eventId`，图片加载成功后的翻页省略该参数。分页接口仅记录显式打开事件，统计数据库临时不可用时仍返回已授权的图片。

同一实例内，原生 PDF 冷读、Office 冷转换和页面渲染分别限流。相同资料版本或页面只允许一个冷加载，繁忙返回业务 503。文件与 JPEG 缓存按字节和条目限制，命中缓存时仍检查课程权限、发布状态和版本。Office 冷转换与管理端整份预览共用原有 LibreOffice 并发配置。

页码或格式不支持时返回业务 400，无法渲染或超过 200 页返回 422，转换超时返回 504。客户端同时处理 HTTP 状态和 JSON 业务码。TXT 直接走 `/preview`。图片繁忙、转换或渲染失败时，请求当前版本的 `/preview` 展示正文。权限撤销、资料下架或版本变化时清除旧内容。原文件下载通过 `/file`。

上传和替换仍是单文件 multipart `file`，支持 `.pdf/.docx/.txt/.ppt/.pptx/.xls/.xlsx`，大小上限 10 MB。后端按文件实际类型校验，不能只改扩展名；具体文本提取范围、公式缓存和容量限制见 [模块说明](README.md#解析索引与状态)。

资料列表或引用显示 v1 时，写操作和下载应传对应的 `version=1`；发布/下架通过 JSON 的 `expectedVersion` 传入。锁行后的当前版本不符返回 `code=409`，调用方刷新资料并让用户核对，不能自动重试写操作。版本字段为兼容旧客户端可省略；省略仍按当前版本执行，**不具备防止旧页面误操作的保护**。演示页已对所有这些操作传版本。原件下载和预览都以请求的资料版本及可见性为准。超过 256 KiB 的原件按同一版本分段从数据库读取，返回前再次核对课程权限、可见性和版本。资料换版时需刷新页面后重试；不保存历史文件版本。

能力示例：`{"generationConfigured":false,"answerTimeoutSeconds":45}`。`generationConfigured=true` 只表示已填入模型地址及名称，不证明服务健康。问答前端超时使用 `answerTimeoutSeconds`（至少 45 秒，模型上限加 15 秒余量，最大 75 秒）；能力读取失败可使用 75 秒及中性状态，不应把服务状态误写成未配置。普通查询和上传保留各自等待上限。

## 教师端 AI 备课

管理端的「AI 备课」调用 `POST /campusai/courses/{courseId}/rag/teaching-weekly`。请求只接受空对象，不接收学生名单和问题正文。响应禁止缓存。

| data 字段 | 含义 |
| --- | --- |
| `minPeople` | 同一主题至少有 3 名不同的在课学生提问才会展示 |
| `recentOnly`、`sampledMaterials` | 提问或讲义超出分析上限时的抽样提示。参与学生不足 3 人时两者均为 false |
| `topics` | 最多 8 个主题。每项含课程术语 `title`、提问类型 `intent`、次数 `count`、人数 `people`、无依据次数 `missing`、来源变动次数 `changed`、无帮助反馈次数 `negative`、课堂建议 `activity` 和候选出处 `candidate` |
| `topics[].candidate` | 找不到候选时为 null。否则给出 `filename`、`version` 和适用的 `page`、`slide`、`paragraph`、`paragraphEnd`、`sheet`、`cellRange` |

统计范围为北京时间今天及此前六个自然日，取最近 500 条在课学生提问，最多抽取 256 个已发布讲义片段。后端按内置课程术语和别名归组，优先保留达到人数门槛的双概念辨析题。每条提问最多计入一个主题。空列表也可能是术语未收录，教师仍可从讲义选题或自行输入。选题阶段不调用模型，不返回学生原话和身份。

验证时用负责教师登录，选择有已发布讲义的课程，检查 HTTP 状态和 JSON `code=200`。生成讲解时调用现有 `POST /ask`，没有配置模型时可使用核对过的讲义摘录。演示、下载教案和导出离线课件前，前端逐个调用 `GET /sources/{chunkId}` 核对版本、定位和原文。已导出的文件不会随资料更新，离线课件内含参考答案。

接口回归可用 `mvn -f backend/pom.xml -Dtest=TeachingWeeklyApiTest test`。携带额外字段应返回 400，登录失效为 401，学生调用为 403，无权管理课程为 404，生成中讲义或选课发生变化为 409。管理端测试使用 `npm --prefix admin-web test`。后端沿用现有 Dockerfile，管理端需要单独执行 `npm --prefix admin-web run build`。

## 第二周：章节关联与正文预览

`Material` 增加可空的 `chapterId`，原字段含义不变。省略上传的 `chapterId` 时保留原行为；历史资料也保持未分配，不自动猜测章节。按章节列资料仍受课程、角色及发布状态过滤。章节不存在或属于其他课程返回业务 404，不创建上传记录。

教师可用 `PATCH /materials/{id}/chapter` 设置或清除关联，必须显式传 `chapterId`（正整数或 null）和正整数 `expectedVersion`。绑定只修改业务元数据，不改变文件内容、资料 UUID、内容版本、片段 ID 或发布状态；替换正文后保留章节关联。`expectedVersion` 防止旧内容页面操作新内容，不是章节元数据的并发版本：对同一内容版本的并发章节修改串行执行，以后写为准。删除已有资料会级联清除关联；有资料关联的章节必须先重新分配资料再删除。

预览请求示例：`GET /materials/{id}/preview?version=1&offset=0&limit=12`。`offset` 是已经读取到的片段序号，首次为 0；后续原样使用 `nextOffset`，不要自行累加。按资料内真实序号返回，`nextOffset=null` 表示结束。响应为 `{code:200,msg:"操作成功",data:{sources:[...],nextOffset:null}}`，Source 与检索和引用接口一致。`version` 必填，其他参数越界返回 400；未发布、失败、下架、删除、越权返回 404；已发布资料的内容版本不符返回 409。读取正文后再次检查权限和资料版本，成功响应禁止缓存。

客户端重新打开资料、切换用户、收到 404/409 或退出登录时，应清除旧预览和来源正文，再从资料详情取当前状态。HTTP 200 的业务错误同样必须处理。文字预览展示解析文本及位置，客户端分别显示 PDF 页码、DOCX 段落区间和 TXT 物理行区间。

TXT 从头阅读时将上一片段结束行初始化为 1。按返回顺序，在当前片段前补上 `paragraphStart - 上一片段的 paragraphEnd` 个换行，再原样追加 `text`，跨页沿用上一页的结束行。两片段位于同一行时直接拼接。从中间页恢复阅读时，首片段前不补换行。新版 TXT 解析保留片段内的空行、空格、制表符和末尾换行，行分隔符统一为 LF。仅按 `chunkId` 排除重复返回的片段，内容相同的不同片段均需保留。

### 管理端 Office 原版式预览

以当前资料版本发送 `GET /campusai/courses/{courseId}/rag/materials/{id}/file-preview?version=1`。管理端把该路径交给 `request({ url, token, responseType: 'blob', timeoutMs: 45000, signal })`，由请求封装添加 `/api` 前缀和 Bearer 令牌。成功响应为 HTTP 200 和 PDF 字节，携带 `Content-Type: application/pdf`、`Content-Disposition: inline`（UTF-8 `.pdf` 文件名）、`Cache-Control: no-store`、`X-Material-Version` 和 `X-Content-Type-Options: nosniff`。弹窗打开 Blob URL，关闭或切换资料时取消旧请求并释放 URL。原件下载继续请求 `/file`。

负责课程的教师和管理员可预览尚未发布或文字解析失败的 DOCX、PPT、PPTX。转换完成后服务端再次验证课程权限和当前版本。转换使用部署镜像中的 LibreOffice。

失败响应沿用 HTTP 200 的 JSON `{code, msg}`。客户端先核对响应类型再打开文件。

| `code` | 情形 |
| --- | --- |
| 400 | `version` 不合法或文件格式超出 DOCX、PPT、PPTX |
| 401 / 403 / 404 | 未登录或登录失效、角色无管理权限、课程或资料不可访问 |
| 409 | 资料版本已变更，需要刷新资料列表 |
| 422 | LibreOffice 转换失败、输出无效或输出超过 32 MB |
| 503 | 转换器不可用、转换中断或已达到并发上限 |
| 504 | 转换超时 |

可复跑脚本、三种自编样例、固定问题和迁移/PR #8 交接说明见 [第二周交接](week2/README.md)。

## 流式问答

`/ask` 保留原有完整 JSON 行为。演示页的默认提问使用 `/ask/stream`，后端向模型发送 `stream:true`，逐帧读取提供方返回的内容。前端通过 `fetch` 和 `ReadableStream` 读取 POST 响应；原生 `EventSource` 不能直接满足此 POST 和 Bearer 请求头契约。

| SSE event | JSON data | 客户端行为 |
| --- | --- | --- |
| `status` | `{"stage":"retrieving"}`、`generating`、`validating` | 显示检索、等待模型或核对状态 |
| `delta` | `{"text":"新到达的说明文字"}` | 立即追加纯文本，标明“引用待校验”；不视为已完成答案 |
| `done` | 裸 `Answer` 对象，不套 `{code,msg,data}` | 用最终结果替换全部草稿；仅 `generated` 的已校验引用可供核对 |
| `error` | `{"code":409,"message":"资料状态已变化，请重新提问。"}` | 清空草稿并提示；401 时退出当前登录 |

`delta` 只包含本次模型结构化输出中 `claims[].text` 的实际增量，不含内部证据 ID、引文 JSON 或思考内容，也没有本地打字延迟。完整输出仍进行结构、引用和资料版本校验：模型错误、超时或无效引用通过最终回退结果替换草稿；读取到 EOF 却未收到 `done`、解析失败、用户取消或课程切换时，客户端必须丢弃草稿。学生的最终结果由服务端先写入问答历史，再返回 `done`。客户端使用其中的 `questionId` 查询历史和写入反馈。同步问答也使用同一机制，重试时沿用首次的 `requestId`。详见 [问答历史接口](../accounts-qa-api.md#课程问答)。

模型的总读取时间受配置的 1–60 秒上限约束，流字节上限 512 KiB，最终模型 JSON 最多 20,000 个 UTF-16 字符。客户端继续使用能力接口的 `answerTimeoutSeconds`。服务最多同时执行 4 个流请求，无等待队列，满载返回业务 code429。每次发送文字前及完成时重新核对课程权限和资料当前版本；客户端断开或取消时释放模型连接。已发送且已被用户看到的文本无法追溯撤回，因此最终核对失败后须明确清除草稿。

代理部署应关闭 SSE 缓冲并允许长连接；后端发送 `Cache-Control: no-store, no-transform` 和 `X-Accel-Buffering: no`。新增的 `/rag-stream.js` 是不含凭证的静态解析器，可匿名加载。

## 数据结构

资料解析失败是入库业务结果：`code=200`，但 `data.parseStatus=FAILED`，需展示 `errorMessage`。只有 `READY` 才可发布，不能仅看 HTTP/JSON 成功就声称解析成功。

```json
{
  "id": "资料UUID",
  "courseId": 1,
  "chapterId": 102,
  "filename": "lecture.pdf",
  "parseStatus": "READY",
  "published": false,
  "version": 1,
  "chunkCount": 3,
  "errorMessage": null
}
```

`Source`：

```json
{
  "chunkId": "片段UUID",
  "materialId": "资料UUID",
  "courseId": 1,
  "version": 1,
  "filename": "lecture.pdf",
  "text": "来自资料的实际文本",
  "pageNumber": 2,
  "paragraphStart": null,
  "paragraphEnd": null,
  "heading": null,
  "slideNumber": null,
  "sheetName": null,
  "cellRange": null
}
```

PDF 只有 `pageNumber`；DOCX/TXT 的 `pageNumber=null`，使用从 1 开始的 `paragraphStart/paragraphEnd`。DOCX 标题可有 `heading`，TXT 不推断标题。定位对应解析规范化的原文与实际文件，不能把段落编号当页码。

PPT/PPTX 使用 `slideNumber`（原文件实际从 1 开始的幻灯片序号），例如 `slideNumber: 3` 显示“第 3 张幻灯片”。XLS/XLSX 使用 `sheetName` 与 `cellRange`，例如 `sheetName: "检索评估", cellRange: "B3:D8"` 显示“工作表「检索评估」· B3:D8”。Excel 正文含逐单元格地址，范围是包围范围而不是承诺区域中每个格子都有正文；长单元格拆分后的多个片段可有相同地址。PPT 与 Excel 的 `pageNumber/paragraphStart/paragraphEnd` 均为空。

三个 Office 位置字段为可选扩展，旧资料和其他格式返回 `null`，旧字段未改义。前端建议依次判断幻灯片、工作表、PDF 页码、段落位置，均无值时显示“原文片段”；按纯文本插入工作表名和正文。`search`、`sources`、`ask.citations` 和 `ask.evidence.source` 共享此结构，逐字引文仍以 `Source.text` 为准。位置字段用于核对引文。管理端 PDF 原版式预览见[预览接口](#管理端-office-原版式预览)，原件下载继续携带 `version`。

`SearchResult` 为 `{"status":"ok","hits":[{"source":Source,"score":1.23,"coverage":0.75}]}`。`score` 是 BM25 分数，`coverage` 是问题词项覆盖比例。`status=no_evidence` 表示没有达到词面门槛的候选；`sources_changed` 表示候选在返回前失效，需要重新查询。这两个状态的 `hits` 为空。

词项覆盖率与标识检查使用同一份已审核术语别名，目前包含 `CPU` ↔ “中央处理器”。这允许查询和资料使用不同写法，不影响返回的原文、来源 ID、位置或版本；其他显式标识仍需匹配。默认设置和实测比例的已识别约束也会过滤候选，`no_evidence` 不表示已经证明整份课程资料无法回答问题。

`Answer`：

```json
{
  "status": "retrieval_only",
  "answer": "本次未生成回答，请查看下方相关原文并核对来源。",
  "citations": [],
  "evidence": [],
  "reason": "unconfigured",
  "claims": []
}
```

上述是字段结构示例，实际回退响应的 `evidence` 包含真实 `SearchHit`。`generated` 时 `answer` 内的 `[1]` 对应 `citations[0]`，引用只由服务端从本次候选映射；前端必须按纯文本显示回答和原文，不能直接插入 HTML。

`generated` 还返回逐条声明 `claims`，各项为 `{"text":"说明正文","citationNumber":1,"chunkId":"片段UUID","quote":"经校验的逐字引文","quoteStart":0,"quoteEnd":8}`。索引是原片段 `text` 的 UTF-16 左闭右开范围，Java 的 `substring` 和 JavaScript 的 `slice` 可直接核对；不是页内字符坐标。重复引文定位到第一次出现，不拆开 Unicode 代理对。引文至少四个 Unicode 码点，任一声明不合法时整次回退，所有 `claims` 为空。前端展示每条说明与引文，展开来源时重新授权并核对 `fresh.text.slice(quoteStart,quoteEnd)===quote` 后才高亮。

同步问答与流式终态都按单条声明核验常见阿拉伯数字和单位。即使同一片段中有“乙的命中率为 97%”，也不能在只引用“甲的命中率为 72%”时把甲写成 97%。单位或数字缺少对应依据时，整次返回 `retrieval_only/invalid_citation`，`claims`、`citations` 均为空，`evidence` 仅保留当前仍有权访问的检索片段。流式端必须用 `done` 整体替换草稿。数值匹配不能验证结论方向、对象和因果关系，仍须展示原文供核对。见[检查范围和用例](week4/README.md)。

| status | 含义与界面行为 |
| --- | --- |
| `generated` | 返回了通过结构/引文校验的生成说明；仍需用户核对语义 |
| `retrieval_only` | 模型未配置、超时、服务错误或输出未通过校验；显示原文而不伪装生成成功 |
| `no_evidence` | 没有有效词面候选，或模型返回空声明承认候选不足；后者可保留相关原文但 citations 为空 |
| `sources_changed` | 模型等待期间或返回前资料变更；不返回旧回答、旧引用或旧原文，请重新提问 |

回退 `reason` 可能为 `unconfigured/timeout/provider_error/invalid_response/invalid_citation/interrupted`。模型承认不足时是 `insufficient_evidence`。请求本身非法返回 `code=400`，无权限课程、文件或来源返回 `404`，学生执行管理操作返回 `403`，发布未就绪资料返回 `409`。

## 并发和数据库交接

新增 `rag_chunk_location(chunk_id, slide_number, sheet_name, cell_range)`，`chunk_id` 为主键并外键关联 `rag_chunk(id) ON DELETE CASCADE`。启动脚本自动补建，查询使用 LEFT JOIN 兼容旧片段；更换资料、重处理或删除会在原事务中删除对应位置。正式环境的 F 需先落地同一建表语句并验证 MySQL，不要将幻灯片或单元格位置塞入 PDF/段落字段。当前解析契约版本为 `office-v3-smartcn-v1`。正常读取不触发升级。旧版本主动重处理或 PUT 同名同内容文件时会重建片段、递增版本并撤下，核对后需重新发布。

上传、文件替换和重处理的服务入口需要在外层数据库事务之外调用。后端在锁外准备文件和解析结果，再用短 READ_COMMITTED 事务核对权限与版本并提交。发布、下架、章节关联和删除只锁定必要的元数据。旧客户端省略版本时，替换使用本次上传的文件，重处理使用提交时仍为当前版本的原件。若重处理期间文件被替换，会丢弃旧结果并重读，最多尝试三次，持续换版返回 409。显式指定版本的请求遇到换版直接返回 409。问答编排本身不持有数据库事务，模型结束后重新读取课程权限及候选资格。

授权结果以最后一次校验读到的状态为准；响应一旦已交给客户端，不能撤回已读原文。下载/引用每次重新授权，没有永久公开 URL。历史详情按当前课程权限和资料版本复查。资料下架、替换或删除时显示 `sources_changed`，清除失效正文与引用。

## 上传时的术语映射

[配置与处理规则](material-terms.md)。开启 `CAMPUSAI_RAG_AUTO_TERMS` 后，上传接口仍然返回资料本身。后台提取与发布分开处理，调用方可以在上传后用上表的术语接口查看进度。每个词条含 `abbreviation`、`chinese`、`english`。状态为 `ready`（已保存）、`pending`（处理中）、`empty`（暂无结果，可重新解析）、`disabled`（未启用）、`unconfigured`（无可用模型且无存量结果）、`not_ready`（未解析成功）或 `unavailable`（存储不可用）。请继续用引用接口核对原文。
