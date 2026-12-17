# Dedicated data directory. No snapshots or user AVD data are imported.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$work = Join-Path $root '.work\benchmark'
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$image = 'system-images\android-37.0\google_apis_playstore\x86_64\'
if (!(Test-Path -LiteralPath (Join-Path $sdk ($image + 'system.img')))) {
    throw 'Instale a imagem Google Play x86_64 da API 37.0 no SDK Manager.'
}
$env:ANDROID_HOME = $sdk
$env:ANDROID_AVD_HOME = Join-Path $work 'avd'
$path = Join-Path $env:ANDROID_AVD_HOME 'OrlaBench37.avd'
$adb = Join-Path $sdk 'platform-tools\adb.exe'
if (& $adb devices | Select-String '^emulator-5560\s') { throw 'Porta 5560 em uso.' }
if (!(Test-Path -LiteralPath $path)) {
    New-Item -ItemType Directory -Force -Path $path | Out-Null
    "avd.ini.encoding=UTF-8`npath=$path`ntarget=android-37.0" |
        Set-Content (Join-Path $env:ANDROID_AVD_HOME 'OrlaBench37.ini') -Encoding utf8NoBOM
    @"
AvdId=OrlaBench37
avd.ini.encoding=UTF-8
avd.ini.displayname=OrlaBench37
abi.type=x86_64
hw.cpu.arch=x86_64
hw.cpu.ncore=4
hw.gpu.enabled=yes
hw.gpu.mode=auto
hw.ramSize=2048
hw.keyboard=yes
hw.lcd.density=320
hw.lcd.height=1600
hw.lcd.width=720
hw.battery=yes
hw.mainKeys=no
hw.camera.front=none
hw.camera.back=none
hw.audioInput=no
disk.dataPartition.size=6G
PlayStore.enabled=true
skin.dynamic=yes
skin.name=720x1600
skin.path=720x1600
image.sysdir.1=$image
tag.id=google_apis_playstore
tag.display=Google Play
tag.ids=google_apis_playstore
tag.displaynames=Google Play
target=android-37.0
vm.heapSize=256
"@ | Set-Content (Join-Path $path 'config.ini') -Encoding utf8NoBOM
}
$log = Join-Path $work ("emulator-" + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.log')
& "$sdk\emulator\emulator.exe" -avd OrlaBench37 -port 5560 -gpu auto -memory 2048 -cores 4 -no-snapshot -no-window -no-audio *> $log
