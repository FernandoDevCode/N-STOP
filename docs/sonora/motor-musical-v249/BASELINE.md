# Baseline reproduzível · Android v249

**Leitura dos resultados.** As janelas de reprodução foram curtas, sem esperar o fim das músicas. A série mede seleções sucessivas e recuperação, sem certificar audição humana, versão sonora, execução integral ou avanço automático de 30 faixas. O ensaio de equivalência tem denominadores próprios em [Matching](MATCHING.md). Não há “depois” nesta fase.

## Ambiente

| Campo | Condição registrada |
|---|---|
| Referência | `nonstop` em `7097ba132c82880d570a6eb96a0b58313fd00716`, 12/12/2026. Mesma versão declarada no build e no pacote instalado. APK remanescente no diretório de build era v217 e não foi utilizado. |
| Instalação | `com.stash.app.debug`, versionCode 249, `0.9.213-sonora-library-home`, min 26, target 35. SHA-256 do APK instalado antes e depois `8a2a8f3f16a5824fbf5803d38ad058c2ac8d356d987cc664d123eba83ed91dd9`. Não foi feita atestação independente de proveniência do binário por SHA Git. |
| Host | Windows 11 Pro, i5-9400F, 6 processadores lógicos, 16.695.012 KiB visíveis, NVIDIA RTX 5060, driver 621.47. Hipervisor presente e WHPX disponível. AVD Medium_Phone_API_37.0, emulator 37.2.13. |
| AVD | Android 17 API 37 x86_64, 3 CPUs efetivas, 4.006.612 KiB em /proc/meminfo apesar de 2.048 MiB no arquivo de configuração. GPU auto com tradutor OpenGL ES NVIDIA. 1080 × 2400, 420 dpi, 60 Hz. Wi-Fi virtual validado, sem modelagem de latência. Nenhum Xiaomi por ADB. |
| Controle | Sem build nas medições de desempenho. CPU global Windows por diferenças de GetSystemTimes, memória disponível por GlobalMemoryStatusEx. Na série inicial de 76 janelas anteriores à retomada, incluindo pilotos e observações da UI, mediana 57,85%, pico 88,1%, mínimo livre 3.271 MiB. No ensaio de catálogos, 27 janelas, mediana 26,3%, pico 46,9%. Cargas diferentes impedem subtrair diretamente uma bateria da outra. |
| Ferramentas | ADB, logcat com lista de campos permitidos, UI Automator, dumpsys package, media_session, media.audio_flinger, meminfo, gfxinfo, jobscheduler, SQLite em memória, Perfetto v54.0, JDK 21, Kotlin, Gradle, Python 3.14. Sem captura de microfone, gravação de músicas, exportação do banco ou coleta de segredos. |

**Integridade.** Antes, 1.141 linhas em tracks, 1.070 URIs Spotify, 355 IDs YouTube, 299 presentes nas mesmas linhas Spotify, nenhum ISRC, nenhum caminho de áudio ou registro de download. 38 playlists, 1.125 ocorrências e 24 marcas de curtida local. Duas faixas exemplificadas no diagnóstico anterior estavam presentes. Depois dos testes reais, 1.177 linhas e 391 IDs YouTube. O acréscimo de 36 linhas com ID é compatível com a persistência normal das seleções da Busca, inclusive as superadas. Foi preservado, sem limpeza artificial. Permaneceram iguais os totais de URIs Spotify, playlists, ocorrências, curtidas locais, arquivos, fila de downloads, vínculos manuais (0), tags (0) e eventos de escuta (0). Os totais não substituem uma comparação byte a byte. Histórico de consulta, última fila, posição e caches podem mudar pelo uso normal.

A leitura usou `run-as` do próprio Debug para ler somente os bancos necessários, com páginas confirmadas do WAL em memória, duas leituras estáveis e `PRAGMA quick_check`. O banco de sincronização privada não foi usado. Não se desconectou conta nem se alterou rede, volume ou assinatura do app.

## Reprodução e recuperação

| Medida | n | p50 | p95 | Máximo |
|---|---:|---:|---:|---:|
| Busca direta YouTube até o roteamento, série principal | 26 | 775,5 ms | 1.494 ms | 2.388 ms |
| Primeira observação de PLAYING com título novo e esperado | 26 | 2.121,5 ms | 3.282 ms | 4.916 ms |
| Primeira janela com sinal acima de −60 dB após essa observação | 26 | 2.182 ms | 3.298 ms | 4.944 ms |
| Mesma medida de sinal incluindo quatro seleções extras | 30 | 2.226 ms | 3.298 ms | 4.944 ms |
| Seleção musical recusada antes do stream | 4 | 3.166 ms | 3.569 ms | 3.569 ms |
| Vínculo conhecido, apenas roteamento | 2 | 349,5 ms | 404 ms | 404 ms |

