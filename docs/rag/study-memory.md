# 课程学习记忆与教学周报

学生在「课程详情 → 智能复习 → 记忆设置」或「课程问答 → 记忆」开启本课记忆。教师在后台「反馈 → 教学周报」选择负责的课程，点击「生成周报」。两端共用原有的 CAMPUSAI_RAG_STUDY_TOOLS 开关，默认关闭。

## 学生试用

1. 在软件工程课中开启记忆，提问“我分不清边界值和等价类，喜欢代码例子，每天复习60分钟，下周三考试。”检查学习难点、讲解偏好、时长和日期四个候选。学生逐条确认后才写入。提问和记忆分开保存，开启前的记录不会被后台自动扫描。
2. 用同一账号重新登录这门课，进入「智能复习 → 计划」。检查时长、考试倒计时和优先复习的理由。在计划里另填时长只作用于本次安排。考试按北京时间计算，相对日期用提问当天换算，过期日期不再使用。
3. 在自测提交后，自选一道题记入复习。换章节入口重做同一题时，用同一资料片段和完整题干识别，按最新结果更新。自测为学生自报，只参与个人建议，不写入正式练习、教师成绩及正式错题。
4. “本次不记”关闭当前提问的个性化与自动提取，原问答照常保留。暂停后本课不再使用或提取记忆，仍能查看和删除。清空删除本课的全部记忆条目，保留开关和版本号以拒绝过期写入。清空不删除独立的课程问答与练习记录。本人仍可在历史页主动选择提问，重新提取并确认。

仅学生本人可管理其已加入课程的学习记忆。确认的记忆、教学周报与普通问答有不同的可见范围。原有课程问答管理页仍可查看学生原始提问，请勿在提问中提交密码等隐私。个人记忆没有教师查询接口。模型提取时只处理该条问题，返回的自由文本必须是提问中的连续原话。模型不可用时按明确表达的学习意图和时间规则提取。偏好和难点只转换成预设的讲解方式，私人记忆原文不作为问答依据，检索、引用与下架校验保持不变。

## 接口约定

复用 Bearer 登录和 /campusai/courses/{courseId}/rag 前缀。接口返回 ApiResult，检查 HTTP 状态及业务 code。记忆和周报禁止缓存。省略 useMemory 的旧问答和计划请求沿用原行为。

| POST 路径 | 请求参数 | 作用 |
|---|---|---|
| /study/memory | action 为 read | 读取 enabled、revision、items、recommendations、minutesPerDay、examDate 和 goal |
| /study/memory | action 为 enable、pause 或 clear，附 revision | 开启、暂停或清空本课记忆 |
| /study/memory | action 为 extract，附 revision、questionId | 仅提取本人同课提问，返回 suggestions，不写库 |
| /study/memory | action 为 save，附 revision、kind、text，可选 id 和 questionId | 新增、编辑或确认记忆。每课最多 60 条，普通内容最多 120 字 |
| /study/memory | action 为 delete，附 revision、id | 删除本课一条记忆 |
| /study/memory | action 为 quiz，附 revision、topic、correct、chunkId、prompt | 当前课程已发布来源，题干限 2000 字。无片段的本地自测按主题和可选 chapterId 记录 |
| /ask、/ask/stream | 原字段加可选布尔值 useMemory | 开启且本次选择使用时，向模型传入固定的讲解方式提示 |
| /study/plan | 原字段加可选布尔值 useMemory | 明确的本次目标优先，再考虑已记录难点、错题与练习覆盖 |
| /teaching-weekly | 空对象 {} | 授课教师或受权管理员读取单门课程周报，不修改资料和题库 |

kind 可取 goal（100 字以内）、minutes（10 至 240 的整数字符串）、exam（YYYY-MM-DD）、difficulty、preference。目标、时间和考试日期各保留一条。active 表示已记录，review 表示最近自测需复习，verified 表示最近一次该题自测答对。自测结果不能据此认定已掌握整个知识点。

参数错误为 400，登录失效为 401，身份不符为 403，资源不存在、已下架或课程不可见为 404，版本过期或状态变化为 409。更新冲突后重新读取，由用户复核后再提交，不自动重放旧写入。未开启学习工具时记忆和周报不提供服务。

## 教师周报

- 北京时间近 7 个自然日，含当天。统计当前在课学生。到访、练习、提问和每个主题分别要求至少 3 名不同学生，样本不足时隐藏对应结果。练习正确率按正确题次数除以作答题次数。
- 最多分析最近 500 条提问，按课程术语、别名和分词结果在本地归组，每条提问至多归入一个显示主题，最多显示 8 组。样本少或缺少共同词的问法可能不显示。题数、人数和正确率由程序计算。
- 复核未找到依据、来源失效、负面反馈三类信号。候选位置来自当前已发布资料，最多抽样 256 个片段。教师需核对语境再判断是漏检、资料缺失还是说明不清。周报不会自动添加或发布内容。
- 模型只接收问题类型与汇总信号，从允许的课堂活动中选择。无模型、超时或输出无效时采用本地建议。模型不接收学生姓名、学号、原始提问、私人记忆或课件原文。

## 数据库与验证

H2 复用 schema.sql。已有 PostgreSQL 库若要启用本功能，由数据库负责人先在测试环境检查 backend/src/main/resources/db/postgresql/schema.sql 末尾的 campus_study_memory 建表语句。目标 schema 为 campusai，账号和课程外键级联删除。运行角色只需该表的 SELECT、INSERT 和 UPDATE。清空用带版本校验的 UPDATE。关闭开关时不要求此表，打开时启动检查会提示缺表或缺失的权限。PostgreSQL 正常启动不会自动迁移已部署的数据库。

本地验收使用 scripts/start-study-demo.ps1 -VerifyOnly，按现有流程启动独立 H2、后端和 H5。脚本检查提问、追问、提纲、笔记、自测、错题、计划、记忆候选确认、跨登录读取、自测订正、清空和教师周报接口。教师后台联调可使用 npm.cmd --prefix admin-web run dev，先在当前终端将 CAMPUSAI_BACKEND_URL 设为本机预览后端。单学生环境的周报应隐藏共性主题。多学生用例见 TeachingWeeklyApiTest，权限、写入竞争与课程隔离见 StudyMemoryApiTest。

从仓库根目录执行以下常规回归。完整检索及 PostgreSQL 脚本见同目录 study-assistant.md。

```powershell
mvn.cmd -f backend/pom.xml test
npm.cmd --prefix student-miniapp test
npm.cmd --prefix student-miniapp run build:h5
npm.cmd --prefix student-miniapp run build:mp-weixin
npm.cmd --prefix admin-web test
npm.cmd --prefix admin-web run build
python -m unittest discover -s scripts/tests
```
