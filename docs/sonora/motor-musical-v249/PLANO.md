# Plano técnico para aprovação · motor musical do Sonora

**Fase B · referência v249 · 12/12/2026**

A decisão solicitada é aprovar a execução local dos grupos 0 a 7 na fase C, com os testes e limites abaixo. A validação comparativa pertence à fase D. Aprovar o plano não libera recuperação em lote, integração, distribuição ou publicação. [Diagnóstico](DIAGNOSTICO.md) · [Medições](BASELINE.md) · [Matching](MATCHING.md) · [Controles](EXPERIMENTOS.md) · [Requisitos](../../../SONORA_REVISAO_MOTOR_MUSICAL.md).

## Recomendação e sequência

Manter os repositórios, o resolvedor de gravação, a camada de acesso e o player atuais. O catálogo identifica a edição. O vínculo identifica o áudio. A URL concede acesso por tempo limitado. A entrada de fila identifica uma ocorrência. Usar uma chave diferente para cada finalidade e enviar a mesma intenção até o fim de cada rota.

| Ordem | Mudança | Dependência e condição para avançar |
|---|---|---|
| 0 | Proteger os diagnósticos e identificar cada tentativa | Antes de ampliar logs. Uma tentativa só pode ter um desfecho terminal. |
| 1 | Impedir mistura de áudio e conclusões obsoletas | Reproduzir as falhas com controles e inverter suas asserções. Não esperar pela reprodução do relato global. |
| 2 | Preservar evidência e rever equivalência | Comparar individualmente cada mudança no conjunto de desenvolvimento. Manter a decisão conservadora onde faltar prova. |
| 3 | Reusar o vínculo, renovar acesso e restaurar fila | Usa a identidade de 1 e a prova de 2. Testar migração e recuperação antes de generalizar às demais rotas. |
| 4 | Busca por demanda, intenção e estado | A sessão independe do algoritmo de áudio. A seleção consome o contrato comum de 3. |
| 5 | Mensagens e recuperação contextual | Uma única tradução dos desfechos de 0–4 por contexto. |
| 6 | Integridade dos downloads autorizados | Compartilhar identidade de 3, causas de 5 e a evolução de esquema, sem repetir a fila real. |
| 7 | Próxima faixa, descoberta e desempenho | Antecipar só após garantir a identidade. Outras otimizações dependem de medição de causa. |

Antes de editar, conferir novamente a referência canônica e o diff desde a v249. Se houver avanço, confrontar os pontos afetados e repetir a parte do baseline que perdeu comparabilidade. Preservar as mudanças do usuário. A v247 já faz parte dessa base via v248.

## 0 · Tornar as falhas observáveis sem expor a biblioteca

**Problema comprovado.** O contador de resolução não cobre a rota exata. Listas curtas e contagens acumuladas misturam etapas. A referência de primeira resposta pode ser de um chip invisível. Quatro de oito marcadores artificiais sobreviveram ao sanitizador. Não se demonstrou exposição de credenciais reais.

**Mudanças.** Em `PlaybackDiagnosticsLog`, `RecordingResolver`, `SearchViewModel`, `UniversalSearchSession`, `PlayerRepositoryImpl`, `StreamSourceRegistry` e `StashPlaybackService`, propagar um identificador aleatório efêmero de tentativa e outro de geração da consulta. Marcar com relógio monotônico entrada, aceite visual, espera de slot, rede, parser, ranking, primeiro frame útil por fonte, local/vínculo/cache, lookup por estágio, acesso, enfileiramento, buffering, primeiro avanço do áudio e saída. Registrar contagens novas, deduplicadas e motivo de descarte, sem payload. Um evento terminal de sucesso, erro ou cancelamento por operação. Registrar a rota anterior mantida quando uma seleção falhar. Separar tempo interno, tempo de rede e evidência acústica externa.

Em `NetworkModule.kt`, `LogRedaction.kt`, `InnerTubeClient.kt`, `LogcatCapture.kt` e `DiagnosticsBundleBuilder.kt`, permitir apenas evento, fonte, etapa, classe de erro, status, duração e contagens necessárias. Eliminar texto livre, query string, corpo, cabeçalhos, caminhos, IDs persistentes, título e causas encadeadas sensíveis **antes** de logar e novamente na exportação. Manter memória limitada e desativar detalhes fora da medição local.

**Alternativa e risco.** Só ampliar regexes deixaria formatos novos sem proteção. Eventos estruturados podem aumentar trabalho na thread principal. Usar marcações baratas e medir o custo com sonda ligada e desligada. Sem serviço de telemetria novo.

