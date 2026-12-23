#Requires -Version 7.4
# Windows: pwsh -File ./scripts/start-study-demo.ps1
# Add -VerifyOnly for a bounded smoke test. Ctrl+C stops the foreground demo.
[CmdletBinding()]
param([switch]$UseModel, [switch]$SkipBuild, [switch]$VerifyOnly, [switch]$Stop)
$ErrorActionPreference = 'Stop'
if (-not $IsWindows) { throw '此启动器需要 Windows PowerShell 7.4 或更高版本。' }
if ($VerifyOnly -and $UseModel) { throw '自动复验仅使用本机 H2 和离线检索，请移除 -UseModel。' }
. (Join-Path $PSScriptRoot 'rag-processes.ps1')
$repo = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $repo 'backend'
$web = Join-Path $repo 'student-miniapp'
$target = Join-Path $repo 'target/study-demo'
$stopFile = Join-Path $target 'stop.request'
if ($Stop) {
    if (Test-Path -LiteralPath $target) {
        Set-Content -LiteralPath $stopFile -Value 'stop'
        Write-Host '已请求关闭本机复习演示。'
    }
    return
}
$api = 'http://127.0.0.1:18086'
$h5 = 'http://127.0.0.1:5174'
$studentPassword = [Guid]::NewGuid().ToString('N').Substring(0, 16)
$course = '/campusai/courses/2'
$rag = "$course/rag"
$started = [Collections.Generic.List[object]]::new()

function Get-StudyEnvironment {
    # Do not inherit a shared JDBC configuration, API key, profile or frontend proxy.
    $values = @{}
    foreach ($name in [Environment]::GetEnvironmentVariables().Keys) {
        if ($name -match '^(CAMPUSAI_|SPRING_|VITE_|OPENAI_|DEEPSEEK_|JAVA_TOOL_OPTIONS$|_JAVA_OPTIONS$|JDK_JAVA_OPTIONS$|NODE_OPTIONS$)') {
            $values[$name] = $null
        }
    }
    return $values
}

function Set-StudyModel([hashtable]$Values) {
    $config = Join-Path $env:LOCALAPPDATA 'CampusAI/secrets/model.json'
    if (-not (Test-Path -LiteralPath $config)) { throw '没有本机模型配置。可移除 -UseModel 启动离线演示。' }
    try {
        $model = Get-Content -LiteralPath $config -Raw | ConvertFrom-Json
        $key = ConvertTo-SecureString $model.encryptedApiKey
        try { $Values.CAMPUSAI_MODEL_API_KEY = [Net.NetworkCredential]::new('', $key).Password }
        finally { $key.Dispose() }
        $Values.CAMPUSAI_MODEL_BASE_URL = [string]$model.baseUrl
        $Values.CAMPUSAI_MODEL_NAME = [string]$model.model
        $Values.CAMPUSAI_MODEL_TIMEOUT_SECONDS = [string]$model.timeoutSeconds
        $Values.CAMPUSAI_MODEL_JSON_MODE = ([bool]$model.jsonMode).ToString().ToLowerInvariant()
        $Values.CAMPUSAI_MODEL_DISABLE_THINKING = ([bool]$model.disableThinking).ToString().ToLowerInvariant()
    } catch { throw '无法解密当前 Windows 用户的模型配置。' }
}

function Test-StudyJar([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return $false }
    $zip = $null
    try {
        $zip = [IO.Compression.ZipFile]::OpenRead($Path)
        return $null -ne $zip.GetEntry('BOOT-INF/classes/edu/campusai/CampusAiApplication.class')
    } catch { return $false }
    finally { if ($null -ne $zip) { $zip.Dispose() } }
}

