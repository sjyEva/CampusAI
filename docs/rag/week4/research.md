# 第四周 RAG 调研与取舍

2026 年 12 月 13 日核对。学生看到“实测提升 5%”时，点开对应引文能否找到相同数值、单位和上下文？下表区分外部项目的做法与 CampusAI 的设计建议。接口约定见[问答与来源](../api.md)，验收范围见[六周计划](../../six-week-development-plan.md)。

## 课程范围、切分与检索

| 参考实现 | 实现机制 | CampusAI 的取舍 |
| --- | --- | --- |
| [UIUC Chat](https://github.com/UIUC-Chatbot/ai-ta-backend/blob/46a76ca12a02d4941d7a6ed7ad3b7370792e687a/ai_ta_backend/database/vector.py#L384-L434) | 常规查询限定课程和文档组，排除禁用组和会话专属片段。 | 先按授权课程和发布状态筛选，返回前再核对版本，避免旧资料进入回答。 |
| [Azure Search 示例](https://github.com/Azure-Samples/azure-search-openai-demo/blob/6ea003962ea1bd3569eaf0c7d78bc5a111da9219/app/backend/prepdocslib/textsplitter.py#L207-L271) · [跨页处理](https://github.com/Azure-Samples/azure-search-openai-demo/blob/6ea003962ea1bd3569eaf0c7d78bc5a111da9219/app/backend/prepdocslib/textsplitter.py#L292-L309) | 优先按句末和词边界分段，超长文本再重叠切分。 | 优先保留完整句子。切分时保护 `3.14`、`v1.2` 等内部的点，避免数字和技术标识被截断。 |
| [Dify](https://github.com/langgenius/dify/blob/1d0521d7f83938c9dd56d432c3610b37e6970603/api/core/rag/splitter/text_splitter.py#L235-L295) | 由段落、换行、空格到字符递归拆分。 | 先尊重页、幻灯片和工作表边界，再在内部寻找切点，避免一个来源指向多个位置。 |
| [Haystack](https://github.com/deepset-ai/haystack/blob/ec258fcb9d152cf5cc2fd0e3ce19c053dfd8ec72/haystack/components/preprocessors/document_splitter.py#L454-L515) | 保存页码、切片起点和相邻片段的重叠范围。 | 保留文件位置与片段内偏移两套信息，前者找原件，后者高亮逐字引文。 |
| [Lucene KeywordAnalyzer](https://github.com/apache/lucene/blob/67f90ae31de646aea44329a8f58d11a6c70ed1e7/lucene/analysis/common/src/java/org/apache/lucene/analysis/core/KeywordAnalyzer.java#L20-L33) | 将整个输入视作一个词项。 | 英文标识要区分 `CPU` 和 `CPU2`。中文正文继续用分词和 BM25，只有审核过的别名可互换。 |
| [Dify 混合排序](https://github.com/langgenius/dify/blob/1d0521d7f83938c9dd56d432c3610b37e6970603/api/core/rag/rerank/weight_rerank.py#L77-L95) | 关键词与向量得分加权，按阈值筛选后排序。 | 先用同一题集检查 BM25 漏检和排序位置。引入向量服务前应单独衡量召回增益、时延和部署成本。 |

## 引用与来源

| 参考实现 | 实现机制 | CampusAI 的取舍 |
| --- | --- | --- |
| [LlamaIndex](https://github.com/run-llama/llama_index/blob/abf5e30743f8c2c46fce69c9a935091e10423fb9/llama-index-core/llama_index/core/query_engine/citation_query_engine.py#L322-L349) | 把检索结果进一步切成引用片段，清除父片段的旧标识与偏移。 | 复用已有 `chunkId`，在片段中定位逐字引文，避免二次拆分后原位置失效。 |
| [Open WebUI](https://github.com/open-webui/open-webui/blob/f8e9e6cef585b4bb83029d717ac4bef47ddb2a28/backend/open_webui/utils/middleware.py#L626-L646) · [位置映射](https://github.com/open-webui/open-webui/blob/f8e9e6cef585b4bb83029d717ac4bef47ddb2a28/backend/open_webui/utils/middleware.py#L721-L761) | 相同来源共享编号，段落记录来源标识与起止位置。 | 同一回答里可重复引用同一片段，每条说明保留自己的 `quote` 和位置。 |
| [STORM](https://github.com/stanford-oval/storm/blob/fb951af7744dab086e34962e9bc6fe878e145f83/knowledge_storm/storm_wiki/modules/storm_dataclass.py#L374-L401) | 按正文首次引用的顺序建立编号映射。 | 编号由服务端按首次引用顺序生成，客户端用 `citations[n-1]` 展开第 n 条来源。 |
| [AnythingLLM](https://github.com/Mintplex-Labs/anything-llm/blob/53ac2230e3c7d90cc66c7cb31a61bab70862bda9/server/utils/chats/index.js#L181-L193) | 用标题、发布时间和可用的 URL 等元数据识别重复来源。 | 课程讲义可能同名。核对课程、资料版本和片段标识，避免按标题合并不同原文。 |
| [Claude Citations](https://platform.claude.com/docs/en/build-with-claude/citations) | 文本引用返回文档序号、引文和左闭右开的字符区间。 | 沿用片段内 UTF-16 坐标，重复引文取首次出现。客户端重新授权后核对 `text.slice(quoteStart, quoteEnd) === quote`。 |

## 逐条核对数值与单位

| 参考实现 | 实现机制 | CampusAI 的取舍 |
| --- | --- | --- |
| [Ragas](https://github.com/explodinggradients/ragas/blob/8c63f10d500c44efbf24fdb9e2920de2104c321c/src/ragas/metrics/_faithfulness.py#L156-L194) | 把回答拆成多条陈述，按上下文逐条判定，统计有支持的比例。 | 每条 `claim` 只对照自己的 `quote`，不能从别的引文借数值。数字一致仍需核对句意。 |
| [DROP](https://github.com/allenai/allennlp-models/blob/b1f372248c17ad12684d344955fbcd98e957e77e/allennlp_models/rc/tools/drop.py#L92-L134) | 标准答案含数字时，预测与标准数字集合至少有交集才计算对应的词项 F1。 | 课程问答要求更严。说明写“从 20 降到 15”时，引文中只出现 20 不足以支持整条说明。 |
| [FinQA](https://github.com/czyssrs/FinQA/blob/0f16e2867befa6840783e58be38c9efb9229d742/code/evaluate/evaluate.py#L27-L47) | 解析数字时去除千分位逗号，将百分数除以 100。 | 区分数值格式和数量含义，不能去掉百分号后把 `5%` 当作 `5`。不自动推导引文以外的结果。 |
| [TAT-QA](https://github.com/NExTplusplus/TAT-QA/blob/870accc41953dcde885aabeb963d94aabdc0fbc3/tatqa_metric.py#L145-L179) | 区分答案自带的百分号和外部比例字段，避免重复缩放。 | 数值与单位成对核对。例如“延迟 5 ms，使用 10 MB”不能支持“延迟 5 MB”。 |

即便原文和回答都出现了 `5%`，“下降 5%”与“上升 5%”仍然相反。数值检查只能筛掉一部分错误，展示时应保留可展开的原句。

## 无依据、无效引用与流式输出

| 参考实现 | 实现机制 | CampusAI 的取舍 |
| --- | --- | --- |
| [Spring AI](https://github.com/spring-projects/spring-ai/blob/main/spring-ai-rag/src/main/java/org/springframework/ai/rag/generation/augmentation/ContextualQueryAugmenter.java#L72-L77) · [空上下文](https://github.com/spring-projects/spring-ai/blob/main/spring-ai-rag/src/main/java/org/springframework/ai/rag/generation/augmentation/ContextualQueryAugmenter.java#L112-L133) | 无文档时默认返回专用拒答提示词，供后续生成使用。 | 没有可用候选就直接返回 `no_evidence`，省去一次模型请求。 |
| [RAGFlow](https://github.com/infiniflow/ragflow/blob/v0.20.5/api/db/services/dialog_service.py#L468-L518) · [流式输出](https://github.com/infiniflow/ragflow/blob/v0.20.5/api/db/services/dialog_service.py#L575-L586) · [自动引文](https://github.com/infiniflow/ragflow/blob/v0.20.5/rag/nlp/search.py#L163-L232) | 可配置空结果回复，流式结束时补充引用，并支持按相似度匹配来源。 | 流式草稿只供临时显示。最终引用必须来自本次授权候选，禁止凭相似度补出缺失来源。 |
| [Haystack](https://github.com/deepset-ai/haystack/blob/ec258fcb9d152cf5cc2fd0e3ce19c053dfd8ec72/haystack/components/builders/answer_builder.py#L218-L244) | 解析引用编号时跳过零号或超出文档范围的编号。 | 只要一条声明引用不合法，整次回退到 `retrieval_only`，清空声明和引用，保留仍可访问的原文。 |
| [Vercel AI SDK](https://github.com/vercel/ai/blob/2c6308e770ace7cbce9d83e953e123571b5119ba/packages/ai/src/generate-text/stream-text.ts#L2574-L2621) · [输出与重试](https://github.com/vercel/ai/blob/2c6308e770ace7cbce9d83e953e123571b5119ba/packages/ai/src/generate-text/stream-text.ts#L3153-L3162) | 区分首块等待和块间超时，已输出内容会影响重试决策。 | 先沿用总超时。失败时用最终状态替换草稿，避免把重试内容拼入原回答。若来源已变更，返回 `sources_changed` 并清除旧原文。 |

## 排序指标

[BEIR](https://github.com/beir-cellar/beir/blob/ef83d29307061c65d04b035b4f4e7c18bd8374af/beir/retrieval/evaluation.py#L125-L147) 的 [MRR 实现](https://github.com/beir-cellar/beir/blob/ef83d29307061c65d04b035b4f4e7c18bd8374af/beir/retrieval/custom_metrics.py#L6-L34) 只取前 k 条中的首个正确结果。[LlamaIndex 检索指标](https://github.com/run-llama/llama_index/blob/abf5e30743f8c2c46fce69c9a935091e10423fb9/llama-index-core/llama_index/core/evaluation/retrieval/metrics.py#L72-L158) 分别计算是否命中和首个命中的倒数排名。

对有标注支持片段的问题，按问题计算后取平均。保留计划中的 Hit@3，增加 Hit@1 和 MRR@3 观察正确结果能否排在更靠前的位置。下表是计算示例。

| 首个命中位置 | Hit@1 | Hit@3 | MRR@3 单题得分 |
| --- | ---: | ---: | ---: |
| 第 1 条 | 1 | 1 | 1 |
| 第 2 条 | 0 | 1 | 1/2 |
| 第 3 条 | 0 | 1 | 1/3 |
| 前 3 条未命中，包括空结果 | 0 | 0 | 0 |

调参集与验收集分开计算。无依据题另记误返回候选的题数和题目总数，避免把正确拒答计为漏检。