**Aceite e testes.** Estender `DiagnosticsRedactorTest`, o teste sintético e testes do bundle a cookies múltiplos, URL codificada, tokens, exceções, títulos e corpos. Zero marcadores no log e no arquivo exportável. Correlacionar sucesso, timeout, cancelamento e toque superado sem dupla contagem. Sem atribuir audição a um callback.

## 1 · Seleção, cache e isolamento de reprodução

**Causa e alcance.** `StreamUrlCache` usa um Long. Duas recomendações sem linha local usaram 0 e abriram A,A para pedidos A,B. A antecipação sintética perdeu o vídeo B que a abertura fria preservou. A Busca barrou publicações tardias em três toques ao custo de três extrações. Não há demonstração de trava geral por Media3, saturação ou contador da cascata.

**Mudanças.**

- Em `HomeViewModel.kt`, `NonstopDiscoveryScreens.kt`, construção de itens em `PlayerRepositoryImpl.kt`, `StreamUrlCache.kt`, `LazyResolvingDataSource.kt` e `StashMediaSourceFactory.kt`, transportar o ID integral da fonte, edição e modo de reprodução. Chave de acesso pelo áudio efetivo, fonte e variante relevante. Conferir o vínculo vigente antes do reuso. Se a identidade ainda for indeterminada, ignorar o cache compartilhado. Não usar 0, hash de texto ou ID de ocorrência como prova de áudio. Compartilhar apenas acesso compatível, nunca metadados entre edições. Preservar chaves existentes onde já forem seguras e revisar invalidação, remoção, seek e pin por período.
- Compartilhar a reconstrução do alvo entre prefetch e abertura. Preferir o ID explícito no modo exato. Um ID sintético não autoriza buscar uma linha alheia com mesmo número. No modo biblioteca verificar movimentação de arquivo, URI, revisão manual e identidade após suspensões. Vídeo escolhido diretamente usa seu próprio ID mesmo se a linha recuperada possuir URI Spotify.
- Consolidar a proteção de última intenção existente no repositório, cobrindo Busca, troca de fila, seleção de stream e rádio. Capturar a geração no início da ação, inclusive antes de lookup no ViewModel. Conferir a geração antes de trocar timeline, controle, estado de erro ou gravar decisão. Avanço natural, retomada e prefetch não podem invalidar o toque atual. Propagar cancelamento até a chamada cancelável. Desligar o trabalho compartilhado somente após sair o último interessado. Limpar flags, vagas e conjuntos em `finally`, inclusive quando a suspensão DAO falha. Distinguir timeout próprio do cancelamento pelo chamador.
- Preservar a troca tardia da fila na Busca exata e informar que o áudio anterior continua se o pedido novo falhar. Manter a política atual de avanço e proteção contra laços em `StreamErrorCascadeGuard`. Testar a seleção seguinte após pausa por erro. Investigar com o identificador de tentativa se ocorrer bloqueio entre faixas.

**Alternativas e risco.** Limpar o cache inteiro em cada toque mascara a colisão e sacrifica reutilização. Reiniciar o serviço ou desativar a proteção da cascata perde estado e permite loops. Uma geração global aplicada a ações automáticas pode cancelar áudio legítimo. Limitá-la às intenções concorrentes do usuário.

**Aceite e testes.** Transformar as sondas A/B em regressões com A,B, A,B,A, IDs repetidos, linha ausente, hash colidente, prefetch B e mudança manual. Exercitar `PlayerRepositorySearchPlayIdentityTest`, `PlayerRepositorySetQueueSupersedeTest`, `LazyResolvingDataSourceTest`, `StreamUrlCacheTest` e `StreamErrorCascadeGuardTest`. Relógio virtual e barreiras forçam chegada fora de ordem, troca entre rotas, cancelamento na espera, exceção DAO, timeout e erro intercalado. Zero áudio trocado, publicação tardia ou flags presas. A última seleção pode tocar sem reinício mesmo após a anterior falhar.

## 2 · Evidência da gravação e ganho de cobertura seguro

**Causa e evidência.** Na primeira pesquisa, 588/588 faixas tinham ATV e 550 vieram sem duração no modelo. O bloqueio predominante nesse recorte ocorre na duração. Em detalhe de álbum, ausência de ATV e conflito se confundem. Eliminar o filtro indiscriminadamente ampliou os positivos precoces de 14 para 27 e introduziu 17 negativos. Não houve ISRC local nem nos 110 retornos musicais inspecionados.

**Mudanças.**

