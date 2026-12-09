# 陈用礼 B 第三周交接与练习接口教学

## 完成情况

教师可以维护本课程的单选题和判断题，学生可以按课程或章节取题，在服务端提交答案，随后查看成绩、逐题解析、练习历史和当前错题。教师可以核对自己课程的学生成绩。学生端和教师后台的页面接入分别由 C 和 D 完成。

```mermaid
flowchart LR
    T[教师维护题目] --> Q[课程题库]
    Q --> P[学生取题并取得练习编号]
    P --> S[保存本次题目与答案副本]
    S --> A[学生提交全部选项]
    A --> G[按副本判分并保存成绩]
    G --> H[学生查看历史和当前错题]
    G --> R[教师核对本课程成绩]
```

## 用一道题走完取题和判分

在仓库根目录按运行指南启动后端。以下 PowerShell 示例使用本机第 1 门课程和章节 101。将各账号登录密码分别放入当前会话的 `CAMPUSAI_TEACHER_PASSWORD` 和 `CAMPUSAI_STUDENT_PASSWORD`。示例使用新初始化的 H2 数据库，默认学生 `student` 已加入第 1 门课程。

```powershell
$base = 'http://127.0.0.1:8080'
function Get-CampusHeaders($user, $password) {
    $login = Invoke-RestMethod "$base/login" -Method Post -ContentType 'application/json' -Body (@{username=$user; password=$password} | ConvertTo-Json)
    if ($login.code -ne 200) { throw $login.msg }
    @{Authorization="Bearer $($login.token)"}
}
$teacher = Get-CampusHeaders teacher $env:CAMPUSAI_TEACHER_PASSWORD
$student = Get-CampusHeaders student $env:CAMPUSAI_STUDENT_PASSWORD
$course = "$base/campusai/courses/1"
$form = @{chapterId=101; type='single'; prompt='一个字节有几个比特？'; options=@('4','8','16'); correct=1; explanation='一个字节等于八个比特。'}
$saved = Invoke-RestMethod "$course/questions" -Method Post -Headers $teacher -ContentType 'application/json; charset=utf-8' -Body ($form | ConvertTo-Json)
if ($saved.code -ne 200) { throw $saved.msg }
$issued = Invoke-RestMethod "$course/practice?chapterId=101" -Headers $student
if ($issued.code -ne 200) { throw $issued.msg }
$issued.data.questions
$answers = @{}
$answers[$saved.data.id] = 1
$body = @{practiceId=$issued.data.id; answers=$answers} | ConvertTo-Json
$result = Invoke-RestMethod "$course/practice-attempts" -Method Post -Headers $student -ContentType 'application/json' -Body $body
if ($result.code -ne 200) { throw $result.msg }
$result.data
```

例中只有一道题，选择第二个选项时 `correct=1`、`total=1`、`score=100`。若章节已有多道题，须为返回的每个题号填写一个选项下标。重复发送同一个 `practiceId` 可取回首次提交的成绩。重新练习时重新取题，会得到新的编号。

## C 和 D 使用的接口

以下路径均以 `/campusai` 开头，请求携带登录返回的 Bearer token。响应沿用仓库的 `code/msg/data` 约定，客户端同时检查 HTTP 状态和业务码。

