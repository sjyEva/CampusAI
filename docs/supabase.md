# 使用 Supabase 作为 CampusAI 的 PostgreSQL 数据库

共享数据库联调使用本机 Spring Boot 直接连接 Supabase。微信开发者工具模拟器和管理端继续访问本机 Java 的 API，默认地址是 HTTP 127.0.0.1:8080。账号、课程权限和 RAG 仍由 Java 处理。

## 连接已有联调库

在项目的 **Connect → Session pooler** 获取主机、端口和项目标识，在 **Database Settings → SSL Configuration** 下载根证书。Windows 可使用绝对路径。证书路径包含空格时，在 JDBC 地址里将空格编码为 %20。共享业务表位于私有的 campusai schema，后端使用专用数据库登录角色 campusai_backend。[Supabase 连接说明](https://supabase.com/docs/guides/database/connecting-to-postgres) · [证书校验说明](https://supabase.com/docs/guides/platform/ssl-enforcement)

将以下配置注入启动 Java 的进程。数据库连接密码由启动者从私有配置加载或在本机隐藏输入。

~~~
SPRING_PROFILES_ACTIVE=postgresql
CAMPUSAI_JDBC_URL=jdbc:postgresql://<SESSION_POOLER_HOST>:5432/postgres?sslmode=verify-full&sslrootcert=C:/path/to/supabase-ca.crt
CAMPUSAI_JDBC_USERNAME=campusai_backend.<PROJECT_REF>
CAMPUSAI_JDBC_PASSWORD=<后端专用数据库角色的密码>（在微信里公告拿）
~~~

在本地 Windows PowerShell 的仓库根目录启动。

~~~powershell
mvn -f backend/pom.xml spring-boot:run
~~~

启动时会检查 campusai 的业务表和当前登录角色的必要权限。若日志显示 campus_account requires INSERT 或 campus_course requires INSERT，核对 CAMPUSAI_JDBC_USERNAME。若显示表或 schema 缺失，先核对连接的数据库和发布版本，由数据库负责人处理。启动后可访问 /readyz 检查当前数据库连接。

五个预置测试账号和注册账号从同一张账号表读取 BCrypt 哈希。升级时，后端为这五条已有账号记录补齐缺失的哈希和角色，保留已有哈希、角色、账号 ID 与课程关系。开发和私有联调用同一个 `CAMPUSAI_DEV_PASSWORD` 初始化，默认沿用项目测试密码。首次初始化后，修改启动变量不会重置已入库的哈希。

## 初始化和迁移

在已有库启用学生智能复习前，按[学生 Web 升级说明](student-web-upgrade.md)备份、增量添加学习记忆表，并分步切换后端及 H5。教师 AI 备课沿用原表。

PostgreSQL 配置默认关闭 Spring SQL 初始化。空白测试库首次初始化时，由数据库管理员先创建专用登录角色和私有 schema。

~~~sql
CREATE SCHEMA campusai AUTHORIZATION campusai_backend;
REVOKE ALL ON SCHEMA campusai FROM PUBLIC;
~~~

空库首次启动时设置 SPRING_SQL_INIT_MODE=always，Spring Boot 会加载 [PostgreSQL 基线](../backend/src/main/resources/db/postgresql/schema.sql) 和 [样例数据](../backend/src/main/resources/data.sql)。已完成迁移的 Supabase 库和恢复后的库沿用默认的 SQL 初始化关闭配置，直接使用现有业务表。历史迁移脚本保存在[整理前的版本](https://github.com/sjyEva/CampusAI/tree/2a317395c925845302300c2dfb33131aeb780002/backend/src/main/resources/db/migration)。将 campusai 保持在 Data API 的公开 schema 列表之外。 [Supabase Data API 权限说明](https://supabase.com/docs/guides/api/securing-your-api)

原始资料以二进制保存在 rag_material.content，下载时可对照 SHA-256。迁移已有库时应同时保留资料、选课、加入码和收藏。

部署支持 PDF 首页图的后端前，已有 PostgreSQL 库由数据库负责人使用表所有者执行[首页图增量 SQL](../backend/deploy/postgresql-pdf-first-page.sql)。脚本只建一张衍生图表，可重复执行。空白库的 PostgreSQL 基线已包含该表。采用单独运行角色的环境需授予该角色对 `campusai.rag_material_first_page` 的 `SELECT`、`INSERT` 和 `DELETE` 权限，启动检查会核对这三项。保持已有库的 Spring SQL 初始化关闭。

已有 PDF 可直接按范围阅读。需要补首页图时，具备课程管理权限的用户对指定资料调用 `POST /campusai/courses/{courseId}/rag/materials/{id}/reprocess?version=N`。对当前解析器已经成功解析的同一份原件，补图保留资料版本与发布状态；旧解析器或解析失败的资料仍遵循原来的重处理规则。文件读取和渲染在写事务外进行，完成后可用 `GET .../first-page?version=N` 验证。历史资料补图不在数据库迁移或应用启动时自动触发。

支持删除课程的版本还会检查运行角色对 `campus_course`、`campus_course_chapter`、`campus_course_enrollment` 和 `campus_practice` 的 `DELETE` 权限。若角色已有表所有权即可使用。按表授权的数据库由管理员在部署前对后端角色补齐这四项权限。

## 在独立 PostgreSQL 验证写入

在本地 Windows PowerShell 中启动验证脚本。需要 JDK、Maven、Python 3.9 以上和 PostgreSQL 工具 initdb、pg_ctl、psql。脚本会创建独立的本地 PostgreSQL 集群，验证只读角色启动失败、五个预置账号重启后仍用原哈希登录、student3 注册登录和管理员创建 DB2026。证据目录会保留本地数据库与日志。

~~~powershell
mvn -f backend/pom.xml -DskipTests package
$evidence = Join-Path $env:TEMP ('campusai-pg-check-' + [Guid]::NewGuid().ToString('N'))
python scripts/verify-postgres-runtime.py $evidence --jar backend/target/campusai-backend-0.1.0-SNAPSHOT.jar
~~~

需要复验更多课程和资料操作时，在独立的可写测试库运行 scripts/verify-b-week2.py，并按其说明配置测试账号。

## 部署共享 Java 后端

真机或组员需要共享入口时，可在选定的主机上运行 Spring Boot JAR 或使用 backend/Dockerfile。部署服务加载自己的私有数据库配置，并向客户端提供可访问的 HTTPS 根地址。使用 JAR 时可用 PORT 设置监听端口；使用容器时，根证书位于 /app/supabase-ca.crt。应用监听地址按部署网络设置。共享演示使用项目的分角色密码配置。

已有 Render 服务可以继续使用 postgresql,week2-qa,render 配置。其他公开部署需设置 `CAMPUSAI_PUBLIC_DEMO=true`，并按实际反向代理拓扑配置客户端地址与注册限流。公开演示要求五个互异的分账号密码，且这些密码必须与数据库里已初始化的哈希一致。公开入口使用独立的演示库，联调测试库使用统一测试密码。

Office 原版式预览需要 LibreOffice Writer、Impress 和中文字体。Render 的 Docker 服务使用 `backend` 作为构建上下文，其中 `Dockerfile` 在运行镜像安装这些组件和 Noto CJK 字体，并通过 `tini` 回收退出的子进程。转换子进程的默认字体匹配语言为简体中文。上线前在 Render Settings 核对目标分支、Dockerfile 路径、构建上下文和实例资源。用相同镜像先验收中文课件，再用实际部署版本检查 `/readyz` 和教师、管理员的 PDF 预览。核对缺字、换行、页序和元素位置，并记录转换时的内存用量与耗时。

在本地 Windows PowerShell 的仓库根目录构建同款镜像。

```powershell
docker build -t campusai-office-preview -f backend/Dockerfile backend
docker run --rm --entrypoint soffice campusai-office-preview --version
docker run --rm --entrypoint fc-match campusai-office-preview 'sans-serif:lang=zh-cn'
```

使用本机 JAR 时，`CAMPUSAI_OFFICE_PREVIEW_EXECUTABLE` 可指向现有 LibreOffice 可执行文件。Windows 使用 `soffice.com` 的绝对路径，Linux 可沿用 PATH 中的 `soffice`。`CAMPUSAI_OFFICE_PREVIEW_TIMEOUT_SECONDS` 默认 30 秒，`CAMPUSAI_OFFICE_PREVIEW_PARALLELISM` 默认每实例 1 个转换。

切换共享后端前，先用备用进程验证学生登录、课程可见性和资料下载。正式切换时暂停旧后端写入，备份源库并核对资料字节，启用新版后再从外部入口重新验证。回退前先处理切换后新增的业务记录。
