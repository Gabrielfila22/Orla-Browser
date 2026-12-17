# Orla Core 1.1

## Limites de integração

O app Gecko é compilado do código Java deste repositório. O módulo Rust decide sobre entradas já analisadas, solicitações de permissões e suspensão de abas. O Android cuida do ciclo de vida, da persistência, da criptografia e dos diálogos. O GeckoView continua responsável por páginas, TLS, processos, cookies, WebExtensions e listas de proteção.

O pacote CWS é uma adaptação do APK Titanium. O empacotador verifica origem e assinatura, troca a identidade visual e assina novamente. DEX, bibliotecas nativas e controles internos permanecem sob o controle do Titanium. A versão CWS é uma prévia de compatibilidade. A política JNI, a criptografia de dados do aplicativo Gecko e o bloqueio de DevTools do Gecko não se aplicam a ela.

## Etapas

1. Preservar os binários 1.0 e medir os dois aplicativos em um emulador descartável.
2. Compilar a biblioteca Rust para as três arquiteturas Android do Gecko. A interface JNI usa inteiros e os dois argumentos opacos obrigatórios. A política proíbe código inseguro. Apenas os atributos de exportação de símbolos do adaptador exigem a anotação unsafe no Rust 2024.
3. Ao ler a sessão ou os favoritos antigos, salvar um arquivo no diretório privado excluído de backup, reler, autenticar e só então retirar a cópia antiga das preferências. Cada categoria tem chave AES-256-GCM do Android Keystore, IV gerado pelo provedor e contexto autenticado. Em erro de autenticação o aplicativo preserva os dados e bloqueia a gravação. A chave não acompanha exportações.
4. Aplicar controles de navegação e de privacidade no adaptador Gecko e testar com dados locais. Verificar assinatura, identidade e versão antes da instalação.
5. Para levar o núcleo ao Chromium, será necessário um ponto de integração suportado pelo fornecedor ou um build do fork em infraestrutura adequada. Antes de considerar essa variante apta para produção, revisar o código-fonte dos processos, integrar as políticas antes da criação dos perfis e validar em aparelho real que o servidor de inspeção está desligado. Não houve compilação local do Chromium.

## Privacidade no Gecko

- **Aba anônima** usa modo privado e um identificador de contexto aleatório por aba. A janela aplica FLAG_SECURE, o título é ocultado e a aba é excluída do arquivo de restauração. Fechar a aba pede limpeza do contexto. Downloads e compartilhamentos explícitos saem do isolamento. A troca de contexto pode interferir em logins entre abas.
- **Permissões do site** permite bloquear novos pedidos por origem HTTPS e porta. A aba privada herda os bloqueios normais. Regras extras da navegação privada duram até a última aba privada ser fechada. O navegador verifica a aba e a origem antes de perguntar e ao confirmar. Desmarcar remove a regra local. Decisões guardadas pelo motor e permissões do Android têm ciclo próprio. O bloqueio não interrompe chamadas ativas nem revoga armazenamento persistente já concedido.
- **DNS seguro** deixa a escolha do provedor ao usuário. No modo estrito há envio das consultas ao provedor selecionado. Redes com portais cativos, domínios internos, resolução inicial do provedor e exceções do motor exigem avaliação específica. As preferências ICE do WebRTC limitam candidatos locais e interfaces, sem obrigar uso de TURN. O IP público ainda pode aparecer. Não há garantia de anonimato.
- **Proteção do motor** solicita Global Privacy Control, isolamento de cookies, listas antirrastreamento, proteção contra fingerprinting, HTTPS em janelas privadas e Safe Browsing. A efetividade depende das listas e componentes do motor. O filtro de endereço também rejeita autoridades ambíguas ou com credenciais. Ele não identifica todos os golpes.
- **Memória** passa abas ocultas para o estado inativo do Gecko. O processo pode suspender abas com histórico restaurável após 10 min acima de 6 sessões abertas, 2 min acima de 3 em aparelhos de pouca memória ou 30 s acima de 1 sob pressão. Protege abas privadas, ativas, carregando, com sessão de mídia, gravação ou dados de formulário reconhecidos. A restauração usa o estado do Gecko em memória. Estado apenas em JavaScript pode se perder.
- **Dados restantes** incluem perfis internos, caches do motor e preferências gerais. O JSON exportado pelo seletor do Android permanece legível e inclui exclusões. Não envie o arquivo para um local público. Importe antes de remover o aplicativo. A desinstalação pode destruir a chave do Keystore. Uma versão antiga não sabe ler o formato cifrado.