1. Em `SpotifyApiClient`, `SpotifyTrackParser`, `SpotifyWebCatalogParser`, `PlaylistFetchWorker`, `DiffWorker`, `TrackMapper`, `PrivateLibraryStore`, `TrackItem` e `RecordingTarget`, conservar duração, créditos, edição, ano, explicitude de três estados e ISRC validado quando presente e ligado ao item. Não sobrescrever campo confiável com default nem promover todo false importado a prova de clean. Conferir contrato de sincronização antes de transmitir qualquer dado. Não ampliar payload privado remoto.
2. Em `YTMusicCatalogSearch`, `ResponseParserHelpers`, `AlbumResponseParser`, `YTMusicApiClient` e `RecordingCandidate`, separar áudio confirmado para o ID, ausência de classificação e evidência positiva de vídeo/conflito. Distinguir resposta vazia válida, ilegível e falha de catálogo. Testar coluna de álbum, duração, crédito principal e participações com fixtures mínimas. Recuperar apenas campos disponíveis em posição e formato válidos. Confrontar detalhe e busca pelo mesmo ID, sem herdar silenciosamente valores divergentes ou interpretar contagem de plays como tempo.
3. Em `RecordingResolver` e `RecordingEquivalence`, preservar sinais antes de decidir. Começar pelas consultas atuais YTM, deduplicar IDs, reutilizar evidência consistente de lançamento e completar dados somente dos candidatos plausíveis dentro do orçamento. Manter o limite de dois detalhes distintos e expansão limitada. Só usar candidato WEB com evidência de áudio permitida quando YTM não resolver. Priorizar início sem consultas redundantes, com parada ao existir decisão segura. Preservar a diferença entre busca inconclusiva, indisponível e concluída.
4. Aplicar a matriz abaixo, registrar os motivos por etapa, manter critérios quantitativos atuais como controle e testar cada modificação isoladamente na partição de desenvolvimento. A ausência de informação pode motivar complemento. Jamais equivale a confirmação. Nenhuma regra por artista, álbum ou música.

| Nível | Decisão |
|---|---|
| D | Rejeitar identidade ou versão materialmente incompatível, clipe confirmado, evidência de conteúdo contraditório ou crédito divergente após normalização. Nenhum score ou ISRC supera conflito material. |
| A | Identificador de gravação verificável nos dois lados e vinculado ao áudio, ou prova forte de gravação e edição sem contradições. Aceitar automaticamente quando unívoco. |
| B | Exigir convergência independente de título, créditos, versão, duração compatível e evidência efetiva de áudio ou lançamento corroborado. Sem ATV, exigir outra evidência positiva para o mesmo ID. Detalhe isolado com título similar é insuficiente. |
| C | ISRC divergente sem explicação, dúvida de edição, sinal ausente sem comprovação ou empate plausível. Complementar dentro do limite e encaminhar para escolha manual se persistir. Nunca promover dúvida a sucesso para melhorar cobertura. |

**Alternativas e risco.** Exigir sempre ISRC excluiria o conjunto disponível. Aumentar tolerâncias globalmente ou priorizar popularidade abre substituições. Ampliar consultas por candidato pode piorar a primeira reprodução. Sem serviço novo ou chamada obrigatória de ISRC por play. Separar equivalência de gravação e identidade de master.

**Aceite e testes.** `RecordingLookupTest`, `RecordingEquivalenceTest`, `YTMusicCatalogSearchTest` e fixtures de parser, importação e fila. Variar ISRC igual, ausente, diferente e de outro ID. Incluir acentos, créditos compostos, apresentação, remaster, deluxe, clean/explicit, edit, cover, remix, coletânea, versão longa, clipe e gravação sem equivalente. Corrigir informação perdida antes de relaxar qualquer filtro. Medir a contribuição de cada alteração e o número de chamadas. Manter o caso Spotify Singles sem solução automática quando faltar prova. Exigir o gate independente descrito no fim do plano.

## 3 · Vínculo durável, renovação e fila restaurável

**Causa e evidência.** Cache de 256 sucessos por até 24 h, chaves com entradas diferentes por rota e dois índices únicos independentes em Room. A segunda edição pode ficar sem ID na linha mesmo usando legitimamente o mesmo áudio. A Busca resolve antes de verificar arquivo e escolha manual. A fila persistida perde modo e alvo exatos por ocorrência. A retomada de uma faixa com cache quente funcionou. Esse resultado não cobre a expiração ou duas edições.

**Mudanças propostas.**

