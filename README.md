# Orla Browser 1.1

Os dois aplicativos têm perfis separados e o novo ícone sem texto. [Baixar a versão 1.1 e conferir os hashes](https://github.com/Gabrielfila22/Orla-Browser/releases/tag/v1.1.0).

Para o **Galaxy S23 Ultra**, baixe [Orla Gecko ARM64](https://github.com/Gabrielfila22/Orla-Browser/releases/download/v1.1.0/Orla-arm64-v8a.apk) ou [Orla CWS ARM64 em prévia](https://github.com/Gabrielfila22/Orla-Browser/releases/download/v1.1.0/Orla-CWS-arm64-v8a.apk). Para atualizar, instale sobre o aplicativo correspondente sem desinstalar a versão antiga.

| Aplicativo | Requisitos e recursos | Instalar por USB |
|---|---|---|
| [Orla Gecko](README-Gecko.md) | Android 8+, Orla Core em Rust, extensões Firefox, Keystore | `./instalar.ps1 -Gecko` |
| Orla CWS, prévia | Android 10+, 64 bits, Titanium e Chrome Web Store | `./instalar.ps1` |

Para usar o instalador, salve o APK em `entrega/1.1/` com o nome original. Use `x86_64` no emulador. O instalador requer um celular autorizado, PowerShell, Python 3.11+, JDK e Android SDK com Platform Tools e Build Tools 36.0.0. Ele verifica assinatura, pacote, arquitetura e avanço da versão. Os testes em emulador não validam o hardware ARM.

**Limite da prévia CWS** — o binário de terceiros mantém a inspeção remota disponível e a Navegação Segura veio desativada. Os controles do Orla Core são exclusivos do Gecko. Consulte a [arquitetura](docs/ORLA-CORE.md), a [auditoria](docs/AUDITORIA.md) e as [medições](benchmarks/RESULTADOS.md).

## Configurações do CWS

- **Extensões** — abra a [Chrome Web Store](https://chromewebstore.google.com/), escolha a extensão, toque em **Usar no Chrome** e confira as permissões. Dark Reader, uBlock Origin Lite e Bitwarden foram testados na 1.0. Cada instalação nova tem seu próprio perfil.
- **Guia anônima** — abra **⋮ → Nova guia anônima**. Veja o [menu](entrega/CWS/menu.png).
- **DNS** — em **Configurações → Privacidade e segurança → Usar DNS seguro**, selecione o provedor. O [modo automático](entrega/CWS/dns.png) permite usar o DNS atual e pode ficar sem proteção. Nessa seção também há HTTPS, cookies, limpeza de dados e controles WebRTC. Navegação Segura veio desativada.
- **Desktop** — em **Configurações → Configurações de sites → Site para computador**, escolha [Solicitar a versão para computador](entrega/CWS/desktop.png).
- **DevTools** — no computador com ADB autorizado, abra `chrome://inspect/#devices`.

## Reempacotar o CWS no Windows

Use Python 3.11+, JDK 17+, Android SDK 37.2 e Build Tools 36.0.0. Preserve a chave em `~/.android/orla`. Na raiz, rode `python chromium/build.py` para ARM64 ou `python chromium/build.py --x86_64` para o emulador. Para um fork com chave própria, leia a [nota sobre assinatura](docs/AUDITORIA.md) antes de usar `./sign.ps1`.

A variante ARM usa [Titanium 159](https://github.com/jqssun/android-titanium-browser/releases/tag/v159.0.8154.58). A x86 usa o [fork zDProj 158](https://github.com/zDProj/android-titanium-browser-x86_64/releases/tag/v158.0.8127.42). O script confere os hashes, adapta a identidade e assina localmente. O motor e a interface são os dos projetos de origem. Alguns textos citam Titanium. [Licença](chromium/LICENSE-Titanium). Atualizações são manuais. Sem Chrome Sync ou importação automática dos dados do Gecko.

