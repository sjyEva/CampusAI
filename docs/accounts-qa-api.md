# 问答历史、反馈与后台账号 API

受保护请求发送 `Authorization: Bearer <token>`。普通 JSON 接口沿用 `{code,msg,data}`，同时检查 HTTP 状态与业务码。业务成功为 `code=200`。业务 `400` 对应参数错误，`401` 对应会话不可用，`403` 对应角色不符，`404` 对应资源不存在或不可见，`409` 对应状态冲突。HTTP 路由和媒体类型等错误继续按 [共同接口约定](run-guide.md#64-错误码与客户端处理) 处理。

列表请求使用 `page` 和 `pageSize`，默认值分别为 1 和 20。每页范围为 1 到 100。成功响应中的 `data` 为 `{items,page,pageSize,total}`。`total` 为当前权限和筛选下的条数。

## 课程问答

以下路径以 `/campusai/courses/{courseId}` 开头。课程 ID 为数据库数值 ID，`questionId` 为服务端返回的 UUID 字符串。

| 方法与路径 | 身份 | 请求和结果 |
| --- | --- | --- |
| `POST /rag/ask` | 现有授权角色 | 请求仍为 `{question}`，可额外传 UUID `requestId`。学生的最终结果在 `data.questionId` 返回记录 ID。其余 `Answer` 字段沿用 RAG 接口。 |
| `POST /rag/ask/stream` | 现有授权角色 | 与普通问答使用相同请求体。SSE 的 `done` 对象直接携带学生的 `questionId`，`status`、`delta`、`error` 事件延续现有格式。 |
| `GET /qa/history` | 已选本课的学生 | 查询本人历史。每项字段为 `questionId`、`question`、`createdAt`、`originalStatus`、`feedback`。 |
| `GET /qa/history/{questionId}` | 已选本课的记录本人 | 返回历史摘要以及 `result`。结果字段沿用 `Answer`。 |
| `PUT /qa/history/{questionId}/feedback` | 已选本课的记录本人 | JSON 请求 `{"feedback":"helpful"}` 或 `{"feedback":"unhelpful"}`。返回 `{questionId,feedback}`。重复写同一值保持原反馈，更换选项更新该条记录。 |
| `GET /qa/records` | 本课负责教师、管理员 | 返回本课程记录，摘要额外包含 `studentUserId`、`studentName`（当前账号昵称）、`studentNo`（账号用户名，用作学号展示）。姓名或学号为空时省略对应字段，管理端列表和详情统一显示“学生信息缺失”。信息完整时显示“学号 姓名”，页面不展示内部 ID。可传 `status`，取下述原始结果状态之一。可传 `feedback=helpful`、`unhelpful` 或 `unrated`。 |
| `GET /qa/records/{questionId}` | 本课负责教师、管理员 | 返回管理端摘要和 `result`，按当前来源可见性处理正文和引用。摘要同样带上学生姓名与学号字段。 |

记录按 `createdAt`、`questionId` 倒序，时间使用 UTC ISO 8601，尚未反馈时 `feedback=null`。记录写入发生在普通回答或 SSE `done` 返回之前，仅收录已经完成的学生问答。客户端重试同一问时使用相同 `requestId`。同一学生在同一课程用同一 ID 提交同一问题只保留一条记录。同 ID 换问题返回业务 `409`。服务端读取已完成的重复请求时仍会复核课程和来源。

| `originalStatus` 或 `result.status` | 前端展示 |
| --- | --- |
| `generated` | 展示回答和已校验引用。 |
| `retrieval_only` | 展示回退提示和仍可核对的相关原文，按 `reason` 区分超时、配置及模型响应问题。 |
| `no_evidence` | 展示未找到依据。模型确认依据不足时可附相关原文，引用列表为空。 |
| `sources_changed` | 展示资料已变更提示，清空旧回答、引用、高亮和相关原文。 |

详情每次按当前会话和课程范围授权，按课程、资料 ID、片段 ID 和版本核对来源。来源下架、替换或删除后，仍有课程访问权限的读者可看到问题、时间和反馈，`result.status` 为 `sources_changed`，回答为状态提示，`citations`、`evidence`、`claims` 均为空。课程权限被撤销时返回业务 `404`。`originalStatus` 保留提问完成时的状态，便于列表筛选。

C 的真实模式从返回值取 `questionId`，历史和投票请求使用同一 ID。流式界面只用 `delta` 展示草稿，并在收到 `done` 后替换草稿。等待时间取 `GET /rag/capabilities` 的 `answerTimeoutSeconds`，读取失败时取 75 秒。D 从课程列表选中课程后查询 `/qa/records`，详情每次重新请求。 [RAG 接口及字段](rag/api.md)

## 后台用户与角色

创建教师、个人改密和管理员重置的完整请求、响应和验证记录见[账号维护](account-credentials.md)及 [OpenAPI](account-credentials.openapi.yaml)。

| 方法与路径 | 请求和结果 |
| --- | --- |
| `GET /campusai/admin/users` | 管理员可按 `q` 搜索用户名或昵称，可按 `role` 和 `enabled` 筛选。每项返回 `userId`、`userName`、`nickName`、`role`、`enabled`、`managed`。 |
| `PATCH /campusai/admin/users/{userId}` | 管理员提交 `role`、`enabled` 中至少一项。角色为 `student`、`teacher` 或 `admin`，状态为布尔值。成功返回更新后的公开账号字段。 |
| `PUT /campusai/profile/password` | 学生、教师、管理员提交 `oldPassword` 和 `newPassword`。公开演示的固定账号除外。 |
| `POST /campusai/admin/teachers` | 管理员提交 `username`、`nickName`、`password`。创建成功后教师可直接登录。 |
| `PUT /campusai/admin/users/{userId}/password` | 管理员提交 `newPassword`，仅可重置其他可管理账号。不会启用已停用的用户。 |

注册账号原有 ID、昵称和密码哈希保存在 `campus_account`。`campus_account_access` 保存后台维护的角色、启用状态和会话版本。已有账号在没有对应权限行时按启用的学生账号处理。配置账号显示为 `managed=false`。尝试修改配置账号、修改自身角色或启用状态、禁用仍负责课程的教师，或移除其教师角色，返回业务 `409`。先通过课程维护接口改派教师，再修改账号。角色或启用状态实际变更后，原令牌失效，重新启用需要重新登录。D 使用 `managed` 决定账号能否通过管理界面编辑，个人信息仍用 `/campusai/profile`。

## 迁移与验收

账号权限表和问答历史表已纳入 [H2/MySQL 基线](../backend/src/main/resources/schema.sql) 与 [PostgreSQL 基线](../backend/src/main/resources/db/postgresql/schema.sql)。已部署的联调库沿用现有数据库结构。重复初始化的账号保留检查见后端账户测试。

在本地 Windows PowerShell 的仓库根目录运行 `mvn.cmd -f backend/pom.xml test`。联调记录提交 ID、环境、课程 ID、资料 ID、版本与预期业务码。C、D、E、F 使用同一提交验收以下操作。

- 学生在两个客户端查到同一条问答和反馈。另一名学生查详情或投票返回 `404`。
- 负责教师可查当前课程，非负责教师查询返回 `404`。学生调用管理接口返回 `403`。
- 模型超时仍可核对相关原文。无依据和模型超时在界面上可区分。
- 教师发布资料后学生可读，教师下架后原件、预览和引用失效，历史详情显示来源已变更。
- 禁用账号后旧令牌返回 `401`，重新启用后旧令牌仍不可用。重新登录后按新角色授权。
