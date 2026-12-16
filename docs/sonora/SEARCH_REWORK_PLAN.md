# Sonora — especificação vigente e contrato do rework da Busca

## Decisão de produto de 12/12/2026 · Busca nativa no YouTube Music

Esta decisão substitui a autoridade exclusiva do Spotify na Busca definida em 01/12. Os contratos de importação, equivalência para faixas Spotify, dados e reprodução autorizada permanecem. As decisões históricas e os experimentos de WebView não autorizam consultas Spotify, complementação de capas nem fallback na Busca.

### Equivalência e persistência · revisão de 12/12/2026

- Classificar a evidência de áudio para o próprio vídeo. Um Art Track confirmado e uma resposta sem classificação têm efeitos distintos. Contradição de tipo exclui o ID. Uma faixa de álbum sem classificação só ganha evidência se outra superfície ligou o mesmo vídeo a áudio verificado e título e créditos concordam. O rótulo “Song” sozinho é insuficiente.
- Dar prioridade ao ISRC quando ambos os lados o fornecem para a gravação exata. Divergência cadastral exige evidência adicional. A regra preserva os filtros de crédito, edição, duração e explicitude. A validade de cada gravação é distinta da igualdade de master.
- A regra 6 substitui decisões automáticas temporárias anteriores. Guardar o vínculo validado na faixa, independentemente da URL temporária. Uma escolha manual permanece disponível até correção explícita. Os arquivos existentes e o proprietário histórico da coluna de vídeo são preservados, mesmo quando duas edições usam o mesmo áudio.
- A v241 foi o ponto de partida com exigência de ATV na própria linha. Os critérios e a comparação reproduzível desta revisão estão em [Equivalência](motor-musical-v249/MATCHING.md) e [Implementação](motor-musical-v249/IMPLEMENTACAO.md).
- Personalização local dos previews de Top: usar metadados das curtidas efetivas (título, artista, álbum), incluindo importadas ainda sem download. Desempatar resultados adjacentes na mesma faixa positiva de relevância, sem alterar Top oficial/featured, ordem completa da categoria ou envio de consulta. Uma leitura leve por sessão de Busca, sem enviar biblioteca a provedores. Não inferir gênero inexistente a partir do título.

### Experiência e identidade · revisão de 12/12/2026

Esta revisão substitui as regras históricas da V217 sobre o painel de fontes, consultas simultâneas, paginação e filtros globais. Mantém as identidades, o histórico e os dados das preferências antigas. A implementação local aguarda validação integrada e em aparelho.

- **Tudo · Músicas · Artistas · Álbuns · YouTube** é a ordem dos chips. Tudo apresenta o destaque e as prévias. As quatro primeiras categorias compartilham uma consulta lógica ao YouTube Music, com seus IDs, créditos, tipos, singles e posições. Tudo mostra apenas gravações, artistas e lançamentos, incluindo singles. Músicas mostra apenas gravações. Excluir vídeos também do destaque e das prévias, mesmo se vierem no cartão principal do YouTube Music. Somente a abertura explícita de YouTube inicia a consulta de vídeos WEB. Não transportar vídeos da resposta musical para esse chip.
- Usar o tipo nativo e as evidências do próprio item. Uma gravação pode ter videoId, ser cover, remix, ao vivo ou acústica. Preservar o ID, os créditos e a versão. Um vídeo ou uma contradição de tipo no mesmo ID não autoriza exibi-lo como gravação. Se a resposta musical só contiver vídeos, mostrar o estado vazio sem consultar outra fonte. O adaptador atual não oferece continuação musical. Os resultados do YouTube WEB ficam somente no último chip.
- Uma nova consulta começa em Tudo. A digitação espera 300 ms e o envio antecipa o pedido pendente. Mudanças de caixa ou espaços redundantes preservam a geração. A sessão cancela trabalho anterior e ignora respostas antigas, mesmo se o texto voltar a ser igual. A entrada de navegação mantém páginas, erros e posição por chip na volta de artista ou álbum.
- A pesquisa visual no YouTube WEB só começa quando o usuário abre YouTube, inclusive pelo atalho no aviso de versão. Cada continuação usa o cursor e a posição entregues pelo provedor. Uma falha mantém as páginas anteriores. O usuário pode repetir apenas a fonte ou página afetada. Cursor ausente ou já consumido encerra a lista. Não usar vídeos como substituição silenciosa de uma falha do YouTube Music.
- Sem qualificador, o destaque segue o primeiro item musical elegível na ordem da resposta. Com intenção explícita de versão, Tudo procura a primeira faixa compatível pelo título, contexto e versão, na ordem do catálogo. Sem evidência suficiente, mostra as alternativas e oferece a busca no YouTube. Essa escolha local preserva o ranking original das categorias e independe da equivalência de áudio.
- Abrir artista ou álbum usa o browseId recebido. Preservar fotos escolhidas e histórico tipado, inclusive destinos YTM já associados a registros Spotify legados. Não pesquisar retratos Spotify automaticamente ao abrir um perfil pela Busca.
- Tocar em música ou vídeo encaminha seu videoId exato, sem matching entre catálogos. Usar primeiro arquivo local válido, depois acesso autorizado ao mesmo ID. Associação Spotify na linha local não muda a seleção. Falha de acesso não autoriza outra gravação. A investigação de áudio após o toque independe do chip visual. A tela oferece uma nova tentativa para falhas recuperáveis e uma escolha explícita para dúvida ou ausência de equivalente. Se a faixa anterior continuar tocando, o aviso informa essa continuidade.
- Nas importações, a identidade Spotify (ID/URI, título completo, créditos, álbum/edição, capa, duração, explicitude quando conhecida) permanece a autoridade visual e da biblioteca. Identidade de áudio (provedor real, videoId, evidência e versão da regra de matching) é independente. Não rotular áudio YouTube como Spotify original nem confundir edição equivalente com identidade de master comprovada.
- Manter Media3, Player Sonora, fila, mini-player, animações, controles, dados locais, curtidas e playlists. Não introduzir motor Spotify, DRM, mod, Web Player visível ou servidor intermediário.
- Aplicar o mesmo resolvedor de equivalência a faixas Spotify importadas, curtidas, playlists, álbuns, pré-carregamento e ações de obtenção de áudio autorizadas. Respeitar disponibilidade e permissões das fontes. Sync Spotify → Sonora permanece unidirecional; não alterar o catálogo original ou sincronizar curtidas locais de volta.

### Revisão de equivalência após v236 — precisão e cobertura

Substitui a igualdade obrigatória e o limite fixo de 3 s das regras abaixo quando houver conflito. A versão inicial rejeitava gravações válidas devido à pontuação, álbum, duração e ano. Não confundir confiança por metadados com prova de áudio/master idêntico.

- Normalizar delimitadores de versão, diferenças ortográficas latinas e separadores de créditos, preservando diferenças de gravação, informações específicas de apresentação e caracteres de outros alfabetos. Não usar popularidade como evidência de identidade.
- Título/versão e créditos completos devem ser compatíveis. Contradição explícita de censura, apresentação, edição ou duração incompatível não é compensada pelo score.
- Áudio YTM de álbum correspondente tem precedência quando há evidência suficiente; para gravações sem edição específica, Art Track de outro lançamento ou álbum ausente pode ser aceito com diferença de duração até 1,5 s e demais evidências concordantes. Variação acima de 3 s e até 2% (teto 6 s) exige álbum correspondente e evidência musical YTM; não se aplica a versões sensíveis nem WEB. Ano ausente não é contradição; ano conflitante em edição sensível é.
- Pontuação inicial heurística, não probabilidade calibrada. Seleção exige evidência suficiente e vantagem sobre concorrentes, com preferência pelo vínculo de álbum. Ambiguidade provoca busca complementar; não registrar falha temporária como ausência definitiva. WEB continua limitado a evidência de áudio e sem inventar álbum ou edição.
- O vínculo da faixa registra evidência e versão de regra. A URL expira separadamente. A leitura revalida a decisão contra os metadados aplicáveis e a escolha manual.
- Medir precisão = correspondências corretas / aceites automáticos; cobertura = gravações corretamente resolvidas / gravações com equivalente disponível. Relatar separadamente ambiguidades, indisponibilidade real e falha técnica. Fixtures de regressão não são benchmark de catálogo real. Publicação de validação pessoal não equivale à homologação dessas métricas.

