# Orla 1.1 · credenciais, conexões e atualizações

Revisão estática de 17/12/2026. Escopo do código próprio em Java, Rust, Gradle, Python e PowerShell e da configuração de distribuição. Os binários de terceiros, perfis do navegador, extensões e tráfego real precisam de análise separada.

## Credenciais e armazenamento

- A busca por chaves privadas, credenciais embutidas em URLs, tokens GitHub, padrões AWS, Google e Slack e atribuições literais de segredo não encontrou correspondências no código revisado. Não há arquivos de chave, keystore ou .env entre os arquivos versionados examinados. Esse teste não cobre o histórico Git nem garante ausência de segredos.
- No computador de assinatura, `sign.ps1` cria `~/.android/orla/orla.p12` e `~/.android/orla/password`. A senha é recuperável como texto. **Quem ler ambos poderá assinar APKs.** Restrinja as permissões do diretório, mantenha uma cópia de segurança separada e nunca publique esses arquivos. O Android Keystore do aplicativo não protege a chave de assinatura no computador.
- No Gecko, `SecureStore.java` usa Android Keystore e AES-GCM para abas normais, bloqueios persistidos por origem e favoritos locais. As preferências de tema e DNS ficam fora desse armazenamento. Cookies, dados de sites, logins no motor e segredos de extensões usam o armazenamento de cada motor. O arquivo compartilhado de favoritos permanece JSON legível e pode incluir URLs removidas e parâmetros sensíveis.
- `WebPrompts.java` repassa as credenciais do diálogo HTTP ao Gecko em memória. O caminho de autenticação exige origem HTTPS e recusa sub-recursos de outra origem. A senha passa por uma string Java sem garantia de apagamento imediato. Não foram usadas senhas reais nesta revisão.

## Destinos identificados

| Destino | Uso e dados que podem sair do dispositivo |
|---|---|
| `duckduckgo.com` | O Gecko envia o texto submetido como busca. O URL da consulta pode conter informação pessoal. |
| `addons.mozilla.org` | Instalação de XPI por identificador. A atualização passa pelo controlador do motor. URLs finais e permissões dependem do complemento. |
| `cloudflare-dns.com/dns-query`, `dns.quad9.net/dns-query` | Opções de DNS sobre HTTPS no Gecko. O provedor selecionado recebe consultas DNS. O modo padrão usa a resolução do sistema. Não houve teste de vazamento em rede física. |
| Serviços do motor, sites, extensões e provedores de documentos Android | Podem fazer consultas externas próprias. O Gecko solicita proteção contra rastreadores, listas de sites perigosos e desativação de várias preferências de telemetria. A aplicação efetiva exige verificação de tráfego. A exportação para nuvem usa o provedor escolhido pelo usuário. |
| `chromewebstore.google.com` e outros serviços Titanium | Instalação de complementos no CWS. A troca de nome e ícone não altera as políticas de rede do Chromium. O perfil CWS tem controles próprios de DNS, WebRTC, telemetria e navegação segura. |
| `services.gradle.org`, Google Maven, Maven Central, Gradle Plugin Portal e `maven.mozilla.org` | Obtenção do Gradle, plugins e dependências da variante Gecko. O módulo Rust é chamado pelo Gradle com `--locked --offline`. A instalação das ferramentas e a atualização de bases de auditoria podem exigir rede. |
| `github.com` e CDN de releases | Download das duas bases Titanium para o empacotamento. A verificação de APK pronto funciona localmente. |
| `127.0.0.1` | Servidor de páginas sintéticas do benchmark. |

Essa lista não é uma lista de permissão de rede. Para medir tráfego, use perfis limpos em aparelho de teste, compare inicialização, espera, visita a página controlada e instalação de cada extensão isoladamente. Registre domínios e volumes separando os processos do sistema. Não compartilhe cookies, identificadores nem o conteúdo das requisições.

## Cadeia de confiança

O arquivo [verification-metadata.xml](../gradle/verification-metadata.xml) registra SHA-256 de dependências Gradle. Checksums gerados do primeiro download exigem revisão de procedência independente. Assinaturas PGP não são verificadas nessa configuração. O SHA-256 do arquivo local `gradle-wrapper.jar` conferiu com [o valor publicado para 9.7.1](https://services.gradle.org/distributions/gradle-9.7.1-wrapper.jar.sha256). Para trocar versões, compare os hashes com a origem antes de aceitar alterações no arquivo. Consulte a [documentação de verificação do Gradle](https://docs.gradle.org/current/userguide/dependency_verification.html).

[chromium/build.py](../chromium/build.py) fixa URL, SHA-256 e certificado das versões [Titanium ARM64](https://github.com/jqssun/android-titanium-browser/releases/tag/v159.0.8154.58) e [zDProj x86_64](https://github.com/zDProj/android-titanium-browser-x86_64/releases/tag/v158.0.8127.42). Os certificados foram identificados nos artefatos de referência, sem atestado independente da identidade dos autores. O script verifica novamente o APK assinado antes de movê-lo para `entrega/1.1`. Cada motor mantém seus próprios arquivos DEX e bibliotecas nativas. A verificação de assinatura não atesta as políticas internas do navegador.

[instalar.ps1](../instalar.ps1) consulta o pacote instalado via USB e chama [verify_update.py](../tools/verify_update.py). Exige Python 3.11+, Java e Android Build Tools 36.0.0. O verificador executa [apksigner](https://developer.android.com/tools/apksigner), exige um signatário conhecido, esquema v2 ou superior, pacote e ABI esperados, ausência da marca Android de depuração e [versionCode](https://developer.android.com/studio/publish/versioning) superior ao instalado. O piso inicial é 2 no Gecko, 815405875 no CWS ARM64 e 812704280 no CWS x86_64. APKs universais e rotações de chave não previstas são recusados. A ausência de `android:debuggable` não exclui DevTools internos do CWS.

Exemplo para atualizar do Gecko 1.0 ARM64 e executar os testes na raiz do projeto.

```powershell
python -B tools/verify_update.py entrega/1.1/Orla-arm64-v8a.apk --package br.com.orla.browser --abi arm64-v8a --installed-version 1
python -B -m unittest tools.test_verify_update
```

Use o script e o certificado de referência de uma cópia confiável do repositório. A conferência adicional vale para o fluxo via script. Instalação manual, extensões e atualização automática de componentes do motor não passam por esse código.

### Assinatura em um fork

O APK de outra chave não serve como atualização do Orla já instalado. Em um fork independente, gere uma chave com `./sign.ps1` apenas se ainda não tiver uma. Obtenha o SHA-256 do certificado local com o comando abaixo. No código do fork, fixe os 64 caracteres hexadecimais em minúsculas e sem separadores em `ORLA_CERT` de `tools/verify_update.py`. Confira esse valor antes de reempacotar o CWS ou executar o instalador. Preserve as referências dos certificados do Titanium.

```powershell
& "$env:JAVA_HOME/bin/keytool.exe" -list -v -keystore "$HOME/.android/orla/orla.p12" -storepass:file "$HOME/.android/orla/password" -alias orla | Select-String SHA256
```
