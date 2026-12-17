$ErrorActionPreference = 'Stop'
$launcher = $env:NOCOMBRO_LAUNCHER
$msi = $env:NOCOMBRO_MSI
$parent = [Diagnostics.Process]::GetProcessById([int]$env:NOCOMBRO_PARENT_PID)
$stream = [IO.File]::Open($msi, 'Open', 'Read', 'Read')
try {
    # Deny changes and deletion until Windows Installer finishes reading the verified file.
    $sha = [Security.Cryptography.SHA256]::Create()
    $hash = [BitConverter]::ToString($sha.ComputeHash($stream)).Replace('-', '')
    $sha.Dispose()
    if ($hash -ne $env:NOCOMBRO_SHA256) { exit 1 }
    [Console]::WriteLine('READY')
    if (-not $parent.WaitForExit(120000)) { throw 'Nocombro did not exit' }
    $arguments = '/i ' + [char]34 + $msi + [char]34 + ' /passive /norestart'
    $result = Start-Process -FilePath (Join-Path $env:SystemRoot 'System32\msiexec.exe') -ArgumentList $arguments -Verb RunAs -Wait -PassThru
    if ($result.ExitCode -notin 0, 1641, 3010) { throw ('Windows Installer ' + $result.ExitCode) }
} catch {
    $message = 'Не удалось установить обновление. ' + $_.Exception.Message
    (New-Object -ComObject WScript.Shell).Popup($message, 0, 'Nocombro', 16) | Out-Null
} finally {
    $stream.Dispose()
    try { Remove-Item -LiteralPath $msi -ErrorAction Stop } catch { Write-Warning $_ }
}
if ($parent.HasExited) {
    try {
        Start-Process -FilePath $launcher -WorkingDirectory (Split-Path -Parent $launcher)
    } catch {
        (New-Object -ComObject WScript.Shell).Popup('Не удалось запустить Nocombro. ' + $_.Exception.Message, 0, 'Nocombro', 16) | Out-Null
    }
}