function Start-StudyService($Name, $File, $Arguments, $Directory, [hashtable]$Values, [int]$Port) {
    if (Get-RagListener $Port) { throw "端口 $Port 已占用，原进程保持不变。" }
    try {
        $child = Start-Process -FilePath $File -ArgumentList $Arguments -WorkingDirectory $Directory -Environment $Values -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $target "$Name.log") -RedirectStandardError (Join-Path $target "$Name.error.log")
    } finally { $Values.Clear() }
    $identity = Get-RagProcessIdentity $child.Id
    if (-not $identity) { throw "$Name 启动失败，请查看 $target 下的日志。" }
    $started.Add($identity)
    $deadline = [DateTime]::UtcNow.AddSeconds(120)
    while ([DateTime]::UtcNow -lt $deadline -and -not $child.HasExited) {
        Start-Sleep -Milliseconds 500
        $listener = Get-RagListener $Port
        if (-not $listener) { continue }
        $owned = @($identity) + @(Get-RagStartedChildren $identity)
        if (-not ($owned | Where-Object { $_.Id -eq $listener.Id -and $_.StartedUtcTicks -eq $listener.StartedUtcTicks })) {
            throw "端口 $Port 被其他进程占用，已取消启动。"
        }
        if ($listener.Id -ne $identity.Id) { $started.Add($listener) }
        return $listener
    }
    throw "$Name 未能启动，请查看 $target 下的日志。"
}

function Invoke-StudyApi($Path, $Token, $Body, $Form, $Method = 'POST', $Base = $api) {
    $request = @{ Uri = "$Base$Path"; Method = $Method; TimeoutSec = 90; MaximumRedirection = 0; NoProxy = $true }
    if ($Token) { $request.Headers = @{ Authorization = "Bearer $Token" } }
    if ($null -ne $Body) {
        $request.ContentType = 'application/json; charset=utf-8'
        $request.Body = [Text.Encoding]::UTF8.GetBytes(($Body | ConvertTo-Json -Depth 8 -Compress))
    }
    if ($Form) { $request.Form = $Form }
    $reply = Invoke-RestMethod @request
    if ($reply.code -ne 200) { throw "$Method $Path 返回 $($reply.code) $($reply.msg)" }
    return $reply
}

function Initialize-StudyCourse($Teacher, $Student) {
    # The built-in H2 fixture enrolls student2 in software engineering, course 2.
    $second = (Invoke-StudyApi "$course/chapters" $Teacher @{ title = '测试设计与回归验证'; sortOrder = 2 }).data.id
    $lessons = @(
        @{
            Chapter = 201; Name = '软件需求与验收标准.txt'
            Content = @'
软件需求的验收标准应写明前置条件、触发操作和可观察的预期结果。
功能需求描述系统应提供的行为，例如学生按课程名称搜索讲义。
非功能需求描述行为需要达到的质量约束，例如响应时间、并发量和错误率。
用户故事通常说明角色、目标与收益。故事描述学习需求，验收标准用于判断需求是否满足。
验收示例一。已选课学生输入已发布讲义的完整标题，点击搜索后，列表应显示该讲义与所属章节。
验收示例二。未选课学生请求该讲义时，系统应拒绝访问，响应中不得包含原文片段。
性能验收条件是在固定测试集上以 50 名并发用户持续检索 10 分钟，至少 95% 的请求在 2 秒内完成。
这些数字是本练习设定的验收目标，实际耗时要通过运行测试记录。
'@
        },
        @{
            Chapter = $second; Name = '软件测试与边界值.txt'
            Content = @'
边界值分析通过选择输入范围边界及其相邻值来检查程序是否正确处理临界条件。
等价类划分把预期行为相同的输入归为一组，从各组中选择代表性的测试数据。
假设复习计划允许输入 1 至 14 天的整数，边界值用例可取 0、1、2、13、14、15 天。
其中 1 和 14 应当被接受，0 和 15 应当被拒绝，并且错误输入不应写入计划。
回归测试是在代码发生修改后，重新执行相关测试，确认原有功能仍然符合需求。
修复越界天数后，除了重试失败用例，还要检查合法天数、修改计划和取消操作。
测试用例应记录前置条件、输入、预期结果和实际结果。发现差异时保留复现步骤，再安排修复与复测。
'@
        }
    )
    foreach ($lesson in $lessons) {
        $path = Join-Path $target $lesson.Name
        Set-Content -LiteralPath $path -Value $lesson.Content -Encoding utf8NoBOM
        $draft = (Invoke-StudyApi "$rag/materials" $Teacher -Form @{ file = Get-Item -LiteralPath $path; chapterId = [string]$lesson.Chapter }).data
        if ($draft.parseStatus -ne 'READY') { throw "未能解析 $($lesson.Name)" }
        $null = Invoke-StudyApi "$rag/materials/$($draft.id)/publication" $Teacher @{ published = $true; expectedVersion = $draft.version } -Method PATCH
    }
    $null = Invoke-StudyApi "$course/questions" $Teacher @{
        type = 'single'; chapterId = 201; correct = 1
        prompt = '软件需求的验收标准应写明什么？'
        options = @('界面看起来不错', '前置条件、触发操作和可观察的预期结果', '仅写开发工时')
        explanation = '可验证的条件要让测试人员知道从何种状态开始、执行何种操作、核对何种结果。'
    }
    $practice = (Invoke-StudyApi "$course/practice?chapterId=201" $Student -Method GET).data
    if ($practice.questions.Count -ne 1) { throw '本机练习题初始化异常。' }
    $answers = @{ ($practice.questions[0].id) = 0 }
    $null = Invoke-StudyApi "$course/practice-attempts" $Student @{ practiceId = $practice.id; answers = $answers }
}

