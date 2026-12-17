param(
    [string[]]$Tags = @(git tag --list 'v*')
)
$ErrorActionPreference = 'Stop'
$catalog = Join-Path $PSScriptRoot '..\gradle\libs.versions.toml'
$line = Select-String -LiteralPath $catalog -Pattern '^versionName\s*=\s*"(\d+\.\d+\.\d+)"'
$latest = [version]$line.Matches[0].Groups[1].Value
foreach ($tag in $Tags) {
    if ($tag -cmatch '^v(\d{1,3}\.\d{1,3}\.\d{1,5})$') {
        $candidate = [version]$Matches[1]
        if ($candidate -gt $latest) { $latest = $candidate }
    }
}
if ($latest.Major -gt 255 -or $latest.Minor -gt 255 -or $latest.Build -ge 65535) {
    throw 'Next version exceeds Windows Installer limits'
}
'{0}.{1}.{2}' -f $latest.Major, $latest.Minor, ($latest.Build + 1)
