# Instala apenas em um aparelho físico USB autorizado.
param([switch]$Gecko)
$ErrorActionPreference = 'Stop'
$adb = @(
    "$env:ANDROID_HOME\platform-tools\adb.exe",
    "$env:ANDROID_SDK_ROOT\platform-tools\adb.exe",
    "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if (!$adb) { $adb = (Get-Command adb -ErrorAction Stop).Source }
$serial = (& $adb -d get-serialno 2>$null | Select-Object -First 1)
if ($LASTEXITCODE -ne 0 -or !$serial -or $serial -eq 'unknown') {
    throw 'Conecte um único celular via USB e autorize a depuração neste computador.'
}
$abi = (& $adb -s $serial shell getprop ro.product.cpu.abi | Select-Object -First 1).Trim()
if ($abi -notin @('arm64-v8a','armeabi-v7a','x86_64')) { throw "Arquitetura sem APK disponível ($abi)." }
$name = if ($Gecko) { 'Orla' } else { 'Orla-CWS' }
$main = if ($Gecko) { 'br.com.orla.browser/.MainActivity' } else { 'br.com.orla.chromiumapp/com.google.android.apps.chrome.Main' }
if (!$Gecko -and $abi -eq 'armeabi-v7a') { throw 'Orla CWS exige 64 bits. Use -Gecko para ARM de 32 bits.' }
$apk = Join-Path $PSScriptRoot "entrega\1.1\$name-$abi.apk"
if (!(Test-Path -LiteralPath $apk)) { throw "Compile a variante $abi seguindo o README." }
$package = $main.Split('/')[0]
$packages = & $adb -s $serial shell pm list packages $package
if ($LASTEXITCODE -ne 0 -or ($packages -and ($packages -notmatch '^package:'))) {
    throw 'Não foi possível consultar a instalação atual.'
}
$installed = 0L
if ($packages -contains "package:$package") {
    $versionLine = & $adb -s $serial shell dumpsys package $package |
        Select-String -Pattern '^\s*versionCode=(\d+)\b' | Select-Object -First 1
    if ($LASTEXITCODE -ne 0 -or !$versionLine) { throw 'Não foi possível confirmar a versão instalada.' }
    $installed = [long]$versionLine.Matches[0].Groups[1].Value
}
$python = (Get-Command python -CommandType Application -ErrorAction Stop).Source
# No Windows, manter o arquivo aberto para leitura impede troca entre a validação e o envio.
$guard = [IO.File]::Open($apk, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
try {
    & $python -B "$PSScriptRoot\tools\verify_update.py" $apk --package $package --abi $abi --installed-version $installed
    if ($LASTEXITCODE -ne 0) { throw 'O APK não passou na verificação de atualização.' }
    & $adb -s $serial install -r $apk
    if ($LASTEXITCODE -ne 0) { throw 'O Android recusou a instalação. Nenhum dado foi removido pelo script.' }
} finally {
    $guard.Dispose()
}
& $adb -s $serial shell am start -W -n $main | Select-String 'Status|TotalTime|Error'
if ($LASTEXITCODE -ne 0) { throw 'Falha ao abrir o Orla.' }
