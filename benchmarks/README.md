# Medições no Android

O [resumo](RESULTADOS.md) cobre o AVD OrlaBench37 em `emulator-5560`. As versões foram executadas no Android 37 x86_64 com 4 vCPU, tela de 720 × 1600, densidade 320 e `-gpu auto` (lavapipe nesta máquina). O emulador 37.2.13 aumentou automaticamente a solicitação de 2048 MiB para 4096 MiB. O campo `mem_total_kib` contém o total visível pelo Android. Sem conta ou extensão instalada manualmente. O Chromium contém a extensão integrada Titanium.

## Repetir no Windows

Requer PowerShell 7, Python 3.11+, Android Emulator, ADB e a imagem Google Play x86_64 da API 37.0. O script do AVD escreve apenas em `.work/benchmark/`. Mantenha os APKs originais separados das versões novas. Use dois terminais na raiz do projeto e deixe a máquina sem compilações simultâneas.

```powershell
# Terminal 1
.\tools\start-benchmark.ps1
```

```powershell
# Terminal 2, após o boot
$env:Path = "$env:LOCALAPPDATA\Android\Sdk\platform-tools;$env:Path"
adb -s emulator-5560 shell getprop sys.boot_completed # aguarde 1
adb -s emulator-5560 shell input keyevent 82
adb -s emulator-5560 install -r entrega/Orla-x86_64.apk
adb -s emulator-5560 shell am start -W -n br.com.orla.browser/.MainActivity
python tools/benchmark.py gecko before entrega/Orla-x86_64.apk
```

Antes de cada rodada, feche as páginas de teste antigas e mantenha apenas a aba inicial. Ao trocar de motor, use `adb -s emulator-5560 shell am force-stop` seguido pelo nome do pacote anterior. Após encerrar as páginas, volte ao início do Android antes de fazer a atualização para que o app registre a sessão vazia.

Para a segunda rodada, instale a nova versão com `adb -s emulator-5560 install -r entrega/1.1/Orla-x86_64.apk`, abra a tela inicial e use `python tools/benchmark.py gecko after entrega/1.1/Orla-x86_64.apk`. Para o Chromium troque `gecko` por `cws`, o APK por `Orla-CWS-x86_64.apk` e o componente por `br.com.orla.chromiumapp/com.google.android.apps.chrome.Main`. Dispense a sugestão de notificações. Os relatórios em JSON são substituídos a cada execução com o mesmo motor e rótulo.

## Interpretação

- **Inicialização**. O script confere a identidade do AVD e o SHA-256 do APK. Executa seis lançamentos com `am force-stop` e `am start -W`. Descarta o primeiro e calcula a mediana de cinco `TotalTime` com `LaunchState: COLD`. Esse intervalo termina na exibição da Activity e pode excluir o aquecimento posterior do motor.
- **Página**. Um servidor temporário em loopback via `adb reverse` entrega HTML sem cache, 240 blocos gerados por JavaScript e estilo CSS, sem rede externa. Após uma visita de aquecimento, cinco novas URLs são abertas por intent na mesma sessão. Medimos `loadEventEnd - startTime` e `domContentLoadedEventEnd - startTime` via Navigation Timing. O tempo entre o envio do intent e o retorno do relatório inclui ADB e o sistema. O ensaio não mede sites reais, DNS ou TLS. Um erro de carregamento interrompe a execução.
- **Memória**. Listamos os PIDs com o nome do pacote e seus sufixos (`:` ou `_`) em `ps -A` e somamos o PSS de cada processo via `dumpsys meminfo --local -s` após a última abertura fria e no fim da carga de páginas. Inclui o zygote do app e os renderizadores nativos. O PSS divide proporcionalmente as páginas compartilhadas. Cada leitura é uma única amostra.
- **CPU**. Média de 15 amostras de `top` com intervalo solicitado de 1 s durante a carga de páginas. A primeira leitura cumulativa é descartada. Cada amostra soma todos os processos identificados pelo pacote, incluindo renderizadores. 100% representa um núcleo virtual. A janela inclui tempo ocioso. O agendamento do emulador pode variar.
- **Bateria**. Registramos os valores de `dumpsys battery` nas duas extremidades. A bateria do AVD é simulada e permanece alimentada. O contador virtual não permite estimar consumo real. Para comparar energia é necessário repetir a carga em um celular físico com medição de energia disponível.
- Uma rodada registrada por variante, na ordem antes e depois. Variações não demonstram ganho ou perda de desempenho. Consulte os JSON para ver a dispersão e os hashes SHA-256 dos APKs e do HTML.