p50 é a mediana, p95 usa a posição ceil(0,95 × n) na série ordenada. Com menos de 20 amostras o p95 é o máximo. A janela de roteamento começa no método da Busca. Os outros tempos partem de uma marca do relógio Android antes do comando de toque e incluem trânsito ADB e amostragem a cada ~0,4–0,6 s. O primeiro sinal registrado após PLAYING **não estima o instante exato do primeiro som**. O mixer é do sistema. Exigimos troca do título, PLAYING, ao menos uma saída ativa e dez janelas de 50 ms acima de −60 dB depois de mais 200 ms. Cada um dos 30 vídeos no conjunto ampliado teve entre 13 e 39 janelas. Esses dados são evidência de saída, não confirmação auditiva da gravação nem associação criptográfica ao vídeo. Não computamos o áudio anterior como sucesso.

### Ordem efetiva dos testes

1. **Piloto.** O emulador já estava em `bound 2 slowed`. Top mostrou a faixa convencional de 3:49 e a primeira música abaixo era slowed + reverb de 4:17. O toque na segunda versão chegou a `no_match` com 4.558 ms. Os estágios music, album_detail, music_combined e combined contaram 5, 5, 10 e 10 candidatos acumulados e zero compatíveis. O mixer ficou parado. Dois resultados WEB sucessivos iniciaram áudio. Uma rajada muito curta gerou uma extração observável. Esses pilotos não compõem os 30.
2. **Série principal, mesmo PID.** Pesquisar por digitação, dispensar teclado, tocar o destaque Spotify, abrir YouTube e tocar em ordem os primeiros 7, 7, 6 e 6 vídeos nas respectivas consultas `duality slipknot`, `san quentin nickelback`, `hurts me tory lanez`, `pink floyd time`. Total 4 + 26 = 30. Em todos os destaques o último estágio foi `search_selection/no_match`. Nos três últimos já havia áudio e a sessão manteve o título anterior. Os quatro próximos vídeos tiveram sucesso. Zero bloqueios observados na sequência. Foram quatro falhas naturais, sem injetar erro no provedor.
3. **Extensão.** Mais dois vídeos do último grupo e dois de outra consulta com um vínculo conhecido. Os 30 vídeos da série ampliada passaram o critério de sinal. Houve intervalos entre blocos. Isso não equivale à prova de uma fila avançando sozinha. Em três toques adicionais separados por ~270 ms houve três extrações iniciadas e terminadas, só um roteamento e o último título na sessão.
4. **Controle de recuperação.** Seleção Spotify já validada → nova tentativa pública de San Quentin → mesma seleção válida. Primeira e última deram dois hits de cache por toque, registraram áudio compartilhado sem atribuição da coluna exclusiva e obtiveram novo acesso. O item intermediário falhou antes do stream em 3.341 ms, sem trocar a faixa. No retorno, BUFFERING → PLAYING e posição progredindo. As duas medições de 404 e 295 ms não incluem início de áudio. A segunda repetição usava o mesmo título e ficou fora das latências de troca.
5. **Processo novo.** Após a instrumentação, lançamento COLD, 10.204 ms em `am start -W` (uma observação). O item anterior apareceu pausado no mini-player. Ao retomar, o log registrou cache_hit e vínculo compartilhado sem claim. Saiu de BUFFERING em 13.191 ms de posição para PLAYING observado em 2,85 s de parede, avançando até 22.136 ms. Houve mixer ativo e potência entre −10,1 e −11,9 dB nas três últimas janelas observadas. Não exercita expiração do cache de 24 h, arquivo local ou persistência de extras de duas edições. Diagnóstico de idêntico título e posição não prova o ID acústico.

## Busca e clientes isolados

A instrumentação temporária foi um pacote de testes Android separado. Ela instanciou as classes instaladas `SpotifyWebCatalog` e `YouTubeWebSearchClient`, reutilizando o contexto e o cliente do app. A chamada combinada inicia Spotify e WEB sem aguardar a resposta da primeira. Medimos tempo até o retorno de cada cliente e o conteúdo já mapeado. Ficam de fora o debounce, o agrupamento final, a renderização Compose e o custo de capas na UI. O contexto mantido é o do emulador. Nenhuma nova autenticação.

