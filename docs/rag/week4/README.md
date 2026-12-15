# 第四周 · 检索与引用问答

[三版对照与复跑](comparison.md) · [任务 W4-E](../../six-week-development-plan.md) · [接口](../api.md) · [17 个开源仓库及引用文档的对照](research.md)

一次回答需要连续过两道检查。先确认当前学生能读到支持回答的片段，再确认每条说明引用的原句确实出现在该片段里。本周补充了对数值和单位的核对，并修正了把课件中的“未介绍”当成操作步骤的情况。

## 课程资料与提问流程

```mermaid
flowchart LR
  T[教师选课并上传] --> P{解析成功}
  P -->|否| F[返回失败原因，禁止发布]
  P -->|是| D[教师核对切片和位置]
  D --> R[发布当前版本]
  S[学生在课程内提问] --> A{拥有课程权限}
  A -->|否| X[拒绝访问]
  A -->|是| Q[检索本课程已发布片段]
  R --> Q
  Q --> H{存在可用候选}
  H -->|否| N[提示无依据]
  H -->|是| G[生成并核验，失败时提供原文]
  G --> V[学生核对原文和位置]
  V --> B[学生反馈]
  N --> B
  B --> M[教师查看本课程反馈]
```

## 检索架构

```mermaid
flowchart TD
  P["DocumentParser · 按来源切分"] --> DB[("资料、版本、发布状态和位置")]
  U["问题 + 当前账号 + 课程"] --> A["RagAccess · 校验身份和课程范围"]
  A --> S["RagRepository.activeSources"]
  DB --> S
  S --> E["Bm25Engine · 对当前课程片段分词并统计词频"]
  E --> C["技术标识、数值条件和资料范围筛选"]
  C --> R["BM25 排序与覆盖率检查"]
  R --> V["RagService · 复核权限及版本"]
  V --> W["检索接口 · 原文与定位"]
  V --> K["问答 · 最多 3 个授权片段"]
  K --> M["ModelGateway · 声明和逐字引文"]
  M --> H["复核权限、来源和引用后返回"]
```

当前课程规模下，每次请求从有效片段构建内存词频统计。术语归一化会影响分词和 BM25 分值，保留原文位置。问答沿用前三条候选。没有新增向量服务或持久索引。

## 问答时序

```mermaid
sequenceDiagram
  participant U as 学生端
  participant A as RagAsk
  participant R as RagService
  participant D as 课程与资料库
  participant G as ModelGateway
  participant M as 模型服务
  participant H as QaHistoryService
  U->>A: POST ask 或 ask/stream，附问题和可选 requestId
  A->>D: 校验会话、身份和课程访问权
  A->>H: 按学生、课程和 requestId 查已有记录
  alt 同一请求已有结果
    H-->>A: 已存结果，同一编号不同问题返回 409
    A->>H: 核查来源当前是否可见
  else 新问题
    A->>R: 检索问题
    R->>D: 取已发布的当前版本片段
    R->>R: 分词、筛选、排序，复核来源
    alt 检索为空
      R-->>A: no_evidence，不请求模型
    else 候选仍可见
      R->>G: 问题与候选片段 ID、原文
      opt 已配置模型
        G->>M: 仅以本次 evidence 为依据
        M-->>G: JSON 或流式响应
        opt 流式草稿
          G-->>R: 待核验的增量文本
          R-->>U: 复核权限和来源后发送 delta
        end
      end
      G->>G: 检查结构、片段 ID、原文区间、数字单位
      G-->>R: 通过的声明或回退原因
      R->>D: 再查权限、发布状态和版本
      R-->>A: generated、retrieval_only、no_evidence 或 sources_changed
    end
    A->>H: 复核登录状态，保存学生问答终态
    H-->>A: 返回 questionId 并复核来源
  end
  A-->>U: JSON 或 SSE done，以终态替换草稿
  U->>R: 点击引用，重新授权读取来源并核对原文
```

