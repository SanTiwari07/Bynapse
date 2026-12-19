param(
    [string]$AndroidRoot = (Split-Path -Parent $PSScriptRoot),
    [string]$BuildTools = "$env:LOCALAPPDATA\Android\Sdk\build-tools\37.0.0"
)

# Keep this key for demo updates. The password is protected by Windows DPAPI
# for this user, outside the checkout. No signing material goes into the site.
$ErrorActionPreference = 'Stop'
if ($env:OS -ne 'Windows_NT') { throw 'This signing helper uses Windows DPAPI.' }
$unsigned = (Resolve-Path -LiteralPath (Join-Path $AndroidRoot 'app\build\outputs\apk\demo\app-demo-unsigned.apk')).Path
$out = Join-Path (Split-Path -Parent $PSScriptRoot) 'build\deploy\bynapse-demo.apk'
New-Item -ItemType Directory -Path (Split-Path -Parent $out) -Force | Out-Null
$dir = Join-Path $HOME '.android\bynapse-demo'
New-Item -ItemType Directory -Force -Path $dir | Out-Null
$keystore = Join-Path $dir 'signing.p12'
$vault = Join-Path $dir 'signing.dpapi'
if (!(Test-Path -LiteralPath $vault)) {
    if (Test-Path -LiteralPath $keystore) { throw 'Restore the saved password for this key.' }
    $random = [byte[]]::new(36)
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($random) } finally { $rng.Dispose() }
    $protected = ConvertTo-SecureString -String ([Convert]::ToBase64String($random)) -AsPlainText -Force
    ConvertFrom-SecureString -SecureString $protected | Set-Content -LiteralPath $vault -Encoding ASCII
    [Array]::Clear($random, 0, $random.Length)
}
$password = Get-Content -LiteralPath $vault | ConvertTo-SecureString
try {
    $env:BYNAPSE_SIGN_TEMP = [System.Net.NetworkCredential]::new('', $password).Password
    if (!(Test-Path -LiteralPath $keystore)) {
        & keytool -genkeypair -noprompt -keystore $keystore -alias bynapse-demo -storetype PKCS12 -storepass:env BYNAPSE_SIGN_TEMP -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Bynapse Android Demo'
        if ($LASTEXITCODE) { throw 'Signing key generation failed' }
    }
    & "$BuildTools\apksigner.bat" sign --ks $keystore --ks-key-alias bynapse-demo --ks-pass env:BYNAPSE_SIGN_TEMP --v4-signing-enabled false --out $out $unsigned
    if ($LASTEXITCODE) { throw 'APK signing failed' }
} finally {
    Remove-Item -LiteralPath Env:BYNAPSE_SIGN_TEMP -ErrorAction SilentlyContinue
    $password.Dispose()
}
& "$BuildTools\apksigner.bat" verify --verbose --print-certs $out
if ($LASTEXITCODE) { throw 'APK signature verification failed' }
& "$BuildTools\zipalign.exe" -c -P 16 4 $out
if ($LASTEXITCODE) { throw 'APK alignment check failed' }
$info = & "$BuildTools\aapt.exe" dump badging $out
if ($LASTEXITCODE -or !($info -match "^package: name='com.bynapse.app.demo'") -or ($info -match 'application-debuggable')) {
    throw 'Expected a non-debuggable Bynapse demo.'
}
$info | Where-Object { $_ -match '^(package|sdkVersion|native-code|application-label:|launchable-activity)' }
Get-FileHash -Algorithm SHA256 -LiteralPath $out | Format-List