function Test-StudyMemory($Student, $Teacher) {
    $endpoint = "$rag/study/memory"
    $current = (Invoke-StudyApi $endpoint $Student @{ action = 'read' }).data
    if ($current.enabled -or $current.items.Count) { throw '新课程的学习记忆应默认关闭。' }
    $current = (Invoke-StudyApi $endpoint $Student @{ action = 'enable'; revision = $current.revision }).data
    $turn = (Invoke-StudyApi "$rag/ask" $Student @{
        question = '我分不清边界值和等价类，喜欢代码示例，每天复习60分钟，下周三考试。'
        requestId = [guid]::NewGuid().ToString(); useMemory = $true
    }).data
    $suggested = (Invoke-StudyApi $endpoint $Student @{
        action = 'extract'; questionId = $turn.questionId; revision = $current.revision
    }).data
    if ($suggested.items.Count -or $suggested.suggestions.Count -ne 4) { throw '记忆候选数量或确认状态有误。' }
    foreach ($s in $suggested.suggestions) {
        $current = (Invoke-StudyApi $endpoint $Student @{
            action = 'save'; kind = $s.kind; text = $s.text; questionId = $s.questionId; revision = $current.revision
        }).data
    }
    $again = (Invoke-StudyApi '/login' -Body @{ username = 'student2'; password = $studentPassword }).token
    $current = (Invoke-StudyApi $endpoint $again @{action='read'}).data
    $plan = (Invoke-StudyApi "$rag/study/plan" $again @{
        days = 3; minutesPerDay = $current.minutesPerDay; useMemory = $true
    }).data
    if ($current.minutesPerDay -ne 60 -or $current.items.Count -ne 4 -or $plan.advice -notmatch '边界值') {
        throw '重新登录后复习计划未读到已确认的难点或时长。'
    }
    $quiz = (Invoke-StudyApi "$rag/study/quiz" $again @{chapterId=201}).data.questions[0]
    foreach ($correct in @($false,$true)) {
        $current = (Invoke-StudyApi $endpoint $again @{
            action='quiz'; revision=$current.revision; topic='验收标准'; correct=$correct
            chunkId=$quiz.source.chunkId; prompt=$quiz.prompt
        }).data
    }
    if ($current.items.Count -ne 5 -or $current.items[0].state -ne 'verified' -or $current.items[0].chapterId -ne 201) {
        throw '同题订正后未正确合并。'
    }
    $current = (Invoke-StudyApi $endpoint $again @{action='clear'; revision=$current.revision}).data
    if ($current.items.Count -or $current.recommendations.Count) { throw '清空后仍有个人记忆。' }
    $null = Invoke-StudyApi $endpoint $again @{action='pause'; revision=$current.revision}
    $weekly = (Invoke-StudyApi "$rag/teaching-weekly" $Teacher @{}).data
    if ($weekly.minPeople -ne 3 -or ($null -eq $weekly.questions -and $weekly.topics.Count)) {
        throw '教师周报未遵循样本展示规则。'
    }
    Write-Host "记忆复验通过，提取 4 条待确认建议、跨登录复习、自测订正、清空和教师周报均已核对。"
}

