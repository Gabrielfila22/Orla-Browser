# Orla 1.0

Navegador Android 8+ com [GeckoView 162](https://firefox-source-docs.mozilla.org/mobile/android/geckoview/consumer/geckoview-quick-start.html). Cada aba inicia com User-Agent de desktop e viewport de 980 px. Pesquisa pelo DuckDuckGo.

## Instalar a versão anterior

Em [Releases](https://github.com/Gabrielfila22/Orla-Browser/releases/latest), escolha `Orla-arm64-v8a.apk` para celulares ARM64, `Orla-armeabi-v7a.apk` para ARM 32 bits ou `Orla-x86_64.apk` para o emulador. Com um celular USB autorizado, execute `./instalar.ps1 -Gecko` no PowerShell.

## Recompilar

Use o JBR 25 do Android Studio, SDK 37.2 e Build Tools 36.0.0. Não é necessário NDK. Na pasta do projeto, execute estes comandos no PowerShell.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
if (!(Test-Path "$HOME\.android\orla\orla.p12")) { .\sign.ps1 }
.\gradlew.bat assembleRelease -Pabi=arm64-v8a
```

Saída em `app/build/outputs/apk/release/app-release.apk`. Troque a ABI conforme necessário. Preserve a chave e a senha em `~/.android/orla` em local privado. Atualizações exigem a mesma chave.

## Uso e limites

- Em **Extensões**, instale os complementos do Firefox. No emulador já estão ativos uBlock Origin, Dark Reader e ClearURLs. As instalações novas começam sem extensões.
- Em **Menu → DevTools**, ative a depuração e abra `about:debugging` no Firefox do computador com ADB autorizado. Está ativa no emulador. Desative após usar.
- Os sites mantêm suas sessões. **Favoritos → Sincronizar** mescla um arquivo JSON escolhido pelo usuário. Títulos e URLs, inclusive excluídos, ficam sem criptografia nesse arquivo.
- Sem Chrome Web Store, Chrome Sync ou Firefox Sync nativo. O último exige [registro OAuth](https://mozilla.github.io/ecosystem-platform/relying-parties/tutorials/integration-with-fxa). Senhas, histórico e abas não são sincronizados. Bitwarden e contas reais não foram validados.

No emulador x86_64, a versão final mediu 92 MiB e abriu em 1.409 ms na mediana de cinco testes a frio.

