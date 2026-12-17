# Resultados no Android 37 x86_64

Uma rodada por APK no AVD OrlaBench37. Cinco aberturas a frio e cinco páginas locais após aquecimento. CPU média de 15 amostras. RAM em PSS somado por processo. [Método e limites](README.md).

| Motor | Medida | 1.0 | 1.1 | Variação |
|---|---|---:|---:|---:|
| GeckoView | Inicialização · ms | 1481,0 | 1509,0 | +1,9% |
| GeckoView | Página · ms | 121,0 | 121,0 | +0,0% |
| GeckoView | PSS inicial · MiB | 147,3 | 152,1 | +3,3% |
| GeckoView | PSS após páginas · MiB | 349,2 | 361,2 | +3,4% |
| GeckoView | CPU · % de um núcleo | 67,8 | 62,6 | -7,7% |
| GeckoView | APK · MiB | 92,0 | 93,2 | +1,3% |
| Chromium | Inicialização · ms | 2691,0 | 2904,0 | +7,9% |
| Chromium | Página · ms | 205,0 | 165,7 | -19,2% |
| Chromium | PSS inicial · MiB | 296,5 | 294,7 | -0,6% |
| Chromium | PSS após páginas · MiB | 371,6 | 369,4 | -0,6% |
| Chromium | CPU · % de um núcleo | 189,9 | 199,3 | +4,9% |
| Chromium | APK · MiB | 342,5 | 343,5 | +0,3% |

Variação relativa a 1.0. As medições são descritivas e sensíveis à carga do host. Uma rodada não comprova melhoria nem regressão. Os dois ensaios do Chromium ocorreram em inicializações distintas do mesmo emulador, com diferença de 4 KiB na memória total vista pelo Android. A versão 1.1 foi instalada como atualização e reteve histórico de navegação local. A bateria virtual permaneceu em 100% sob alimentação AC. O consumo de energia no aparelho físico ficou sem medição.

Dados brutos em [Gecko 1.0](gecko-before.json), [Gecko 1.1](gecko-after.json), [CWS 1.0](cws-before.json) e [CWS 1.1](cws-after.json).
