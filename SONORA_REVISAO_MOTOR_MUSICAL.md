# Sonora — Revisão estrutural do motor musical

**Data:** 12/12/2026

**Base de referência:** v249 — `0.9.213-sonora-library-home`, commit `7097ba132c82880d570a6eb96a0b58313fd00716`

**Repositório:** `FernandoDevCode/N-STOP` (nome pretendido: Sonora)

**Branch canônica:** `nonstop`

**Status em 12/12/2026** · Plano aprovado. A execução e a validação local estão registradas no relatório de implementação. A integração e a homologação permanecem sujeitas à auditoria.

## Acompanhamento da revisão

[Diagnóstico](docs/sonora/motor-musical-v249/DIAGNOSTICO.md) · [Baseline](docs/sonora/motor-musical-v249/BASELINE.md) · [Matching](docs/sonora/motor-musical-v249/MATCHING.md) · [Experimentos e evidências](docs/sonora/motor-musical-v249/EXPERIMENTOS.md) · [Plano aprovado](docs/sonora/motor-musical-v249/PLANO.md) · [Implementação](docs/sonora/motor-musical-v249/IMPLEMENTACAO.md) · [Validação local](docs/sonora/motor-musical-v249/VALIDACAO.md)

Esta cópia local acompanha a especificação de 12/12/2026 fornecida em Downloads, ausente da raiz no SHA de referência. Original preservado com SHA-256 `b0c4713b6beaf1326fc6b01f05c87917af853106f3ca5a884ffef5c1607b781e`. A decisão posterior de 12/12/2026 substitui apenas a autoridade do catálogo na Busca e o caminho de seleção direta. Os demais requisitos e critérios permanecem. A divisão operacional em quatro fases segue o pedido desta execução. A nova proposta só altera os contratos vigentes com a aprovação e a implementação correspondentes. O fluxo canônico permanece em `nonstop`. Revalidar a base antes de implementar.

- **Reprodução.** Na série de 30 seleções, quatro recusas antes do stream e 26 inícios diretos com mudança de título e sinal no mixer. As quatro próximas seleções válidas tiveram sucesso. O bloqueio global relatado continua sem reprodução. Cache com chave 0 e perda de identidade no prefetch foram reproduzidos isoladamente.
- **Equivalência.** 110 alvos, 769 pares examinados por agentes antes da decisão Kotlin, 22 alvos reservados. Cobertura demonstrada de 23/44 no recorte com equivalente conhecido. Treze aceites sem veredito limitam a precisão. A homologação manual exigida permanece pendente.
- **Busca e desempenho.** Destaque incompatível em bound 2 slowed e perda de rolagem confirmados. A comparação pareada não demonstrou penalidade causal de tempo por WEB. A medição de memória não localizou vazamento.
- **Dados.** A fila transferida ao AVD estava vazia. A aprovação prematura de download foi reproduzida em SQLite sintético. As 777 falhas históricas do Xiaomi seguem sem atribuição individual. Os testes reais adicionaram 36 linhas pela própria Busca, mantidas no AVD. Totais de playlists, ocorrências, curtidas e arquivos permaneceram iguais.
- **Verificação.** 291 testes locais de 34 classes, incluindo quatro de caracterização, e gate de identidade aprovados. Sem alteração de produção. Audição, comparação antes/depois, CI, integração, APK e homologação física permanecem pendentes.

## 1. Motivação e objetivo de produto

A experiência musical do Sonora precisa ser confiável, rápida e previsível. O usuário deve conseguir pesquisar, reconhecer a versão desejada, tocar e continuar ouvindo outras faixas sem precisar reiniciar o aplicativo ou repetir operações aleatoriamente.

A qualidade do catálogo, isoladamente, não representa sucesso. O resultado deve ser medido pelo fluxo completo: **intenção → resultado correto → reprodução audível → continuidade da escuta**.

A revisão abrange Busca, matching, resolução e renovação de streams, persistência de vínculos, player, fila, downloads autorizados, concorrência e desempenho. Não é uma autorização para reescrever todo o aplicativo ou redesenhar indiscriminadamente outras áreas.

### 1.1 Evidências disponíveis

Diagnóstico do Xiaomi 24117RN76L, Android 16, v249, capturado em 12/12/2026 às 12:52:15 UTC:

- 3.371 músicas, 348 baixadas, nenhum arquivo desaparecido.
- 780 downloads com falha, dos quais 777 sem correspondência. Os demais incluem uma falha de autenticação e duas falhas antigas `UNKNOWN` com mensagem `Recording lookup incomplete; retry later` (Hurts Me e San Quentin).
- Quatro encerramentos recentes registrados como `LOW_MEMORY` em processos com importance 400, RSS de 223, 237, 427 e 237 MB. Não provam vazamento de memória.
- Evento de 31 frames perdidos. A causa exata ainda não foi medida.
- `RecordingResolver` registrou zero candidatos compatíveis nas etapas `music`, `album_detail` e `music_combined`, apesar de receber respostas HTTP 200 do YouTube Music.
- Consultas ao Spotify e YouTube Music obtiveram respostas válidas durante a descoberta musical. Isso não prova reprodução ou disponibilidade de streams.
- `LoudnessBackfillWorker` atrasado por 8 dias e 14 horas, sujeito a restrições de carregamento, ociosidade e bateria.
- Sem crashes registrados; nenhuma resolução de playback contabilizada na execução do diagnóstico. Isso não demonstra ausência de falhas de reprodução.