### Resolução de áudio para identidades Spotify sem seleção direta

1. Reutilizar vínculo já validado e ainda disponível para a identidade/edição exata; reutilizar arquivos existentes sem apagá-los. Não considerar vínculos históricos automaticamente verificados; revalidar sob demanda, sem varredura destrutiva da biblioteca.
2. YouTube Music: procurar faixa no lançamento correspondente e validar artista, álbum/edição e duração; buscar também na categoria músicas/Art Tracks. Reunir e deduplicar por videoId. Priorizar áudio de álbum oficial, não clipes.
3. Só quando não houver candidato aprovado em YTM, ampliar para YouTube convencional: Topic/Provided to YouTube, áudio oficial de artista/gravadora, uploads de áudio com evidência suficiente. Não aceitar clipe só porque título ou duração é semelhante.
4. Antes de pontuar, exigir identidade compatível: título e todos os créditos relevantes, versão (live/remix/remaster/edit/acústica/etc.), explicitude quando conhecida, duração e tipo de conteúdo. Duração inicial proposta: diferença até 3 s para faixas com metadados confiáveis; exceções de arredondamento/edição precisam de evidência adicional, não redução automática da exigência. Duração ausente precisa ser consultada antes de autoaceitar. Rejeitar incompatibilidades de versão, cover, sped/slowed, instrumental, karaokê, remix, vídeo com introdução/diálogo ou versão censurada divergente. Quando a faixa alvo é live/remix/etc., procurar exatamente essa versão.
5. ISRC concordante quando disponível em ambos os lados é evidência forte, não prova de master idêntico. Metadados de álbum, ano, posição e origem musical corroboram. Popularidade nunca deve compensar conflito de identidade; fuzzy serve para recuperar candidatos, não para confirmar sozinho. Preferir resultado único com evidência suficiente; múltiplos IDs comprovadamente equivalentes podem ser ordenados pela fonte musical oficial.
6. Ambiguidade/ausência real: manter a música com os dados Spotify, marcar não resolvida, permitir revisão/correção manual explícita. Não escolher o "menos errado". Persistir vínculo aprovado, origem e motivo; não confundir indisponibilidade com ausência nem remover curtida/ocorrência.
7. A resolução ocorre sob demanda e prefetch limitado; coalescer chamadas, cancelar consultas superadas, respeitar backoff e rede. O ranking de busca não depende de aguardar a resolução de todos os itens. Reutilizar caches existentes, sem guardar tokens ou URLs assinadas no diagnóstico. Preservar identidade do vínculo na fila e restauração de processo.

### Auditoria e implementação históricas da etapa Spotify

- A base canônica possui `CatalogIdentity` e `AudioIdentity` separados; `exactPlaybackVideoId` aceita somente identidade YouTube direta. Estender o caminho Spotify validado sem fingir que seu ID é videoId ou perder o URI original. Revisar `SearchViewModel`, `PlayerRepositoryImpl.playExactSearchResult`, persistência e restauração.
- A base possui `TrackMatcher` (canonicalização perde qualificadores entre parênteses/colchetes; tolerância fuzzy de 10s), `MatchScorer` (popularidade ponderada, limite de 15s e duração desconhecida passa, limiar autoaceite 0.60) e `AlbumMatchExecutor` (busca por álbum). Auditar usos ativos em streaming e download; fortalecer apenas a confirmação de identidade para Spotify, sem mudar globalmente a canonicalização de dedup/blocklist/sync. Reaproveitar provedores, não criar segundo pipeline divergente.
- Auditar a PoC de catálogo no PR #126 (WebView isolada, parser e JS de metadados); não incorporar a Activity de reprodução/serviço ou observer de mídia. Medir custo de inicialização e memória; a PoC de pesquisa não demonstra que uma WebView fora de tela funciona na integração final. Validar Top, categorias, paginação e navegação nativa álbum/artista; não inventar equivalência de discografias.
- Atualizar contratos de identidade e gate junto com implementação, mantendo compatibilidade com os dados existentes e testes.

### Critérios de aceite (pendentes)

- Benchmark de busca com consultas naturais, artista, título ambíguo, títulos japoneses/acentos, erros de digitação, álbuns e faixas raras; comparar destaque e até dez resultados com o YouTube Music na mesma sessão, medir latência fria/quente e memória.
- Benchmark de matching com pelo menos 100 faixas rotuladas manualmente (incluindo remaster, deluxe, live, clean/explicit, versões longas, raridades sem equivalente e clipes mais populares que o áudio). Meta inicial proposta: nenhum falso positivo no conjunto difícil e medir cobertura separadamente, sem alegar 100% no catálogo. A faixa Shekhinah – I Love Music (Spotify Singles) deve permanecer não resolvida se não houver evidência de gravação equivalente.
- Validar mesma identidade visual e mesmo vínculo de áudio em busca, importação, curtidas, playlist, fila, restauração, reprodução offline autorizada, correção manual e falha de rede. Testar duplicatas de playlist, concorrência, cancelamento, caches e regressões.
- Gate de identidade, testes modulares, compilação APK e teste físico antes de considerar integrado. Este commit é apenas especificação proposta; não altera runtime nem aprova release.

## Decisão histórica — 2026-11-22 (superada pela decisão de 2026-12-01)

- **Busca principal:** YouTube Music alimenta exclusivamente Top, Artistas, Álbuns e Músicas. YouTube WEB alimenta exclusivamente o chip YouTube. As consultas são independentes e não usam Spotify, tampouco fallback cruzado entre chips.
- **Spotify:** fora da Busca e de seu enriquecimento de capas. Mantém-se apenas a infraestrutura independente de fotografias de perfis de artistas e os recursos existentes de sincronização pessoal, que não são parte desta Busca. A sessão B de pesquisa deixa de ser oferecida para conexão.
- **Filtros antigos:** preferências fixadas de Spotify/YouTube são normalizadas em memória para as duas fontes fixas; a Busca não exibe seletor de fontes. Histórico mantém os IDs e o provedor real de resultados anteriores, sem falsificação.
- **MusicBrainz:** consulta opcional dentro do perfil do artista para navegar release groups, edições específicas e faixas. Identificadores MusicBrainz não são IDs de reprodução nem de álbum do YTM. A discografia normal do YTM permanece inalterada.
- **Álbum reconstruído:** ao tocar/baixar uma faixa de edição adicional, verificar sob demanda uma correspondência única no YTM por título e versão completos, crédito primário e duração próxima; sem correspondência inequívoca, mostrar indisponível, sem trocar gravação. Não gerar downloads, álbuns YTM ou queues artificiais.
- **Fronteiras:** não alterar o resolvedor de áudio, Media3, armazenamento de downloads, sync da conta pessoal, assinaturas nem IDs de aplicativo. O restante deste documento contém decisões históricas das etapas anteriores e não prevalece sobre as regras acima.


**Status:** Busca universal integrada pelo PR #95; reprodução exata pelo PR #97. A V217 apresenta os resultados em categorias e concentra a configuração das fontes em um painel.

**Data da consolidação:** 10/11/2026

**Repositório:** `FernandoDevCode/N-STOP`

**Destino canônico:** `nonstop`

**Autoridade:** este documento prevalece, para a Busca, sobre planos históricos e experimentais. `AGENTS.md` e `docs/SONORA_CONSOLIDATION.md` continuam prevalecendo nas regras gerais do repositório.

