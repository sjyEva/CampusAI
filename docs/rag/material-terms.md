# 上传时提取课程术语

教师上传课件后，后端先保存解析结果，再异步调用已配置的模型。学生检索时，BM25 可以把问题中的缩写和课件中的中英文全称对应起来。原文、位置、引用和反馈记录都保留原样。

## 启用

1. 本机 H2 启动时会创建术语表。已有 PostgreSQL 库由维护者先做可恢复备份，再以架构所有者执行 [postgresql-material-terms.sql](../../backend/deploy/postgresql-material-terms.sql)。脚本只新增术语表并核对权限。使用学习记忆的旧库另需 [postgresql-study-memory.sql](../../backend/deploy/postgresql-study-memory.sql)。不要在共享库重跑全量初始化。
2. 后端配置好 DeepSeek 的 CAMPUSAI_MODEL_BASE_URL、CAMPUSAI_MODEL_NAME、CAMPUSAI_MODEL_API_KEY 后，设置 CAMPUSAI_RAG_AUTO_TERMS=true。默认关闭，旧部署可继续运行。开启后，即使尚未发布，解析成功的资料也会向所配置的模型发送文本样本。仅处理允许发送的材料。浏览器无需接触密钥。
3. 查询改写与重排使用独立开关 CAMPUSAI_RAG_SMART_RETRIEVAL。仅开启自动术语也能使用已入库的映射。模型临时不可用时，已保存的术语仍能匹配。
4. 现有 READY 资料可调用原来的重新解析接口补建。内容和解析器不变时沿用版本和发布状态。已入库的版本跳过重复调用。模型离线、任务队列已满、进程中断或没有合格结果时，原文检索照常可用，可重新解析重试。

## 处理与边界

- 每次任务最多一次模型请求。对长文从头到尾均匀取五段，合计最多 12,000 个字符。只传解析后的文字，不传原文件、账号或问答记录。每份最多接受 12 组。调用超时取全局配置和 15 秒中的较小值。
- 每组包含英文缩写、中文全称和英文全称。至少一种全称必须出现在采样原文里。后端检查英文首字母、字段范围、重复和冲突。只出现一种语言时，另一种语言的译名仍可能有误。模型补全值只参与搜索，不能作为引用。
- 内置 UML、CPU 等已核对的术语优先。动态映射只作用于对应课程已发布且版本一致的资料，按问题中的写法临时替换检索副本。不同文件给同一缩写提供不同含义时跳过有歧义的映射。上传后尚在提取的资料仍可正常检索。
- rag_material_terms 以本版第一条 rag_chunk 的 ID 为主键。换版或删除时级联移除，旧任务延迟完成也无法把结果写到新版。下架立即退出学生检索。单进程队列最多等待 24 项，不持有数据库连接等待模型。
- 负责人可用 GET /campusai/courses/{courseId}/rag/materials/{id}/terms?version=1 核对版本、状态、术语。学生无权查询管理接口。详见 [接口约定](api.md)。

## 复验

用自编 TXT 写入“卷积神经网络通过卷积层学习图像中的局部特征。”，不写英文或缩写。教师确认词表出现 CNN 和 Convolutional Neural Network，发布后分别用三种写法检索，核对原文和位置。下架后再次检索，原片段应消失。

自动化测试覆盖模型输出筛选、多个资料术语冲突、原文定位、草稿、跨课程、下架、删除、重新解析和旧版任务迟到。可用 Maven 运行 TermExtractorTest、TermMatchesTest、MaterialTermsIntegrationTest 和 SmartRetrievalTest。scripts/verify-study-upgrade.py 和 scripts/verify-postgres-runtime.py 使用全新的本机临时 PostgreSQL 实例。