Relato posterior do usuário: uma faixa às vezes toca normalmente, mas depois a reprodução deixa de funcionar, aparentemente também para outras faixas. A extensão exata da falha ainda não foi confirmada. A busca também é percebida como lenta; na pesquisa `bound 2 slowed`, a versão convencional foi apresentada com destaque em vez da versão solicitada.

### 1.2 Constatações de código e hipóteses

Na base inspecionada durante a conversa:

- `UniversalSearchSession.startQuery()` dispara as fontes ativas simultaneamente. Os resultados são independentes; a concorrência pode disputar recursos, mas seu impacto precisa ser medido.
- O resolvedor de gravações exige evidência positiva de Art Track (ATV) para determinados candidatos do YT Music, seguindo a regra introduzida na v241. Candidatos sem essa classificação podem ser eliminados antes da análise de equivalência.
- `RecordingResolver` usa cache de sucessos limitado, versionado, com validade de 24 horas, e consultas complementares sequenciais. É necessário verificar se isso provoca resoluções repetidas de identidades já conhecidas.
- A v247 introduziu `LOOKUP_INCOMPLETE`; registros históricos não foram reclassificados automaticamente. O diagnóstico da v249 não demonstra que essas falhas foram tentadas novamente.
- A redução anterior do cache de imagens não eliminou os encerramentos por pressão de memória. WebView, imagens, processamento de descoberta, recomposições e memória nativa/gráfica são hipóteses, não causas comprovadas.
- A retomada fria da fila tem uma limitação histórica de preservação da identidade exata. Verificar o estado atual antes de alterar.

**Não presumir que o matching explica a falha global de reprodução.** A resolução de identidade, a disponibilidade do áudio e o estado do player são dimensões distintas.

## 2. Decisões de produto consolidadas

| Área | Decisão |
|---|---|
| Catálogo musical | YouTube Music na Busca e nos detalhes nativos. Spotify mantém a autoridade sobre os dados importados. |
| Fontes de áudio | Manter YouTube Music e YouTube convencional; não trocar de fonte nem integrar novos provedores nesta revisão. |
| ISRC | Evidência prioritária quando disponível e verificável nos dois lados; nunca requisito obrigatório. |
| Matching | Distinguir contradição de ausência de informação. Aceitar correspondências fortes sem exigir metadados idênticos. |
| Versão musical | Preservar a intenção e a gravação selecionada, sem substituir silenciosamente original por cover, live, slowed ou outra edição incompatível. |
| Chips | Tudo / Músicas / Artistas / Álbuns / YouTube. |
| YouTube | Consulta explícita e complementar, iniciada ao abrir seu chip; preserva o resultado exato escolhido. |
| Cache da pesquisa | Preservar resultados, páginas e rolagem por chip durante a mesma sessão de consulta. |
| Reprodução | Priorizar arquivo local, vínculo conhecido, YT Music, YouTube e resolução manual quando necessário. |
| Persistência | Identidade de gravação durável; acesso temporário ao stream renovável separadamente. |
| Falhas | Mensagens específicas, recuperação contextual e isolamento de falhas individuais. |
| Prefetch | Preparar discretamente a próxima faixa; não resolver todos os resultados da busca. |
| Validação | Benchmark real, antes/depois; emulador controlado e homologação física no Xiaomi. |

Não reabrir a escolha de provedores. O MusicBrainz foi discutido como possível fonte auxiliar de identificação, não de áudio. Não está aprovada uma nova dependência, integração de rede ou consulta obrigatória a esse serviço. Investigar primeiro os metadados e mecanismos já disponíveis no Sonora.

## 3. Experiência de busca

### 3.1 Chips e responsabilidades

Ordem definitiva: **Tudo · Músicas · Artistas · Álbuns · YouTube**.

- **Tudo:** visão editorial da busca musical do YouTube Music, com melhor correspondência e seções úteis de faixas, artistas e álbuns. Excluir vídeos do destaque e de todas as seções musicais, inclusive os retornados pelo YouTube Music.
- **Músicas:** somente gravações do catálogo. Preservar identidade, edição, covers e versões musicais. Usar o tipo nativo, sem inferir que um videoId seja um clipe.
- **Artistas:** resultados de artistas e acesso aos perfis existentes.
- **Álbuns:** resultados de lançamentos, incluindo singles quando classificados pelo catálogo.
- **YouTube:** acesso complementar a vídeos, covers, apresentações, versões slowed, remixes, raridades e conteúdos ausentes do catálogo musical principal. Não precisa executar uma busca Spotify para reproduzir um vídeo explicitamente selecionado. Preservar o ID exato escolhido.

A intenção é ouvir conteúdo musical encontrado nessas fontes dentro das modalidades de acesso autorizadas. Não introduzir mecanismos de contorno de autenticação, proteção de conteúdo ou restrições de reprodução/download; não confundir reprodução de vídeo selecionado com autorização para extrair seu áudio.