权限失效会中止返回。若资料在检索中途发生变化，直接返回 `sources_changed`，不把过期证据交给模型。流式过程中若权限被撤回或资料下架，客户端收到 `error` 或遇到断流，应立即丢弃草稿。重复请求读回已存终态，历史记录不会因为切换新版本而自动重新生成。

## 关键参数与边界

| 环节 | 取值与规则 |
| --- | --- |
| 切分 | `office-v3-smartcn-v1`，每片不超过 700 个 UTF-16 代码单元，片段不重叠。长段落在后半段优先找句末和空白，尽量避免拆开 `3.14`、`v1.2`、`93.75%` 等词。超长连写内容仍受上限约束。 |
| 排序 | SmartChineseAnalyzer 9.12.3，k1 为 1.2，b 为 0.75，默认覆盖率下限 0.5，按分数降序、同分按片段 ID 排序。问答 Top K 为 3，独立搜索允许 1 至 10。 |
| 课程术语 | [12 组缩写与全称、数值引用及四份课件复测](terminology-check-20261213.md)。CPU-Z 与 CPU 分开检索，GPU 的中英文全称可匹配 GPU。 |
| 方法类问题 | 对“如何、怎么、怎样”提问，先排除明确说明未涉及该主题的范围声明，再检查剩余段落中的必要标识和词覆盖率。询问资料是否涵盖该主题、单纯查关键词、真实否定操作仍可检索。 |
| 模型 | 兼容 OpenAI Chat Completions。temperature 为 0，max_tokens 为 1800，默认总超时 10 秒，可配置 1 至 60 秒。本地验证使用 DeepSeek 的 `deepseek-flash` 和 45 秒超时。 |
| 输出 | 最多 8 条说明，每条正文至多 1200 个 UTF-16 代码单元。每条引用一个本次候选，逐字引文至少 4 个 Unicode 码点。相同片段共用编号，重复引文取首次出现。 |
| 数值 | 逐条对照引文中的完整阿拉伯数字和常见单位，允许全半角数字、等值小数及“毫秒”和 ms 等同义写法。区分 %、‰、百分点、秒与毫秒、容量与速率。不会推算或跨引文拼接数值。 |

例如，原文分别给出“甲命中率为 72%”和“乙命中率为 97%”。若回答只引用甲的句子却写成 97%，整次退回 `retrieval_only/invalid_citation`。模型超时则返回 `retrieval_only/timeout`。这两种情况都清空 `claims` 和 `citations`，只保留仍可访问的 `evidence`。模型主动返回空声明时用 `no_evidence/insufficient_evidence` 区分。

当不同分句分别点名 CPU 和 GPU 时，数字检查会核对各自的数值。多个对象出现在同一分句时，对象互换、升降方向颠倒仍可能通过。中文数字、复杂公式和未列出的单位也需要人工核对。提示词要求保留条件和单位，并使用完整原句，前端仍须提供查看来源的入口。

## 2026-12-13 验证

以 `test` 的 `1e81805` 归档版作对照，在相同 Java 17 环境分别运行 `RagEvaluationTest`。逐项比对两份结果中的题目、原文文件摘要、标注片段和参数。两门课各 5 片，题集 SHA-256 为 `db2a6a4c442d2098683d68290e97483720d581ac361c2aabe04665ee5863e616`。旧版首位命中与倒数排名从原始 `top3` 和 `goldChunkIds` 重算。

| 自编固定样例 | 版本 | Hit@1 | Hit@3 | MRR@3 | 无依据返回空 |
| --- | --- | ---: | ---: | ---: | ---: |
| development | 对照 | 15/15 | 15/15 | 1.0000 | 2/5 |
| development | 本次 | 15/15 | 15/15 | 1.0000 | 5/5 |
| acceptance | 对照 | 14/15 | 15/15 | 0.9667 | 5/5 |
| acceptance | 本次 | 14/15 | 15/15 | 0.9667 | 5/5 |

首个正确片段排名的倒数只在有依据题上求平均，前三条未命中计 0。C2-S15 仍排在第二位。两版发生变化的仅有下列三道开发题。此次收益集中在减少误召回，未观察到有依据题的名次提升。固定样例不能估计真实课程正确率，F 保管的独立题集未参与调参。