- Reusar `TrackEntity`, `TrackDao`, `StashDatabase`, `MusicRepositoryImpl` e os modelos de identidade existentes. Uma migração aditiva, testada a partir do esquema 56, para incluir na própria faixa um campo anulável versionado de vínculo com ID de áudio **não exclusivo**, fonte efetiva, origem manual/automática, evidência mínima, versão de regra e impressão dos campos materiais do alvo. Verificar a serialização na leitura. Os índices legados continuam protegendo o proprietário. Escrita condicional e transacional por linha, URI e revisão, inclusive em concorrência com correção manual e sync. Manter a marca manual legada reconhecida. Não copiar automaticamente IDs antigos sem prova nem converter uma escolha incerta em manual. Se a base tiver avançado, ajustar número e caminho da migração.
- Um vínculo atual por linha basta para o requisito. Tornar o registro a autoridade para as rotas novas, manter compatibilidade com os consumidores de `youtube_id` e auditar writes parciais, replace, merge, sync e exclusão. Nas edições que compartilham áudio, não tomar a coluna de outra linha. Preservar `spotify_resolution` no sentido atual. Usar o cache temporário só como aceleração sob a mesma regra, com versão coerente e sem revalidar por idade da URL. Reavaliar por mudança material, revisão aplicável da regra, indisponibilidade comprovada ou correção explícita. Uma falha temporária nunca sobrescreve a escolha manual.
- Centralizar a decisão em torno de `LibraryPlaybackPolicy`, `RecordingResolver`, `StreamSourceRegistry` e `YouTubeStreamResolver`. Em Busca, biblioteca, álbum, importação, curtidas, playlist, fila e download autorizado, preferir arquivo local correspondente íntegro e legível, depois vínculo válido, YTM, WEB elegível e escolha manual. Conferir o arquivo antes de exigir rede. A seleção explícita WEB usa só o alvo escolhido e eventual arquivo desse mesmo vídeo. Coalescer pelo alvo completo, respeitando cancelamento e precedência manual. Evitar uma segunda verificação remota quando a decisão válida já acompanha a ação.
- Em `RefreshingDataSourceFactory`, `StashMediaSourceFactory`, `LazyResolvingDataSource` e `StreamUrlCache`, manter expiração monotônica, invalidar só o acesso afetado e renovar para a mesma identidade. Uma tentativa adicional de abertura por acesso elegível, com espera limitada e compartilhada, respeitando backoff do provedor. Impedir multiplicação por retry do player. Em 403/410 verificar sinais disponíveis, distinguir restrição confirmada e falha transitória. Nunca contornar bloqueios. Conferir ID, origem, formato, compatibilidade do arquivo e posição antes de continuar um intervalo de bytes. Se divergirem, interromper essa abertura e oferecer recuperação segura. Nenhuma URL assinada persistida.
- Em `PlaybackStateStore`, `PlaybackResumer`, `PlayerRepositoryImpl`, `StashPlaybackService` e extras de `SpotifySearchStreamTarget`, evoluir o mesmo armazenamento de fila com formato versionado por ocorrência. Conservar referência da linha quando houver, modo de seleção, ID exato, alvo mínimo, posição da ocorrência, índice, origem, shuffle e repetição. Leitura retrocompatível das listas numéricas sem inventar exatidão. Revalidar linha e permissões na restauração, reconstruir itens sem linha apenas com alvo íntegro, ignorar item inválido sem renomear outro como a ocorrência original. Preservar a pausa e os comandos do Android.

**Alternativas e risco.** Remover índices únicos rompe as garantias da v247. Prolongar preferências não protege a segunda edição. Uma nova tabela de vínculos é desnecessária para uma decisão corrente por linha. O risco principal é uma gravação concorrente substituir a decisão mais nova. Usar transação, versão e testes de ida e volta. Não recorrer a migração destrutiva.

**Aceite e testes.** `TrackDaoYoutubeIdClaimTest`, `PrivateLibraryStoreTest`, testes de migração com duas edições, registro legado, manual, entradas repetidas e arquivo. Testar 24 h + 1, expulsão por capacidade, processo novo, modo offline, seek, troca manual durante refresh, erro 403/410 e 5xx, ausência de rede, recuperação, restrição real simulada e cache contaminado. Estender `RefreshingDataSourceFactoryTest`, `PlaybackResumerTest`, `PlayerRepositoryColdStartTest` e `PlayerRepositoryFullTimelineTest` com morte de processo em AVD de teste. Zero lookup para arquivo válido, vídeo direto ou vínculo vigente, zero mudança de vídeo em renovação e nenhuma perda de linhas, ocorrências, arquivos ou preferência manual.

## 4 · Busca com uma consulta musical e vídeos por demanda

**Causa e evidência.** `startQuery` ativa duas fontes sempre. A UI força rolagem inicial na troca de chip e ignora continuações. O Top literal destacou a original em “bound 2 slowed”. O comparativo de 11 pares aquecidos não demonstrou ganho de tempo ao retirar WEB. O benefício certo é evitar a consulta que o usuário não solicitou.

**Mudanças.**

