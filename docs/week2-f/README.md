# F 第二周数据库与联调交接

洪少敏（F）维护测试数据、旧库迁移、共享环境和复验记录。业务主线为教师在所负责课程的章节发布资料，选了课的学生能读取原文，另一门课的学生和教师受各自权限限制。

## 版本与连接

用于 C/D 联调的共享后端位于 `integration/f-week2-dec02` 分支，部署提交为 `e4e2e898df165c0e93063d00e1d07f6fa9dc89da`。组合版包含 B 的加课和收藏、C 的学生端、E 的章节资料及 F 的双教师配置。最新后端根地址、学生账号和软件工程的加入码见组内交接单。小程序构建时将 `VITE_CAMPUSAI_API_BASE_URL` 设为当前后端根地址。文件和引用使用响应内当前的 UUID 与版本。

| 课程 ID / 编号 | 课程 | 测试章节 | 负责教师 | 选课学生 |
|---|---|---|---|---|
| 1 / CS101 | 计算机导论 | 102 课程导论 | teacher | student |
| 2 / SE101 | 软件工程 | 201 软件需求与分析 | teacher2 | student2 |

管理员账号为 `admin`。预留现场注册名 `w2_new_student`，注册接口交付后再创建。`student` 用共享码验证首次加入课程 2，`student2` 用同一个码验证重复加入。两位教师各负责一门课的设置仅在专用 `week2-qa` 配置中生效，该配置会调整 SE101 的演示教师归属。

## ER 图与迁移

```mermaid
erDiagram
    campus_course ||--o{ campus_course_enrollment : "选课"
    campus_course ||--o{ campus_course_chapter : "章节"
    campus_course ||--o{ rag_material : "课程资料"
    rag_material ||--o{ rag_chunk : "原文片段"
    rag_chunk ||--o| rag_chunk_location : "Office 位置"
    rag_material ||--o| rag_material_chapter : "可选章节"
    campus_course_chapter ||--o{ rag_material_chapter : "章节资料"
```

原四表的课程、选课、原文件、来源及版本继续使用原有主键。现主分支补充章节表和 Office 定位表。包含 B、E 的组合版有九张表，另有资料章节关联、课程加入码和资料收藏。旧资料的章节归属保持为空，待教师指定后写入关联。原有来源仍能按旧编号和版本打开。

1. 在旧库副本上执行 [四表到六表的增量 SQL](01_week1_to_main.sql)。已是六表时可跳过。
2. 在包含 E 第二周实现的发布版本中，执行 `backend/src/main/resources/db/migration/V20261127__rag_material_chapter.sql` 增加关联表。DDL 可重复执行。使用项目默认自动初始化时，`schema.sql` 也会补齐缺失的表。
3. 在包含 B 第二周实现的发布版本中，同版本的 `schema.sql` 会补齐加入码表和收藏表。关闭自动初始化时，学生端组合分支也可用 [加入码和收藏的增量 SQL](../../backend/src/main/resources/db/migration/V20261202__course_invitations_and_favorites.sql)。两种方式都保留已有加入码和收藏。
4. 在包含注册与个人资料接口的版本中，关闭自动初始化时继续执行 [账号增量 SQL](../../backend/src/main/resources/db/migration/V20261203__campus_account.sql)。组合版共十张表，已有昵称和演示账号 ID 保持不变。
5. 对演示库使用同版本的 `data.sql` 增补章节。专用测试配置会额外运行 `week2-qa-course-owners.sql`。普通启动保留原来四个演示账号与默认归属。
6. 对照两名学生的选课关系及迁移前后同一条资料的课程、UUID、原文件、版本、片段和原文位置。发生异常先停用测试副本并保留现场。原库备份和旧后端应配套使用。

## 复现数据库检查

在仓库根目录执行，将 `$repo` 设为待验证版本的目录。程序根据版本中的增量 SQL 检查六表基线、E 版七表、包含 B、E 的九表，或加上账号表后的十表。使用 Java 17、H2 2.3.232 和 MySQL Connector/J 9.2.0。Windows 的 classpath 分隔符为分号。两个 JAR 在 Maven 构建后可从本地仓库取得。每次调用 MySQL 用**新建的独立空库**。程序会向测试库写入演示数据并拒绝使用已有表的库。

```powershell
$repo = (Get-Location).Path
$m2 = Join-Path $env:USERPROFILE '.m2/repository'
$cp = "$m2/com/h2database/h2/2.3.232/h2-2.3.232.jar;$m2/com/mysql/mysql-connector-j/9.2.0/mysql-connector-j-9.2.0.jar"
$env:QA_JDBC_URL = 'jdbc:h2:mem:week2;MODE=MySQL'
$env:QA_JDBC_USER = 'sa'
$env:QA_JDBC_PASSWORD = ''
java -cp $cp docs/week2-f/VerifyMigration.java $repo new
java -cp $cp docs/week2-f/VerifyMigration.java $repo upgrade
```

