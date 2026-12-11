# 陈用礼 B · 第二周课程资料业务交接

## 张涵可以怎样接入

本机测试课为「软件工程」，`courseId=2`，现有章节「软件需求与分析」的 `chapterId=201`。用默认学生账号 `student` 测试首次加课；`student2` 初始已加入这门课。联调用的 **本机加入码为 `SE101LOCAL`**。在仓库根目录使用 PowerShell 启动带此样例的本机后端：

```powershell
$env:SPRING_SQL_INIT_DATA_LOCATIONS='classpath:data.sql,classpath:b-week2-local.sql'
mvn.cmd -f backend/pom.xml spring-boot:run
```

默认后端地址为 `http://127.0.0.1:8080`。共享环境由洪少敏提供地址、部署版本和账号；在共享库由负责教师调用生成加入码的接口，组内传递返回值。加入码属于生成它的数据库。重置后旧码立即失效，原来已加入的学生保留选课记录。

调用以下接口时，携带登录返回的 `Authorization: Bearer <token>`，JSON 响应同时检查 `code`。表内均为完整路径，`{id}` 为课程编号，`{mid}` 为资料 UUID。

| 学生操作 | 方法与路径 | 请求与返回 |
| --- | --- | --- |
| 加入课程 | `POST /campusai/courses/join` | JSON `{"joinCode":"SE101LOCAL"}`。成功取 `data.course` 的 `id/courseCode/name/description` 和 `data.alreadyJoined`。首次为 `false`，重复为 `true`，无效码业务码为 404 |
| 读取章节和讲义 | `GET /campusai/courses/{id}/chapters`、`GET /campusai/courses/{id}/rag/materials?chapterId=201` | 先读取选课范围内的章节，再用返回的章节编号筛选。资料筛选使用 E 的第二周版本；省略筛选时包含未关联章节的资料 |
| 收藏或取消 | `PUT /campusai/courses/{id}/materials/{mid}/favorite`、`DELETE` 同路径 | 均无需请求体，成功返回 `code=200`。对可读资料重复调用结果一致。未加课、跨课程、下架资料返回 404 |
| 刷新我的收藏 | `GET /campusai/favorites` | `data` 为当前学生跨课程列表，每项含 `courseId/materialId/filename/version`。空列表为 `[]`。更换设备后用同一账号登录并重新查询 |

收藏指向资料 UUID。下架时查询立即隐藏该项；替换文件后，教师重新发布，新版本会出现在原收藏中。阅读或下载使用本次查询返回的版本。前端应在回到收藏页时重新读取，删除资料会同时删除收藏记录。

## 卢冰玲可以怎样维护课程

下表路径以 `/campusai/courses` 开头。管理员可以建立课程和指定教师。负责教师可以维护自己课程的基本信息、章节和加入码。

| 方法与路径 | 请求示例或响应 |
| --- | --- |
| `POST /campusai/courses` | `{"courseCode":"DB2026","name":"数据库系统","description":"数据库设计与查询","teacherUsername":"teacher"}`。响应含新课程 `id` 和教师账号。课程编号重复返回 409 |
| `GET /{id}/management` | 读取管理表单所需的 `id/courseCode/name/description/teacherUsername` |
| `PATCH /{id}` | 只传修改的字段，例如 `{"name":"数据库原理"}`。管理员可用 `teacherUsername` 转交给已有教师；转交后原教师随即失去管理权限 |
| `DELETE /{id}` | 管理员可删除任意课程，教师仅可删除自己负责的课程。无需请求体。HTTP 200 响应的业务码为 `200`（成功）、`401`（未登录）、`403`（学生）、`404`（课程不存在或不归教师负责）或 `409`（关联数据或并发冲突） |
| `POST /{id}/join-code` | 无需请求体。生成或重置后读取 `data.joinCode`，交给选课学生 |
| `POST /{id}/chapters` | `{"title":"关系模型","sortOrder":1}`。返回 `id/title/sortOrder` |
| `PATCH /{id}/chapters/{chapterId}` | 如 `{"sortOrder":0}`。重新查询章节，按 `sortOrder` 升序排列，同序按 `id` 升序。其他课程的章节编号返回 404 |