## Revisão estrutural pós-V217 · histórico superado pelas decisões acima

A V217 foi integrada pelo PR #104. A revisão abaixo atualiza os contratos de fontes, recuperação e ranking descritos nos checkpoints V217 deste documento. Os controles de pin e restauração, histórico, identidade de catálogo e fronteiras de reprodução continuam aplicáveis.

- O Spotify fornece os IDs, títulos, créditos e edições do catálogo musical pela API de busca já autorizada. Uma solicitação inicial cobre faixas, artistas e lançamentos, com até dez entradas por tipo. O fim de uma lista musical solicita a próxima página somente para aquele tipo. O estado da consulta guarda páginas e erros por tipo e mantém resultados já recebidos em falhas de continuação. O cliente respeita `Retry-After` entre consultas, páginas e enriquecimento de capas.
- Uma falha do Spotify inicia o fallback YouTube Music. Se a resposta Spotify omitir tipos, o fallback cobre apenas esses tipos. Uma lista de itens vazia e válida é uma resposta concluída. O painel mantém apenas a seleção musical Spotify. Preferências fixadas antigas mantêm a escolha musical, incluindo o alias YouTube Music.
- Top, Artistas, Álbuns e Músicas usam entidades de catálogo por tipo. Álbuns incluem singles com o tipo de lançamento do provedor. YouTube WEB permanece no chip YouTube, com a chamada independente da mesma consulta já usada na V217. Um resultado Spotify com equivalente no YouTube aparece em sua categoria musical com o ID do Spotify.
- O ranking usa faixas ordenadas de evidência. Título com crédito explícito indica intenção mais forte que um título coincidente. IDs de crédito corroboram artistas exatos ou parciais. Correspondências equivalentes, prefixos, termos, participação e vínculo com lançamento ajudam a ordenar os demais candidatos. A posição no provedor e a chave estável resolvem empates. A pontuação ordinal do YouTube WEB preserva sua ordenação. Resultados legítimos de baixa relevância permanecem disponíveis.
- Um toque em faixa, álbum ou artista Spotify só usa um destino YouTube Music quando a resolução encontra um candidato único com os metadados exigidos para aquele tipo. A faixa verifica créditos, edição, duração e explicitude. O lançamento verifica os créditos, o ano e o tipo. O histórico armazena o destino de navegação separadamente da identidade Spotify. A reprodução de vídeo YouTube WEB continua enviando seu próprio ID ao fluxo exato.

As seções abaixo registram o contrato e a integração até a V217.

## 1. Registro da preparação

O checkout auditado estava em `codex/search-checkpoint-0`, no commit `0ded5dbad41c967f603fe80f5cb14c4986718cff`. Na auditoria, `nonstop`, o merge-base e o HEAD apontavam para o mesmo commit; o remoto também declarava `nonstop` como branch padrão. A branch de trabalho não substitui a regra canônica: os futuros branches/worktrees devem nascer da `nonstop` atualizada e os PRs devem ter base `nonstop`.

Estado inicial observado:

```text
## codex/search-checkpoint-0
 M feature/search/src/main/kotlin/com/stash/feature/search/SearchScreen.kt
 M feature/search/src/main/kotlin/com/stash/feature/search/SearchViewModel.kt
 M gradle.properties
?? docs/sonora/SEARCH_REWORK_PLAN.md
?? tools/sonora-emulator-smoke.ps1
?? tools/sonora_emulator_capture.ps1
```

As alterações locais preexistentes não pertencem a esta preparação e não podem ser descartadas, sobrescritas ou incorporadas automaticamente. Em especial, preservar sem edição:

- `gradle.properties`;
- `tools/sonora-emulator-smoke.ps1`;
- `tools/sonora_emulator_capture.ps1`;
- as alterações Kotlin já presentes em `SearchScreen.kt` e `SearchViewModel.kt`.

Este trabalho documental só pode alterar `AGENTS.md` e este arquivo. Não cria worktrees, não implementa a Busca e não faz commit, push ou merge.

## 2. Decisões de produto consolidadas

1. A Busca é **universal**. Uma consulta produz uma coleção ordenada pelo motor; a apresentação V217 deriva localmente Top, Artistas, Álbuns, YouTube e Músicas.
2. Há duas opções de catálogo, **Spotify e YouTube**, ambas ativas por padrão. Spotify consulta o catálogo YouTube Music e preserva sua identidade. YouTube consulta o catálogo WEB independente.
3. Um botão junto ao campo abre o painel de fontes com as duas opções, persistência e restauração. Os chips de categoria aparecem quando a consulta contém texto.
4. Ao fixar a seleção, o conjunto atual é salvo imediatamente e atualizado a cada alteração. A seleção temporária dura a sessão atual.
5. “Restaurar padrão” fica no painel e é acionável quando a seleção difere de `{SPOTIFY, YOUTUBE}`.
6. A Busca musical funciona sem sessão Spotify. O Spotify fornece somente imagens e metadados usados para verificação visual. Sua indisponibilidade conserva as imagens originais.
7. A proveniência de cada resultado está disponível nas opções por pressão longa e na semântica da linha.
8. Vídeos raros, demos, covers, lives, remixes e versões escolhidas pelo usuário são resultados legítimos. Não substituir silenciosamente um vídeo selecionado por uma gravação “canônica” e não deduplicar agressivamente versões alternativas.
9. A seleção de fontes visíveis na Busca não controla nem descreve, por si só, a infraestrutura interna usada posteriormente para resolver áudio. Fonte de catálogo e fonte/ID de áudio são identidades diferentes.
10. Mini-player, bottom navigation, perfis de artista e identidade visual Sonora são preservados. Este rework não redesenha chrome global nem perfis.
11. O mecanismo de reprodução, Media3, downloads, fila e resolução de stream não mudam nesta tarefa. A Busca apenas entrega identidades separadas e aciona as fronteiras existentes.
12. A busca do YouTube convencional usa InnerTube WEB independente, sem YouTube Data API v3, NewPipeExtractor ou yt-dlp na pesquisa. O cliente e o adaptador já alimentam a Busca universal e o toque aciona a reprodução exata quando há um ID elegível.
13. Uma sessão temporária da Busca dura enquanto a mesma instância de navegação da Busca existir. A seleção não fixada é conservada ao abrir artista/álbum e voltar para essa instância; é descartada ao iniciar uma nova instância/sessão da Busca. A seleção fixada é restaurada em qualquer sessão futura.

## 3. Escopo e não escopo

### Incluído

- consulta universal e agregação de provedores;
- filtros por fonte, alfinete e persistência da preferência;
- estados independentes por fonte e falha parcial;
- modelo visual único e histórico de pesquisas;
- ordenação, identificação conservadora de duplicatas e contrato UI/motor;
- Compose da Busca e dados simulados aderentes ao contrato;
- investigação e, depois de aprovada, integração de catálogo do YouTube convencional.

### Excluído

- mudança no player, Media3, extração de áudio, download, autenticação, mini-player, navegação global ou perfis;
- substituição automática de versões, canonicalização de escolhas ou deduplicação sem identidade forte;
- novas funcionalidades de recomendação, charts, personalização ou suporte a novos tipos de resultado;
- exceções por artista, álbum, faixa ou serviço;
- uso de filtros de exibição como configuração do resolvedor de áudio.

## 4. Contrato compartilhado entre Motor e Interface

Os nomes abaixo são normativos. A implementação Kotlin pode acrescentar detalhes mecânicos, mas não alterar sem aprovação os significados, defaults ou transições.

### 4.1 Fontes e tipos

```kotlin
enum class CatalogSource {
    SPOTIFY,
    YOUTUBE,
    YOUTUBE_MUSIC,
}

enum class SearchResultType {
    TRACK,
    VIDEO,
    ARTIST,
    ALBUM,
}

```