- Em `SearchContractModels`, `UniversalSearchSession`, `UniversalSearchEngine`, `SearchViewModel` e `SearchScreen`, separar disponibilidade de uma fonte de seu início. Uma geração por texto normalizado, debounce inicial de 300 ms, envio imediato sem duplicação. Iniciar somente YouTube Music, conforme a decisão posterior de 12/12. Seleções nativas fixam o videoId independentemente da URI Spotify local. A equivalência permanece restrita a itens importados sem vínculo validado. Tudo, Músicas, Artistas e Álbuns projetam os mesmos dados. YouTube dispara WEB exclusivamente em abertura explícita para o texto atual. Ao editar para uma nova consulta, limpar a geração anterior e iniciar pela visão musical. Diferenciar essa busca visual das consultas de áudio disparadas pelo toque.
- Guardar na sessão dados, estado de carga, erro, continuação e tentativa por fonte. Guardar âncora estável, índice e deslocamento por chip e consulta na mesma entrada de navegação. Preservar na volta de álbum/perfil e descartar ao encerrar a sessão. Cancelar jobs antigos, rejeitar callbacks tardios, não abrir WebView Spotify na Busca. Retentar somente a fonte ou página afetada. Não permitir que uma falha limpe a outra.
- Em `YouTubeWebSearchClient` e `onLoadMore`, transportar a continuação real. Uma requisição por cursor, deduplicar só a identidade idêntica, preservar a primeira página se falhar, encerrar no cursor nulo ou repetido. Não prometer página musical onde o adaptador não a expõe. Resultados, créditos, IDs e histórico continuam do provedor correto.
- Preservar a ordenação de categoria e o Top oficial como referência. Para destaque em Tudo, detectar qualificadores de versão com fronteiras de palavra e contexto, sem mutilar nomes. Exigir compatibilidade da intenção explícita antes de destacar uma música. Escolher o primeiro resultado do próprio catálogo que satisfaça o pedido com evidência suficiente. Quando não houver, manter alternativas identificáveis e um aviso curto com acesso explícito ao YouTube. Proteger pesquisas de artista, álbum e termos homônimos. Afinidade local continua restrita às prévias autorizadas. Não usar o score de matching como ranking de busca.

**Alternativas e risco.** Cinco consultas separadas ou uma cache global por título duplicam trabalho e misturam sessões. Reordenar todas as categorias altera o contrato do catálogo. Evitar que “Live” no nome do artista, “Time” em outro título e “cover” no título original virem inferências mecânicas. Ajustar o custo de WebView ou do parser apenas se a medição de 7 o justificar.

**Aceite e testes.** Estender `UniversalSearchSessionEngineTest`, `UniversalSearchEngineTest`, `SearchViewModelTest`, `UniversalSearchContentTest`, `SpotifyWebCatalogParserTest` e `YouTubeWebSearchClientTest`. Provar zero WEB antes do chip, uma consulta visual WEB inicial por texto solicitado, nenhum novo pedido ao trocar chips carregados e zero áudio durante digitação. Testar retorno de perfil e álbum, posição após duas páginas, nova consulta, retry parcial, texto vazio e callbacks atrasados. Comparar Top e top 10 por ID, tipo e posição com o catálogo no mesmo contexto. Repetir as 12 consultas do baseline e versões live, slowed, sped up, remix, instrumental, acoustic, remaster, cover, edit e clean/explicit. Zero versão incompatível apresentada como exata. Preservar acessibilidade, toque, pressão longa e tokens existentes.

## 5 · Falhas específicas e ações de recuperação

**Causa e evidência.** O caminho nullable de reprodução pode colapsar consulta incompleta, ambiguidade e ausência. As quatro recusas reais chegaram a `no_match`. Isso não comprova impossibilidade de obter a música.

**Mudanças.** Preservar o resultado tipado de `RecordingResolver.resolveForDownload` na lógica comum, separar falha de acesso da decisão musical e levar a causa até `StreamSourceRegistry`, `PlayerRepositoryImpl`, `SearchViewModel`, `SearchErrorCopy.kt`, recursos localizados de Busca, player e revisão de falhas. Adaptar os mecanismos atuais de aviso e de escolha. Não criar uma tela paralela. Cancelamento superado é silencioso. Uma ação de retry cria uma nova tentativa para a mesma identidade.

| Evidência mínima | Mensagem ou ação de referência |
|---|---|
| Consultas válidas esgotadas, nenhum equivalente | Informar ausência de gravação equivalente. Procurar outra versão ou escolher manualmente. |
| Alternativas plausíveis ou dados insuficientes | Explicar a dúvida e oferecer escolha entre opções disponíveis, sem escolha automática. |
| Sem rede, timeout, resposta inválida ou indisponibilidade do catálogo | Identificar falta de conexão ou fonte que não respondeu quando conhecida. Repetir apenas a operação necessária. |
| Autenticação exigida | Identificar o provedor correto. Conectar apenas se existir fluxo legítimo ou escolher outra faixa. |
| Restrição regional comprovada ou conteúdo indisponível | Indicar a restrição comprovada e permitir outra seleção. |
| Acesso expirado com renovação esgotada | Informar que a renovação falhou e oferecer nova tentativa. Um 403 isolado não basta. |
| Falha de preparo ou início do player | Informar que o áudio não iniciou. Repetir ou tocar outra faixa. |
| Arquivo ausente ou sem acesso | Distinguir arquivo ausente de permissão negada. Revisar arquivo ou recuperar por via permitida. |
| Causa desconhecida | Mensagem neutra, retry e registro técnico sanitizado. |

