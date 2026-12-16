# Busca Sonora com YouTube Music

Revisão local de 12/12/2026 em `codex/sonora-motor-musical-audit`. A árvore deriva de `7097ba132` e inclui as mudanças locais da revisão estrutural. O SHA da base isoladamente não reproduz o APK. [Evidência sanitizada por consulta, etapa, classe de teste e fonte](evidencias/catalogo-ytm.json).

**Estado de aceite** — A Busca funciona no emulador original. A reprodução real ficou bloqueada pelo requisito de login do YouTube. Não houve integração, publicação nem homologação.

## O caminho que mudou

A fábrica da sessão usa `YTMusicApiClient.searchCatalog` para Tudo, Músicas, Artistas e Álbuns. Saiu da execução cotidiana a criação da WebView Spotify, sua consulta, interpretação de respostas e espera inicial, além da pesquisa intermediária de equivalentes para abrir perfis e álbuns Spotify. O destino usa o próprio browseId. O perfil aberto pela Busca conserva fotos salvas sem procurar uma nova no Spotify. A ação explícita de restaurar foto e as entradas de fora da Busca continuam disponíveis. Um argumento opcional de origem acompanha a rota de artista existente, sem trocar destinos ou pilha.

As categorias seguem a ordem do catálogo. Afinidade local pode desempatar prévias. Vídeos nativos aparecem identificados em Tudo. Apenas a abertura do chip YouTube aciona o feed WEB e suas continuações reais. O cliente de pesquisa musical mista não expõe continuação. Histórico antigo com destino YTM armazenado pode reabrir esse destino diretamente.

A seleção envia o videoId ao caminho exato já implementado. Continuam a verificação de arquivo local, o controle de acesso, a identidade da fila e a renovação. A associação Spotify de uma linha local não inicia equivalência para um toque direto. Permanecem os serviços Spotify das importações, a sincronização unidirecional e o resolvedor de faixas sem vínculo válido. Não foram trocados Media3, banco, player visual, telas de descoberta ou sincronização.

## Emulador e dados

O AVD original Medium Phone API 37 já tinha Room 57 e o APK Debug da revisão. Salvei sua cópia de recuperação, conferi SHA-256, mesmo certificado, versão do esquema e pacote antes de instalar com `adb install -r`. A recuperação compatível é reinstalar essa cópia 57 sobre a instalação existente preservando os dados. O APK v249 anterior à migração não serve para esse fim. Não foi necessário executar recuperação. O hash lido da instalação nova correspondeu ao binário local.

| APK com.stash.app.debug, code 249 | SHA-256 |
|---|---|
| Recuperação com banco 57 | `a22922cfc0dda0d61afdcf1ab6aabf6748c0b7b75877baabfcea98203ebbca7e` |
| Busca YTM | `4c8df6dc263ce0db1a2e592bcc1dd209cd7afffbbe9f723a2551b9a2047fec69` |

A leitura inicial da base principal, sem aplicar o WAL, indicava 1.178 faixas e 1.071 URIs Spotify. A comparação formal começou após a bateria musical de referência. Ela usa duas leituras estáveis de banco e WAL em memória, páginas confirmadas e `quick_check`. O controle WEB do APK antigo acrescentou uma linha antes da atualização. A comparação imediatamente após atualizar confirmou a projeção original intacta. Os testes posteriores acrescentaram duas linhas. Não houve limpeza de dados ou autenticação.

| Campo verificado | Antes do controle WEB | Final |
|---|---:|---:|
| Faixas | 1.179 | 1.182 |
| IDs YouTube | 393 | 396 |
| URIs Spotify | 1.072 | 1.072 |
| Playlists e ocorrências | 38 e 1.125 | 38 e 1.125 |
| Curtidas locais | 24 | 24 |
| Vínculos gravados e manuais | 2 e 0 | 2 e 0 |
| Caminhos locais, downloads e tarefas em fila | 0 | 0 |

As tabelas de playlists, ocorrências e fila de download tiveram o mesmo resumo criptográfico. A projeção de todas as linhas Spotify também. Para as 1.179 linhas anteriores houve uma mudança nos campos comparados. Um álbum antes vazio foi preenchido em uma linha sem URI Spotify e sem curtida local. Restaurar somente esse campo em memória reproduziu o hash anterior. Não houve escrita de teste no banco. A evidência lista as colunas comparadas, sem exportar a biblioteca. Não havia arquivos nem escolhas manuais reais para exercitar.

## Medições

Três blocos de cinco consultas aquecidas com envio explícito por versão, mesmo AVD, tela, idioma e sequência, sem compilação simultânea. O perfil usava três CPUs virtuais, GPU NVIDIA via tradutor OpenGL ES e rede ativa. Cada consulta foi conferida no campo de texto. As linhas do quadro medem marcos cumulativos em milissegundos. PARSE e RANK começam na tentativa da fonte. VISIBLE começa na última alteração da consulta e inclui o quadro com linha visível. P95 por posto mais próximo. As diferenças são calculadas por par, novo menos antigo.