- `TRACK` representa uma faixa de catálogo; `VIDEO` preserva a identidade de vídeo e suas versões; `ARTIST` e `ALBUM` abrem as rotas já suportadas quando houver uma identidade navegável.
- Não converter `VIDEO` em `TRACK`, nem trocar seu ID, para favorecer uma versão canônica.
- Uma fonte pode não suportar todos os tipos. Ausência de suporte não autoriza inventar resultados nem mudar o tipo retornado.

### 4.2 Seleção de fontes e persistência

`SearchSourceSelection.enabled` guarda os filtros visuais com os nomes já persistidos. `activeCatalogs` deriva o conjunto de catálogos reais.

| Filtro visual | Catálogo consultado |
| --- | --- |
| Spotify | YouTube Music |
| YouTube | YouTube WEB |

Spotify visual ativo gera uma consulta para YouTube Music, enquanto YouTube visual ativo consulta YouTube WEB de forma independente. Desativar Spotify cancela somente a consulta YouTube Music e seu enriquecimento. Alterar YouTube não muda o ID nem o estado do catálogo musical; identificação, navegação e histórico permanecem vinculados à fonte real. Seleções fixadas antigas contendo `CatalogSource.YOUTUBE_MUSIC` são normalizadas para `CatalogSource.SPOTIFY` na leitura e na gravação, sem migrar identidades de resultados.

```kotlin
data class SearchSourceSelection(
    val enabled: Set<CatalogSource>,
    val isPinned: Boolean,
)

val DefaultSearchSources = setOf(
    CatalogSource.SPOTIFY,
    CatalogSource.YOUTUBE,
)
```

Regras de transição:

- início sem preferência fixada: `enabled = DefaultSearchSources`, `isPinned = false`;
- somente Spotify/YouTube são alternáveis pela UI; consultas são iniciadas ou canceladas quando o conjunto de catálogos efetivos muda;
- seleção vazia é permitida; com consulta ativa mostra orientação para ativar ao menos uma fonte, sem disparar provedores. Com consulta vazia, mostrar somente histórico ou prompt, nunca o controle de fontes;
- ao ativar o alfinete, persistir imediatamente o conjunto atual e `isPinned = true`;
- enquanto fixado, toda mudança de filtro atualiza a preferência persistida;
- ao desativar o alfinete, manter a seleção atual apenas durante a sessão e persistir `isPinned = false`; na próxima sessão, usar o padrão;
- navegar para um resultado e voltar à mesma instância da Busca conserva a seleção temporária em memória; criar uma nova instância da Busca inicia outra sessão e usa o padrão, salvo seleção fixada;
- “Restaurar padrão” define explicitamente `{SPOTIFY, YOUTUBE}`, disponível durante consulta ativa apenas para escolha diferente do padrão. Se fixado, atualiza o valor persistido; se temporário, altera somente a sessão atual;
- não inferir seleção a partir de login, disponibilidade, erro ou infraestrutura de áudio. Uma fonte selecionada pode estar `unavailable`.

### 4.3 Identidades separadas

```kotlin
data class CatalogIdentity(
    val source: CatalogSource,
    val catalogId: String,
    val catalogUri: String? = null,
)

data class AudioIdentity(
    val provider: String,
    val audioId: String,
)
```

- `CatalogIdentity` é obrigatória e determina a origem exibida e a navegação.
- `AudioIdentity` é opcional. Ela só existe quando já é conhecida com segurança; não é derivada pela Interface.
- IDs Spotify, YouTube e YTM nunca são gravados no campo uns dos outros.
- Resolver áudio depois de uma ação não muda título, arte, fonte, tipo ou `catalogId` do item escolhido.
- Se o áudio não puder ser resolvido pela fronteira existente, a ação falha claramente; não toca outro vídeo ou versão por aproximação silenciosa.

### 4.4 Modelo visual único

```kotlin
data class UniversalSearchResult(
    val identity: CatalogIdentity,
    val audioIdentity: AudioIdentity? = null,
    val type: SearchResultType,
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val durationMs: Long?,
    val isExplicit: Boolean,
    val versionLabel: String?,
    val providerRank: Int,
    val rankingScore: Double,
    val supportedActions: Set<SearchResultAction>,
)

enum class SearchResultAction {
    PLAY,
    PLAY_NEXT,
    ADD_TO_QUEUE,
    START_RADIO,
    ADD_TO_PLAYLIST,
    DOWNLOAD,
    NAVIGATE,
}
```

- `stableKey` é uma propriedade derivada de fonte + tipo + `catalogId`; não é fornecida pelo chamador e nunca usa posição na lista.
- `rankingScore` é normalizado pelo Motor para `0.0..1.0`; a Interface não recalcula relevância.
- `versionLabel` conserva qualificadores recebidos, como live, demo, cover ou remix; não é usado para esconder versões.
- Campos ausentes permanecem nulos e recebem tratamento visual neutro. A Interface não fabrica metadados.
- O mesmo modelo alimenta dados reais, fixtures, previews e testes do Codex Visual.
- `supportedActions` é a fonte única de disponibilidade. A Interface só exibe/habilita uma ação presente no conjunto; ausência significa que a integração correspondente não existe ou não está comprovada para aquele resultado.

### 4.5 Estado por fonte e estado agregado

```kotlin
sealed interface SourceSearchState {
    data object Idle : SourceSearchState
    data class Loading(
        val query: String,
        val previous: List<UniversalSearchResult> = emptyList(),
        val isRetry: Boolean = false,
    ) : SourceSearchState
    data class Data(val query: String, val items: List<UniversalSearchResult>) : SourceSearchState
    data class Empty(val query: String) : SourceSearchState
    data class Unavailable(val query: String, val reason: UnavailableReason) : SourceSearchState
    data class Error(val query: String, val message: String, val canRetry: Boolean) : SourceSearchState
}

enum class UnavailableReason {
    AUTHENTICATION_REQUIRED,
    NOT_IMPLEMENTED,
    SERVICE_DISABLED,
}

data class UniversalSearchUiState(
    val query: String,
    val selection: SearchSourceSelection,
    val sourceStates: Map<CatalogSource, SourceSearchState>,
    val orderedResults: List<UniversalSearchResult>,
    val recentSearches: List<RecentSearchItem>,
    val artworkOverrides: Map<String, String>,
)
```

Semântica:

- `idle`: consulta ainda não elegível ou fonte não consultada;
- `loading`: consulta em andamento; `previous` só pode ser não vazio em retry explícito da mesma `query` (`isRetry = true`);
- `data`: um ou mais itens válidos;
- `empty`: a fonte respondeu sem itens;
- `unavailable`: a consulta não pode ser feita nas condições atuais, por exemplo quando o serviço está desabilitado;
- `error`: tentativa falhou; contém retry somente quando seguro.

Cada catálogo efetivamente selecionado evolui de forma independente. Uma fonte indisponível ou com erro não derruba dados das outras. A lista universal contém resultados `data` das fontes bem-sucedidas; a UI mostra aviso discreto e ação por fonte para falhas parciais. Só existe erro de página inteira quando nenhuma fonte selecionada fornece dados e pelo menos uma falha; só existe vazio global quando todas as fontes selecionadas concluíram como `empty`. Um catálogo é desativado quando nenhum filtro marcado aponta para ele.

Todos os estados não ociosos carregam a consulta que os produziu. `UniversalSearchUiState` só aceita estados cuja `query` coincide com sua consulta atual. Ao mudar a consulta, resultados anteriores são removidos da lista universal; eles não podem ser publicados como dados nem como `Loading.previous` da nova consulta. Reutilização de `previous` é exclusiva de retry da mesma consulta.

Cada item de `Data.items` ou `Loading.previous` deve pertencer à `CatalogSource` usada como chave daquele estado em `sourceStates`. Cada item de `orderedResults` deve ser integralmente igual a um item visível do estado da mesma fonte; igualdade apenas de `stableKey` não basta e não autoriza trocar identidade, tipo, título, áudio ou ações no agregado.