### 3.2 Execução sob demanda

1. A digitação inicia apenas a pesquisa musical necessária após debounce adequado, ou por envio explícito.
2. A consulta musical inicial ao YouTube Music alimenta Tudo, Músicas, Artistas e Álbuns. Usar os browseIds nativos, sem consulta intermediária, enriquecimento ou fallback Spotify. Não repetir a mesma consulta ao trocar entre essas categorias.
3. O YouTube WEB não participa automaticamente da pesquisa inicial. Ao abrir o chip YouTube, iniciar sua consulta independente para o texto atual, se ainda não estiver carregada.
4. Ao alternar entre chips, reutilizar dados e preservar a rolagem, páginas, estado de carregamento e erro de cada categoria/fonte.
5. Páginas adicionais são solicitadas conforme a necessidade da categoria e suporte efetivo do provedor; não prometer paginação inexistente.
6. Uma nova consulta invalida o estado específico da anterior e cancela trabalho obsoleto. Ao voltar de um perfil/álbum para a mesma instância de busca, preservar seu estado. Ao encerrar a sessão, liberar recursos e caches transitórios conforme o ciclo de vida.
7. Falha do YouTube WEB não bloqueia o catálogo musical; falha do YouTube Music não deve apagar resultados válidos do YouTube nem ser ocultada por substituição silenciosa de catálogo.

A consulta de áudio no YT Music/YouTube após tocar uma faixa é **independente** do estado visual do chip YouTube. Não confundir o adiamento da busca de vídeos com a proibição de resolver áudio sob demanda.

### 3.3 Ranking por intenção

Separar duas funções:

- **Ranking da pesquisa:** identificar o que o usuário quer encontrar.
- **Equivalência da gravação:** identificar qual áudio corresponde ao item selecionado.

Preservar o ranking real do YouTube Music como referência, respeitando intenção explícita de versão. Não inventar resultados, misturar silenciosamente catálogos nem usar popularidade do YouTube WEB para ordenar o catálogo musical. Qualquer ajuste local de ranking deve ser medido e compatível com o contrato de catálogo.

| Consulta | Intenção de referência |
|---|---|
| Bound 2 | Gravação convencional, se não houver outro qualificador. |
| Bound 2 slowed | Versão desacelerada; original não é equivalente à intenção explícita. |
| Duality live | Apresentação ao vivo. |
| Time remastered | Edição remasterizada. |
| Pink Floyd | Artista e seu catálogo. |
| The Dark Side of the Moon | Álbum. |

Reconhecer qualificadores relevantes de versão: live, slowed, sped up, remix, acoustic, remastered, instrumental, cover, clean/explicit, edit, entre outros. Normalização textual deve ajudar a encontrar candidatos, não apagar diferenças musicais.

Se o YouTube Music não contiver a versão desejada, informar a limitação e permitir acesso explícito ao chip YouTube, sem executar silenciosamente a busca WEB nem promover a versão convencional como correspondência exata. A interface final desse aviso deve ser simples, coerente com a identidade visual atual; não ampliar o escopo com um novo painel complexo.

## 4. Identidade da gravação e matching

### 4.1 Identidades independentes

- Identidade de catálogo: ID nativo YouTube Music ou ID/URI Spotify em itens importados, título, créditos, álbum/edição, capa, duração, explicitude quando disponível e ISRC quando conhecido.
- Identidade de áudio: fonte real, ID exato da gravação ou vídeo, evidências de equivalência e versão da regra que aprovou o vínculo.
- Acesso ao stream: recurso temporário, separado da identidade de áudio.
- Arquivo local: referência ao conteúdo já existente e autorizado, com integridade e vínculo preservados.

Não confundir gravação equivalente com igualdade comprovada de PCM/master. Nunca apresentar áudio do YouTube como áudio original do Spotify. Não fundir identidades Spotify distintas só porque compartilham um áudio equivalente.

### 4.2 ISRC primeiro, quando disponível

O ISRC (International Standard Recording Code) é a evidência prioritária da equivalência quando pode ser obtido de forma confiável dos dois lados e ligado à gravação exata.

O modelo `Track` já dispõe de um campo ISRC. Auditar se ele é preenchido, preservado e efetivamente usado na Busca, importações, resolução de áudio, fila e downloads. Não presumir que o catálogo do YouTube oferece esse identificador para cada faixa.

| Situação | Regra |
|---|---|
| ISRC concordante e sem contradições relevantes | Alta confiança; pode autorizar correspondência automática. |
| ISRC ausente em uma ou ambas as fontes | Usar evidências alternativas. Ausência não é rejeição automática. |
| ISRC diferente | Investigar divergência, reedição ou inconsistência cadastral; não declarar equivalência só por semelhança textual. |
| ISRC não ligado ao ID efetivo de áudio | Não tratá-lo como prova. |

Não adicionar uma chamada remota de ISRC a cada reprodução se o vínculo já foi validado. Não inventar identificadores a partir de títulos ou inferir igualdade de master a partir de um código isolado.

### 4.3 Níveis de decisão

