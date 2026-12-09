# 教师后台课程统计接口

负责教师可查本人课程，管理员可查任意课程。携带登录返回的 Bearer token，例如查询第一门课的 12 月 7 日至 13 日全天：

```http
GET /campusai/courses/1/statistics?from=2026-12-07T00:00:00&until=2026-12-14T00:00:00
Authorization: Bearer <token>
```

`from` 和 `until` 均必填。无时区的 ISO 日期时间按北京时间解释，包含起点，排除终点；也可传带时区的 ISO 日期时间（查询参数中的 `+` 编码为 `%2B`）。起止相等返回空统计，结束早于开始返回业务码 400。未登录为 401，学生查询为 403，教师查询其他教师的课程为 404。

第一门课的验收样例在响应 `data` 中返回：

```json
{
  "visitCount": 2,
  "hotQuestions": [{"question": "事务原子性是什么？", "count": 2}],
  "practice": {"submissionCount": 1, "answeredCount": 4, "correctCount": 3, "accuracyPercent": 75.0}
}
```

- **课程访问**。学生进入课程页时调用 `PUT /campusai/courses/{course}/visits/{eventId}`，返回课程详情。每次进入生成新编号，重试沿用原编号；服务端记录首次成功的时间。读取课程列表、资料和历史详情均不计数。访问采集自部署新版本起生效。
- **热门问题**。统计已选课学生成功保存的问答。同一请求的重试共用一条记录。去除问题首尾空白，并把连续空白合并成一个空格，随后按原文精确计数。按次数降序返回，同次数按问题文本排序。服务端正常返回“没有依据”的提问也计数。
- **练习正确率**。`submissionCount` 是成功提交数，`answeredCount` 是作答题数，`correctCount` 是答对题数。`accuracyPercent` 已按百分制换算。后台可用 `accuracyPercent == null ? '暂无数据' : accuracyPercent.toFixed(1) + '%'` 展示。零题返回 `null`，有作答且全错返回 `0`。相同练习的重试只计一次。

两门课程分别查询时，样例访问次数均为 2。第二门课的“什么是集成测试？”有 2 次，“如何理解边界值？”有 1 次。两门课分别答对 3/4 和 4/6；跨课程展示时，合计正确题数和作答题数后计算，得到 7/10（70%）。无记录的范围返回 0 次访问、空热门列表、0 份提交、0 道作答题和 0 道正确题。

在仓库根目录执行 `mvn.cmd -f backend/pom.xml -Dtest=CourseStatisticsTest test` 复验固定北京时间样例及权限。执行 `mvn.cmd -f backend/pom.xml package` 后运行 `python scripts/verify-b-week3.py`，可通过真实取题、并发提交及统计查询再次核对两门课的分子、分母和提交数。
