# 已有 PostgreSQL 库接入学生智能复习

本版本保留教师 AI 备课接口。教师的共性问题直接汇总课程问答，不读取学生的学习记忆。学生端 H5、业务后端与学习记忆表需要共同发布。

## 发布前

1. 确认部署服务连接的项目和私有 schema 为预期目标，`SPRING_PROFILES_ACTIVE` 包含 `postgresql`。只核对项目标识和角色，不展示连接密码。不要把 `campusai` 加进 Supabase Data API 的公开 schema。
2. 确认数据库最近一个可恢复备份或快照的时间、可恢复范围。建议先在隔离副本验证恢复。短暂停止业务写入，记录账号、课程、选课、资料、片段、问答和练习的基准数及资料校验值。保留前一版本 H5、后端包和运行配置。
3. 保持 `SPRING_SQL_INIT_MODE=never`。已有库不执行整库建表和样例数据脚本。尤其是 `week2-qa` 的初始化脚本会改动 SE101 的课程归属。不要把个人电脑的 H2 数据或本地测试账号导入线上。

## 执行顺序

1. 以有建表和外键引用权限的角色，在目标库执行 [学习记忆增量 SQL](../backend/deploy/postgresql-study-memory.sql)。使用 psql 时增加 `-X -v ON_ERROR_STOP=1`，TLS 验证沿用项目配置。脚本在一个事务内只创建或核对 `campusai.campus_study_memory`，检查主键、外键与列定义，给应用角色授权。遇到锁超时、同名结构冲突或客户端角色意外获权时停止，排查后再执行。脚本不导入样例，不改写旧表记录。
2. 核对原有表和关键资料校验值。记忆以课程和学生 ID 为联合主键，引用的课程、账号被删除时会级联删除相应记忆。启动后端前可以运行下方只读检查，第一行的四个结果均应为真。

```sql
SELECT to_regclass('campusai.campus_study_memory') IS NOT NULL AS present,
       has_table_privilege('campusai_backend','campusai.campus_study_memory','SELECT') AS can_read,
       has_table_privilege('campusai_backend','campusai.campus_study_memory','INSERT') AS can_create,
       has_table_privilege('campusai_backend','campusai.campus_study_memory','UPDATE') AS can_edit;
```

3. 从同一候选提交构建后端和学生端。后端执行 `mvn -f backend/pom.xml package`。学生端在 `student-miniapp` 目录执行 `npm ci`、`npm test` 和 `npm run build:h5`。发布 `dist/build/h5/` 内的文件，保留已有管理端路径。学生端默认请求同源 `/api`，反向代理应去掉此前缀再转给业务后端。
4. 启用 `CAMPUSAI_RAG_STUDY_TOOLS=true`，滚动发布或先启动备用后端。保持已有模型配置不变。检查后端 `/readyz` 和学生登录，已选课学生请求 `GET /api/campusai/courses/{courseId}/rag/capabilities` 应返回业务码 200 且 `data.studyTools=true`。随后切换 H5 并刷新首页缓存。只更新表或只发布前端无法启用整套功能。
5. 用测试学生进入「课程 → 智能复习」，用已发布资料整理笔记、查看出处、生成自测，保存一条测试记忆后重新登录检查。另一学生应看不到这条记忆。教师进入「内容 → AI 备课」手动选题试讲。共性问题统计按北京时间今天及前六天、至多最近 500 条有效提问，同一可识别知识点至少有 3 名不同且仍在课的有效学生参与才展示。

## 故障处理

- 开关打开但缺表或缺权限时，后端启动检查会报错。关掉学习工具开关并恢复上一版 H5 和后端即可先恢复原服务。保留新表和已产生的学习记录，勿删表或以整库回灌覆盖新数据。
- 若已有库没有该表且开关关闭，教师备课仍可工作。旧版服务器或开关关闭时，学生端会提示确认版本和开关。网络错误则显示重新连接提示。
- 复验时使用本机 PostgreSQL、JDK 和 Python。在仓库根目录构建后，执行 `python scripts/verify-study-upgrade.py <仓库外的新目录> --jar backend/target/campusai-backend-0.1.0-SNAPSHOT.jar`。脚本仅在本机回环地址创建一次性 PostgreSQL 集群，使用合成样例，不读取共享库配置。