| Nível | Evidência | Comportamento |
|---|---|---|
| A — Alta confiança | Identificação forte da gravação, incluindo ISRC verificável quando possível, sem contradições. | Reprodução automática. |
| B — Compatível | Metadados e evidências convergentes, sem contradições materiais, suficientes para identificar a gravação. | Reprodução automática. |
| C — Ambíguo | Evidência insuficiente ou alternativas de gravação plausíveis. | Busca complementar limitada; se persistir, oferecer escolha manual. |
| D — Incompatível | Contradição relevante de identidade ou versão. | Rejeitar candidato. |

Esses níveis são decisões heurísticas, não probabilidades estatísticas calibradas. Os limiares quantitativos exatos serão derivados da auditoria e de exemplos rotulados; não inventar um novo score ou diminuir indiscriminadamente todos os filtros.

### 4.4 Contradições versus ausência de informações

| Caso | Regra |
|---|---|
| Artista efetivamente diferente | Rejeitar. Normalizar grafias e separadores legítimos de créditos antes de concluir divergência. |
| Original × cover, slowed, instrumental, live ou remix diferente | Rejeitar substituição incompatível. |
| Censura ou edição explicitamente divergente | Rejeitar quando a diferença altera a versão escolhida. |
| Álbum diferente, mas mesma gravação em coletânea ou reedição | Pode aceitar mediante evidências convergentes; respeitar quando a edição específica é material. |
| Duração ligeiramente diferente | Avaliar arredondamentos, versão e demais evidências; não aceitar por tolerância isolada. |
| Campo ausente, inclusive ano, explicitude, duração ou ATV | Não confundir falta de informação com conflito. Buscar evidência adicional adequada antes de autoaceitar. |
| Evidência positiva de clipe, conteúdo incompatível ou identidade contraditória | Não autoaceitar como gravação musical equivalente. |
| Muitos resultados semelhantes | Deduplicar somente identidades efetivamente iguais; não apagar versões legítimas. |

**Revisão específica da v241:** medir o efeito da exigência ATV. A ausência desse campo deve permitir análise de outras evidências reais de áudio e identidade. Não aceitar um candidato apenas porque o título parece certo ou porque aparece no topo de uma busca. Manter proteção contra vídeos errados e metadados contraditórios. Atualizar os testes e o contrato que hoje exige ATV positivo se a nova regra for implementada.

O resolvedor deve apresentar motivos discriminados de rejeição por etapa, e distinguir falta de candidato, ambiguidade, incompatibilidade, metadados insuficientes e falha técnica do catálogo. Não transformar indisponibilidade de rede em ausência definitiva da gravação.

### 4.5 Persistência dos vínculos

Vínculos aprovados devem ser duráveis, reutilizáveis e revalidados por motivos concretos (mudança de identidade ou metadados materiais, revisão de regra que afete a evidência, indisponibilidade confirmada ou correção do usuário). O tempo de vida de uma URL de stream não deve invalidar a identidade musical.

- Persistir origem, ID e evidências suficientes para auditar e reusar o vínculo.
- Escolha manual permanece até o usuário alterá-la; falha temporária não a substitui silenciosamente.
- Respeitar vínculos manuais, arquivos existentes, curtidas, playlists e ocorrências repetidas.
- Revisar o cache atual de 24 horas e sua relação com vínculos persistidos; não exigir matching completo a cada expiração de acesso.
- Reutilizar o mesmo contrato em busca, importação, biblioteca, curtidas, playlists, álbuns, fila, retomada do processo e downloads autorizados.
- Não persistir tokens, cookies ou URLs assinadas em diagnósticos ou artefatos públicos.

A implementação concreta deve reaproveitar a persistência existente quando suficiente. Nova tabela ou migração só se a auditoria demonstrar necessidade, com testes de integridade e preservação de dados.

## 5. Reprodução, stream e downloads

### 5.1 Ordem de resolução

```text
Usuário toca uma faixa
  ├─ Arquivo local válido e autorizado → reproduzir diretamente
  ├─ Seleção direta YTM ou WEB → obter ou renovar acesso somente ao ID escolhido
  ├─ Vínculo conhecido válido → obter/renovar acesso e reproduzir
  ├─ YouTube Music → identificar a gravação com evidências
  ├─ YouTube convencional → candidato de áudio equivalente, quando autorizado
  └─ Ambiguidade persistente → oferecer escolha manual
```

A etapa seguinte só é usada quando a anterior não resolve a necessidade. Uma falha transitória de acesso não deve automaticamente invalidar o vínculo ou iniciar matching completo. Se houver restrição de acesso, respeitar a restrição e apresentar a causa; não usar fallback para contornar mecanismos de proteção.

Para uma seleção direta YouTube Music ou YouTube WEB, usar a identidade exata escolhida, sem matching Spotify, mesmo quando a linha tem URI Spotify. As etapas de equivalência são para importações sem vínculo válido e não rodam em massa na sincronização. Para arquivos locais existentes, não consultar catálogo ou autenticação sem necessidade de reprodução.

### 5.2 Ciclo de vida e isolamento

**Invariante central: uma falha individual não pode bloquear as reproduções seguintes.**

