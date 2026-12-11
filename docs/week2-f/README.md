# F 第二周数据库与联调交接

洪少敏（F）维护测试数据、旧库迁移、共享环境和复验记录。业务主线为教师在所负责课程的章节发布资料，选了课的学生能读取原文，另一门课的学生和教师受各自权限限制。

## 版本与连接

12 月 4 日，共享后端和 MySQL 已迁到学校服务器。部署提交为 `integration/f-week2-dec02` 分支的 `e4e2e898df165c0e93063d00e1d07f6fa9dc89da`，包含 B 的加课和收藏、C 的学生端、E 的章节资料及 F 的双教师配置。原 HTTPS 根地址、账号密码和软件工程加入码继续有效，见组内交接单。小程序的 `VITE_CAMPUSAI_API_BASE_URL` 继续使用该根地址。文件和引用使用响应内当前的 UUID 与版本。

| 课程 ID / 编号 | 课程 | 测试章节 | 负责教师 | 选课学生 |
|---|---|---|---|---|
| 1 / CS101 | 计算机导论 | 102 课程导论 | teacher | student |
| 2 / SE101 | 软件工程 | 201 软件需求与分析 | teacher2 | student2 |

上表列出初始选课。12 月 4 日迁移后实测，`student` 能查看课程 1 和 2，`student2` 能查看课程 2，仍可用软件工程加入码验证重复加入。首次加课请用尚未选该课的测试账号。管理员账号为 `admin`。预留的 `w2_new_student` 用于部署注册接口后的现场验收。两位教师各负责一门课的设置仅在专用 `week2-qa` 配置中生效，该配置会调整 SE101 的演示教师归属。

## ER 图与迁移

```mermaid
erDiagram
    campus_course ||--o| campus_course_invitation : "加入码"
    rag_material ||--o{ campus_material_favorite : "学生收藏"
    campus_course ||--o{ campus_course_enrollment : "选课"
    campus_course ||--o{ campus_course_chapter : "章节"
    campus_course ||--o{ rag_material : "课程资料"
    rag_material ||--o{ rag_chunk : "原文片段"
    rag_chunk ||--o| rag_chunk_location : "Office 位置"
    rag_material ||--o| rag_material_chapter : "可选章节"
    campus_course_chapter ||--o{ rag_material_chapter : "章节资料"
```

图中是第二周验收时学校服务器使用的九张表。同期含注册与个人资料的版本增加 campus_account。旧库升级保留了原表主键、文件、来源版本和选课关系，章节由教师按实际资料归属分配。

## 复现数据库检查

第二周的增量 SQL 与一次性验证器见[迁移时的交付目录](https://github.com/sjyEva/CampusAI/tree/2a317395c925845302300c2dfb33131aeb780002/docs/week2-f)。当时从空库和旧库分别复验了建表、资料摘要及选课关系，结果见[实测报告](验收结果.md)。当前空 PostgreSQL 测试库和角色权限检查见 [Supabase 运行验证](../supabase.md#在独立-postgresql-验证写入)。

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
