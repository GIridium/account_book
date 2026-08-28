[CmdletBinding()]
param(
    [ValidateSet('Scan', 'CreateFixture', 'RemoveFixture')]
    [string]$Mode = 'Scan',
    [string]$LogcatPath
)

$ErrorActionPreference = 'Stop'
$androidRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$fixturePath = Join-Path $androidRoot 'app/build/task24-secret-scan-fixture.log'

if ($Mode -eq 'CreateFixture') {
    $fixtureDirectory = Split-Path $fixturePath -Parent
    if (-not (Test-Path -LiteralPath $fixtureDirectory -PathType Container)) {
        New-Item -ItemType Directory -Path $fixtureDirectory | Out-Null
    }
    [System.IO.File]::WriteAllLines(
        $fixturePath,
        @(
            'TASK24_CONTROLLED_SECRET',
            'TASK24_CONTROLLED_REFRESH',
            'TASK24_CONTROLLED_PASSWORD',
            'TASK24_CONTROLLED_PEPPER',
            'TASK24_CONTROLLED_PASSPHRASE',
            '{"accessToken":"TASK24_CONTROLLED_SECRET","refreshToken":"TASK24_CONTROLLED_REFRESH"}'
        ),
        [System.Text.UTF8Encoding]::new($false)
    )
    Write-Output 'fixture=created'
    exit 0
}

if ($Mode -eq 'RemoveFixture') {
    if (Test-Path -LiteralPath $fixturePath -PathType Leaf) {
        Remove-Item -LiteralPath $fixturePath -Force
    }
    Write-Output 'fixture=removed'
    exit 0
}

$findings = [System.Collections.Generic.List[object]]::new()

function Add-Finding {
    param(
        [string]$Category,
        [string]$Rule,
        [System.IO.FileInfo]$File,
        [int]$Line
    )
    $script:findings.Add([pscustomobject]@{
        Category = $Category
        Rule = $Rule
        Location = "$($File.Extension.TrimStart('.')):$Line"
    })
}

function Test-TextFile {
    param(
        [System.IO.FileInfo]$File,
        [string]$Category,
        [object[]]$Rules
    )
    if (-not $File.Exists -or $File.Length -gt 20MB) { return }
    $lineNumber = 0
    foreach ($line in [System.IO.File]::ReadLines($File.FullName)) {
        $lineNumber += 1
        $lineToScan = if ($Category -like '*source') {
            [System.Text.RegularExpressions.Regex]::Replace($line, '"(?:\\.|[^"\\])*"', '""')
        } else {
            $line
        }
        foreach ($rule in $Rules) {
            if ($lineToScan -match $rule.Pattern) {
                Add-Finding -Category $Category -Rule $rule.Name -File $File -Line $lineNumber
            }
        }
    }
}

$sharedSourceRules = @(
    @{ Name = 'sensitive-log-call'; Pattern = '(?i)(?:android\.util\.)?Log\.(?:v|d|i|w|e|wtf)\s*\([^\r\n]*(?:authorization|bearer|token|password|passphrase|pepper|secret|userId|database\s*path|dbPath|payload|http\s*body)' },
    @{ Name = 'sensitive-console-call'; Pattern = '(?i)(?:println\s*\(|System\.(?:out|err)\.)[^\r\n]*(?:authorization|bearer|token|password|passphrase|pepper|secret|userId|database|payload)' },
    @{ Name = 'raw-exception-output'; Pattern = '(?i)\.printStackTrace\s*\(' }
)
$productionOnlyRules = @(
    @{ Name = 'http-body-or-header-logging'; Pattern = '(?i)HttpLoggingInterceptor|Level\.(?:BODY|HEADERS)' }
)
$outputRules = @(
    @{ Name = 'token-or-credential'; Pattern = '(?i)TASK24_CONTROLLED_(?:SECRET|REFRESH|PASSWORD|PEPPER|PASSPHRASE)|Authorization\s*:\s*Bearer\s+\S+' },
    @{ Name = 'raw-auth-response'; Pattern = '(?i)"(?:accessToken|refreshToken|password|verificationCode)"\s*:\s*"[^"\r\n]+"' },
    @{ Name = 'database-path'; Pattern = '(?i)(?:/data/(?:user|data)/\d+/com\.example\.account_book\.cutover/(?:databases|no_backup)/\S+|[A-Z]:\\[^\r\n<]*account_book_(?:secure|test)\S*)' }
)

$productionRoot = Join-Path $androidRoot 'app/src/main'
$testRoots = @(
    (Join-Path $androidRoot 'app/src/test'),
    (Join-Path $androidRoot 'app/src/androidTest')
)

Get-ChildItem -LiteralPath $productionRoot -Recurse -File -Include '*.kt', '*.xml' | ForEach-Object {
    Test-TextFile -File $_ -Category 'production-source' -Rules ($sharedSourceRules + $productionOnlyRules)
}
$testRoots | Where-Object { Test-Path -LiteralPath $_ -PathType Container } | ForEach-Object {
    Get-ChildItem -LiteralPath $_ -Recurse -File -Include '*.kt', '*.xml' | ForEach-Object {
        Test-TextFile -File $_ -Category 'test-source' -Rules $sharedSourceRules
    }
}

$reportRoots = @(
    (Join-Path $androidRoot 'app/build/test-results'),
    (Join-Path $androidRoot 'app/build/reports/tests'),
    (Join-Path $androidRoot 'app/build/reports/androidTests')
)
$reportRoots | Where-Object { Test-Path -LiteralPath $_ -PathType Container } | ForEach-Object {
    Get-ChildItem -LiteralPath $_ -Recurse -File -Include '*.xml', '*.txt', '*.html' | ForEach-Object {
        Test-TextFile -File $_ -Category 'test-output' -Rules $outputRules
    }
}

if (Test-Path -LiteralPath $fixturePath -PathType Leaf) {
    Test-TextFile -File (Get-Item -LiteralPath $fixturePath) -Category 'controlled-fixture' -Rules $outputRules
}
if ($LogcatPath) {
    $resolvedLogcat = Resolve-Path -LiteralPath $LogcatPath -ErrorAction Stop
    Test-TextFile -File (Get-Item -LiteralPath $resolvedLogcat.Path) -Category 'target-logcat' -Rules $outputRules
}

if ($findings.Count -gt 0) {
    $findings | Sort-Object Category, Rule, Location -Unique | ForEach-Object {
        Write-Output "category=$($_.Category) rule=$($_.Rule) location=$($_.Location)"
    }
    exit 7
}

Write-Output 'sensitive-output-scan=clean'
exit 0