function Test-StudyReview($Student) {
    $answer = (Invoke-StudyApi "$rag/ask" $Student @{ question = '软件需求的验收标准应写明什么？'; requestId = [guid]::NewGuid().ToString() }).data
    if (-not $answer.questionId -or -not $answer.evidence.Count) { throw '未找到软件需求验收标准依据。' }
    $follow = (Invoke-StudyApi "$rag/ask" $Student @{
        question = '性能验收条件是什么？'; requestId = [guid]::NewGuid().ToString(); parentQuestionId = $answer.questionId
    }).data
    $topics = (Invoke-StudyApi "$rag/study/outline" $Student @{}).data.topics
    $notes = (Invoke-StudyApi "$rag/study/notes" $Student @{ questionId = $answer.questionId }).data.notes
    $quiz = (Invoke-StudyApi "$rag/study/quiz" $Student @{ chapterId = 201 }).data.questions
    $mistakes = (Invoke-StudyApi "$rag/study/mistakes" $Student @{}).data.items
    $detail = (Invoke-StudyApi "$rag/study/mistake" $Student @{ key = $mistakes[0].key }).data
    $plan = (Invoke-StudyApi "$rag/study/plan" $Student @{ days = 3; minutesPerDay = 30 }).data
    if (-not $follow.questionId -or -not $follow.evidence.Count -or -not $notes.Count -or -not $quiz.Count -or
        $mistakes.Count -ne 1 -or -not $detail.analysis -or $plan.days.Count -ne 3 -or
        @($topics.chapterTitle | Sort-Object -Unique).Count -ne 2) {
        throw '复习数据不完整，请核对临时 H2 课程及复习接口。'
    }
    Write-Host "本机复验通过。问答及追问有依据，提纲 $($topics.Count) 条，问答笔记 $($notes.Count) 条，自测 $($quiz.Count) 题，错题解析 $($detail.status)，复习计划 $($plan.days.Count) 天。"
}

