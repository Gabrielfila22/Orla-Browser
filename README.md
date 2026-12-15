# Orla CWS

Android 10 ou superior, 64 bits. O [Orla Gecko](README-Gecko.md) continua separado, com os dados originais.

## Instalação

Use [ARM64](https://github.com/Gabrielfila22/Orla-Browser/releases/download/v1.0.0/Orla-CWS-arm64-v8a.apk) para celular ou [x86_64](https://github.com/Gabrielfila22/Orla-Browser/releases/download/v1.0.0/Orla-CWS-x86_64.apk) para o emulador. Para usar o instalador, salve o APK em `entrega/` com o nome original. Com o celular USB autorizado, execute `./instalar.ps1` no PowerShell. A variante ARM64 ainda precisa de validação em aparelho real.

## Configurações

- **Extensões** — abra a [Chrome Web Store](https://chromewebstore.google.com/), escolha a extensão, toque em **Usar no Chrome** e confira as permissões. No emulador, instalei Dark Reader, uBlock Origin Lite e Bitwarden. Cada instalação nova tem seu próprio perfil.
- **Guia anônima** — abra **⋮ → Nova guia anônima**. Veja o [menu](entrega/CWS/menu.png).
- **DNS** — em **Configurações → Privacidade e segurança → Usar DNS seguro**, selecione o provedor. O [modo automático](entrega/CWS/dns.png) permite usar o DNS atual e pode ficar sem proteção. Nessa seção também há HTTPS, cookies, limpeza de dados e controles WebRTC. Navegação Segura veio desativada.
- **Desktop** — em **Configurações → Configurações de sites → Site para computador**, escolha [Solicitar a versão para computador](entrega/CWS/desktop.png). Ativado no emulador.
- **DevTools** — no computador com ADB autorizado, abra `chrome://inspect/#devices`.

## Reempacotar

Use Python 3.11+, JDK 17+, Android SDK 37.2 e Build Tools 36.0.0. Preserve a chave em `~/.android/orla`. Na raiz, rode `python chromium/build.py` para ARM64 ou `python chromium/build.py --x86_64` para o emulador. Use `./sign.ps1` apenas em máquina sem chave própria. APKs e hashes em [Releases](https://github.com/Gabrielfila22/Orla-Browser/releases/latest).

A variante ARM usa [Titanium 159](https://github.com/jqssun/android-titanium-browser/releases/tag/v159.0.8154.58). A x86 usa o [fork zDProj 158](https://github.com/zDProj/android-titanium-browser-x86_64/releases/tag/v158.0.8127.42). O script confere os hashes, adapta a identidade e assina localmente. O motor e a interface são os dos projetos de origem. Alguns textos citam Titanium. [Licença](chromium/LICENSE-Titanium). Atualizações são manuais. Sem Chrome Sync ou importação automática dos dados do Gecko.