在管理端「课程与章节」选择「删除」并确认后，课程以及章节、资料文件与索引、选课、收藏、题库、练习、问答和访问记录会在同一事务内删除，原加入码失效。联调时用独立数据库中的临时课程，确认取消后课程仍在，确认删除后课程列表不再显示该课程，原加入码返回业务码 `404`。

资料使用 E 的 `/{id}/rag/materials` 接口。上传使用 multipart 字段 `file` 和可选 `chapterId`。读取详情检查 `parseStatus` 和 `errorMessage`。发布或下架调用 `PATCH /{id}/rag/materials/{mid}/publication`，传入 `{"published":true,"expectedVersion":1}` 或对应的 `false`。解析失败返回的资料仍有 UUID，可携带当前版本执行 `POST .../{mid}/reprocess?version=1`，也可 `PUT .../{mid}?version=1` 上传有效文件。遇到 409 时重新读取详情供教师确认。完整参数和返回值见 [RAG 接口说明](rag/api.md)。

## 教学：一次加课怎样改变后面的读取权限

1. 学生登录后，前端提交加入码。进入 `CourseManagementController.join` 时，Spring Security 已经提供 `Authentication`。控制器从登录身份取得学生账号，学生无需填写自己的用户名。
2. 在 `CourseManagement.join` 设置断点。方法通过加入码找到课程，在同一个数据库事务中锁定课程记录并重新核对加入码。这时另一位教师提交重置加入码，会和此次加课依次执行。两次加课同时到达时，后一个请求可以读到前一个请求写入的关系。
3. 首次加课会往 `campus_course_enrollment` 写入课程编号和学生账号。该组合是主键。再次加课会读到已有关系并返回 `alreadyJoined=true`。在小程序刷新课程列表，首周的 `CourseRepository.findVisible` 查询的正是这张表，新增课程立即可见。
4. 打开章节后，学生看到教师发布的资料。在 `MaterialFavorites.change` 设置断点，观察路径里的课程编号、资料 UUID 和当前账号。服务检查选课关系、资料归属以及发布和解析状态，再把学生账号和 UUID 写入 `campus_material_favorite`。这两个字段组成主键，同一份资料可以被多名学生分别收藏。
5. 在 `MaterialFavorites.list` 设置断点。收藏表只记录「谁收藏了哪份资料」，页面上的文件名和版本从 `rag_material` 读取。教师下架讲义后，收藏关系仍在，查询中的 `published=TRUE` 会过滤它。重新发布后再查询，就能理解为什么原收藏会显示当前版本。

## 验证与协作

在安装 Python 和 `requests` 的机器上，对已启动的独立本机测试库运行以下命令。脚本每次新建一门课程，保留课程和讲义供检查。默认账号见运行指南，已设置独立密码时从同名 `CAMPUSAI_*_PASSWORD` 环境变量读取。

```powershell
python scripts/verify-b-week2.py --port 8080
# 包含 E 的第二周接口时
python scripts/verify-b-week2.py --port 8080 --with-chapter-links
```

| 12 月 2 日本机实测 | 结果 |
| --- | --- |
| B 的代码与主分支 `3985181` | Maven 后端测试 118 项全部通过。真实 HTTP 覆盖建课、章节排序、重置加入码、并发加课、并发收藏、重新登录、取消、下架、替换及重新发布 |
| B 的业务提交 `a414741` 与联调分支 `87e3eb7` | Maven 后端测试 156 项全部通过。启用 F 的两教师配置，验证转交课程后原教师无法修改、跨课程章节上传返回 404、学生按章节读到同一资料 UUID。损坏 PDF 显示失败原因，重试仍失败，替换为有效文件后就绪 |
| H2 旧库升级 | 从 F 的首周四张表和样例数据启动，额外保留一条历史选课。重复运行 B 版本初始化两次，旧选课仍在，已重置的加入码保持原值。B 分支共八张表，与 E 合并后九张 |
| 本机加入码 | 两个版本均通过真实登录的 `student` 首次用 `SE101LOCAL` 加入课程 2 |

加入码和收藏表已纳入 [H2/MySQL 基线](../backend/src/main/resources/schema.sql) 与 [PostgreSQL 基线](../backend/src/main/resources/db/postgresql/schema.sql)。第二周旧库的实测记录见 [F 的验收记录](week2-f/验收结果.md)。本节 HTTP 验证使用本机 H2。