| Condição | n | p50 | p95 |
|---|---:|---:|---:|
| Spotify sozinho, catálogo aquecido | 11 | 859 ms | 982 ms |
| Spotify com WEB, aquecido | 11 | 779 ms | 979 ms |
| WEB na consulta simultânea, aquecido | 11 | 726 ms | 1.116 ms |
| WEB sozinho, aquecido | 3 | 772 ms | 982 ms |
| Diferença por texto, simultâneo menos isolado | 11 | −114 ms | +220 ms |
| Métrica de primeira resposta em tela, lote inicial de digitação | 7 | 1.100 ms | 1.310 ms |

Foram duas passagens com o mesmo roteiro, alternando a condição de cada termo na segunda passagem. Em 24 chamadas Spotify e 15 WEB não houve erro. Em 9/11 pares aquecidos WEB chegou primeiro. A diferença pareada variou de −246 a +220 ms. **Nenhum ganho causal de latência foi demonstrado com a retirada de WEB.** A mudança elimina uma busca lógica por texto que não chega ao chip. Não se deve vender isso como redução medida de bytes ou de tempo.

Primeiro termo após criação de catálogo no mesmo processo, `bound 2 slowed`, combinado 12.270 ms Spotify e 2.931 ms WEB, isolado 4.815 ms Spotify. Apenas uma observação por condição, combinado primeiro, WebView e caches do SO possivelmente aquecidos na segunda. Não atribuir os 7,5 s ao WEB. No app, em processo novo, a primeira resposta de uma busca de artista levou 2.640 ms. Aos oito segundos o script ainda não encontrou o destaque. Em outra tentativa o indicador foi 1.440 ms. Ambos estão registrados à parte do lote inicial.

### Referência de intenção

O comparador é a resposta do próprio catálogo na mesma sessão e mercado, observada após o parser. O Top do provedor e os dez primeiros títulos da categoria foram registrados para as duas condições. Não há captura de um segundo cliente Spotify autenticado ou prova de igualdade por ID com o aplicativo oficial. Os dois blocos concordaram em 12/12 títulos Top e em 120/120 posições por título de música. Isso mede estabilidade da resposta mapeada. As 12 páginas WEB simultâneas tinham continuação, ignorada pela sessão. O Top do catálogo pode ser artista ou álbum. Não medir a busca de artista por títulos de música.

| Consulta | Top observado | Leitura |
|---|---|---|
| bound 2 slowed | Bound 2 | A segunda música já dizia slowed + reverb. A UI reproduziu o destaque incompatível com a intenção. |
| Duality live | Duality - Live | O destaque atende ao qualificador. |
| Pink Floyd | Artista Pink Floyd | Perfil abriu, retorno manteve texto e destaque sem novo evento de primeira busca. |
| Time remastered | One Moment in Time - Remastered | Remaster presente, título não equivale inequivocamente a Time. |
| The Dark Side of the Moon | Álbum de mesmo nome | Tipo e título atendidos. |
| Björk Jóga, slpiknot duality, 夜に駆ける | Jóga, Duality e 夜に駆ける | Casos de acento, erro de grafia e caracteres japoneses. |
| Hurts Me, San Quentin, Bound 2 | Títulos homônimos | Nome sozinho não resolve crédito ou edição. |
| I Love Music Shekhinah | Álbum I Love Music - Spotify Singles | A música existe no catálogo. Isso não autoriza resolver áudio por semelhança. |

**Chips e navegação.** Na categoria YouTube o primeiro par de textos mudou de impressão local 4b96e10a para 666ea373 ao rolar. Após Músicas → YouTube voltou a 4b96e10a na posição inicial. Não houve novo evento de primeira consulta. O código exige scroll ao início em toda troca. Na entrada do perfil houve cinco pares de `extract-start/end fastOnly=1`, os inícios entre 2.564 e 2.593 ms, sem toque em faixa. Na volta o campo e o destaque reapareceram. Sem paginação real via UI na v249. Não foi medido toque até pixel em chip, nem tempo até a primeira parcial de descoberta.

## Memória e fluidez

As colunas são KiB reportados por `dumpsys meminfo`. Java e Native são os itens da seção App Summary. Não são a soma de todo o heap reservado. Graphics reportou zero, insuficiente para atribuir custo GPU. PSS, RSS e Swap PSS se sobrepõem em conceitos distintos, não devem ser somados.

