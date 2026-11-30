param(
    [string]$Source = 'AI',
    [string]$Summary = '',
    [string]$DataDir = '',
    [switch]$ReadOnly,
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'

$root = if ($DataDir) { [IO.Path]::GetFullPath($DataDir) } else { Split-Path -Parent $PSScriptRoot }
$countFile = Join-Path $root 'ai-adjustments.json'
$logFile = Join-Path $root 'ai-adjustments.log.jsonl'
$lockFile = Join-Path $root 'ai-adjustments.lock'
$utf8 = New-Object System.Text.UTF8Encoding($false)

function Read-Count {
    $data = [ordered]@{
        version = 2
        total = 0
        week = 0
        weekStart = ''
        date = ''
        today = 0
        lastAt = ''
        lastSource = ''
        lastSummary = ''
    }
    if (Test-Path -LiteralPath $countFile) {
        $raw = [IO.File]::ReadAllText($countFile, [Text.Encoding]::UTF8)
        if ($raw.Trim()) {
            $obj = $raw | ConvertFrom-Json -ErrorAction Stop
            foreach ($key in @($data.Keys)) {
                if ($null -ne $obj.$key) { $data[$key] = $obj.$key }
            }
        }
    }
    $data.version = 2
    $data.total = [int]$data.total
    $data.week = [int]$data.week
    $data.today = [int]$data.today
    return $data
}

function Get-TodayCount {
    param($Data, [string]$Today)
    if ([string]$Data.date -eq $Today) { return [int]$Data.today }
    return 0
}

function Get-WeekStart {
    param([datetime]$Now)
    # .NET DayOfWeek: Sunday=0, Monday=1 ... Saturday=6
    $offset = [int]$Now.DayOfWeek
    return $Now.Date.AddDays(-$offset).ToString('yyyy-MM-dd')
}

function Get-WeekCount {
    param($Data, [string]$WeekStart)
    if ([string]$Data.weekStart -eq $WeekStart) { return [int]$Data.week }
    $legacyMonday = ([datetime]::ParseExact($WeekStart, 'yyyy-MM-dd',
        [Globalization.CultureInfo]::InvariantCulture)).AddDays(1).ToString('yyyy-MM-dd')
    if ([string]$Data.weekStart -eq $legacyMonday) { return [int]$Data.week }
    return 0
}

$data = Read-Count
$nowDate = Get-Date
$today = $nowDate.ToString('yyyy-MM-dd')
$weekStart = Get-WeekStart $nowDate
$todayCount = Get-TodayCount $data $today
$weekCount = Get-WeekCount $data $weekStart
# 旧文件没有周计数：用今天的次数作为本周起点，不追认更早的累计。
if (-not [string]$data.weekStart) {
    $weekCount = $todayCount
}

if ($ReadOnly) {
    Write-Output ("AI 调整计数：本周 {0} 次 · 今日 {1} 次" -f $weekCount, $todayCount)
    exit 0
}

if (-not $Summary.Trim()) { $Summary = '-' }
$Source = $Source.Trim()
if (-not $Source) { $Source = 'AI' }
if ($Source.Length -gt 80) { $Source = $Source.Substring(0, 80) }
if ($Summary.Length -gt 300) { $Summary = $Summary.Substring(0, 300) }

$nextWeek = $weekCount + 1
$nextTotal = $nextWeek
$nextToday = $todayCount + 1
$now = (Get-Date).ToString('o')

if ($DryRun) {
    Write-Output ("AI 调整计数（试运行，未写入）：本周 {0} 次 · 今日 {1} 次" -f $nextWeek, $nextToday)
    exit 0
}

$lock = $null
$deadline = (Get-Date).AddSeconds(5)
while (-not $lock) {
    try {
        $lock = [IO.File]::Open($lockFile, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
    } catch {
        if ((Get-Date) -gt $deadline) { throw }
        Start-Sleep -Milliseconds 100
    }
}

try {
    $data = Read-Count
    $nowDate = Get-Date
    $today = $nowDate.ToString('yyyy-MM-dd')
    $weekStart = Get-WeekStart $nowDate
    $todayCount = Get-TodayCount $data $today
    $weekCount = Get-WeekCount $data $weekStart
    if (-not [string]$data.weekStart) { $weekCount = $todayCount }
    $nextWeek = $weekCount + 1
    $nextTotal = $nextWeek
    $nextToday = $todayCount + 1
    $now = $nowDate.ToString('o')

    $next = [ordered]@{
        version = 2
        total = $nextTotal
        week = $nextWeek
        weekStart = $weekStart
        date = $today
        today = $nextToday
        lastAt = $now
        lastSource = $Source
        lastSummary = $Summary
    }
    $json = $next | ConvertTo-Json -Depth 5
    [IO.File]::WriteAllText($countFile, $json + "`r`n", $utf8)

    $entry = [ordered]@{
        at = $now
        source = $Source
        summary = $Summary
        total = $nextTotal
        week = $nextWeek
        weekStart = $weekStart
        today = $nextToday
    } | ConvertTo-Json -Compress
    [IO.File]::AppendAllText($logFile, $entry + "`r`n", $utf8)

    Write-Output ("AI 调整计数：本周 {0} 次 · 今日 {1} 次" -f $nextWeek, $nextToday)
} finally {
    if ($lock) { $lock.Dispose() }
}