MySQL 用仅有测试库权限的账号，设置这三个环境变量，分别对两个空库运行 new 和 upgrade。upgrade 会先恢复第一周四表及带文件、引用和版本的样例，再实际执行两轮升级。另见 [实测结果及待回签项](验收结果.md)。

## 直接验证已部署的环境

从仓库根目录运行，原始讲义取自固定部署提交。先设置组内交接的五个 `CAMPUSAI_*_PASSWORD` 环境变量和后端根地址 `CAMPUSAI_CHECK_BASE`。两名学生各选一门课时，预期结果为 `PASS 63 assertions`。首次加课会改变选课范围，之后用保留初始选课状态的测试库副本复测权限隔离。

```powershell
git fetch origin integration/f-week2-dec02
git worktree add --detach ../CampusAI-week2-samples e4e2e898df165c0e93063d00e1d07f6fa9dc89da
python docs/week2-f/verify_shared.py --base $env:CAMPUSAI_CHECK_BASE --repo ../CampusAI-week2-samples --reports docs/week2-f/course-1.json docs/week2-f/course-2.json --output "$env:TEMP/week2-check.json"
```

学生端可用两名学生账号自行复验：登录 student，课程列表只含计算机导论；打开章节 102 的 PDF 并核对第 1 页。退出后用 student2 登录，列表只含软件工程，打开章节 201 的 PDF。用旧课程入口重新打开时应提示不可用。小程序设置 `VITE_CAMPUSAI_API_BASE_URL` 后重新编译。H5 使用默认 `/api` 开发代理时，通过 `CAMPUSAI_BACKEND_URL` 设置后端并重启 Vite。临时域名和密码由 F 分角色交接。

## 复现共享测试

要从头建立一个独立部署，可按以下步骤进行。

1. 在组合分支运行 `backend/mvnw.cmd -B -ntp -f backend/pom.xml clean package`。在专用测试终端设置 `SPRING_PROFILES_ACTIVE=week2-qa`，并设置 `CAMPUSAI_ADMIN_PASSWORD`、`CAMPUSAI_TEACHER_PASSWORD`、`CAMPUSAI_TEACHER2_PASSWORD`、`CAMPUSAI_STUDENT_PASSWORD` 和 `CAMPUSAI_STUDENT2_PASSWORD`，五个互异密码各至少 16 位。
2. 用 `CAMPUSAI_JDBC_URL`、`CAMPUSAI_JDBC_USERNAME`、`CAMPUSAI_JDBC_PASSWORD` 指向专用测试库；用 `CAMPUSAI_ADDRESS` 和 `CAMPUSAI_PORT` 指定接口和端口，然后运行 `java -jar backend/target/campusai-backend-0.1.0-SNAPSHOT.jar`。本次部署不配置模型，课程检索与原文回退可用。
3. 用 Python 和 requests，针对**新建的测试课程环境**运行两轮 E 的 [生命周期检查](https://github.com/sjyEva/CampusAI/blob/d8873f9/scripts/verify-rag-week2.py)。第一轮 `--course 1 --chapter 102 --teacher teacher --student student --other-student student2`；第二轮 `--course 2 --chapter 201 --teacher teacher2 --student student2 --other-student student`。两轮均带 `--base-url <根地址> --output <独立报告路径> --keep`。E 脚本分别从 TEACHER、STUDENT、STUDENT2 密码环境变量读取“本轮教师、选课学生、未选课学生”的密码；第二轮须在子进程中按角色映射，保留原始五账号密码供下一步使用。
4. 每门课各保留已发布的 PDF、DOCX、TXT 三份开发者自编讲义；损坏 PDF 用于观察 FAILED 和重试，再替换为有效文件。样本、来源、固定问题与 SHA-256 在组合提交的 `docs/rag/week2/`。重复使用 `--keep` 会新增样本，日常复验直接使用已有 UUID。
5. 回到本 PR 的根目录，用上节的 Python 命令复验。自建环境请用自己第 3 步生成的两份报告替换清单路径。

## 独立操作者回签

C 用交接单的根地址及两名学生账号连真实后端，按课程、章节、资料 UUID 核对三个格式的预览。D 用任课教师发布专用讲义后提供同一 UUID，C 打开引用，D 下架后由 C 再次访问。F 已验证共享环境的加课和收藏接口，C 复验小程序页面并记录结果。A 的注册接口就绪后，再用预留新账号核对重复加课及跨设备收藏。回签需填写实际操作者、提交号、终端、同一 UUID 和版本、预期与实际、失败项及修复责任人。