- Solicitação nova tem prioridade sobre solicitação anterior obsoleta.
- Cancelar trabalhos superados, propagar cancelamento corretamente e impedir conclusão tardia de substituir a faixa mais recente.
- Liberar flags de carregamento, locks e recursos em sucesso, falha e cancelamento.
- Preservar fila e estado coerentes; investigar o que ocorre quando uma nova seleção falha durante áudio já em reprodução. Não introduzir mudança de comportamento global sem evidência e justificativa.
- Renovar acesso expirado mantendo a identidade exata; tentativas limitadas, com backoff e respeito a restrições do provedor.
- Falha de rede, autenticação, indisponibilidade de conteúdo e erro de inicialização do player devem ser tratados separadamente.
- O usuário deve conseguir tentar novamente ou tocar outra faixa sem reiniciar o app.
- Verificar a restauração da identidade exata após morte e recriação do processo, sem invalidar arquivos ou confundir faixas.

Preservar Media3, Player Sonora, mini-player, player visual, animações e controles. Corrigir as fronteiras e os componentes comprovadamente responsáveis; não trocar a infraestrutura de reprodução por conveniência.

### 5.3 Antecipação e concorrência

| Contexto | Comportamento |
|---|---|
| Digitando | Nenhuma resolução de áudio da lista. |
| Resultados carregados | Exibição imediata dos metadados. |
| Faixa selecionada | Prioridade máxima à resolução/reprodução daquela faixa. |
| Reprodução em curso | Preparar discretamente a próxima faixa da fila quando viável. |
| Troca rápida de faixa | Cancelar operações superadas; última seleção válida prevalece. |
| Próximo do fim da faixa | Próxima faixa pronta, quando permitido e possível. |

Limitar concorrência, chamadas duplicadas e prefetch. Não resolver todas as faixas da busca ou biblioteca em segundo plano. Consultas de descoberta e enriquecimento de capas não devem comprometer a reprodução ou a interação do usuário. Reutilizar mecanismos existentes de cache e coalescência quando adequados.

### 5.4 Downloads e recuperação de falhas

Usar a mesma identidade validada na reprodução e nas operações autorizadas de obtenção de áudio. Não executar pipeline paralelo com critérios divergentes.

Auditar a fila histórica: distinguir `NO_MATCH`, ambiguidade, `LOOKUP_INCOMPLETE`, falha de rede, autenticação, indisponibilidade, erro local e registros antigos. Reclassificar registros históricos somente quando houver dados suficientes para isso, preservando o erro original e o histórico de tentativas. Não marcar como concluído sem arquivo efetivamente válido.

Investigar os 777 casos sem correspondência por agrupamento de causas e amostra representativa. Usar casos reais disponíveis, inclusive Hurts Me e San Quentin, sem exceções por faixa. Não disparar downloads em massa, apagar arquivos, recriar a biblioteca ou alterar vínculos manuais para melhorar números artificialmente. Qualquer recuperação em lote exige uma etapa de validação controlada e autorização específica.

Não prometer download de conteúdo que o provedor não autoriza. Respeitar as condições de acesso e reprodução de cada fonte.

## 6. Erros específicos e UX de recuperação

A mensagem deve dizer o que aconteceu, na etapa em que aconteceu, e apresentar ação útil quando possível. Não apresentar causa presumida como fato. Os detalhes técnicos ficam em diagnóstico sanitizado, não em mensagens extensas de interface.

| Causa confirmada | Mensagem proposta | Ação contextual |
|---|---|---|
| Sem gravação equivalente após consultas válidas | Não encontramos uma gravação equivalente. | Procurar outra versão / escolher manualmente, quando houver opções. |
| Ambiguidade | Encontramos versões diferentes desta música. Escolha qual deseja ouvir. | Escolher versão. |
| Catálogo não respondeu | O YouTube Music não respondeu. Tente novamente. | Tentar novamente (indicar a fonte real). |
| Autenticação exigida | O YouTube exige autenticação para reproduzir este conteúdo. | Conectar, quando houver integração legítima disponível, ou selecionar outra faixa. |
| Restrição regional confirmada | Esta gravação não está disponível na sua região. | Voltar / escolher outra faixa. |
| Acesso ao stream expirado e renovação falhou | Não foi possível renovar o acesso ao áudio. | Tentar novamente. |
| Player não conseguiu iniciar | Não foi possível iniciar o áudio. Tente novamente. | Tentar novamente / selecionar outra faixa. |
| Arquivo local ausente | O arquivo baixado não foi encontrado. | Revisar arquivo / opções autorizadas de recuperação. |
| Causa ainda desconhecida | Não foi possível reproduzir esta faixa. | Tentar novamente; registrar detalhes diagnósticos sem inventar causa. |

As redações acima são referências de microcopy, não exigência de layout novo. Adaptar aos recursos de localização existentes. Não encaminhar todo erro para Configurações nem exibir credenciais, URLs assinadas, tokens ou conteúdo privado dos logs.

## 7. Investigação técnica complementar

### 7.1 Memória e fluidez

Reproduzir crescimento de memória e travamentos antes de propor alterações. Separar Java/Kotlin heap, memória nativa, gráfica, WebView, caches e processos auxiliares. Inspecionar retenção após ciclos repetidos de navegação, composição, decodificação de imagens e processamento concorrente de rede.

