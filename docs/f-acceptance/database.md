# CampusAI 数据关系与数据字典

适用后端见[本轮报告](README.md)。PostgreSQL 的业务表集中在 `campusai`。登录令牌在 Java 进程中保管，重启后需要重新登录。原始文件、解析片段和收藏在数据库中保存。图中的连线均有数据库外键；账号与业务表之间按用户名关联，由应用检查。

```mermaid
erDiagram
    campus_account {
        bigint user_id PK
        varchar username UK
    }
    campus_course ||--o{ campus_course_enrollment : 选课
    campus_course ||--o{ campus_course_chapter : 划分章节
    campus_course ||--o| campus_course_invitation : 签发当前加入码
    campus_course ||--o{ rag_material : 保存资料
    rag_material ||--o{ campus_material_favorite : 被收藏
    rag_material ||--o| rag_material_chapter : 归入章节
    campus_course_chapter ||--o{ rag_material_chapter : 收录资料
    rag_material ||--o{ rag_chunk : 解析出片段
    rag_chunk ||--o| rag_chunk_location : 扩展位置
```

ER 图描述数据之间的关系。例如一门课有多个章节，一份资料最多归入一个章节。账号表的 `username` 对应选课和收藏中的 `student_username`，以及课程中的 `teacher_username`。数据库的主键能唯一标识一行；复合主键同时使用多个字段。

| 表 | 主键、唯一约束与字段用途 |
|---|---|
| campus_account | `user_id` 主键，`username` 唯一；`nickname` 为可选昵称，`password_hash` 为注册用户的密码摘要。预置联调账号的密码来自部署环境。 |
| campus_course | `id` 主键，`course_code` 唯一；`name`、`description` 展示课程，`teacher_username` 指定任课教师。 |
| campus_course_enrollment | `course_id, student_username` 共同唯一。相同学生重复加入同一课程只保留一条记录。 |
| campus_course_chapter | `id` 主键；`course_id` 指向课程，`title` 和 `sort_order` 决定章节标题与顺序。 |
| campus_course_invitation | `course_id` 主键，每课最多一个生效的 `join_code`，代码全表唯一。 |
| rag_material | `id` 主键；`course_id`、`filename` 表示归属与名称。`content` 保存原始字节，`sha256` 校验原件。`parse_status`、`error_message` 记录解析结果，`published` 控制发布。`version` 与 `parser_version` 分别跟踪内容与解析器版本；另有创建、更新时间。 |
| campus_material_favorite | `student_username, material_id` 联合主键。资料删除时数据库级联删除对应收藏。 |
| rag_chunk | `id` 主键；`material_id, version, ordinal` 联合唯一。保存 `text`、PDF 页码 `page_number`、段落起止 `paragraph_start/end` 或标题 `heading`。重新解析时校验版本，防止旧引用指向新内容。 |
| rag_chunk_location | `chunk_id` 兼作主键和片段外键。对演示文稿或表格补充 `slide_number`、`sheet_name`、`cell_range`。PDF、DOCX、TXT 可以没有这行。 |
| rag_material_chapter | `material_id` 主键，`chapter_id` 指向章节；一份资料只能有一条章节归属。服务层核对两者属于同一门课。 |

列类型、长度、空值、默认值和级联规则以[建表 SQL](../../backend/src/main/resources/db/postgresql/schema.sql)为准。题库、作答、错题、持久化问答历史与统计的正式变化由相应模块提交迁移后再纳入此图。当前验收题和预期分数保存在[业务样例](exercise-fixture.json)。
