# Spring Boot 连接 Supabase PostgreSQL

前端继续访问 CampusAI 后端的 HTTPS 根地址。由运行 Java 后端的机器连接 Supabase，现有账号、课程权限和接口都由后端处理。

## 项目配置

组内的 `CampusAI_dev` 已创建独立的后端数据库角色 `campusai_backend` 和私有 schema `campusai`（业务表所在的命名空间）。后端使用该角色连接。以下 SQL 仅供配置新的开发项目时参考。先为后端创建同名普通登录角色并设置独立密码，再由项目管理员执行：

```sql
CREATE SCHEMA campusai;
REVOKE ALL ON SCHEMA campusai FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA campusai TO campusai_backend;
```

保持 `campusai` 在 Data API 的公开 schema 列表之外。客户端经后端鉴权读取资料。[Supabase Data API 权限说明](https://supabase.com/docs/guides/api/securing-your-api)

## 后端环境变量

在项目的 **Connect → Session pooler** 取主机、端口和项目标识，在 **Database Settings → SSL Configuration** 下载根证书，放到后端可读的路径。以下模板用于第二周联调，五个 `CAMPUSAI_*_PASSWORD` 沿用后端现有的分角色密码。将变量注入 Java 进程，或由部署服务加载自己的私有环境文件。[Supabase 连接说明](https://supabase.com/docs/guides/database/connecting-to-postgres) · [证书校验说明](https://supabase.com/docs/guides/platform/ssl-enforcement)

```dotenv
SPRING_PROFILES_ACTIVE=postgresql,week2-qa
CAMPUSAI_JDBC_URL=jdbc:postgresql://<SESSION_POOLER_HOST>:5432/postgres?sslmode=verify-full&sslrootcert=/absolute/path/supabase-ca.crt
CAMPUSAI_JDBC_USERNAME=campusai_backend.<PROJECT_REF>
CAMPUSAI_JDBC_PASSWORD=<后端专用数据库角色的密码>
```

首次启动会在 `campusai` 中建立十张表，写入保留的账号编号和课程样例。原课程文件以二进制保存在 `rag_material.content`，下载时可与同一行的 SHA-256 对照。已有资料、选课、加入码和收藏需要单独从源库迁移。

## 在 Render 运行后端

在 Render 创建免费 Web Service 时选择 Docker，根目录填 `backend`，地区选 Singapore。将 `SPRING_PROFILES_ACTIVE` 设为 `postgresql,week2-qa,render`，并注入上面的数据库配置及五个联调账号密码。容器内的 Supabase 公共根证书位于 `/app/supabase-ca.crt`，连接串中的 `sslrootcert` 使用这个路径。应用监听 Render 分配的 `PORT`。[Supabase 公共根证书](https://supabase-downloads.s3-ap-southeast-1.amazonaws.com/prod/ssl/prod-ca-2021.crt)

Render 配置只用于经过其 Cloudflare 公网入口的免费 Web Service。该等级无法接收私有网络请求。Tomcat 仅在直接连接的地址匹配 `CAMPUSAI_RENDER_INTERNAL_PROXIES` 时读取 `CF-Connecting-IP`，注册接口继续使用 Tomcat 解析后的客户端地址。将该变量设为实际入口代理地址范围的 Java 正则，地址范围变动后重新验证。同一公网请求可由调用者提供 `X-Forwarded-For` 前缀，应用的限流配置使用 Cloudflare 提供的连接地址。[Render 的真实客户端地址说明](https://render.com/articles/host-pocketbase-on-render) · [Render 免费网络规则](https://render.com/docs/free)

Render Health Check Path 使用 `/readyz`。它每次从应用连接池取连接并执行 JDBC 有效性检查。数据库可访问时返回 HTTP 200，池无法取得有效连接时返回 HTTP 503，两种响应均为空且禁止缓存。PostgreSQL 连接池的获取和校验上限分别为 2 秒和 1 秒。故障演练可在本地副本停库后请求 `/readyz`，再启动数据库并检查恢复为 200。[Render 健康检查](https://render.com/docs/health-checks)

## 联调与切换

1. 在独立的 PostgreSQL 测试库运行后端，执行 `python scripts/verify-b-week2.py --port <端口> --with-chapter-links`。该脚本会创建测试课程并修改资料，仅在可写的测试副本上运行。
2. 切换共享服务前，先用学校服务器上的备用进程连接目标云库，验证两名学生能登录、读取各自课程及收藏，再下载资料核对摘要。若数据库登录或网络连接失败，固定入口继续使用当前服务。
3. 切换时暂停旧后端写入，备份源库，核对源端与云端的最终记录和资料字节，再启用新版后端。用原公网地址重新登录并复核课程和资料。重新开放写入后，回退前需先处理云端新增记录。
