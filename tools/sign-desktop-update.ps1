# PowerShell 7. The private key is a base64-encoded PKCS#8 RSA key.
param(
    [Parameter(Mandatory)][string]$Msi,
    [string]$PublicKeyFile = "$PSScriptRoot\..\app\desktopApp\src\desktopMain\resources\update-public.der.b64"
)
$ErrorActionPreference = 'Stop'
$path = (Get-Item -LiteralPath $Msi).FullName
$name = Split-Path -Leaf $path
if ($name -cnotmatch '^Nocombro-\d+\.\d+\.\d+\.msi$') { throw 'Unexpected MSI filename' }
$hash = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
$checksum = [Text.Encoding]::ASCII.GetBytes("$hash  $name" + [char]10)
$key = [Security.Cryptography.RSA]::Create()
try {
    $read = 0
    $key.ImportPkcs8PrivateKey([Convert]::FromBase64String($env:NOCOMBRO_UPDATE_KEY), [ref]$read)
    $expected = (Get-Content -Raw -LiteralPath $PublicKeyFile).Trim()
    if ([Convert]::ToBase64String($key.ExportSubjectPublicKeyInfo()) -cne $expected) {
        throw 'Signing key does not match the key embedded in Nocombro'
    }
    $signature = $key.SignData($checksum, [Security.Cryptography.HashAlgorithmName]::SHA256,
        [Security.Cryptography.RSASignaturePadding]::Pkcs1)
    [IO.File]::WriteAllBytes("$path.sha256", $checksum)
    [IO.File]::WriteAllBytes("$path.sig", $signature)
} finally {
    $key.Dispose()
}
