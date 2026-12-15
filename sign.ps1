$ErrorActionPreference = 'Stop'
$folder = Join-Path $HOME '.android/orla'
$key = Join-Path $folder 'orla.p12'
$secret = Join-Path $folder 'password'
if (Test-Path $key) { throw "A chave já existe em $key. Preserve-a para atualizações." }
New-Item -ItemType Directory -Force -Path $folder | Out-Null
$bytes = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
[IO.File]::WriteAllText($secret,[Convert]::ToBase64String($bytes))
$keytool = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/keytool.exe' } else { 'keytool.exe' }
& $keytool -genkeypair -keystore $key -storetype PKCS12 -alias orla -keyalg RSA -keysize 3072 -validity 10000 -storepass:file $secret -dname 'CN=Orla, O=Orla Browser, C=BR'
if ($LASTEXITCODE -ne 0) { throw 'Falha ao criar chave.' }
