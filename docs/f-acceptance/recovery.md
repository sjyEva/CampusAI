# 在空环境安装、备份与恢复

## 本人可复跑的演练

1. 检出报告标出的受测应用提交与本 PR 的验收脚本。安装 JDK 17、Python 3.11 以上、PostgreSQL 17 的客户端及服务端工具。确认 `java`、`initdb`、`pg_ctl`、`pg_dump`、`pg_restore`、`psql` 在 PATH。Python 需要 `requests` 与 `psycopg[binary]`。前端构建使用 Node 22.12 以上及两个前端目录自己的锁文件。
2. 在仓库根目录运行以下命令。为输出选择一个尚不存在的私有目录；父目录需要已存在。脚本创建只监听回环的临时数据库、独立密码和两个空库。完成后它会关闭 Java 和 PostgreSQL，保留记录以便核对。可以复用数据库软件安装，不需要现有 Supabase 的密码。

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -B -ntp clean package
python scripts/check-f-exercise-fixture.py
python scripts/rehearse-f-release.py "$env:LOCALAPPDATA\CampusAI-F-rehearsal" --jar backend/target/campusai-backend-0.1.0-SNAPSHOT.jar
```

3. 若从 ZIP 解压运行，请在演练命令末尾加 `--revision <交付清单中的提交号>`。核对输出 `recovery-result.json` 中的 `tables` 和 `restoredTables`，每张表的行数和摘要都应相等。六项 `filesVerifiedTwice` 应各含文件摘要和相同的首条引用。恢复后以关闭 SQL 初始化的配置启动并核对业务行，旧收藏可读，解析器升级演练应命中新版本并清退旧片段。备份摘要在 `backup/manifest.json`。
4. 在 `admin-web` 内执行 `npm ci`、`npm test`、`npm run build`；在 `student-miniapp` 内执行 `npm ci`、`npm run build:h5`、`npm run build:mp-weixin`。正式复验由另一位成员在其机器上执行，并记录提交、环境、命令和结果。实际教师端和微信端按[验收清单](cases.md)走查。

## 应用数据的日常备份

### 初始化、历史升级和检索复测入口

- PostgreSQL 空库先由管理员给普通后端角色创建私有 `campusai` schema，再启用 `postgresql,week2-qa`。建表、课程初始化和双教师示例分别在 [PostgreSQL DDL](../../backend/src/main/resources/db/postgresql/schema.sql)、[共享课程样例](../../backend/src/main/resources/data.sql) 与[联调教师归属](../../backend/src/main/resources/week2-qa-course-owners.sql)。身份角色及数据库连接规则见[接入说明](../supabase.md)。
- H2/MySQL 旧版的三项[增量 SQL](../../backend/src/main/resources/db/migration)分别维护章节与资料关联、加入码与收藏、账号注册。旧库先备份，确认已应用版本，再用副本升级；第二周的旧记录复测见[迁移报告](../week2-f/验收结果.md)。PostgreSQL 原生转储仅用于 PostgreSQL 之间复制。跨引擎迁移需要另行比对源端数据，不能直接向 MySQL 导入该转储。
- F 如需重跑 40 题，可从报告链接取得 E 评估程序的固定版本，原样保存为 `evaluate-rag-http.py`。在演练命令后附加 `--evaluation-tool <该脚本路径> --holdout <F私存的holdout-v1.json>`。每次使用新的输出目录；随机资料 ID 会改变，程序重新绑定课程、资料版本和原文位置。同一封存题的复测应标为复测。

### 制作数据库转储

运行 `python scripts/campusai-pg-backup.py backup <新的私有目录>` 前，设置 PostgreSQL 客户端变量 `PGHOST`、`PGPORT`、`PGDATABASE`、`PGUSER`。密码通过受保护的 pgpass 文件或私有运行环境提供。Supabase 使用 Session pooler、`PGSSLMODE=verify-full` 和 `PGSSLROOTCERT` 指向官方根证书。运行角色需要能读取完整 `campusai` schema；目标目录不得提交到 Git。详见[Supabase 接入说明](../supabase.md)。

脚本调用 `pg_dump` 生成事务一致的自定义格式备份，包含业务表、课程原件、片段、定位、收藏与约束。它同时生成 SHA-256 清单。密码哈希、私有课程文件和加入码可能在真实转储里；只在已授权位置保存和传输。实例账号、权限授予、应用环境变量与 TLS 根证书由部署方分别配置。

## 恢复与回退

先新建一个目标库并给恢复角色创建 schema 的权限。把连接变量切到**恢复目标**，执行 `python scripts/campusai-pg-backup.py restore <备份目录>`。脚本先比对 SHA-256 和长度，检查目标尚无 `campusai` schema，再单事务导入。遇到已有 schema 会退出。使用可信来源的转储。

用原版本 Java 临时指向恢复副本，核对每表计数、原件哈希、可读课程、历史收藏和带版本的来源。BM25 检索运行时读取已发布资料的片段；数据库备份保留这些片段及位置。解析器升级时先在副本重处理并重新发布，再核对新版本引用和搜索。依赖云库的 Render 配置见[部署章节](../supabase.md)。

实际切换前冻结写入、制作最终快照、验证副本，再协调新旧入口切换。若目标库已接收新写入，先对账并保留增量。此次演练只使用新建的本地数据库。