Medir com ADB, logcat, `dumpsys meminfo`, `gfxinfo`/frame stats, Perfetto e profiling/heap dump quando disponíveis. Diferenciar pressão de memória do sistema, vazamento real e encerramento de processo em cache. Não reduzir novamente caches apenas com base em RSS de processos encerrados. Medir custo do cliente de catálogo e do ciclo de vida da WebView antes de alterar.

Priorizar Busca, reprodução e transições; verificar impactos em Início, Explorar, Rádio e Biblioteca. Não redesenhar essas abas nem alterar glow, player visual ou identidade da v249.

### 7.2 Descoberta musical e trabalho em segundo plano

Auditar concorrência com busca/reprodução, cache semanal, duplicação de requisições, cancelamento e tempo até o primeiro conteúdo. Preservar a distinção entre músicas salvas e histórico de escuta. Não reverter a personalização independente de login introduzida na v249.

Investigar o `LoudnessBackfillWorker`: quantidade pendente, restrições do WorkManager, motivo real de interrupções, progresso e custo. Atraso por restrições legítimas não é defeito confirmado. Não remover restrições de energia/ociosidade sem justificativa medida.

### 7.3 Privacidade

Sanitizar diagnóstico e logs de rede: credenciais, cookies, parâmetros sensíveis, URLs temporárias e detalhes pessoais não devem sair para logs compartilhados ou repositórios públicos. Usar identificadores técnicos correlacionáveis e razões de falha sem divulgar informações desnecessárias. Não reintroduzir serviços intermediários removidos, Last.fm ou Qobuz.

## 8. Benchmark e critérios de aceite

### 8.1 Cenários

Criar uma amostra de referência com até 150 faixas da biblioteca e um conjunto de consultas representativas, documentando os casos realmente disponíveis. A distribuição proposta anteriormente para a PoC permanece útil para avaliar o matching atual e revisado (não para trocar provedores): 30 populares, 30 menos conhecidas, 30 rock/metal, 20 brasileiras, 20 versões alternativas e 20 falhas atuais. Controlar sobreposições, registrar amostra efetiva e não inventar faixas ausentes.

Manter pelo menos 100 faixas rotuladas manualmente para o benchmark de equivalência, conforme a especificação de Busca vigente, incluindo negativos difíceis e gravações sem equivalente. O rótulo deve indicar a versão pretendida e a evidência de referência. Se não for possível completar a amostra, relatar a limitação e não declarar o critério satisfeito.

Testar pesquisa natural, acentos, grafias alternativas, títulos ambíguos, títulos japoneses, versões raras, artista e álbum; comparar qualidade do Top/top 10 com o catálogo de referência no mesmo contexto. Testar fontes isoladas, consulta YouTube sob demanda, alternância de chips, retorno de perfis, paginação suportada, cache frio/quente e cancelamento.

Testar reprodução local, primeira resolução, vínculo conhecido, renovação de acesso, seleção direta YouTube, troca rápida, sequência de faixas, falha intercalada, recuperação de rede e retomada da fila após morte de processo. Confirmar áudio efetivamente audível e identidade correta, não apenas retorno de sucesso de uma função.

### 8.2 Metas de produto

Estas metas são propostas aprovadas como referência de experiência, não resultados já medidos nem garantias universais de rede. Reportar p50/p95, tamanho da amostra, sucesso, falhas e condições de medição. Medir operações frias e aquecidas separadamente.

| Operação | Meta inicial |
|---|---|
| Feedback visual ao digitar/tocar | Até 100 ms. |
| Trocar chip carregado | Até 100 ms, sem nova consulta desnecessária. |
| Primeiros resultados, conexão boa e sessão aquecida | Alvo típico até 1 s; p95 até 1,5 s. |
| Reprodução de arquivo local válido | Alvo até 300 ms. |
| Streaming com vínculo conhecido | Alvo típico até 1,5 s; p95 até 2 s. |
| Primeira resolução e início de streaming | Alvo inicial até 3 s, sujeito à disponibilidade e latência externa. |
| Reprodução consecutiva | 30 faixas sem travamento global; incluir falhas controladas e recuperação. |
| Uma faixa falhar e bloquear outras | Zero ocorrências nos cenários testados. |
| Recuperação de falha | Sem reiniciar o aplicativo. |
| Matching | Aumentar cobertura sem novos falsos positivos no conjunto de regressão rotulado. |
| Versão errada substituída silenciosamente | Zero ocorrências nos cenários testados. |
| Download autorizado | Identidade de áudio consistente com a reprodução e arquivo validado. |

Precisão = correspondências corretas / correspondências aceitas automaticamente. Cobertura = gravações corretamente resolvidas / gravações com equivalente disponível. Apresentar separadamente: ambíguas, sem equivalente, indisponíveis, falhas técnicas e casos sem referência suficiente. Não aumentar cobertura reduzindo artificialmente precisão. Não extrapolar resultados do conjunto testado para todo o catálogo.

### 8.3 Emulador versus aparelho físico