**Alternativas e risco.** Uma mensagem universal dificulta a recuperação. Exibir texto de exceção expõe dados e sugere causas erradas. Evitar avisos repetidos de tentativas já substituídas.

**Aceite e testes.** Tabela de mapeamento por origem e etapa, `SearchErrorCopyTest`, recursos traduzidos e Compose em sucesso, falha, troca rápida e retry. Verificar foco, ação disponível, ausência de navegação indevida e continuidade da faixa anterior. Zero detalhes privados ou marca de provedor incorreta na UI.

## 6 · Downloads autorizados e histórico

**Causa e evidência.** A aprovação manual pode marcar sucesso sem arquivo nem carimbo manual. O claim limpa a falha corrente. Os predicados de demanda e elegibilidade diferem após o reset de tentativas. O SQL da v249 reproduziu esses estados em quatro linhas sintéticas. Há decisões por texto e duração e caminhos legados fora das fontes acordadas. Os 777 casos reais não estão na fila do AVD.

**Mudanças.**

- Em `FailedMatchesScreen`, `FailedMatchesViewModel`, `TrackDao`, `DownloadQueueDao`, `DownloadManager` e `SearchDownloadCoordinator`, gravar a aprovação como manual validada e encaminhar a solicitação autorizada à fila existente. Verificar a identidade novamente na execução. Separar aprovação, pendência, transferência, validação e conclusão. Só publicar COMPLETED com arquivo final acessível, íntegro, correspondente ao ID aprovado e metadados consistentes. Preservar o commit de troca atômico e recuperar interrupção entre arquivo e banco de forma idempotente. Não tocar no arquivo anterior se a nova operação falhar.
- Usar o contrato de 3. Não substituir um ID por outro por semelhança. Impedir fallback legado JioSaavn nas operações musicais abrangidas. Preservar leitura de arquivos legados existentes. Verificar outras entradas efetivas por teste de rota, incluindo ações de álbum, perfil e revisão. Nenhum pedido de rede fora das fontes e permissões acordadas. Escolha de vídeo ou permissão de streaming não concede direito de download.
- Em `DownloadFailureClassifier`, `DownloadFailureType` e DAO, distinguir ausência comprovada, ambiguidade, lookup incompleto, rede, autenticação, restrição, erro de arquivo, mudança de alvo, erro de persistência e desconhecido. Manter informação anterior ao claim, reset e reconciliação. Como a coluna corrente é sobrescrita, acrescentar histórico local de tentativas vinculado ao registro, com número, classe original, data, motivo sanitizado e desfecho, na mesma migração de 3. Sem novos dados pessoais, URLs ou cópias de texto sensível. Preservar o registro legado original. Impedir reset automático de esgotados sem decisão de retry válida.
- Para o Xiaomi, quando disponível, auditar **somente leitura** por versão, erro original, tentativas, idade, origem, operação e existência do arquivo. Separar linhas e gravações distintas. Selecionar amostra estratificada, incluindo as duas ocorrências antigas se identificáveis, e conferir identidade em simulação sem transferência. Relatar causa sustentada e desconhecida. As duas mensagens antigas são indício de consulta incompleta. Não reclassificar as 777 em bloco nem apagar evidência original. Uma eventual recuperação em lote exige validação controlada e autorização específica posterior.

**Alternativas e risco.** Resetar a fila toda ou converter todos os erros antigos para LOOKUP_INCOMPLETE perde histórico e pode gerar downloads. Uma coluna de último erro não conserva várias tentativas. O histórico novo exige teste de migração, escrita transacional e política de exclusão ligada ao ciclo do registro.

**Aceite e testes.** Inverter o controle de SQL, executar testes Room no Android e ampliar `FailedMatchesApproveVideoIdTest`, `DownloadFailureClassifierTest`, `SearchDownloadCoordinatorCompletionTest` e `SearchDownloadCoordinatorReuseTest`. Usar arquivo sintético autorizado. Simular permissão perdida, cancelamento, espaço esgotado, morte antes e depois do rename, concorrência, troca de URI, falha de swap e repetição do worker. Zero conclusão sem arquivo válido, zero troca silenciosa de ID, zero perda de manual, histórico e arquivo prévio. Sem transferência na biblioteca real nesta etapa.

## 7 · Próxima faixa, concorrência, memória e energia