### 4.6 Ordenação universal

O motor entrega `orderedResults` em ordem global. A interface usa essa ordem para escolher o destaque e mantém a ordem relativa de cada categoria.

1. ordenar por `rankingScore` decrescente;
2. em empate, preservar `providerRank` crescente;
3. persistindo o empate, usar a ordem estável `YOUTUBE`, `YOUTUBE_MUSIC` e depois `stableKey`;
4. manter uma única coleção ordenada no motor;
5. chegada tardia de uma fonte pode recalcular a lista, mas itens com a mesma identidade e score mantêm desempate determinístico.

A normalização de relevância entre provedores precisa de teste com consultas representativas antes de congelar pesos. O contrato de mocks deve incluir scores variados, mas não transforma pesos simulados em evidência de qualidade real.

### 4.7 Duplicatas e versões

- Remover automaticamente apenas repetição do mesmo `(source, type, catalogId)` na mesma resposta.
- Resultados de fontes diferentes permanecem separados na primeira entrega, mesmo quando título e artista parecem iguais.
- Título, artista, duração aproximada ou artwork não bastam para colapsar itens.
- Um eventual detector pode marcar candidatos a duplicata para telemetria/teste, mas não escondê-los sem identidade forte e aprovação de produto.
- Demos, covers, lives, remixes, remasters, edits, versões acústicas e vídeos raros permanecem visíveis e selecionáveis.

### 4.8 Imagens e histórico

`artworkOverrides` contém somente URLs de apresentação indexadas pela chave estável do resultado. As imagens do catálogo são publicadas primeiro. O enriquecimento resulta em atualização visual, preservando as identidades, a ordem, as ações e os metadados usados para navegação.

- **Faixas YouTube Music:** título e artista completos, incluindo qualificadores, lançamento explícito, duração e marcação de conteúdo quando disponíveis. O Spotify precisa oferecer uma correspondência única.
- **Álbuns YouTube Music:** título completo, artista, ano e tipo compatível. Versões disputadas ou metadados insuficientes conservam as capas de origem.
- **Fotografias de artistas:** escolha manual, foto Spotify validada e imagem original, conforme o repositório compartilhado. O perfil continua responsável por verificar a referência via `SpotifyArtistPhotoLookup` e por procurar a mesma fotografia em resolução superior.
- **Vídeos:** conservam o thumbnail de origem. Quando ausente, usam o thumbnail do ID de vídeo exato, se válido.
- **Orçamento:** uma consulta Spotify de capas por vez para resultados elegíveis visíveis. Cada resultado é tentado uma vez por consulta ativa, e a troca de consulta cancela o trabalho anterior. Cache em memória de até 256 entradas, com 24 horas para acertos, 30 minutos para ausência de correspondência e espera curta para falhas transitórias. Resposta 429 respeita `Retry-After`.
- **Abertura de álbum:** navegação e histórico levam a capa exibida na hora do toque, com o ID original do YouTube Music.


```kotlin
data class RecentSearchItem(
    val id: String,
    val kind: RecentSearchKind,
    val label: String,
    val subtitle: String?,
    val resultIdentity: CatalogIdentity?,
)

enum class RecentSearchKind { QUERY, RESULT }
```

- preservar a capacidade atual de registrar consulta submetida e resultado aberto;
- manter limite, ordem recente, remoção individual e limpar tudo já existentes;
- deduplicar consultas por texto normalizado e resultados por `CatalogIdentity`, sem misturar fontes por título;
- tocar uma consulta restaura o texto; tocar um resultado usa sua identidade original;
- o histórico não persiste `AudioIdentity` resolvida e não altera filtros ou alfinete.

### 4.9 Ações e callbacks oferecidos à Interface

```kotlin
interface UniversalSearchActions {
    fun onQueryChanged(query: String)
    fun onSearchSubmitted()
    fun onClearQuery()
    fun onSourceToggled(source: CatalogSource)
    fun onPinToggled()
    fun onRestoreDefaultSources()
    fun onRetrySource(source: CatalogSource)
    fun onVisibleResultsChanged(query: String, stableKeys: Set<String>)
    fun onResultAction(
        result: UniversalSearchResult,
        action: SearchResultAction,
        displayedArtworkUrl: String? = null,
    )
    fun onRecentSelected(item: RecentSearchItem)
    fun onRecentRemoved(item: RecentSearchItem)
    fun onRecentCleared()
}
```

- A Interface não chama clientes de rede, DataStore ou resolvedores diretamente.
- `onResultAction` só é executável quando `action in result.supportedActions`; preserva a identidade escolhida e delega à fronteira existente.
- A interface V217 oferece as ações conectadas nesta rota: reprodução exata, navegação e consulta aos metadados do item.
- A reprodução de resultados elegíveis percorre `PlayerRepository.playExactSearchResult` pelo fluxo integrado.
- As fixtures compartilhadas fornecem somente DTOs e estados puros. A implementação fake de `UniversalSearchActions`, com no-ops ou gravação de eventos, é responsabilidade do Codex Visual em seu componente isolado.

## 5. Comportamentos de referência para dados simulados

O Codex Visual deve conseguir demonstrar, sem integração real:

- consulta vazia com e sem histórico;
- dois filtros ativos (Spotify e YouTube), com resultados reais do YouTube Music e YouTube WEB independentes e sem terceiro chip;
- duas fontes em `loading` e uma com dados anteriores;
- dados intercalados de faixa, vídeo, artista e álbum;
- falha parcial com resultados preservados;
- vazio global e seleção vazia;
- filtros temporários, alfinete ativado/desativado e restauração explícita;
- artwork ausente, texto longo, explícito e versões live/demo/cover/remix;
- mini-player presente/ausente e bottom navigation preservada.

Fixtures não podem ser apresentadas como prova de integração, relevância, latência ou viabilidade de reprodução.

Fixtures do YouTube convencional servem somente para renderização e invariantes do DTO. Elas não simulam cliente, rede, autenticação, disponibilidade ou reprodução e não permitem declarar a fonte pronta.

## 5.1 Compatibilidade temporária durante o paralelo (histórico)

- O Motor implementa componentes isolados e não quebra nem substitui a `SearchScreen` atual durante seu workstream.
- O Visual implementa um componente Compose isolado, alimentado exclusivamente pelos DTOs, callbacks e fixtures compartilhados; não depende do novo Motor nem altera o `SearchViewModel` atual.
- A `SearchScreen`/`SearchViewModel` atuais permanecem compatíveis até a etapa de integração.
- A conexão definitiva entre Motor e Visual acontece somente após os dois workstreams, na ordem da seção 7.
- O contrato usa um único tipo para cada conceito. Não criar enums de fase paralelos ao sealed state, modelos duplicados de seleção/resultado ou adapters que representem exatamente o mesmo estado sem necessidade de fronteira.

## 6. Divisão de trabalho da integração inicial (histórico)

Antes de abrir os dois worktrees de implementação, materializar este contrato em um pequeno **bootstrap comum** na `nonstop`: somente DTOs/interfaces/fixtures-base acordados, sem rede ou UI. Os dois worktrees devem nascer do mesmo SHA após esse bootstrap. Esses arquivos ficam congelados durante o paralelo; qualquer mudança exige acordo explícito e atualização deste documento. Isso evita que os agentes criem cópias incompatíveis do contrato.

### A — MOTOR

Responsável por APIs, provedores, catálogo, agregação, ordenação, matching conservador, filtros, persistência e performance.

Pode alterar/criar:

