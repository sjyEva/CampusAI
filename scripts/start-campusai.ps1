#Requires -Version 7.4
param([string]$BackendAddress = '127.0.0.1')

$ErrorActionPreference = 'Stop'

function Get-SupabaseSettings([string]$EnvFile, [string]$DefaultCertificate) {
    if (-not (Test-Path -LiteralPath $EnvFile -PathType Leaf)) {
        throw '缺少仓库根目录的 .env。请复制 .env.example 后填写 Supabase 连接信息。'
    }

    $keys = @('CAMPUSAI_JDBC_URL', 'CAMPUSAI_JDBC_USERNAME')
    $settings = @{}
    $lineNumber = 0
    foreach ($line in Get-Content -LiteralPath $EnvFile -Encoding utf8) {
        $lineNumber++
        if ($line -match '^\s*(#|$)') { continue }
        $key, $value = $line -split '=', 2
        $key = $key.Trim()
        if ($null -eq $value -or $key -notmatch '^[A-Za-z_][A-Za-z0-9_]*$') {
            throw ".env 第 $lineNumber 行应使用 KEY=VALUE 格式。"
        }
        if ($key -eq 'CAMPUSAI_JDBC_PASSWORD') {
            throw '请从 .env 移除 CAMPUSAI_JDBC_PASSWORD，脚本会在启动时提示输入。'
        }
        if ($key -notin $keys) { continue }
        if ($settings.ContainsKey($key)) { throw ".env 重复设置了 $key。" }
        $value = $value.Trim()
        if ($value.StartsWith('"') -or $value.StartsWith("'")) {
            if ($value.Length -lt 2 -or $value[-1] -ne $value[0]) {
                throw ".env 中 $key 的引号未闭合。"
            }
            $value = $value.Substring(1, $value.Length - 2)
        }
        $settings[$key] = $value
    }

    foreach ($key in $keys) {
        if ([string]::IsNullOrWhiteSpace($settings[$key]) -or $settings[$key] -match '[<>]') {
            throw "请在 .env 中填写 $key。"
        }
    }
    $url = $settings.CAMPUSAI_JDBC_URL
    $address = $null
    if (-not $url.StartsWith('jdbc:postgresql://', [StringComparison]::Ordinal) -or
        -not [Uri]::TryCreate($url.Substring(5), [UriKind]::Absolute, [ref]$address) -or
        $address.UserInfo -or $address.Fragment) {
        throw 'CAMPUSAI_JDBC_URL 应为 PostgreSQL JDBC 地址，用户名和密码分别配置。'
    }

    $baseUrl, $query = $url -split '\?', 2
    $parameters = [System.Collections.Generic.List[string]]::new()
    $sslMode = $null
    $certificate = $null
    foreach ($item in ($query -split '&' | Where-Object { $_ })) {
        $name, $value = $item -split '=', 2
        switch ([Uri]::UnescapeDataString($name)) {
            'sslmode' {
                if ($null -ne $sslMode -or $value -cne 'verify-full') {
                    throw 'CAMPUSAI_JDBC_URL 需要一个 sslmode=verify-full 参数。'
                }
                $sslMode = $value
                $parameters.Add('sslmode=verify-full')
            }
            'sslrootcert' {
                if ($null -ne $certificate -or [string]::IsNullOrWhiteSpace($value)) {
                    throw 'CAMPUSAI_JDBC_URL 中的 sslrootcert 应指定一个证书文件。'
                }
                $certificate = [Uri]::UnescapeDataString($value.Replace('+', ' '))
            }
            { $_ -in @('user', 'password', 'sslfactory', 'sslhostnameverifier') } {
                throw 'CAMPUSAI_JDBC_URL 中请移除账号、密码或自定义 TLS 校验参数。'
            }
            default { $parameters.Add($item) }
        }
    }
    if (-not $sslMode) { throw 'CAMPUSAI_JDBC_URL 需要 sslmode=verify-full。' }

    try {
        $certificatePath = if ($null -eq $certificate) { $DefaultCertificate } else {
            [IO.Path]::GetFullPath($certificate, (Split-Path -Parent $EnvFile))
        }
        $certificatePath = (Resolve-Path -LiteralPath $certificatePath).ProviderPath
        if (-not (Test-Path -LiteralPath $certificatePath -PathType Leaf)) { throw 'Invalid certificate file' }
    } catch {
        throw '找不到 Supabase 根证书。请核对 sslrootcert 或仓库中的 backend/deploy/supabase-ca.crt。'
    }
    $parameters.Add('sslrootcert=' + [Uri]::EscapeDataString($certificatePath.Replace('\', '/')))
    return @{
        Url = $baseUrl + '?' + ($parameters -join '&')
        Username = $settings.CAMPUSAI_JDBC_USERNAME
    }
}

function Assert-DevPorts {
    $occupied = @(Get-NetTCPConnection -State Listen | Where-Object LocalPort -in @(8080, 5173))
    if ($occupied) {
        $ports = ($occupied.LocalPort | Sort-Object -Unique) -join ', '
        throw "端口 $ports 已被占用。请先停止使用该端口的服务。"
    }
}

function New-DevJob {
    if (-not ('CampusAiDevJob' -as [type])) {
        Add-Type -TypeDefinition @'
using System;
using System.ComponentModel;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

public static class CampusAiDevJob {
    [StructLayout(LayoutKind.Sequential)]
    private struct BasicLimits {
        public long PerProcessUserTimeLimit, PerJobUserTimeLimit;
        public uint LimitFlags;
        public UIntPtr MinimumWorkingSetSize, MaximumWorkingSetSize;
        public uint ActiveProcessLimit;
        public UIntPtr Affinity;
        public uint PriorityClass, SchedulingClass;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct ExtendedLimits {
        public BasicLimits BasicLimitInformation;
        public ulong ReadOperationCount, WriteOperationCount, OtherOperationCount;
        public ulong ReadTransferCount, WriteTransferCount, OtherTransferCount;
        public UIntPtr ProcessMemoryLimit, JobMemoryLimit, PeakProcessMemoryUsed, PeakJobMemoryUsed;
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern SafeFileHandle CreateJobObjectW(IntPtr attributes, IntPtr name);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool SetInformationJobObject(SafeFileHandle job, int informationClass,
        ref ExtendedLimits limits, uint length);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool AssignProcessToJobObject(SafeFileHandle job, SafeProcessHandle process);

    public static SafeFileHandle Create() {
        const int ExtendedLimitInformation = 9;
        const uint KillOnJobClose = 0x2000;
        var job = CreateJobObjectW(IntPtr.Zero, IntPtr.Zero);
        if (job.IsInvalid) {
            throw new Win32Exception(Marshal.GetLastWin32Error());
        }
        var limits = new ExtendedLimits();
        limits.BasicLimitInformation.LimitFlags = KillOnJobClose;
        if (SetInformationJobObject(job, ExtendedLimitInformation, ref limits,
            (uint)Marshal.SizeOf<ExtendedLimits>())) {
            return job;
        }
        var failure = new Win32Exception(Marshal.GetLastWin32Error());
        job.Dispose();
        throw failure;
    }

    public static void Add(SafeFileHandle job, SafeProcessHandle process) {
        if (!AssignProcessToJobObject(job, process)) {
            throw new Win32Exception(Marshal.GetLastWin32Error());
        }
    }
}
'@
    }
    return [CampusAiDevJob]::Create()
}

function Start-DevProcess([string]$Name, [string]$Executable, [string]$Arguments,
    [string]$Directory, [hashtable]$Environment) {
    $process = $null
    try {
        $process = Start-Process -FilePath $Executable -ArgumentList $Arguments -WorkingDirectory $Directory `
            -Environment $Environment -WindowStyle Hidden -PassThru `
            -RedirectStandardOutput (Join-Path $logDirectory "$Name.stdout.log") `
            -RedirectStandardError (Join-Path $logDirectory "$Name.stderr.log")
    } finally {
        if ($process -and -not $process.HasExited) {
            try {
                [CampusAiDevJob]::Add($job, $process.SafeHandle)
            } catch {
                try {
                    if (-not $process.HasExited) { $process.Kill($true) }
                } finally {
                    $process.Dispose()
                }
                throw
            }
        }
    }
    return $process
}

function Assert-ServicesRunning {
    foreach ($name in $processes.Keys) {
        $process = $processes[$name]
        if ($process.HasExited) {
            throw "$name 已退出（退出码 $($process.ExitCode)）。请查看 $logDirectory 中的 $name 日志。"
        }
    }
}

function Test-ReadyUrl([string]$Url) {
    try {
        return (Invoke-WebRequest -Uri $Url -NoProxy -TimeoutSec 2 -ProgressAction SilentlyContinue).StatusCode -eq 200
    } catch {
        return $false
    }
}

function Wait-ForService([string]$Label, [int]$Seconds, [scriptblock]$IsReady) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    while ($timer.Elapsed.TotalSeconds -lt $Seconds) {
        Assert-ServicesRunning
        if (& $IsReady) { return }
        Start-Sleep -Milliseconds 500
    }
    throw "$Label 等待超时。请查看 $logDirectory 中的日志。"
}

if (-not $IsWindows) { throw '请在 Windows PowerShell 7.4 或更高版本运行此脚本。' }

$repo = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $repo 'backend'
$admin = Join-Path $repo 'admin-web'
$miniapp = Join-Path $repo 'student-miniapp'
$miniappOutput = Join-Path $miniapp 'dist/dev/mp-weixin'
$logDirectory = Join-Path $backend 'target/local-dev'
$backendUrl = "http://${BackendAddress}:8080"
$adminUrl = 'http://127.0.0.1:5173'
$config = Get-SupabaseSettings (Join-Path $repo '.env') (Join-Path $backend 'deploy/supabase-ca.crt')

foreach ($name in @('java.exe', 'mvn.cmd', 'node.exe', 'npm.cmd')) {
    if (-not (Get-Command $name -CommandType Application -ErrorAction SilentlyContinue)) {
        throw "找不到 $name。请按 docs/run-guide.md 配置本地开发环境。"
    }
}
$java = (Get-Command java.exe -CommandType Application -TotalCount 1).Source
$maven = (Get-Command mvn.cmd -CommandType Application -TotalCount 1).Source
$node = (Get-Command node.exe -CommandType Application -TotalCount 1).Source
$viteCli = 'node_modules/vite/bin/vite.js'
$uniCli = 'node_modules/@dcloudio/vite-plugin-uni/bin/uni.js'
foreach ($dependency in @(
    (Join-Path $admin $viteCli),
    (Join-Path $miniapp $uniCli)
)) {
    if (-not (Test-Path -LiteralPath $dependency -PathType Leaf)) {
        throw '缺少前端依赖。请分别在 admin-web 和 student-miniapp 中执行 npm.cmd ci。'
    }
}
Assert-DevPorts

$null = New-Item -Path $logDirectory -ItemType Directory -Force
try {
    $launchLock = [IO.File]::Open(
        (Join-Path $logDirectory 'launch.lock'), [IO.FileMode]::OpenOrCreate,
        [IO.FileAccess]::ReadWrite, [IO.FileShare]::None
    )
} catch [IO.IOException] {
    throw '此工作区已有统一启动脚本正在运行，或启动锁无法打开。'
}

$processes = [ordered]@{}
$job = $null
$withoutDatabase = @{
    CAMPUSAI_JDBC_URL = $null
    CAMPUSAI_JDBC_USERNAME = $null
    CAMPUSAI_JDBC_PASSWORD = $null
}
try {
    $job = New-DevJob
    Write-Host "正在打包后端。启动日志位于 $logDirectory"
    $processes.maven = Start-DevProcess 'maven' $env:ComSpec `
        ('/d /s /c ""{0}" -B -ntp -f pom.xml -DskipTests package"' -f $maven) $backend $withoutDatabase
    while (-not $processes.maven.HasExited) { Start-Sleep -Milliseconds 500 }
    if ($processes.maven.ExitCode -ne 0) {
        throw "后端打包失败（退出码 $($processes.maven.ExitCode)）。请查看 $logDirectory 中的 maven 日志。"
    }
    $processes.maven.Dispose()
    $processes.Remove('maven')
    $jar = 'target/campusai-backend-0.1.0-SNAPSHOT.jar'
    if (-not (Test-Path -LiteralPath (Join-Path $backend $jar) -PathType Leaf)) {
        throw '后端打包完成后未找到可启动的 JAR。'
    }

    Assert-DevPorts
    $backendEnv = @{
        SPRING_PROFILES_ACTIVE = 'postgresql'
        SPRING_SQL_INIT_MODE = 'never'
        CAMPUSAI_ADDRESS = $BackendAddress
        CAMPUSAI_PORT = '8080'
        CAMPUSAI_JDBC_URL = $config.Url
        CAMPUSAI_JDBC_USERNAME = $config.Username
    }
    try {
        $backendEnv.CAMPUSAI_JDBC_PASSWORD = Read-Host 'Supabase 后端数据库角色密码' -MaskInput
        if ([string]::IsNullOrEmpty($backendEnv.CAMPUSAI_JDBC_PASSWORD)) { throw '数据库角色密码不能为空。' }
        $processes.backend = Start-DevProcess 'backend' $java "-jar $jar" $backend $backendEnv
    } finally {
        $backendEnv.Remove('CAMPUSAI_JDBC_PASSWORD')
    }
    Wait-ForService '后端就绪检查' 90 { Test-ReadyUrl "$backendUrl/readyz" }

    # Run the same CLI entry points as the npm scripts under the launcher's job.
    $processes.'admin-web' = Start-DevProcess 'admin-web' $node "$viteCli --port 5173 --strictPort" $admin `
        ($withoutDatabase + @{ CAMPUSAI_BACKEND_URL = $backendUrl })
    $processes.'student-miniapp' = Start-DevProcess 'student-miniapp' $node "$uniCli -p mp-weixin" $miniapp `
        ($withoutDatabase + @{ VITE_CAMPUSAI_API_BASE_URL = $backendUrl; UNI_OUTPUT_DIR = $null })
    Wait-ForService '管理端就绪检查' 60 { Test-ReadyUrl "$adminUrl/api/readyz" }
    Wait-ForService '微信小程序首次编译' 120 {
        (Test-Path -LiteralPath (Join-Path $miniappOutput 'project.config.json') -PathType Leaf) -and
        (Select-String -LiteralPath (Join-Path $logDirectory 'student-miniapp.stdout.log') `
            -Pattern 'DONE\s+Build complete\.' -Quiet)
    }
    Write-Host "后端  $backendUrl"
    Write-Host "管理端  $adminUrl"
    Write-Host "微信小程序持续编译中，请在微信开发者工具导入 $miniappOutput"
    Write-Host '按 Ctrl+C 停止本次启动的服务。'

    while ($true) {
        Assert-ServicesRunning
        Start-Sleep -Seconds 1
    }
} finally {
    try {
        # Closing the job also stops descendants whose launcher has already exited.
        if ($job) { $job.Dispose() }
        foreach ($process in $processes.Values) {
            try {
                $null = $process.WaitForExit(5000)
            } finally {
                $process.Dispose()
            }
        }
    } finally {
        $launchLock.Dispose()
    }
}