| Marco | Antes p50 / p95 | Depois p50 / p95 | Diferença pareada p50 / p95 |
|---|---:|---:|---:|
| Retorno interpretado | 999 / 1.242 | 700 / 1.027 | −297 / +112 |
| Lista agregada | 1.010 / 1.282 | 715 / 1.033 | −304 / +107 |
| Primeiro resultado visível | 1.308 / 1.554 | 990 / 1.235 | −271 / +81 |

15/15 consultas visíveis em cada versão, sem falha ou cancelamento da consulta final. Extremos visíveis de 1.020 a 1.554 ms antes e de 819 a 1.235 ms depois. Não houve amostragem contínua de pressão do host, alternância de binários ou par frio equivalente. A ordem fixa, estado dos caches e variação externa impedem atribuição causal ou extrapolação para o Xiaomi. Ensaios de entrada com texto incorreto e a abertura fria causada por limpar o campo ficaram fora do conjunto aquecido.

A sessão nova registrou YTM nas 15 consultas, sem eventos de busca Spotify ou WEB. O teste com a fábrica de produção também confirma uma consulta YTM, demais fontes ociosas. Isso cobre o fluxo da Busca e não é interceptação de todo o tráfego do dispositivo. Artista e álbum abriram a partir de Pink Floyd e The Dark Side of the Moon, com retorno à mesma lista e sem nova consulta. As três categorias musicais reutilizaram o resultado. O chip YouTube iniciou WEB e manteve a âncora ao voltar de Artistas. Retry de continuação e cursor repetido foram exercitados em testes.

Entre as dez consultas complementares, Duality live, Time remastered, Creep acoustic e One instrumental mostraram o qualificador no título destacado. O erro de grafia em slpiknot duality retornou Duality com crédito Slipknot. Bound 2 slowed apresentou aviso de versão musical sem confirmação e vídeos YTM identificados como slowed. Hurts Me, San Quentin e Bound 2 tiveram o termo no destaque. A consulta por I Love Music Shekhinah mostrou o crédito, sem confirmação do título pela sonda. Os termos visíveis não constituem validação da gravação. A bateria não mede precisão top 10, nem cobre ao vivo todas as grafias, acentos e alfabetos previstos.

Na bateria complementar, fora dos 15 pares, houve um ANR de entrada de 5.002 ms. A thread principal aguardava desenho e RenderThread estava em transação com o compositor. O host apresentou 759 MB livres em observação posterior. O processo saiu após o diálogo do sistema. Após liberar o daemon ocioso e reabrir o app, as dez consultas foram observadas com mais de 3,6 GB disponíveis nas amostras, sem novo ANR registrado. Houve uma interrupção da impressão local de caracteres Unicode, retomada com os dados já salvos. A causa do ANR permanece indeterminada.

## Reprodução e bloqueios

Os três toques musicais da referência passaram por LOOKUP. Dois falharam nessa etapa e outro falhou após ACCESS. Um controle WEB no APK anterior exigiu login. Na versão YTM, os três toques alcançaram ACCESS sem LOOKUP e terminaram com a mensagem de login exigido em 404, 258 e 248 ms. São tempos até a recusa. Não houve início de áudio, avanço de posição ou sinal comprovado. A sequência de 30 inícios reais não foi executada após as recusas. Não há comparação válida de latência de reprodução nem prova de continuidade real das importações. Uma sessão autorizada é necessária para esse gate. Não foram alteradas conta, autenticação ou restrições.

## Verificação local

Passaram 360 testes de 52 classes, sem falhas, erros ou ignorados. Foram 273 da Busca incluindo Compose, 63 de mídia, 19 dos clientes de catálogo e 5 de dados. O conjunto verifica sessões, debounce, cancelamento, erros parciais, seleção rápida, ordem e identidade, compartilhamento de linha Spotify, vínculo manual e automático, arquivo local, restauração, renovação, migração 56→57 e importação de curtidas sem download. O novo cenário de acesso simulado acionou 31 seleções, com a 13ª indisponível e as outras 30 entregues ao controlador na ordem exata, sem matching. Ele não produz áudio.

O gate de identidade, a inspeção de espaços, a montagem Debug e a verificação de assinatura passaram. A primeira rodada Gradle levou 3 min 21 s e a segunda, 3 min 19 s. A última rodada acrescentou apenas testes e documentação ao binário medido. Os avisos de compilação incluíram o nome de um teste incompatível com certas ferramentas do Windows e uma anotação de opt-in em teste de concorrência.

A fila sintética offline 30/30 do relatório anterior continua sendo evidência daquele ensaio. Ela não valida streaming neste APK. A homologação física, o teste auditivo, a matriz visual completa, a validação real das importações, o benchmark controlado e o CI permanecem pendentes. O gate de auditoria continua fechado.