$lock = Enter-RagLock $target
try {
    if (Test-Path -LiteralPath $stopFile) { Remove-Item -LiteralPath $stopFile }
    foreach ($port in 18086, 5174) {
        if (Get-RagListener $port) { throw "端口 $port 已占用，原进程保持不变。" }
    }
    if (-not $SkipBuild) {
        Push-Location $backend
        try {
            & .\mvnw.cmd -q '-Dmaven.test.skip=true' package
            if ($LASTEXITCODE) { throw '后端构建失败。' }
        } finally { Pop-Location }
    }
    # Run a private copy so Maven may repackage backend/target during a preview.
    $artifact = Join-Path $backend 'target/campusai-backend-0.1.0-SNAPSHOT.jar'
    $jar = Join-Path $target 'study-runtime.jar'
    if (Test-StudyJar $artifact) {
        Copy-Item -LiteralPath $artifact -Destination $jar -Force
    } elseif (-not $SkipBuild -or -not (Test-StudyJar $jar)) {
        throw '没有找到可执行的 Spring Boot 包。请移除 -SkipBuild 后重新运行。'
    } else {
        Write-Host '当前构建包不可用，使用上次独立保存的本机演示包。'
    }
    $jar = [IO.Path]::GetRelativePath($backend, $jar)
    $uni = 'node_modules/@dcloudio/vite-plugin-uni/bin/uni.js'
    if (-not (Test-Path -LiteralPath (Join-Path $web 'node_modules'))) {
        Push-Location $web
        try {
            & npm.cmd ci --no-audit --no-fund
            if ($LASTEXITCODE) { throw '学生端依赖安装失败。' }
        } finally { Pop-Location }
    }
    if (-not (Test-Path -LiteralPath (Join-Path $web $uni))) { throw '学生端依赖不完整，请检查 student-miniapp/node_modules。' }

    $serverEnv = Get-StudyEnvironment
    $serverEnv.CAMPUSAI_DEV_PASSWORD = $studentPassword
    if ($UseModel) { Set-StudyModel $serverEnv }
    $javaArgs = @(
        '-Dfile.encoding=UTF-8', '-jar', $jar, '--server.address=127.0.0.1', '--server.port=18086',
        '--spring.config.location=classpath:/application.yml', '--spring.profiles.active=study-local',
        '--spring.datasource.url=jdbc:h2:mem:study_demo;MODE=MySQL;DB_CLOSE_DELAY=-1',
        '--spring.datasource.username=sa', '--spring.datasource.password=',
        '--campusai.public-demo=false', '--campusai.rag.study-tools=true', '--campusai.rag.smart-retrieval=true'
    )
    $server = Start-StudyService 'backend' (Get-Command java.exe).Source $javaArgs $backend $serverEnv 18086
    $teacher = (Invoke-StudyApi '/login' -Body @{ username = 'teacher'; password = $studentPassword }).token
    $student = (Invoke-StudyApi '/login' -Body @{ username = 'student2'; password = $studentPassword }).token
    $caps = (Invoke-StudyApi "$rag/capabilities" $student -Method GET).data
    if (-not $caps.studyTools -or $caps.generationConfigured -ne $UseModel.IsPresent) { throw '后端复习或模型开关状态异常。' }
    Initialize-StudyCourse $teacher $student

    $clientEnv = Get-StudyEnvironment
    $clientEnv.CAMPUSAI_BACKEND_URL = $api
    $clientEnv.VITE_CAMPUSAI_API_BASE_URL = '/api'
    $client = Start-StudyService 'student' (Get-Command node.exe).Source @($uni, '-p', 'h5') $web $clientEnv 5174
    $page = Invoke-WebRequest "$h5/" -NoProxy -TimeoutSec 30 -MaximumRedirection 0
    $visible = (Invoke-StudyApi "$rag/materials" $student -Method GET -Base "$h5/api").data
    if ($page.StatusCode -ne 200 -or $visible.Count -ne 2) { throw 'H5 本机代理未能读取两份资料。' }
    if ($VerifyOnly) {
        Test-StudyReview $student
        Test-StudyMemory $student $teacher
    } else {
        Write-Host "学生入口 $h5/#/pages/login/index"
        Write-Host "请用浏览器隐私窗口登录。账号 student2，本次临时密码 $studentPassword"
        Write-Host '进入软件工程 → 智能复习，或在课程问答输入“软件需求的验收标准应写明什么？”'
        if ($UseModel) { Write-Host '当前启用了外接模型。仅使用演示资料和演示问题。' }
        else { Write-Host '当前使用原文检索和资料摘录，未连接外部模型。' }
        Write-Host '按 Ctrl+C 停止两端并释放本次 H2 内存库。'
        while ((Get-RagMatchingProcess $server) -and (Get-RagMatchingProcess $client)) {
            if (Test-Path -LiteralPath $stopFile) { return }
            Start-Sleep -Seconds 1
        }
        throw "服务提前退出，请检查 $target 下的日志。"
    }
} finally {
    if ($serverEnv) { $serverEnv.Clear() }
    try {
        for ($index = $started.Count - 1; $index -ge 0; $index--) { Stop-RagProcess $started[$index] }
    } finally { $lock.Dispose() }
}
