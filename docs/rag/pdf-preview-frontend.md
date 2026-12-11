# 管理端 PDF 预览交接

教师或管理员在「资料管理」点击 PDF 的「预览」后，先显示首页，阅读其他页时再按需读取原件。此前的 `openPreview` 会调用 `fetchMaterialFile`，等待整份 Blob 返回才创建 iframe。请在 [DocsView.vue](../../admin-web/src/views/DocsView.vue) 为 `kind === 'pdf'` 增加下面的流程。下载按钮仍使用完整附件接口。Office 原版预览、文字预览继续使用各自的入口。

## 点击预览后的请求顺序

所有示例中的 `{base}` 代表管理端同源地址 `/api/campusai/courses/{courseId}/rag/materials/{materialId}`。每个请求都携带当前账号的 Bearer 请求头和资料列表中的版本。令牌只放在请求头里。

1. 为本次打开创建一个 `AbortController` 和一个 `crypto.randomUUID()` 事件编号。请求 `GET {base}/first-page?version=1&eventId={eventId}`。
2. 收到 `200 image/jpeg` 后读取小图 Blob，创建本次弹窗专属的对象 URL，显示「第 1 页」和「阅读全文」。用户只看首页时，到此结束。收到 `204` 表示这个版本目前没有首页图，直接进入原版阅读，历史资料也可以这样打开。
3. 用户选择「阅读全文」或首页图返回 204 时，向 `{base}/file?version=1` 主动发送第一个范围请求，例如 `Range: bytes=0-262143`。如果首页图没有记过访问，在首个范围请求带上同一 `eventId`。重试该请求沿用原编号，后续读取其他范围省略它。每次新的打开使用新编号。
4. 用第一个 `206` 的实际起止位置、总长和字节初始化 PDF.js。显示当前可见页，翻页时再取所需区间。关闭弹窗、切换资料或账号时取消所有请求和渲染任务，销毁 PDF.js loading task，释放首页图对象 URL。迟到的响应只允许更新发起它的那次弹窗。

## 二进制响应怎么读

当前 [request.js](../../admin-web/src/api/request.js) 的 Blob 分支只交付 Blob。[materials.js](../../admin-web/src/api/materials.js) 中请为预览增加保留状态和响应头的读取方式，沿用现有的身份失效跳转、超时提示和用户主动取消逻辑。

软件工程第一章原件为 6,046,511 字节。一次正常的首次范围请求及响应形如

```http
GET {base}/file?version=1 HTTP/1.1
Authorization: Bearer <当前登录令牌>
Range: bytes=0-262143

HTTP/1.1 206 Partial Content
Content-Type: application/pdf
Accept-Ranges: bytes
Content-Range: bytes 0-262143/6046511
Content-Length: 262144
X-Material-Version: 1
```

| 响应 | 前端处理 |
| --- | --- |
| 首页图 `200 image/jpeg` 或 `204` | 成功时显示图片，204 直接进入 PDF.js。权限和版本错误单独处理。 |
| 文件 `206` | 读取 `ArrayBuffer`。核对 `X-Material-Version`、`Content-Range` 的起点/终点/总长、实际字节数。文件末尾可以比请求的结束位置短。 |
| 完整下载 `200 application/octet-stream` | 用于用户主动下载。范围预览意外收到完整附件时取消该响应，提示可下载原件，避免后台继续传输整份文件。 |
| `application/json` | 先读取 `code` 和 `msg`，包括 HTTP 200。401 走现有登录失效流程，403/404 关闭不可访问内容，409 清掉旧图和旧分段，刷新资料列表后让用户重新打开。 |
| HTTP `416` | 当前请求的范围无效或不可满足，响应头 `Content-Range: bytes */总长`。重新核对总长和区间，终止当前错误请求。 |

首个 `206` 已给出总长，正常打开无需先发 `HEAD`。单独需要文件属性时可用 `HEAD {base}/file?version=1`，成功返回 `200`、`Content-Length`、`ETag` 和 `X-Material-Version`，按 HTTP 状态处理错误。范围支持闭合、开放和后缀形式，例如 `bytes=0-65535`、`bytes=262144-`、`bytes=-1024`。阅读器每次只发一个闭合区间。若使用 `If-Range`，沿用服务器返回的强 ETag；验证器不匹配时可能返回完整附件 200，显式指定的旧资料版本仍按业务错误处理。

PDF.js 使用随管理端打包的同版本 `pdfjs-dist` 和 worker。建议通过 `PDFDataRangeTransport(totalLength, initialBytes)` 传入已经拿到的第一个分段，首段大小与 `rangeChunkSize` 保持一致，例如 256 KiB。`requestDataRange(begin, end)` 的 `end` **不包含在请求内**，实际 HTTP 头应为 `bytes=begin-(end-1)`。收到并验证数据后调用 `onDataRange(begin, bytes)`。保留范围加载，同时设置 `disableStream: true` 和 `disableAutoFetch: true`。请求失败时通知弹窗并结束 loading task。建议合并同一弹窗中重复的在途区间请求。[PDF.js 范围传输 API](https://mozilla.github.io/pdf.js/api/draft/module-pdfjsLib-PDFDataRangeTransport.html) · [加载参数](https://mozilla.github.io/pdf.js/api/draft/module-pdfjsLib.html#~DocumentInitParameters)

## 联调验收

后端已用同一份第一章 PDF、真实打包 JAR、临时 PostgreSQL 和 Edge 经 Vite 代理验证。首页图为 1280 × 720、67,485 字节；`Range: bytes=0-65535` 实收 65,536 字节。回环 HTTP 单次完整收图 58.6 ms，取首段 137.4 ms。每条资料查询人为增加 6 秒时，对应约 12 秒和 18 秒。两组数字用于对照后端请求；弹窗首屏时间需在前端接入后单独测量。样本原件 SHA-256 为 `d26eec4f1893b23a060025527257d5ad50302b0c1e40fd45be77c5832007f1be`。

- 用 Edge 打开已生成首页图的第一章 PDF。记录从点击到首页可见的耗时和传输字节数。停在首页时网络面板应只有首页图请求，没有整文件下载。
- 打开一份无首页图的历史 PDF。确认 `204 → 206` 后首页和末页均能显示。翻页请求带相同版本，关闭后停止取段。分别记录普通链路和限速链路的首页时间与实际字节数。
- 用教师账号预览未发布资料。用已选课学生账号验证发布前不可读、发布后可读、下架后再次取段被拒绝。阅读中替换原件，旧版本请求应提示刷新。
- 快速切换两份资料、关闭再打开、退出再登录，检查旧图片、字节和错误不会显示在新弹窗。核对一次学生打开只记一次访问，重试和翻页不增加计数。
- 点击「下载原件」后校验完整文件 SHA-256。已有 Office 预览沿用 `/file-preview`，解析文本分页沿用 `/preview`。本页的两个二进制入口面向 PDF 原版预览。

已有库的安装顺序和历史 PDF 的可选补图流程见[数据库升级说明](../supabase.md#初始化和迁移)。打开弹窗时直接处理 204；补图是管理操作，应由有权限的人员显式触发。