O emulador pode apresentar lentidão por carga do host, virtualização, GPU, memória e compilação concorrente. Não atribuir automaticamente toda lentidão ao Sonora.

- Registrar hardware e carga do host, versão do Android, emulador, configuração de GPU, versão do aplicativo e rede.
- Estabelecer baseline do ambiente antes da medição.
- Comparar versões antiga e nova no mesmo emulador, condições equivalentes e biblioteca preservada; alternar ou repetir testes para reduzir viés de aquecimento.
- Evitar compilação simultânea às medições. Definir critérios objetivos de contaminação de amostras previamente; registrar descartes e motivos, sem excluir resultados ruins atribuíveis ao app.
- Separar latência de rede, parsing/ranking, renderização, resolução de identidade, obtenção de acesso e início audível do player.
- Repetir medições; não concluir com um único evento de jank ou uma única faixa.
- Usar o emulador para regressões funcionais e comparação relativa de desempenho. Homologação absoluta de memória, fluidez e reprodução depende do Xiaomi físico.

A Conta Sonora transfere a biblioteca de forma portátil, não necessariamente arquivos de áudio, histórico de escuta ou falhas de download. Não presumir que o emulador possui todos os casos e estados do Xiaomi. Usar os relatórios disponíveis e testes locais não destrutivos; acesso ao aparelho físico por ADB depende de disponibilização pelo usuário. Não exportar a biblioteca real a artefatos públicos.

## 9. Plano de execução para Codex

### Fase A — Baseline e investigação

1. Confirmar checkout, branch, SHA, APK instalado, biblioteca e ambiente. A v249 é referência inicial conhecida; conferir se houve mudanças posteriores na `nonstop`.
2. Ler contratos e mapear caminhos ativos da consulta, seleção, matching, player, stream, fila e download; não usar código histórico como autoridade.
3. Reproduzir a falha de sequência de reprodução e instrumentar cada estágio, incluindo recuperação após erro/cancelamento.
4. Medir latência de busca e efeito da concorrência YouTube WEB. Medir perfil de memória e fluidez sem contaminar o ambiente.
5. Auditar amostra de matching, rastreando candidatos excluídos por ATV, metadados, versão, duração, créditos, ambiguidade e falhas técnicas. Verificar disponibilidade real de ISRC.
6. Auditar downloads históricos, cache de vínculos, descoberta musical, WorkManager e logs.
7. Entregar diagnóstico consolidado com fatos, hipóteses, evidências reproduzíveis e plano técnico limitado aos requisitos deste documento.

### Fase B — Planejamento técnico e aprovação

Para cada grupo, documentar causas comprovadas, hipóteses em aberto, evidências, componentes, solução, alternativas, invariantes, riscos, critérios de aceite e testes. Confrontar os contratos indicados em §12. Submeter o plano técnico consolidado à aprovação do usuário antes de qualquer implementação de produção. As sondas temporárias das fases A e B ficam isoladas.

### Fase C — Implementação após aprovação

Após revisão do plano pelo usuário/ChatGPT, implementar as causas confirmadas e as decisões de produto já fechadas. Não reabrir decisões de fontes, chips ou UX sem nova evidência material. Organizar a implementação em grupos coerentes, sem micro-handoffs para tarefas mecânicas.

Ordem de prioridade: confiabilidade e isolamento de reprodução; revisão do matching e persistência; busca sob demanda, ranking e estados de chips; recuperação de downloads e prefetch; otimização comprovada de desempenho e ajustes diagnósticos. A ordem técnica pode ser ajustada se a investigação identificar dependências, desde que explicadas.

Não integrar mudanças estruturais não justificadas por evidência. Se uma causa não puder ser reproduzida, registrar o limite e propor instrumentação ou experimento controlado, em vez de fazer patch especulativo.

### Fase D — Validação e entrega

- Repetir os cenários do baseline com as mesmas condições e apresentar comparação quantitativa antes/depois.
- Executar testes unitários, regressões de equivalência, integração de player/fila/cache, Compose/UI e testes de concorrência/cancelamento.
- Validar gate de identidade e compilação APK de acordo com `AGENTS.md`. Atualizar contratos e documentação afetados.
- Abrir PR para `nonstop`, revisar evidências e integrar somente com os gates exigidos. Publicar APK de validação do commit integrado, preservando IDs, assinatura e dados.
- Distinguir CI aprovado, validação funcional no emulador, benchmark de desempenho e homologação física. CI verde não é prova de experiência satisfatória.
- Registrar os pontos não testados, restrições externas, falhas remanescentes e necessidade de homologação física. Não declarar resolução definitiva de todas as falhas apenas por passar testes.

## 10. Invariantes e limites do escopo