| 题号 | 原误召回片段 | 提问重点 | 本次 |
| --- | --- | --- | --- |
| U02 | C1-P13-17-3 | 最优页面置换如何选页 | 空 |
| U03 | C2-P19-23-4 | MC/DC 覆盖率如何计算 | 空 |
| U05 | C1-P19-23-4 | 两阶段提交如何处理协调者故障 | 空 |

以 U03 为例，资料虽出现 MC/DC，但明确没有提供计算方法。过去仅靠名称和词项覆盖率就能进入候选。本次在候选进入前三名之前检查资料范围，并用另一组回归测试确认，同段后续真正给出步骤时仍能命中。

### 接口与实测

| 环境 | 操作与结果 |
| --- | --- |
| 本机 H2 与真实课程 PPTX | 教师上传并发布后得到 61 个片段。“软件工程方法学中的方法、工具和过程分别指什么？”检索到第 55、16、13 张，首条来源读取与检索原文一致。未选课账号读取来源返回业务码 404，学生尝试下架返回 403，教师下架后旧来源返回 404。课件只在本机检索。 |
| 本机 H2 与真实 DeepSeek | 自编样例写明“青松系统的请求成功率为97.5%，平均响应时间为125毫秒。”询问两项指标后返回 `generated`，包含对应的 97.5% 和 125，2 条说明共用 1 个来源，逐条用 UTF-16 区间回读原文一致。重复 requestId 复用记录，学生反馈可由教师查看，移除资料后历史详情返回 `sources_changed`。无关问题返回 `no_evidence`，无引用。 |
| 可控 HTTP 模型服务 | 分别复现外来片段、真实引文配错误数值、提供方超时、空声明、输出截断、流式中途撤权。断言无效草稿不会出现在最终回答里，超时保留授权原文。 |
| 补充术语测试前的回归 | 默认 Maven 测试 293 项通过，条件跳过的 9 项上传并发测试另在本机临时 PostgreSQL 17 上全部通过。Python 工具 38 项、Node 流解析 5 项、本地 H2 资料生命周期 231 项检查通过。 |

### 复跑

在仓库根目录执行。PostgreSQL 脚本需要 PATH 中的 Maven 及 PostgreSQL 工具，使用新的临时目录和独立端口。H2 生命周期脚本使用空白的本地测试库和新的输出路径。

```powershell
.\backend\mvnw.cmd -f backend/pom.xml test
python -B -m unittest discover -s scripts/tests
node --test backend/src/test/js/rag-stream.test.cjs
python scripts/verify-postgres-runtime.py (Join-Path $env:TEMP ([guid]::NewGuid().ToString())) --upload-concurrency

pwsh -File scripts/start-rag-demo.ps1 -Port 18143 -Background
try {
    python scripts/verify-rag-week2.py --base-url http://127.0.0.1:18143 --output "backend/target/lifecycle-$([guid]::NewGuid()).json"
} finally {
    pwsh -File scripts/stop-rag-demo.ps1 -Port 18143
}
```

固定题集结果见本机 `backend/target/rag-evaluation-results.json`。对外部课程使用[HTTP 评估工具](../evaluation/http-evaluation.md)，逐题记录首个命中位置、前三条结果和请求异常。模型实测需在后端单独配置凭据，以上自动检查可不配置模型。

### 集成交接

- A、C 复用原有状态和字段。学生端需要在统一版本核对正常回答、无依据、模型超时和无效引用，流式 `delta` 只显示为草稿。点击来源时重新取 `/sources/{chunkId}` 并校验引文区间。
- B、D 保留已有资料。升级解析器不会自动重建。旧版资料被主动重处理或 PUT 同名同内容文件后版本递增、旧引用失效，核对后需重新发布。已成功升级的同内容重试不会再次撤下。
- F 按独立题集复测。以上为后端及本机接口结果，微信小程序与管理端同一版本的实机联调仍需跨端确认。
