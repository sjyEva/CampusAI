# 在真实后端上复跑检索评估

`scripts/evaluate-rag-http.py` 使用实际登录、资料列表、分页预览、检索和来源接口。它不上传或修改课程资料，不调用模型；登录会建立正常会话。F 可在自己的环境运行私有验收题，E 可用开发题复现检索问题。脚本不会将自编题或已经看过结果的题自动认定为独立盲测。

## 准备资料与题集

1. 在独立测试课程发布获授权资料。准备已加入所测课程的学生账号；若一次测多门课程，该账号必须具有各课读取权限，也可分课程运行。
2. 复制 [JSON 结构示例](http-dataset.example.json) 到仓库外或被忽略的 `backend/target/`，替换所有示例内容。示例不是评估数据或测得结果。
3. `courses[].materials` 填入该课程**全部 READY 且已发布资料**的 UUID 和版本，包括干扰材料。脚本不根据题集自动调整服务端语料；多一份、少一份或版本变化都会使本轮无效。
4. 每题包含唯一 `id`、`split`（`development` 或 `acceptance`）、课程 ID、问题和严格布尔值 `supported`。有依据题还要填写 `expectedSource`：资料 ID、版本、精确引文及实际位置。无依据题由人工检查整个冻结语料，不能因为某次检索为空就标为无依据。

位置只选择一种完整结构：

| 格式 | `location` 示例 | 核对方式 |
| --- | --- | --- |
| PDF | `{"pageNumber":2}` | 同一页，片段包含精确引文 |
| DOCX/TXT | `{"paragraphStart":3,"paragraphEnd":3}` | 片段区间包含标注区间，且包含引文；TXT 是物理行号 |
| PPT/PPTX | `{"slideNumber":5}` | 同一张幻灯片，片段包含引文 |
| XLS/XLSX | `{"sheetName":"成绩","cellRange":"B3:D8"}` | 使用实际预览返回的工作表和片段范围，且包含引文 |

脚本在提问前读完有依据题涉及的资料预览，核对引文和位置确实存在。黄金标注不成立会停止运行，不会被统计成检索未命中。每个支持片段的引文至少四个字符；原文以解析接口返回的文本为准。

`provenance` 说明资料来源、标注人、题集用途和是否看过既往结果。正式计划的 40 题可按 20 道开发题、20 道验收题组织，各含 15 道有依据题和 5 道无依据题。脚本也允许小规模诊断集，始终按实际数量报告分母，不会补齐或假装达到计划规模。F 独立保管的题集、授权课件及包含原文的结果文件不要加入公共仓库。

需要独立验收时，F 应把验收题保存在单独文件中，不将题目或首次结果提前交给 E 调参。`--split` 只选择本次运行的题目，不是保密或访问控制机制；读取同一 JSON 就能看到其中其他分组。

## 执行

需要 Python 3 和 `requests`。密码从已设置的环境变量读取，不写进命令、题集或结果。默认变量名为 `CAMPUSAI_EVALUATION_PASSWORD`；可用 `--password-env` 指定本机已有变量。

在仓库根目录执行，替换路径、地址和实际部署提交：

```powershell
python scripts/evaluate-rag-http.py `
  --base-url http://127.0.0.1:8080 `
  --username student2 `
  --dataset backend/target/private-development.json `
  --split development `
  --revision ACTUAL_DEPLOYED_GIT_COMMIT `
  --operator 杨宇轩 `
  --output backend/target/evaluation-first-run.json
```

验收时由 F 换成自己的题集和 `--split acceptance`。`--split all` 或省略该参数会运行全部题目。`--revision` 是操作者填写的部署版本，后端没有版本证明接口；结果明确标为 `operator_supplied_not_server_verified`，不能仅凭填写的值认定服务器已升级。

输出文件使用排他创建：即使上一轮失败，也不能用同一路径覆盖。复测选择新文件名并保留首次结果。题集字节 SHA-256、执行时间、操作者、服务地址、声明的部署版本、语料版本、逐题预期与实际、完整前三来源及位置、耗时都会写入 JSON。结果不保存密码和登录令牌。

## 如何看结果

- `validRun=true`：题集标注、接口响应和前后语料检查完成，可以解读本轮指标；不表示所有问题答对。
- 每道有依据题都在前三条命中且每道无依据题均返回空结果时，`allExpectationsMet` 为 true。新增排名指标不改变原验收条件。
- `questions[].firstRelevantRank` 记录前三条中首个同时匹配资料、版本、引文和位置的片段排名，从 1 开始。多个片段符合时只取最靠前的一个。未命中和无依据题均为 `null`，用 `supported` 区分。逐题的 `hitAt1` 和 `hitAt3` 记录是否在第一条和前三条命中，无依据题两项均为 `null`。
- 每个分组按全部有依据题计算 `hitAt1`、`hitAt3` 和 `mrrAt3`。前两项分别用 `hitAt1Count` 和 `hitAt3Count` 除以 `supportedQuestions`。MRR@3 是首个正确片段的排名倒数之和除以同一分母，未命中计 0。HTTP 分组仅含无依据题时，三项均为 `null`。
- `unsupportedEmptyCount` / `unsupportedFalsePositiveCount`：分别记录无依据题正确空结果和误召回数量；HTTP 错误、业务错误或 `sources_changed` 不算正确空结果。
- `questions`：保留每题结果和完整 `top3`，便于定位误召回、错页码或未命中。返回的每条来源还会通过 `/sources/{chunkId}` 重新读取并逐项核对。

例如四道有依据题分别在第 1、2、3 条命中和未命中，Hit@1 为 1/4，Hit@3 为 3/4，MRR@3 为 `(1 + 1/2 + 1/3 + 0) / 4 ≈ 0.4583`。将正确片段从第 3 条提升到第 1 条时，Hit@3 保持不变，Hit@1 和 MRR@3 都会提高。

本地固定样例测试 `RagEvaluationTest` 的 `backend/target/rag-evaluation-results.json` 和同名 Markdown 使用相同的排名口径。历史报告未记录新字段时，缺失值不能当作 0。计算方法参考 [BEIR](https://github.com/beir-cellar/beir/blob/main/beir/retrieval/evaluation.py#L125-L147) 和 [LlamaIndex 的 Hit、MRR](https://github.com/run-llama/llama_index/blob/main/llama-index-core/llama_index/core/evaluation/retrieval/metrics.py#L72-L158)。

发生请求或来源错误，脚本仍尽可能记录后续题目和前后检查。出错题只记录错误和耗时等诊断信息，保留在原分母中，不计入命中或正确空结果。此时 `validRun=false`，不得用部分成功题冒充完整验收。退出码 0 表示运行有效，即使指标含失败题；退出码 2 表示评估条件或过程无效。输出路径已存在时在发出任何网络请求前失败。

前后检查能发现已发布资料集合、版本及相关元数据变化；它不是数据库事务快照，不能证明检查间隙绝无短暂下架又发布。因此运行期间应由团队冻结测试课程。该工具评估真实检索与来源读取，不衡量生成答案正确率、模型服务可用性或正式小程序操作体验。记录的耗时含网络和来源复查，不是纯 BM25 计算性能。

## 工具回归

```powershell
python -m unittest discover -s scripts/tests -p test_evaluate_rag_http.py -v
```

单元测试使用受控 HTTP 响应，验证题集校验、分母、分页、错误分类、语料变化和首测保护；它们不能替代在实际后端运行上述命令。真实 HTTP 结果由具体运行记录另行提供。