- `data/spotify/src/main/kotlin/com/stash/data/spotify/**` e testes correspondentes, apenas para busca de catálogo;
- o local aprovado após o spike para o cliente de YouTube convencional e seus testes;
- `data/ytmusic/**` apenas quando necessário para adaptar resultados ao contrato, sem mudar perfis ou reprodução;
- `feature/search/src/main/kotlin/com/stash/feature/search/engine/**`;
- `feature/search/src/main/kotlin/com/stash/feature/search/SearchViewModel.kt`;
- `feature/search/src/main/kotlin/com/stash/feature/search/SearchSourcePreferences.kt`;
- testes JVM do Motor em `feature/search/src/test/**` com nomes `*EngineTest`, `*RankingTest`, `*PersistenceTest` ou `SearchViewModelTest`.

Não pode alterar `SearchScreen.kt`, componentes Compose, strings visuais, player, Media3, downloads, navegação ou perfis.

### B — INTERFACE

Responsável por Compose, campo, painel de filtros, alfinete, lista universal, linhas, estados, animações e UX.

Pode alterar/criar:

- `feature/search/src/main/kotlin/com/stash/feature/search/SearchScreen.kt`;
- `feature/search/src/main/kotlin/com/stash/feature/search/SongRow.kt` somente para a apresentação universal, sem mudar ações;
- `feature/search/src/main/kotlin/com/stash/feature/search/ui/**`;
- `feature/search/src/main/kotlin/com/stash/feature/search/fixtures/**`;
- `feature/search/src/main/res/values/strings.xml` e `values-pt-rBR/strings.xml`, somente chaves da Busca;
- testes Compose/semântica/captura da Busca em `feature/search/src/androidTest/**` e fixtures/tests visuais específicos.

Não pode alterar ViewModel, clientes, persistência, ranking, matching, player, Media3, downloads, navegação ou perfis.

### Arquivos compartilhados congelados

- DTOs e interfaces do bootstrap que materializarem a seção 4;
- `RecentSearch.kt` e `RecentSearchesStore.kt`, salvo correção previamente aprovada e executada pelo Motor;
- Gradle e catálogos de dependência;
- arquivos de navegação e chrome global.

Nenhum agente pode, por iniciativa própria, mudar arquitetura, defaults, semântica do alfinete, ordenação, deduplicação, escopo ou ownership. Dúvidas retornam para decisão antes do código.

## 7. Ordem da integração inicial (histórico)

1. Revisar e aprovar esta base documental.
2. Atualizar `nonstop` por fast-forward, confirmar árvore limpa ou separar com segurança alterações locais e registrar o SHA.
3. Materializar e testar o bootstrap comum do contrato; PR para `nonstop` e integração antes dos worktrees paralelos.
4. Criar os worktrees A e B do mesmo SHA integrado da `nonstop`.
5. Integrar primeiro **A — Motor** em `nonstop`, pois ele prova provedores, persistência e estado real sem depender do redesign.
6. Atualizar/rebasear **B — Interface** sobre a `nonstop` já com A, trocar fixtures pelo estado real sem alterar o contrato e integrar B.
7. Executar aceite conjunto, regressões e validação visual; somente então publicar artefato a partir do commit integrado.

Não encadear PR B sobre branch A. Ambos os PRs têm base `nonstop`; B é atualizado depois da integração de A.

## 8. Testes de aceite

### Contrato e Motor

- [ ] padrão do painel: Spotify e YouTube ativos, persistência inativa;
- [ ] seleção temporária não reaparece em nova sessão;
- [ ] ativar alfinete persiste imediatamente; alteração fixada atualiza persistência; desativar volta ao padrão na sessão seguinte;
- [ ] restaurar padrão só ocorre por ação explícita e respeita o estado fixado/temporário;
- [ ] uma chamada por catálogo efetivo. Spotify visual consulta YouTube Music; YouTube visual consulta YouTube WEB; preferências legadas YTM migradas para Spotify;
- [ ] com Spotify indisponível, a busca musical mantém resultados e capas de origem;
- [ ] sucesso parcial preserva e ordena resultados; retry afeta só a fonte pedida;
- [ ] query nova não publica resposta antiga; cancelamento e erro não misturam consultas;
- [ ] coleção agregada segue score e desempates definidos, e a apresentação preserva a ordem relativa em cada categoria;
- [ ] dedupe remove só identidade idêntica na mesma fonte e preserva versões alternativas;
- [ ] IDs de catálogo e áudio nunca são intercambiados;
- [ ] histórico preserva consulta/resultado, fonte e remoções existentes;
- [ ] nenhuma resolução de áudio ocorre por digitação, carregamento ou scroll;
- [ ] baseline e p50/p95 distinguem debounce, rede, parsing, agregação e primeira linha.

### Interface

- [ ] sem consulta: título, campo com botão de filtros e recentes/prompt; com texto: chips de categorias com semântica acessível e rolagem horizontal; painel com opções de catálogo, persistência e restauração;
- [ ] proveniência disponível na semântica e na folha de opções do resultado;
- [ ] todos os seis estados por fonte e falha parcial representados;
- [ ] Top destaca o primeiro resultado uma vez; seções abrem a categoria completa, que mantém as chaves e a ordem recebida;
- [ ] seleção vazia, histórico, limpar, IME Search, retry e restauração funcionam;
- [ ] live/demo/cover/remix aparecem sem aviso de substituição ou canonicalização;
- [ ] texto 150%, 280/390/480 dp, teclado aberto, artwork ausente e tema AMOLED não quebram layout;
- [ ] animações não escondem mudanças de fonte/estado e respeitam redução de movimento;
- [ ] mini-player, bottom navigation, insets, perfis e identidade visual Sonora não regrediram.

### Integração

- [ ] fixtures e estado real usam os mesmos DTOs e callbacks, sem adaptador paralelo de produto;
- [ ] YouTube Music e YouTube WEB podem aparecer juntos. YouTube Music participa quando Spotify visual está ativo, sem terceiro chip;
- [ ] indisponibilidade de uma fonte não apaga resultados das demais;
- [ ] tocar um vídeo conserva exatamente seu `catalogId` e sua versão até a fronteira existente;
- [ ] mecanismo de reprodução, fila, downloads e Media3 não tiveram diff;
- [ ] testes JVM/Compose pertinentes, `git diff --check` e build do módulo passam;
- [ ] validação em emulador é reportada separadamente de eventual validação no Redmi.

## 9. Pendências técnicas ainda não comprovadas

1. **YouTube convencional:** InnerTube WEB aprovado; validar disponibilidade regional, SafeSearch, manutenção e comportamento Android antes da integração. Apenas vídeos são expostos nesta versão.
2. **Reprodução de item YouTube:** confirmar, sem mudar o player nesta tarefa, quais IDs a fronteira atual aceita e quais limitações existem. Catálogo disponível não significa áudio reproduzível.
3. **Capas Spotify:** verificar cobertura com sessão conectada e consultas reais. A disponibilidade do enriquecimento é independente da busca de catálogo.
4. **YouTube Music:** confirmar se a implementação atual distingue com segurança faixa e vídeo e quais IDs de artista/álbum abrem as rotas preservadas.
5. **Normalização de ranking:** medir escalas dos provedores e validar consultas conhecidas antes de fixar pesos. A ordem estrutural está definida; a calibração não está provada.
6. **Cancelamento HTTP:** verificar se cancelar a coroutine encerra cada request real, em vez de apenas ignorar a resposta tardia.
7. **Performance e jank:** não há baseline numérica suficiente para abertura, digitação, primeira linha e rolagem da lista universal.
8. **Disponibilidade visual:** quando o Spotify estiver indisponível ou sem sessão, o enriquecimento conserva a capa de origem em silêncio.
9. **Contrato de tipos do YouTube:** se a integração não fornecer `TRACK`, `ARTIST` ou `ALBUM` confiáveis, retornar apenas tipos comprovados; não inferir por heurística visual.
10. **Fronteira de reprodução:** validar se `PlayerRepository.playTrack(Track)` pode ser reaproveitado sem perda de identidade ou mudança de player. Até essa prova, nenhuma ação `PLAY` deve ser anunciada como disponível por uma integração nova.