**Evidência.** Cinco extrações de perfil começaram em 29 ms antes de selecionar uma música. O leitor identificado no delegate é posterior a um retorno. Há dois pontos de antecipação da próxima faixa. PSS chegou a 337.046 KiB e voltou a 303.599 antes dos ciclos de navegação. Em três ciclos curtos houve 60/182 frames com jank. Não há atribuição a um vazamento, WebView, rede, GPU ou descoberta. O worker não tinha itens elegíveis no AVD.

**Mudanças.**

- Em `ArtistProfileViewModel`, `AlbumDiscoveryViewModel`, `TrackActionsDelegate`, `PreviewPrefetcher`, `PreviewUrlCache` e `PreviewUrlExtractor`, testar leitores por rota e parar disparos especulativos de perfil/álbum sem consumo. Preservar extração sob demanda autorizada. Em `PlayerRepositoryImpl`, `PrefetchOrchestrator` e `StashPlaybackService`, coalescer pelo próximo item efetivo do controlador, incluindo shuffle, repetição e edição. No máximo um próximo alvo relevante por vez. Preferir local/cache, cancelar ao trocar a fila e dar precedência à seleção explícita. Não baixar uma lista nem resolver toda a biblioteca.
- Medir espera, trabalho útil após cancelamento, consultas simultâneas e tempo até a primeira parcial de `SonoraWeeklyDiscoveryEngine`, `SonoraWeeklyDiscoveryCache`, Início e Explorar, com cache frio/quente, mudança da biblioteca e entrada em Busca. Se houver duplicação mensurada, reusar trabalho em curso por impressão e semana. Se houver disputa demonstrada, suspender enriquecimento dispensável e propagar cancelamento para a chamada de rede. Preservar personalização local sem login, separação entre salvo e ouvido, cache semanal, Rádio e Biblioteca.
- Medir thread principal, alocações, imagens, renderers auxiliares e recuo após repouso. Instrumentar `SpotifyWebCatalog`, parsing, `CoilConfiguration` e inicialização em `StashApplication` antes de propor alterações. Comparar Perfetto com e sem carga de descoberta e com o mesmo percurso. Se persistir crescimento após repouso, perfilar retenção em instalação isolada com dados sintéticos. Só corrigir a retenção ou trabalho oneroso atribuído por esses ensaios.
- Em `LoudnessBackfillWorker`, `TrackDao` e diagnóstico WorkManager, distinguir elegíveis, pendentes, ignorados e processados, status e restrições. Exibir progresso real quando houver total, sem forçar execução. Preservar carregamento, ociosidade e bateria. Verificar lotes e custo com arquivo de teste e relógio controlado.

**Alternativas e risco.** Reduzir Coil de novo, desligar descoberta ou aumentar indiscriminadamente vagas pode prejudicar mais rotas. Remover uma antecipação útil pode atrasar o próximo início. Medir antes e depois. Sem origem comprovada, registrar a hipótese e manter o comportamento.

**Aceite e testes.** `PreviewPrefetcherTest`, `PreviewUrlExtractorTest`, testes de fila, concorrência, `SonoraLibraryDiscoveryEngineTest`, `SonoraDiscoveryTest` e `LoudnessBackfillWorkerTest`. Verificar prioridade, chamada única por alvo, exceção antes da vaga, mudança rápida e liberação após cancelamento. Sem extração de áudio por mera digitação ou visualização de resultados/perfis. Repetir os ciclos e reportar p50/p95 e máximos, CPU, RSS, PSS, heap, nativo, gráfico, auxiliares, jank e latência. Investigar regressão reproduzível sem atribuir todo custo do host ao app.

## Contratos a atualizar junto com a implementação

| Contrato vigente ou histórico | Delimitação proposta para C |
|---|---|
| `docs/sonora/SEARCH_REWORK_PLAN.md`, adendo v241, linhas 7–11 | Substituir ATV positivo obrigatório por evidência tipada com proteção contra conflito e clipe, validada pelo benchmark. Versionar decisões novas sem promover vínculos antigos por padrão. Preservar manuais e o limite da afinidade local. |
| Mesmo documento, linhas 13–54, 58, 76–86 e checkpoints V217 | Registrar Tudo, ordem nova, intenção qualificada no destaque, consulta musical YouTube Music compartilhada, WEB explícito com paginação real, restauração e estados por chip. Demarcar o catálogo Spotify anterior, painel de fontes, consulta simultânea e filtros globais como históricos. Preservar ranking do provedor, tipos, singles, pin, histórico e critérios difíceis. |
| `docs/sonora/FEATURE_STATUS_2026-11-18.md` 48, 62 e `docs/SONORA_CONSOLIDATION.md` | Anotar com referência datada que S-05 de retomada exata foi incluído nesta revisão. Manter o histórico do snapshot e das integrações. |
| `docs/sonora/IDENTITY_PROVIDERS_GATE.md` e `tools/check_sonora_identity.py` | Estender verificação às rotas de download e às fontes de áudio. Manter nomes verdadeiros de catálogo e áudio, licenças, endpoints legítimos e separação de formatos. Rodar verificação e inspeção visual. |
| `docs/sonora/UI_RULES.md` e `docs/sonora/V249_LIBRARY_DISCOVERY.md` | Permanecem aplicáveis. Validar toques, ações longas, tokens, estados, acessibilidade e descoberta local sem login. Documentar somente o impacto comprovado. |

