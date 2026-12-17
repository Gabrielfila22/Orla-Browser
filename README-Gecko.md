# Orla Gecko 1.1

Navegador Android 8+ com [GeckoView 162](https://firefox-source-docs.mozilla.org/mobile/android/geckoview/consumer/geckoview-quick-start.html). Cada aba inicia com User-Agent de desktop e viewport de 980 px. Pesquisa pelo DuckDuckGo.

## Instalar a versão 1.1

Em [Releases](https://github.com/Gabrielfila22/Orla-Browser/releases/tag/v1.1.0), escolha `Orla-arm64-v8a.apk` para celulares ARM64, `Orla-armeabi-v7a.apk` para ARM 32 bits ou `Orla-x86_64.apk` para o emulador. Para o instalador USB, salve em `entrega/1.1/` e execute `./instalar.ps1 -Gecko` no PowerShell. A migração do perfil 1.0 ocorre no aplicativo. A versão anterior não lê os novos arquivos cifrados. Desinstalar pode apagar a chave.

## Recompilar

Use o JBR 25 do Android Studio, SDK 37.2, Build Tools 36.0.0, NDK 29.0.14206865 e Rust 1.98.1 via rustup. Na pasta do projeto, execute no PowerShell 7.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
if (!(Test-Path "$HOME\.android\orla\orla.p12")) { .\sign.ps1 }
rustup target add aarch64-linux-android
.\gradlew.bat assembleRelease -Pabi=arm64-v8a --dependency-verification strict --no-configuration-cache
New-Item -ItemType Directory -Force entrega/1.1 | Out-Null
Copy-Item app/build/outputs/apk/release/app-release.apk entrega/1.1/Orla-arm64-v8a.apk
```

Para outras ABIs, ajuste o alvo Rust, a opção `-Pabi` e o nome do arquivo. Preserve a chave e a senha em `~/.android/orla` em local privado. Atualizações exigem a mesma chave. O instalador verifica o certificado do Orla original. Veja a [auditoria](docs/AUDITORIA.md) para forks.

## Uso e limites

- Em **Extensões**, instale os complementos do Firefox. As instalações novas começam sem extensões.
- A depuração remota fica desativada na versão de produção. Para desenvolvimento, compile `assembleDebug` com a mesma ABI, abra **Menu → DevTools** no aplicativo separado `.dev` e use `about:debugging` no Firefox do computador autorizado.
- Os sites mantêm suas sessões. **Favoritos → Sincronizar** mescla um arquivo JSON escolhido pelo usuário. Títulos e URLs, inclusive excluídos, ficam sem criptografia nesse arquivo.
- Sem Chrome Web Store, Chrome Sync ou Firefox Sync nativo. O último exige [registro OAuth](https://mozilla.github.io/ecosystem-platform/relying-parties/tutorials/integration-with-fxa). Senhas, histórico e abas não são sincronizados. Bitwarden e contas reais não foram validados.

Veja o [Orla Core e seus limites](docs/ORLA-CORE.md) e a [comparação no emulador](benchmarks/RESULTADOS.md).