| Ponto | PSS | RSS | Swap PSS | Java | Native | WebViews |
|---|---:|---:|---:|---:|---:|---:|
| Busca inicial ociosa, processo já usado | 259.444 | 333.148 | 87.510 | 19.444 | 30.404 | 2 |
| Bloco 1 | 317.754 | 401.876 | 85.582 | 29.356 | 59.792 | 2 |
| Bloco 2 | 327.228 | 408.028 | 88.983 | 32.388 | 63.132 | 2 |
| Bloco 3 | 320.383 | 403.776 | 90.222 | 29.780 | 62.680 | 2 |
| Bloco 4 | 337.046 | 420.840 | 90.080 | 32.304 | 72.764 | 2 |
| Antes da navegação | 303.599 | 386.856 | 89.881 | 21.300 | 58.720 | 2 |
| Ciclos 1, 2 e 3, PSS final | 311.301 / 312.684 / 313.189 | 398.924 / 400.524 / 401.384 | 86.465 / 86.365 / 86.229 | 24.680 / 26.008 / 26.508 | 61.064 / 61.664 / 61.756 | 1 |
| Após 8 s em repouso | 313.045 | 401.240 | 86.229 | 26.108 | 62.032 | 1 |

O custo nativo cresceu na sequência e recuou antes da navegação. Dois processos auxiliares WebView associados ao pacote passaram de 49.865 + 179.796 para 49.900 + 85.763 KiB de PSS entre as coletas de pacote antes e depois. Não há base para atribuir cada processo a um cliente individual. Processos diferentes e pressão do SO impedem comparar diretamente a RSS após reabertura. Os quatro LOW_MEMORY históricos do Xiaomi foram em importância 400.

**Frames.** Deltas cumulativos do `gfxinfo` sem limpar estatísticas. Série principal WEB 443/6.064 frames classificados como janky (7,31%). Três ciclos Início, Explorar, Rádio, Biblioteca e Buscar, 60/182 (32,97%), por rota 10/35, 13/44, 13/39, 14/35 e 10/29. Perfil 52/74 em uma entrada e retomada fria 284/577 em uma execução. Não extrapolar de amostras tão curtas. Um quarto ciclo separado no Perfetto, 15 s, trouxe 73 blocos Choreographer#doFrame da thread principal, mediana 14,84 ms, p95 61,31 ms e máximo 108,45 ms. 32 excederam 16,67 ms. Duração de callback não é a métrica de frame apresentado. O custo do host, binder, renderização e rede não está individualmente atribuído.

## Repetição em C e D

1. Fixar SHA, assinatura e pacote. Guardar inventário agregado e verificar fila ociosa. Utilizar o mesmo AVD já autorizado, tela, idioma, rede e conteúdo, sem apagar dados. Registrar adições decorrentes de testes, mantendo a base congelada de matching. Só comparar versões após estabilizar o host.
2. Separar criação de processo, primeira criação de catálogo, cache quente e arquivo local. Não compilar durante a medição. A série original manteve todas as amostras das operações definidas, sem descarte de outliers por latência. Pilotos, atraso de automação e frio são blocos próprios. Não aplicar retroativamente cortes de CPU escolhidos depois da coleta.
3. Antes da repetição, registrar como contaminação build simultâneo, suspensão do host, foco externo, desconexão de ADB ou falha do coletor. Marcar pressão externa se menos de 1 GiB disponível ou CPU acima de 90% por 5 s com processo externo identificado. Guardar o resultado bruto, justificar e repetir o par. Carga do próprio Sonora e falhas de rede/provedor continuam contabilizadas na classe correta.
4. Alternar a ordem das versões e as condições de fonte. Repetir ao menos três blocos por condição, incluindo reinício e expiração simulada, sem limpeza da biblioteca. Usar métricas monotônicas de evento até frame e renderização de áudio nas sondas aprovadas. Distinguir erro de entrada, parsing, ranking, lookup, acesso e Media3. Registrar falhas e cancelamentos além de tempos dos sucessos.
5. O dispositivo físico decide o aceite absoluto. Exigir a sequência mista de 30 com falhas controladas e 30 inícios válidos, avanço automático, repetição rápida, tela bloqueada, offline autorizado, perda e retorno de rede, retomada por comandos Android e conferência auditiva das edições. Repetir a partir do commit integrado para liberar um APK somente quando autorizado.