- Não introduzir novos provedores de áudio, serviços intermediários ou dependências remotas sem autorização.
- Preservar o catálogo nativo da Busca, as identidades Spotify importadas e as fontes de áudio autorizadas. Não substituir silenciosamente a origem dos resultados.
- Não contornar autenticação, DRM, mecanismos de proteção ou limites dos provedores.
- Não aceitar versões erradas para melhorar cobertura nem criar exceções por música, álbum ou artista.
- Não apagar dados, arquivos, curtidas, playlists, ocorrências repetidas, vínculos manuais ou credenciais.
- Não sincronizar curtidas locais de volta ao Spotify; manter fluxo existente unidirecional.
- Não trocar Media3, player visual, navegação global, identidade visual, package ID ou assinatura; alterações internas de player somente quando necessárias e justificadas.
- Não refatorar por estética técnica, criar motores paralelos ou ampliar o produto sem necessidade demonstrada.
- Não executar downloads em massa, novas autenticações ou operações destrutivas na biblioteca real.
- Não expor dados pessoais em commits, PRs, logs compartilhados ou artefatos públicos.

## 11. Checklist de acompanhamento

### Decisões

- [x] YouTube Music como catálogo da Busca, YouTube WEB sob demanda e Spotify preservado nas importações.
- [x] ISRC prioritário, sem obrigatoriedade.
- [x] Quatro níveis de equivalência; ausência de informação não é contradição.
- [x] Chips Tudo / Músicas / Artistas / Álbuns / YouTube.
- [x] YouTube WEB sob demanda; cache/rolagem por pesquisa.
- [x] Separar intenção da pesquisa, identidade da gravação e acesso ao stream.
- [x] Persistir vínculos e respeitar escolha manual.
- [x] Preparar próxima faixa de forma limitada.
- [x] Mensagens específicas e recuperação sem reiniciar.
- [x] Benchmark controlado e distinção emulador/aparelho físico.

### Investigação, planejamento, implementação e validação

- [x] Verificar base atual, ambiente e versão instalada.
- [x] Executar série mista e controles de recuperação, troca rápida e retomada no AVD.
- [ ] Reproduzir falha de reprodução consecutiva e localizar causa.
- [x] Auditar ISRC disponível, rigidez ATV e rejeições de matching.
- [x] Congelar a referência independente e medir cobertura e limites de precisão da v249.
- [ ] Completar a validação manual de pelo menos 100 faixas com referência suficiente e fechar a precisão.
- [x] Auditar persistência de identidade, URL temporária, fila e recuperação.
- [x] Medir memória, frames, concorrência e latências.
- [x] Auditar SQL, classificação e recuperação sintética dos downloads.
- [ ] Auditoria individual do histórico do Xiaomi e validação controlada de recuperação, sem lote automático.
- [x] Auditar descoberta, normalização de volume e sanitização de logs.
- [x] Fechar plano técnico com evidências.
- [x] Obter aprovação do plano consolidado.
- [x] Implementar localmente as correções dos grupos aprovados e atualizar contratos.
- [x] Montar e verificar o APK Debug local e testar a migração no AVD isolado.
- [x] Validar busca sob demanda, chips e intenção de versão em testes e verificar WEB e rolagem no AVD.
- [x] Reexecutar a referência congelada e validar sequência local, cancelamento e recuperação com falhas controladas.
- [ ] Homologar a sequência de streaming real e completar a referência humana independente.
- [x] Comparar a referência congelada e os cenários locais executáveis. Rodar os testes locais e o gate de identidade.
- [ ] Completar a homologação das metas de cobertura e desempenho. Executar CI para a integração.
- [ ] Integrar e publicar APK de validação.
- [ ] Homologar no Xiaomi físico e registrar limites remanescentes.

## 12. Referências de implementação a inspecionar

- `AGENTS.md`
- `docs/sonora/SEARCH_REWORK_PLAN.md`
- `docs/SONORA_CONSOLIDATION.md`
- `docs/sonora/FEATURE_STATUS_2026-11-18.md`
- `docs/sonora/UI_RULES.md`
- `docs/sonora/IDENTITY_PROVIDERS_GATE.md`
- `docs/sonora/V249_LIBRARY_DISCOVERY.md`
- `feature/search/src/main/kotlin/com/stash/feature/search/engine/UniversalSearchSession.kt`
- `feature/search/src/main/kotlin/com/stash/feature/search/engine/UniversalSearchEngine.kt`
- `feature/search/src/main/kotlin/com/stash/feature/search/SearchViewModel.kt`
- `feature/search/src/main/kotlin/com/stash/feature/search/SearchScreen.kt`
- `data/ytmusic/src/main/kotlin/com/stash/data/ytmusic/RecordingResolver.kt`
- `RecordingEquivalence`, `RecordingTarget`, `Track`, `TrackDao`, contratos de identidade e cache existentes.
- `PlayerRepositoryImpl.playExactSearchResult`, `RefreshingDataSourceFactory`, caminhos de fila, reprodução, download e retomada ativos.
- `SonoraWeeklyDiscoveryEngine`, `SonoraWeeklyDiscoveryCache`, `CoilConfiguration`, `DownloadFailureClassifier`, `LoudnessBackfillWorker`.

Os caminhos citados orientam a investigação, não são uma lista exaustiva de arquivos autorizados a editar. A lista concreta de mudanças deverá resultar do plano técnico fechado e das invariantes deste documento.

---

**Condição de sucesso:** o Sonora encontra a gravação pretendida rapidamente, reproduz de maneira confiável, continua funcionando após falhas individuais, mantém a identidade da música em todo o ciclo e demonstra as melhorias com evidências reais. Não basta produzir outra release com testes verdes.