## Reproduzir

Use as instruções de [build Gecko](../README-Gecko.md) com NDK 29.0.14206865 e Rust 1.98.1. No Windows, use PowerShell 7 e o JBR do Android Studio. Configure ANDROID_HOME e JAVA_HOME. Não gere outra chave para atualizar um aparelho já instalado.

```powershell
rustup target add aarch64-linux-android x86_64-linux-android armv7-linux-androideabi
.\gradlew.bat assembleRelease -Pabi=arm64-v8a --dependency-verification strict
.\gradlew.bat connectedDebugAndroidTest -Pabi=x86_64
```

O app de teste usa o sufixo .dev. Para repetir os testes Rust use um toolchain de host com linker e os utilitários cargo-audit e cargo-deny disponíveis no PATH.

```powershell
Set-Location orla-core
cargo test --locked --all-features
cargo clippy --locked --all-features --all-targets -- -D warnings
cargo audit
cargo deny check
cargo build --locked --features host-fuzz
python fuzz.py target/debug/orla_core.dll
Set-Location ..
python -B -m unittest tools.test_verify_update
```

O fuzzing diferencial usa uma semente fixa e entradas de fronteira. Não mede cobertura de caminhos e não executa fuzzing dos motores. O arquivo de verificação do Gradle foi gerado a partir das dependências resolvidas. O hash do AAR GeckoView foi comparado ao publicado pela Mozilla. As demais entradas representam confiança inicial e devem ser revisadas antes de aceitar mudanças.

## Validação local

| Verificação | Resultado e escopo |
|---|---|
| Rust | 3 testes de política, formatação e Clippy com avisos tratados como erros. O teste diferencial passou em 300 mil entradas com semente 1138. |
| Dependências Rust | `cargo audit` usou a base de 1.659 avisos. `cargo deny check` passou. O Cargo.lock só contém o próprio módulo. Essas ferramentas não analisaram o GeckoView ou o Titanium. |
| Android 37 x86_64 | Passaram 15 testes no pacote de desenvolvimento. Oito cobrem migração, autenticação, arquivos ausentes, perda de chave e escritas concorrentes. Sete cobrem política JNI, permissões, endereços, configurações do motor, abas privadas, pressão de memória e restauração de uma página local pelo Gecko. |
| Atualizações | 7 testes em Python passaram. Incluem recusa do APK 1.0 abaixo do piso de versão e de uma cópia truncada. A verificação de metadados também usa casos simulados. |
| Desempenho | [Comparação de APKs assinados no emulador](../benchmarks/RESULTADOS.md) e [protocolo](../benchmarks/README.md). |

O teste de configurações confere valores na API. Não prova bloqueio de ataques reais, ausência de telemetria ou ausência de vazamentos DNS e WebRTC. A simulação de pressão de memória reduz o tempo de espera da aba pelo relógio do teste. Não mede economia no uso cotidiano. Consulte a [auditoria de dados e endpoints](AUDITORIA.md).

### Verificação manual dos APKs x86_64

Na [versão Gecko assinada](../entrega/1.1/Orla.png), o menu de produção não mostrou DevTools e não foi observado socket de inspeção Firefox durante o teste. Na prévia CWS foi observado o socket de inspeção Chromium. Os dois APKs abriram páginas locais no emulador.

Para repetir o teste do Gecko em perfil descartável, inicie `python tools/probe.py`, execute `adb reverse tcp:8897 tcp:8897` e abra `http://127.0.0.1:8897/`. Recarregue após instalar as [extensões](../entrega/1.1/Extensoes.png). Remova o túnel com `adb reverse --remove tcp:8897` e encerre o servidor. O teste observou viewport de 980 px e GPC na página e no cabeçalho HTTP. A coleta ICE sem STUN ou TURN terminou sem candidato local. Não houve inspeção de pacotes DNS.

- uBlock Origin 1.77.4 bloqueou `/ads.bundle.min.js`. Desativar a extensão permitiu o script e reativá-la voltou a bloqueá-lo. `/ads/banner.js` executou nos dois casos.
- Dark Reader 4.9.137 aplicou o tema escuro e inseriu a marca de modo na página.
- ClearURLs 1.28.0 retirou `utm_source=teste` em example.org. A mesma URL manteve o parâmetro com o complemento desativado. Em loopback, o parâmetro permaneceu mesmo com o filtro ativo.