Essas pendências bloqueiam afirmações de viabilidade completa, não a construção da Interface com fixtures.

## 10. Documentos históricos com risco de conflito

| Documento | Risco | Tratamento |
| --- | --- | --- |
| `docs/sonora/SEARCH_REWORK_PLAN.md` antes desta consolidação | Definia duas abas, apenas uma fonte ativa, Spotify como aba padrão e ausência de mistura. | Substituído integralmente por esta versão: lista universal e filtros multi-seleção. |
| `docs/superpowers/specs/2026-04-17-search-artist-profile-design.md` | Define YTM como fonte única da Busca e acopla multi-categoria aos perfis. | Histórico. Preservar perfis já consolidados; não usar a exclusividade YTM como decisão atual. |
| `docs/superpowers/specs/2026-05-04-search-tab-overhaul-design.md` | Propõe preview/download lossless, prefetch e mudanças profundas na fronteira de áudio. | Fora do escopo. Não importar mudanças de player, cache, download ou resolvedor. |
| `docs/superpowers/specs/2026-07-01-search-track-actions-and-recent-searches-design.md` | É anterior ao contrato universal, mas descreve ações e recentes já existentes. | Preservar comportamento consolidado; adaptar identidade para incluir fonte, sem reabrir decisões de produto. |
| `docs/superpowers/specs/2026-03-25-stash-music-app-design.md` | Contém matching Spotify→YouTube e modelo antigo amplo do app. | Apenas contexto histórico. Não autoriza canonicalização nem mudança de reprodução. |
| `docs/superpowers/specs/2026-04-16-failed-matches-visibility-design.md` | Trata falhas de matching/sync, não estados de catálogo da Busca. | Não reutilizar sua UX ou estados automaticamente. |
| `labs/visual-preview/**` e capturas antigas | São referência/fixture ou evidência de versões anteriores, não contrato atual de produto. | Usar apenas para regressão e linguagem visual aprovada; não importar conteúdo ou arquitetura. |

## 11. Checklist desta preparação

- [x] `AGENTS.md` vigente lido; nenhum `AGENTS.md` adicional aplicável foi encontrado.
- [x] `docs/SONORA_CONSOLIDATION.md` lido e `nonstop` confirmada como destino canônico.
- [x] plano existente preservado e revisado no mesmo arquivo.
- [x] documentação histórica diretamente relacionada inspecionada e classificada sem promovê-la a autoridade.
- [x] decisões de produto atualizadas para lista universal, filtros individuais e alfinete.
- [x] contrato de fontes, seleção, persistência, resultados, IDs, tipos, estados, falha parcial, callbacks, histórico, ordenação e duplicatas definido.
- [x] comportamento temporário/fixado e restauração explícita definido.
- [x] duração da sessão temporária, isolamento entre consultas e retry da mesma consulta definidos.
- [x] ações existentes e disponibilidade por resultado incluídas sem implementar player.
- [x] compatibilidade temporária entre Motor, Visual e tela atual definida.
- [x] contrato Kotlin puro e fixtures materializados na branch de revisão.
- [x] testes JVM do contrato, suíte JVM do módulo e compilação Kotlin executados com sucesso.
- [x] workstreams, ownership de arquivos, ordem de integração e testes de aceite definidos.
- [x] riscos históricos e pendências técnicas não comprovadas registrados.
- [x] estado inicial, branch, HEAD e arquivos locais a preservar registrados.
- [x] nenhum Kotlin, Gradle, API, player, UI, dependência, emulador ou documento histórico alterado por esta preparação.
- [ ] Revisão humana e aprovação desta base documental.
- [ ] Bootstrap comum do contrato integrado em `nonstop` antes de criar os dois worktrees.
- [ ] Worktrees A e B criados do mesmo SHA integrado, somente após aprovação.

## 12. Git status final da preparação

```text
## codex/search-checkpoint-0
 M AGENTS.md
 M feature/search/src/main/kotlin/com/stash/feature/search/SearchScreen.kt
 M feature/search/src/main/kotlin/com/stash/feature/search/SearchViewModel.kt
 M gradle.properties
?? docs/sonora/SEARCH_REWORK_PLAN.md
?? tools/sonora-emulator-smoke.ps1
?? tools/sonora_emulator_capture.ps1
```

Em relação ao status inicial, somente `AGENTS.md` foi acrescentado à lista de arquivos modificados; o plano continuou untracked no mesmo caminho e foi atualizado. Os dois arquivos Kotlin, `gradle.properties` e os dois scripts permaneceram presentes com o mesmo estado observado, sem descarte ou sobrescrita por esta preparação.

## 13. Registro do bootstrap compartilhado

Branch e HEAD no início e no fim do bootstrap:

```text
codex/search-checkpoint-0
0ded5dbad41c967f603fe80f5cb14c4986718cff
```

Status no início do bootstrap:

```text
## codex/search-checkpoint-0
 M AGENTS.md
 M feature/search/src/main/kotlin/com/stash/feature/search/SearchScreen.kt
 M feature/search/src/main/kotlin/com/stash/feature/search/SearchViewModel.kt
 M gradle.properties
?? docs/sonora/SEARCH_REWORK_PLAN.md
?? tools/sonora-emulator-smoke.ps1
?? tools/sonora_emulator_capture.ps1
```

Arquivos criados pelo bootstrap:

- `feature/search/src/main/kotlin/com/stash/feature/search/contract/SearchContractModels.kt`;
- `feature/search/src/main/kotlin/com/stash/feature/search/contract/UniversalSearchActions.kt`;
- `feature/search/src/main/kotlin/com/stash/feature/search/contract/UniversalSearchFixtures.kt`;
- `feature/search/src/test/kotlin/com/stash/feature/search/contract/SearchContractTest.kt`.

Validações executadas:

```text
./gradlew :feature:search:testDebugUnitTest --tests com.stash.feature.search.contract.SearchContractTest :feature:search:compileDebugKotlin
BUILD SUCCESSFUL

./gradlew :feature:search:testDebugUnitTest
BUILD SUCCESSFUL
```

Status final do bootstrap:

```text
## codex/search-checkpoint-0
 M AGENTS.md
 M feature/search/src/main/kotlin/com/stash/feature/search/SearchScreen.kt
 M feature/search/src/main/kotlin/com/stash/feature/search/SearchViewModel.kt
 M gradle.properties
?? docs/sonora/SEARCH_REWORK_PLAN.md
?? feature/search/src/main/kotlin/com/stash/feature/search/contract/
?? feature/search/src/test/kotlin/com/stash/feature/search/contract/
?? tools/sonora-emulator-smoke.ps1
?? tools/sonora_emulator_capture.ps1
```

Durante o bootstrap, somente este plano e os quatro arquivos novos de contrato/teste foram editados. `AGENTS.md`, `gradle.properties`, `SearchScreen.kt`, `SearchViewModel.kt` e os scripts do emulador conservaram o estado preexistente. Nenhum worktree, commit, push ou merge foi criado.

## 14. Spike de busca no YouTube convencional sem Data API v3

Em 2026-11-10 foram executadas, com rede real, duas amostras para cada uma de seis consultas iguais (comum, demo, apresentação ao vivo, upload raro, cover e consulta artificial sem correspondência), limite de 15 s e sem baixar mídia. Os tempos abaixo são do ambiente de desenvolvimento, não medições em Android:

| Candidato | Sucesso | Média | Mediana | p95 | Observação |
| --- | ---: | ---: | ---: | ---: | --- |
| InnerTube WEB em `youtube.com/youtubei/v1/search` | 12/12 | 840 ms | 868 ms | 936 ms | Sem chave de projeto; paginação real, 18 itens na segunda página e zero IDs repetidos. |
| NewPipeExtractor 0.26.5 | 12/12 | 974 ms | 729 ms | 3.777 ms | O primeiro acesso foi o cold start; nas 11 amostras seguintes, média de 720 ms e p95 de 842 ms. |
| yt-dlp 2026.08.19 com `ytsearch20:` | 12/12 | 3.144 ms | 3.029 ms | 3.820 ms | Retornou 20 vídeos nas consultas úteis; `ytsearch` não expôs token estável de continuação. |

