# 解析、检索与评估工具验证记录

日期：2026-12-05。主分支基线为 `77b753b8b1233ac5707276701feda6eedc73aa1d`，本次后端代码提交为 `02d0f4ef8a02764ed92eb947b0126262dc152f1e`。完整结果摘要与脚本/构建哈希见 [verification-20261205.json](verification-20261205.json)。

## 构建与自动测试

在 Windows、JDK 17 环境执行：

```powershell
cd backend
.\mvnw.cmd -B package
cd ..
node --test backend/src/test/js/rag-stream.test.cjs
python -B -m unittest discover -s scripts/tests -p "test_*.py" -v
```

| 检查 | 实测结果 |
| --- | --- |
| 后端完整测试及打包 | 170 项通过，0 失败、0 错误、0 跳过 |
| 前端 SSE 字节流解析 | 5 项通过 |
| HTTP 验收与评估脚本单测 | 31 项通过，其中生命周期脚本 15 项、评估工具 16 项 |

后端新增分词器隔离 3 项，检查空输入、异常后内容替换、6 线程混合查询与独立分词的一致性。新增真实 servlet SSE 1 项，受控模型返回空声明时，最终状态为 `no_evidence/insufficient_evidence`，不输出生成正文或引用，仍保留检索原文。此项验证模型协议和后端处理，不是对真实供应商回答质量的测量。

## 固定 40 题的改前改后对照

先在未修改的主分支代码运行 `Bm25EngineTest,RetrievalRegressionTest,RagEvaluationTest`，18 项通过，保存首次结果；分词器复用后相关 21 项通过。逐题比较问题与来源标注、候选 ID 顺序、精确得分、词项覆盖率、Hit@3、空结果、参数及题集/语料哈希，全部一致。证据见 [bm25-equivalence.json](bm25-equivalence.json)。

| 已知开发者样例 | 改前 | 改后 |
| --- | --- | --- |
| 有依据问题 Hit@3 | 30/30 | 30/30 |
| 无依据问题正确空结果 | 7/10 | 7/10 |
| 无依据误召回 | U02、U03、U05 | U02、U03、U05 |

本次减少每次搜索重复创建分词器的开销，未改变排序规则、覆盖门槛或冻结样例；未运行性能基准，不声明具体加速比例。以上已见题集不构成独立盲测。

## 实际 HTTP 生命周期检查

启动本次打包 JAR，监听 `127.0.0.1:18185`，使用新的 H2 文件库和 `week2-qa` 配置；两名教师分别负责课程 1 和课程 2，两名学生分别选课。测试账号使用该隔离实例的配置，未使用共享服务凭证。模型配置关闭，能力接口确认 `generationConfigured=false`。

```powershell
python scripts/verify-rag-week2.py `
  --base-url http://127.0.0.1:18185 --course 1 --chapter 102 `
  --revision 02d0f4ef8a02764ed92eb947b0126262dc152f1e `
  --operator 杨宇轩 --environment local-h2-file-week2-qa `
  --output backend/target/week3-runtime/lifecycle-first.json --keep
```

**244 项检查通过。** 实际上传 PDF、DOCX、TXT，核对解析、发布、章节清除/重绑、搜索、来源课程与版本、原文位置、下架、替换后新正文、旧文件/旧引用拒绝及删除。额外自编长 TXT 按 `nextOffset` 续读多页，内容顺序完整；损坏 PDF 解析失败时不能发布，更换有效文件后可恢复。冻结的第二周样例未改动。

首轮保留三份自编样例。再次使用新报告路径执行时，脚本在首次上传前返回预期的 `environment_precondition`，本轮创建集合为空；随后实际查询资料列表，确认原三份资料的 ID 和版本未变。已有输出文件的保护、错误响应 ID 不扩大清理集合、错误来源版本不能假通过等反例由脚本单测覆盖。

## 真实软件工程课件的开发侧诊断

用户本机 `SE01软件工程 .pptx` 实际上传到隔离课程 2、章节 201，解析为 **61 个片段**。先根据原 PPT 文本标注并固定 16 个问题，再执行检索；有依据题同时标注精确引文和幻灯片号。题目没有根据首次检索结果删改，首轮结果保留。

使用 `student2` 调用真实 HTTP 评估工具：

```powershell
python scripts/evaluate-rag-http.py `
  --base-url http://127.0.0.1:18185 --username student2 `
  --dataset backend/target/week3-private/real-course-dataset-v1.json `
  --split development --revision 02d0f4ef8a02764ed92eb947b0126262dc152f1e `
  --operator 杨宇轩 --output backend/target/week3-private/real-course-first.json
```

| 指标 | 首轮实测 |
| --- | --- |
| 有依据问题 Hit@3（标注引文和幻灯片位置均匹配） | 12/12 |
| 无依据问题正确空结果 | 4/4 |
| 请求或来源核对错误 | 0 |
| 前后已发布资料集合和版本 | 一致 |
| 真实模型请求 | 0 |

这是单份真实课件的开发侧诊断，不能推出真实课程总体准确率，也不是 F 独立保管的最终验收题。课件、标注、完整来源及逐题结果保留在本机被忽略的 `backend/target/week3-private/`；公共仓库只记录方法、数量、结果和哈希。

## 后续团队验收

本次已完成 E 模块在最新合并代码上的本机复验，以及私有题集评估工具。共享 MySQL、正式小程序和管理后台的联合操作仍需 C/D/F 在同一部署版本记录；F 还需单独准备和保管最终验收题。真实模型的语义质量评估沿用单独流程，不与本次检索指标合并。
