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
if (!$Gecko -and $abi -eq 'armeabi-v7a') { throw 'Orla CWS exige 64 bits. A versão anterior está disponível com -Gecko.' }
$apk = Join-Path $PSScriptRoot "entrega\$name-$abi.apk"
if (!(Test-Path -LiteralPath $apk)) { throw "Compile a variante $abi seguindo o README." }
& $adb -s $serial install -r $apk
if ($LASTEXITCODE -ne 0) { throw 'O Android recusou a instalação. Nenhum dado foi removido pelo script.' }
& $adb -s $serial shell am start -W -n $main | Select-String 'Status|TotalTime|Error'
if ($LASTEXITCODE -ne 0) { throw 'Falha ao abrir o Orla.' }