| 使用者 | 方法及路径 | 请求和结果 |
| --- | --- | --- |
| 负责教师、管理员 | `GET /courses/{course}/questions` | 维护列表。每项含 `id/chapterId/chapterTitle/content`，`content` 内含参考答案与解析 |
| 负责教师、管理员 | `POST /courses/{course}/questions`、`PUT /courses/{course}/questions/{id}` | 新建和整题替换共用示例中的请求体。可省略 `chapterId`、`explanation`。题型为 `single` 或 `boolean`，判断题传两个选项，`correct` 是从零开始的整数下标 |
| 负责教师、管理员 | `DELETE /courses/{course}/questions/{id}` | 删除题库条目。成功返回 `code=200`。已发出的练习保留当时的题干、选项、答案及解析 |
| 已选课学生 | `GET /courses/{course}/practice?chapterId=101` | 省略章节时返回全课题目。响应为 `id/courseId/chapter/questions`，每道题仅含 `id/type/prompt/options`。空题库返回 `id=null` 和空列表 |
| 本次取题的学生 | `POST /courses/{course}/practice-attempts` | 提交 `practiceId` 和题号到整数下标的 `answers`。结果含 `id/courseId/courseName/chapterId/chapterTitle/studentUsername/createdAt/correct/total/score/items`。时间为 Unix 毫秒，成绩为四舍五入的百分制整数 |
| 学生本人 | `GET /practice-attempts?courseId=1` | 按提交时间倒序返回练习历史。省略课程时查询本人当前可见课程。`items` 保留每题的 `id/prompt/options/chapterTitles/selected/correct/isCorrect/explanation` |
| 学生本人 | `GET /wrong-questions?courseId=1` | 返回 `key/item/attempt`。每题取最近提交的结果，再次答对后从当前错题中移除，历史作答仍可查 |
| 负责教师、管理员 | `GET /courses/{course}/practice-attempts` | 返回本课程所有已提交记录及学生账号。可用题号、选项和作答结果逐题复核 |

未登录为 401，角色不符为 403，课程、章节、练习归属不符为 404，首次提交缺题、多题、下标越界或使用小数为 400。提交在同一数据库事务内完成。两次请求同时提交同一练习时，服务端锁定该练习，首次成功后的请求读取已保存的结果。

## 统计定义与数据

`campus_question` 保存当前题库。`campus_practice` 每行对应一次取题，首次成功提交时填写 `submitted_at` 与 `correct_count`，该行即本次学习记录。`campus_practice_item` 保存各题副本、正确项和学生选项。数据库变更见 `backend/src/main/resources/db/migration/V20261209__course_practice.sql`，默认与 PostgreSQL 配置均在启动时执行。

B 采用 F 在 `docs/f-acceptance/gates.md` 中给出的统计定义。按课程和北京时间筛选，时间范围含起点、不含终点。练习正确率用已提交记录的正确题数之和除以题数之和，分母为零时显示“暂无数据”。课程访问按有效进入事件 ID 去重，热门问题在同一课程内去除首尾空白、合并连续空白后按文本计数。失败请求不计入。访问、热门问题及统计展示接口列入第四周。

## 复验与协作

```powershell
mvn.cmd -f backend/pom.xml package
python scripts/verify-b-week3.py
```

Python 脚本以临时账号密码和独立 H2 内存库启动刚构建的 JAR，导入 F 的两课 20 题，通过 HTTP 操作，结束时关闭服务。教学示例可用于手动练习，自动复验每次从空库开始。

| 12 月 9 日本机验收 | 结果 |
| --- | --- |
| Maven 后端测试 | 167 项通过，失败、错误和跳过均为 0 |
| F 的 A1、A2、B1 | 3/4、2/3、2/3，成绩分别为 75、67、67。每份并发提交四次，仅有三份成绩，合计 7/10 |
| 两名学生的学习记录 | 对应 F 的 qa_a 和 qa_b，分别有两份和一份成绩。当前错题分别为 CS07、SE03 和 SE07，订正 CS07 后该课错题列表为空 |
| 教师修改、删除题目 | 旧练习按原题判分，新取题反映最新题库 |
| 可见范围和输入 | 学生取题响应隐藏答案与解析。其他教师读取题库、未选课学生取题、代交他人练习、跨课程章节、空答案及非整数选项均被拒绝 |

C 可按接口表将练习和记录页接入后端。D 可用题库维护和课程作答查询完成教师端操作。F 可使用相同的固定作答在共享 PostgreSQL 环境复核。此次验证覆盖本机 HTTP 与 H2，微信实机、教师页面及共享环境由对应成员继续验收。