## Validação e liberação

1. **Durante C.** Adicionar testes que falham na v249 para os defeitos reproduzidos, corrigir por grupo, rodar as classes afetadas e só então o conjunto integrado. Garantir que nenhuma instrumentação de laboratório seja empacotada. Comparar migração 56, próxima versão e reinstalação compatível em cópia sintética. Preservar package ID, chave de assinatura, Debug/Release, Media3, controles e licença. Sem nova autenticação, serviço, provedor, tela de player ou sincronização de curtidas de volta.
2. **Referência.** Calibrar apenas no bloco de 88. Manter a reserva de 22 fixa e cega aos ajustes. Completar revisão manual independente de pelo menos 100 alvos com evidência suficiente, negativos difíceis e casos sem equivalente verificável. Revisar aceites incertos e novos IDs sem mostrar a decisão dos motores. Congelar versão adicional antes de comparar os dois, conservar a primeira e reexecutar a v249 na mesma referência. Não contar indeterminado como correto, ausência de resposta como inexistência, ou expor a biblioteca no CI. Reportar precisão, cobertura, denominadores, abstinências, indisponibilidade, falhas técnicas e incerteza por bloco. Exigir aumento de cobertura, nenhum falso positivo novo e nenhum caso difícil incorreto. Se a evidência for insuficiente, bloquear a alegação e a promoção da regra.
3. **Em D.** Usar os critérios de [repetição](BASELINE.md#repetição-em-c-e-d) com ordem alternada, condições equivalentes, sem build, amostras frias e quentes separadas e pelo menos três blocos por condição. Repetir a sequência original, 30 inícios válidos, fila com avanço automático e 30 seleções com falhas controladas e recuperação. Variar arquivo, vínculo, primeira resolução, vídeo direto, cancelamento, mudança de fila, app em segundo plano, morte do processo, expiração, rede, autenticação e erro de preparo. Usar falhas simuladas quando a injeção real afetaria dados ou o provedor. Conferir áudio pelo ouvido e identidade da edição no Xiaomi, além de sessão, posição e sinal.
4. **Métricas obrigatórias.** Reportar n, sucessos, falhas, cancelamentos, p50, p95, extremos, custo por etapa e diferença pareada. Não excluir outliers do app. Distinguir tempo até o primeiro resultado musical visível de retorno de API. Separar latência até roteamento, sinal e início audível. AVD para comparação relativa e Xiaomi para homologação absoluta.

| Operação | Meta de produto |
|---|---|
| Feedback e troca de chip carregado | Até 100 ms em cada, sem nova consulta desnecessária |
| Primeiro resultado musical aquecido, conexão boa | Típico até 1 s e p95 até 1,5 s |
| Arquivo local válido | Até 300 ms |
| Streaming com vínculo conhecido | Típico até 1,5 s e p95 até 2 s |
| Primeira resolução até áudio | Alvo até 3 s, documentar disponibilidade e latência externa |
| Sequência e recuperação | 30 faixas, zero bloqueio das seguintes, zero substituição silenciosa, recuperação sem reinício |
| Obtenção autorizada | Mesmo áudio validado, arquivo comprovado e histórico preservado |

5. **Entrega.** Comparativo, falhas ainda abertas e APK local de validação compatível com a instalação. Rodar gate de identidade, testes de módulos, integração, Compose e CI. Seguir o fluxo da branch derivada da canônica com PR para `nonstop`, sem encadeamento de pré-releases. Submeter evidências e aguardar os gates e autorizações de integração e publicação. Uma distribuição posterior deve ser do commit integrado. Em falha de gate, manter a mudança afetada fora da liberação e corrigir a causa. Não reverter um banco migrado apagando dados nem instalar APK antigo incompatível sobre a biblioteca real.

**Execução local.** Plano aprovado em 12/12/2026. O [resultado da execução local](VALIDACAO.md) reúne as provas e os critérios de homologação ainda abertos. Os pontos sem evidência permanecem experimentos condicionais. O bloqueio global, as causas históricas do Xiaomi, a homologação manual e o ganho antes/depois continuam abertos.