Os três preservaram o `videoId` original e encontraram a demo `JOvAJJI2Ui8`, a apresentação `JQ2pTamaqQ4`, o upload raro `9Vz-MkbnSg4` e o cover `MoL0u4fxUW4`, com título, canal, thumbnail e duração. InnerTube e NewPipe também distinguiram vídeos, canais e playlists. A consulta artificial ainda recebeu aproximações do YouTube em InnerTube e NewPipe; somente yt-dlp retornou zero, portanto consulta sem correspondência não pode ser inferida por texto aleatório.

Recomendação para revisão: usar InnerTube WEB convencional como candidato primário, reaproveitando OkHttp, kotlinx.serialization e o transporte existente, mas com parser próprio de `videoRenderer` e cancelamento que encerre o `Call`. NewPipe é a alternativa pura para Android com parser e paginação maduros, porém acrescentou seis artefatos de runtime e 3.702.880 bytes em JARs brutos antes de compressão/empacotamento; isso não é medição do delta do APK. yt-dlp já existe no aplicativo e seu `execute` pode ser interrompido, mas depende do runtime Python, é serializado no processo e foi substancialmente mais lento, sendo inadequado como caminho primário a cada digitação.

As três opções usam acesso automatizado não oficial. Os [Termos do YouTube](https://www.youtube.com/t/terms) restringem meios automatizados salvo as exceções neles descritas; a natureza pessoal do aplicativo não elimina esse risco. A aprovação humana deve tratar conformidade e tolerância a bloqueios antes da integração.

Antes da implementação faltam aprovação da alternativa e de seus termos, política de atualização contra mudanças do YouTube, regra aprovada para converter ordem do provedor em `rankingScore` sem inventar relevância, desenho de timeout/cancelamento e teste Android de memória, APK e reprodução. Estruturalmente, um vídeo cabe como `CatalogIdentity(CatalogSource.YOUTUBE, videoId)` e `SearchResultType.VIDEO`; isso não prova que todo resultado possa ser reproduzido e não autoriza substituir demo, cover ou live por outra versão.

### Implementação isolada aprovada — 2026-11-10

`YouTubeWebSearchClient` usa o OkHttpClient recebido e kotlinx.serialization existentes, descobre a configuração WEB pública na página inicial e consulta `/youtubei/v1/search`. Cada operação HTTP tem timeout de 15 s por padrão; cancelamento da coroutine chama `Call.cancel()`. Erros HTTP e respostas inválidas propagam falha, sem virar lista vazia. Metadados opcionais permanecem nulos; itens sem ID válido ou título são descartados. Duplicatas são preservadas para a deduplicação por identidade do engine existente.

A página retorna continuation e `nextRank`; o chamador deve fornecer esse valor como `rankOffset` na próxima página da mesma consulta. Posições de `videoRenderer` incompletos são preservadas como lacunas. O adaptador retorna somente `YOUTUBE`/`VIDEO`, sem áudio ou ações executáveis. O score `1.0 / (providerRank + 1.0)` é uma convenção ordinal provisória aprovada, não relevância medida.

Testes locais usam fixture JSON e MockWebServer para metadados, campos ausentes, vazio, IDs duplicados, paginação, 429, timeout e cancelamento efetivo (evento OkHttp `canceled` e `Call.isCanceled()`). O adaptador testa demos, lives e covers sem substituir IDs. Não há conexão com SearchScreen/SearchViewModel nem alteração em InnerTubeClient, resolvedores ou dependências.

Validação: `:data:ytmusic:testDebugUnitTest`, `:feature:search:testDebugUnitTest`, `:data:ytmusic:compileDebugKotlin` e `:feature:search:compileDebugKotlin` concluíram com `BUILD SUCCESSFUL`. Os cinco testes novos do cliente passaram. Esta implementação foi validada com rede local simulada; a evidência de rede externa continua sendo o spike acima. Limitações: a configuração WEB é descoberta a cada página (uma requisição adicional), o timeout é por chamada HTTP e a continuidade da consulta/offset é responsabilidade do chamador. Memória, latência e reprodução em Android permanecem sem validação nesta etapa.


## Checkpoint de reprodução exata na Busca universal

Esta etapa sucede as decisões históricas de somente navegação. Resultados `TRACK` e `VIDEO` do YouTube Music e `VIDEO` do YouTube WEB oferecem `PLAY` quando o catálogo fornece um `videoId` válido. O filtro visual Spotify continua consultando o YouTube Music. A identidade de catálogo e `AudioIdentity("youtube", videoId)` mantêm o identificador original, inclusive em lives, demos, remixes e covers.

O toque chama `PlayerRepository.playExactSearchResult`. A persistência usa somente o identificador YouTube, confirma a linha retornada e encaminha o ID ao resolvedor YouTube existente. O cache de URLs por ID de biblioteca é ignorado para esse fluxo, inclusive na renovação da URL durante a reprodução. Se a linha mudar de identidade ou o vídeo selecionado estiver indisponível, o fluxo falha sem procurar outra gravação. O item mantém o ID persistido para o mini-player e a fila de um item. A última solicitação da Busca prevalece e os toques repetidos durante a preparação são ignorados.

A precisão se aplica ao toque na Busca e às renovações do item que permanece carregado. O estado persistido de retomada após encerramento do processo guarda apenas o ID de biblioteca e reconstitui o item pelas regras gerais da biblioteca. Estender a garantia de identidade à retomada fria exigiria persistir o modo de resolução junto à fila e propagá-lo pelas entradas de retomada, inclusive comandos de mídia do sistema.

## Contrato de interface V217

| Estado | Apresentação |
| --- | --- |
| Consulta vazia ou apenas espaços | Título, campo, botão de filtros e histórico recente ou orientação. |
| Consulta ativa | Chips horizontais Top → Artistas → Álbuns → YouTube → Músicas. A elegibilidade da busca e o debounce continuam sob responsabilidade do motor. |
| Top | O primeiro item da coleção ordenada é a melhor correspondência. Abaixo, cada categoria com outros resultados mostra até três itens na ordem recebida e oferece “Ver tudo”. As seções seguem o primeiro item de cada grupo na coleção ordenada. |
| Artistas e Álbuns | Cada categoria lista seu tipo de resultado na ordem recebida. Retratos circulares para artistas e capas quadradas para álbuns. |
| YouTube | Vídeos do catálogo YouTube WEB. A categoria continua acessível com a fonte desligada e orienta a ativá-la nos filtros. |
| Músicas | Faixas e vídeos musicais do YouTube Music, com o enriquecimento de capas já disponível. |
| Falha parcial, carregamento ou ausência de resultados | Top considera as fontes ativas. As categorias consideram os catálogos pertinentes e oferecem retry por fonte quando disponível. |
| Configuração | O botão do campo abre a folha de fontes. A seleção fixada, a migração de preferências legadas e a restauração continuam nas rotinas existentes. |

A seleção de categoria e “Ver tudo” usam apenas a coleção disponível. Mudanças de fontes e retry continuam delegados à sessão. Playlists passam a ser elegíveis como categoria quando o motor expuser esse tipo de resultado. As linhas mantêm as ações declaradas pelo resultado e o ID original. A folha contextual mostra metadados, proveniência e ações executáveis.

A janela da Busca usa uma base grafite no escuro, preto em AMOLED e neutra no claro. `StashScaffold` pinta essa base na rota Busca para cobrir também a área atrás da barra de status e deixa a própria tela consumir os insets do teclado. A navegação inferior e o mini-player continuam sob a composição do aplicativo.
