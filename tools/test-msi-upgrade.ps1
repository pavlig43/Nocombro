# Run only on a disposable GitHub-hosted Windows runner. Never touch an existing installation.
param(
    [Parameter(Mandatory)][string]$Version
)
$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_ENVIRONMENT -ne 'github-hosted') {
    throw 'This check requires a fresh GitHub-hosted Windows runner.'
}
$product = 'ru.pavlig43.nocombro'
$app = Join-Path $env:ProgramFiles "$product\$product.exe"
$data = Join-Path $env:APPDATA 'Nocombro'
$desktop = [Environment]::GetFolderPath('CommonDesktopDirectory')
$menu = [Environment]::GetFolderPath('CommonPrograms')
$files = @('nocombro.db', 'settings.preferences_pb', 'document.pdf', 'ydb-sa-key.json', 's3.properties')

function Get-NocombroInstallation {
    Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*' |
        Where-Object DisplayName -eq $product
}

function Install-NocombroMsi([string]$Number) {
    $package = (Resolve-Path -LiteralPath "Nocombro-$Number.msi").Path
    $process = Start-Process -FilePath "$env:SystemRoot\System32\msiexec.exe" -WindowStyle Hidden -Wait -PassThru -ArgumentList (
        '/i "' + $package + '" /qn /norestart'
    )
    if ($process.ExitCode -ne 0) { throw "Windows Installer returned $($process.ExitCode)" }
    $installed = @(Get-NocombroInstallation)
    if ($installed.Count -ne 1 -or $installed[0].DisplayVersion -ne $Number) {
        throw "Expected a single installation of $Number"
    }
    foreach ($path in @($app, "$desktop\$product.lnk", "$menu\Nocombro\$product.lnk")) {
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing $path" }
    }
}

if (Test-Path -LiteralPath $app) { throw "Launcher already exists at $app" }
if (Test-Path -LiteralPath $data) { throw "Data folder already exists at $data" }
if (Get-NocombroInstallation) { throw 'Runner already has a registered Nocombro installation' }
Install-NocombroMsi '1.0.0'
New-Item -ItemType Directory -Path $data | Out-Null
foreach ($file in $files) {
    Set-Content -LiteralPath (Join-Path $data $file) -Value $file -NoNewline
}
Install-NocombroMsi $Version
foreach ($file in $files) {
    if ((Get-Content -LiteralPath (Join-Path $data $file) -Raw) -cne $file) { throw "Changed $file" }
}
