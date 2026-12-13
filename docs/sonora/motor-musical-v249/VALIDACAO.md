# Validação local da revisão do motor musical

Revisão local de 12/12/2026 derivada da v249. O APK e os resultados seguem para auditoria antes do fluxo de integração. As mudanças por grupo, as condições originais e as metas do produto estão disponíveis na [implementação](IMPLEMENTACAO.md) e no [baseline](BASELINE.md).

## Provas de código

| Módulo | Classes | Casos | Aprovados | Ignorados |
|---|---:|---:|---:|---:|
| core/network | 1 | 2 | 2 | 0 |
| data/spotify | 4 | 25 | 25 | 0 |
| data/ytmusic | 6 | 78 | 78 | 0 |
| core/data | 27 | 208 | 208 | 0 |
| data/download | 104 | 806 | 799 | 7 |
| core/media | 105 | 924 | 924 | 0 |
| feature/search | 13 | 114 | 114 | 0 |
| feature/home | 2 | 7 | 7 | 0 |
| feature/sync | 3 | 51 | 51 | 0 |
| **Total** | **265** | **2.215** | **2.208** | **7** |

O [relatório por classe](evidencias/validation-tests.json) combina a rodada integrada, as últimas execuções de downloads, migração e privacidade e a suíte completa de mídia após o ajuste offline. Para classes repetidas vale a execução mais recente. Falhas finais e erros finais somam zero. Os sete casos ignorados pertencem a MetadataEmbedderExecutionTest e exigem /bin/sh. Os 291 casos da v249 constituem uma seleção diferente de testes.

- A colisão das recomendações sem linha passou de A,A para A,B. A antecipação e a abertura fria passaram a devolver B para a ocorrência que transporta B. A prova usa fila e leitor Media3 com resolvedor e servidor controlados.
- O teste de três seleções concorrentes inclui a proteção entre rotas, liberação de jobs e manutenção da última intenção. Os testes de renovação simulam 403/410, reusam offset e recusam outra identidade. Restrição confirmada e erro 5xx preservam a causa.
- A migração 56→57 foi aberta pelo Room com arquivo de teste 56 e preservou áudio referenciado, playlist, ocorrência e falha antiga. Duas edições podem reutilizar o vídeo sem tomar a coluna de proprietário. A revisão manual e a recuperação após recriação são exercitadas separadamente.
- O [controle SQL anterior](evidencias/audit_queue.json) produziu COMPLETED e nenhum arquivo. O [controle revisado](evidencias/audit_queue_after.json) mantém PENDING após aprovação ou interrupção. A tentativa de arquivo inválido conserva o histórico NO_MATCH, INTERRUPTED e INVALID_FILE. Zero violação de chave estrangeira. Os testes de arquivo da Busca e da fila simulam a morte entre publicação e registro. O pedido seguinte reaproveita apenas o arquivo de mesmo ID e conteúdo.
- Os testes da Busca conferem zero pedidos WEB antes do chip, continuação real, cancelamento de consultas antigas, falha de fonte isolada, recuperação, retorno do perfil, rolagem e ordenação por intenção. O teste de áudio ausente permite uma seleção sucessora. Os testes de diagnóstico conservam código e duração e descartam os marcadores privados.
- O gate de identidade e provedores passou no checkout, assim como a inspeção de espaços do diff. A análise estática cobre as rotas de download adicionadas ao gate.

## Matching com referência congelada

| Resultado de replay | v249 | Revisão |
|---|---:|---:|
| Alvos avaliados | 110 | 110 |
| Com equivalente positivo na referência | 44 | 44 |
| Positivos confirmados | 23 | 23 |
| Negativos rotulados aceitos | 0 | 0 |
| Aceites sem veredito | 13 | 13 |
| Cobertura demonstrada | 52,3% | 52,3% |
| Positivos na reserva | 4/10 | 4/10 |

A reserva de 22 alvos foi aberta para o cálculo agregado depois de congelar a regra. Nenhum limiar foi ajustado pela reserva. O [comparativo](evidencias/comparison-c-frozen.json) retém as limitações da observação v249. Respostas antigas que só expõem o booleano de classificação não permitem distinguir ausência e conflito. Por isso o replay comum só usa proveniência afirmativa já presente e não mede a recuperação com dados novos. Os testes sintéticos demonstram o que a nova regra permite quando recebe prova do mesmo vídeo. O ganho de cobertura exige confirmação com dados completos. Os rótulos humanos, a audição e casos incertos seguem como pendências. Metadados e sucesso do player são evidências distintas.


## APK e migração no emulador

O APK Debug entregue foi montado com `assembleDebug` e verificado com apksigner v2. O pacote é `com.stash.app.debug`, code 249, com o mesmo certificado da v249 de referência. SHA-256 do APK entregue e do pacote depois da instalação no AVD de teste: `a22922cfc0dda0d61afdcf1ab6aabf6748c0b7b75877baabfcea98203ebbca7e`. O [manifesto do APK](evidencias/apk-validation.json) inclui assinatura e tamanho. O inventário associa o binário à base e às alterações de produção locais. [Inventário de fontes](evidencias/apk-source-map.json) · [Pacotes conferidos nos AVDs](evidencias/verification-installations.json).

| Checagem no mesmo perfil de teste | v249 | Revisão |
|---|---:|---:|
| Esquema Room | 56 | 57 |
| Faixas sintéticas baixadas | 2 | 2 |
| Ocorrências da playlist sintética | 2 | 2 |
| Arquivo referenciado | 192.044 bytes | 192.044 bytes |
| Violações de chave estrangeira | 0 | 0 |

A identidade, os flags de associação e as ocorrências tiveram a mesma impressão digital. O SHA-256 do WAV sintético permaneceu `084262e649535300f710ac49e94ef57652a8bdee0fd171d77ef04d33af636e55`. [Antes](evidencias/fixture-before.json) · [Depois](evidencias/fixture-after.json).

A validação usou um perfil descartável Android 17, 1080 × 2400 a 420 dpi, 3 CPUs e 4.006.612 KiB de RAM visível. O AVD da biblioteca real conservou a instalação original. O segundo perfil teve ANRs na preparação com pressão do host e um erro causado pelo tipo artificial de playlist da sonda. As janelas foram descartadas. A medição começou depois de liberar o daemon do build, corrigir o fixture e verificar a tela. Nenhuma compilação ocorreu nas janelas registradas de navegação e reprodução.

## Busca no mesmo AVD e no mesmo perfil

O ensaio pareado usou a compilação local anterior ao ajuste offline, identificado na seção de reprodução. A lógica e a interface de Busca são as mesmas no APK entregue.

| Medida | v249 | Revisão |
|---|---:|---:|
| Consultas do roteiro | 6 | 6 |
| Fonte WEB visual disparada ao digitar | Ativa pelo contrato anterior | 0/6 consultas nos eventos |
| Spotify solicitado ao digitar | Ativo pelo contrato anterior | 6/6 consultas nos eventos |
| Posição reaparece ao sair de YouTube e voltar | 0/1 | 1/1 |
| Destaque visual em `bound 2 slowed` | Faixa convencional, piloto | Título slowed + reverb, verificação adicional |
| PSS em repouso antes das consultas, KiB | 232.461 | 233.637 |
| PSS após as seis consultas, KiB | 274.000 | 284.461 |
| RSS após as seis consultas, KiB | 450.436 | 464.136 |
| PSS de heap Java após as seis consultas, KiB | 24.308 | 28.620 |
| PSS de heap nativo após as seis consultas, KiB | 54.248 | 55.600 |
| Processos auxiliares do sistema vistos ao fim | 2 | 2 |
| Frames classificados como janky nas janelas de consulta | 1.120/1.240 | 764/944 |
| CPU global mediana nas janelas | 79,1% | 63,4% |

O WEB abriu sua primeira página após a abertura explícita, com uma tentativa lógica registrada. A comparação da posição usou os títulos e limites das linhas visíveis antes e depois de voltar ao chip. A solicitação Spotify e o início de áudio pertencem a etapas diferentes.

Na v249, o evento de primeira fonte respondeu com mediana de 1.478 ms e p95 de 3.350 ms nas seis consultas. Pode representar uma fonte invisível. Na revisão, o evento de primeira linha Spotify visível registrou 20.181 ms na abertura fria. As cinco consultas seguintes registraram p50 de 1.447 ms e p95 de 1.527 ms. Como os marcos e a carga diferem, esses tempos não demonstram ganho causal. A amostra também não homologa as metas de latência. A sonda de acessibilidade contribuiu para a carga de renderização, principalmente nas janelas sem destaque reconhecido pela sua geometria. Os números de frames e PSS são observações locais. Atribuição de gargalos e aceite absoluto continuam para o Xiaomi.

A sonda por coordenadas inicialmente deixou o destaque sem classificação. Uma inspeção adicional da árvore visível confirmou `bound 2 - slowed + reverb` no destaque e títulos `Bound 2` nas linhas seguintes. A observação verifica o título apresentado para a intenção de busca. A identidade audível da edição exige outra prova. [Elementos visíveis](evidencias/intent-v249-revisado.json).

[Medições agregadas de execução](evidencias/runtime-validation.json).

### Complemento de catálogo ao vivo

O resolvedor instalado foi executado sobre 37 alvos conhecidos, com os 22 da reserva intactos e os 15 de desenvolvimento que tinham equivalente positivo sem confirmação na v249. As mesmas anotações congeladas classificaram os IDs devolvidos.

| No recorte de 37 alvos | Replay v249 | Resolvedor revisado ao vivo |
|---|---:|---:|
| Alvos com equivalente positivo identificado | 25 | 25 |
| Positivos confirmados | 4 | 5 |
| Negativos rotulados aceitos | 0 | 0 |
| Aceites indeterminados | 5 | 3 |
| Abstenções | 28 | 29 |

Um alvo de desenvolvimento passou de abstenção a positivo. A reserva manteve quatro positivos em dez alvos com equivalente. O resolvedor revisado devolveu oito resultados com evidência insuficiente e 21 ausências de equivalência dentro das consultas executadas. Não houve erro técnico explícito nessa coleta. O complemento ocorreu em outra sessão de catálogo e não substitui o replay pareado. Assim, o ganho geral de cobertura continua sem comprovação. Tempos do complemento foram excluídos do benchmark de desempenho. [Resultado agregado](evidencias/comparison-c-live.json).

## Reprodução e recuperação

A fila foi montada com 30 WAVs sintéticos de 2,2 s e três caminhos de arquivo ausente já registrados na base, nas posições 7, 18 e 29. O AVD permaneceu em modo avião. O ensaio registra início no controlador Media3 com posição positiva e exige quatro janelas de 50 ms de sinal no mixer dentro de cada faixa. Identidade e ordem foram medidas por ocorrência. A sonda operou somente no perfil descartável.

| Medida local | v249 original | Compilação anterior ao ajuste offline | APK entregue |
|---|---:|---:|---:|
| Faixas válidas observadas | 26/30 em 118,63 s | 23/30 em 98,5 s | 30/30 em 66,64 s |
| Intervalo da faixa 6 à faixa 8 | 24,27 s | 25,41 s | 2,77 s |
| Intervalo da faixa 17 à faixa 19 | 21,62 s | 24,39 s | 2,84 s |
| Intervalo da faixa 28 à faixa 30 | Sem avanço observado | Limite de observação atingido | 2,57 s |

A compilação intermediária classificou os erros das duas primeiras lacunas como falhas de streaming, com nova tentativa no caminho de recuperação. O ajuste limita a abertura sem rede, elimina nova tentativa do leitor quando o arquivo está comprovadamente ausente e reconhece o item local mesmo quando o MediaController omite parte da configuração. A comparação mede intervalos entre inícios observados, que incluem a parte restante da faixa anterior. O controle intermediário leu a posição exposta no estado do app e usou um limite de 98,5 s. A sonda direta de Media3 e o limiar de −66 dB no mixer foram usados na prova pareada da v249 com o APK entregue.

No APK entregue, as 30 faixas válidas alimentaram o mixer. Cada uma das duas passagens de estresse manteve os 30 inícios com sinal enquanto 30 seleções indisponíveis retornaram `NoConnectivity`. Na primeira passagem de estresse, a resposta à seleção indisponível teve p50 de 168 ms, p95 de 316 ms e máximo de 335 ms. Cada passagem registrou três erros de origem, correspondentes aos três arquivos ausentes. A fila chegou à faixa 33 nas três passagens. A faixa 33 voltou a tocar após encerrar e recriar o processo em cada passagem. [Controle intermediário](evidencias/queue-pre-fix.json) · [Passagem local](evidencias/local-queue.json) · [Falhas controladas](evidencias/local-queue-stress.json) · [Repetição](evidencias/local-queue-stress-repeticao.json).

Uma compilação intermediária tocou 30 faixas na passagem inicial e 29 sob estresse. Na terceira lacuna, o preparo defensivo em IDLE ocorreu entre a primeira falha de abertura e o processamento do erro. A segunda abertura falhou e o erro chegou ao controlador no sucessor. A guarda passou a respeitar a recuperação em curso. O teste de regressão verifica o preparo e o avanço nessa ordem de callbacks. [Passagem anterior à guarda](evidencias/queue-c7-stress.json) · [Sequência dos eventos](evidencias/queue-c7-stress-error.json).

As três seleções diretas reais no primeiro AVD limpo falharam no acesso antes de produzir sinal. A série foi interrompida após a terceira ocorrência. O baseline anterior registrou sinal em 30 seleções WEB no perfil original. Os perfis e as sessões externas limitam a comparação desses dados. No perfil usado pela fila pareada, a sonda de Busca perdeu a raiz de acessibilidade antes da primeira seleção WEB.

A prova da fila com a v249 original está separada do controle que isolou o ajuste offline. [Fila v249](evidencias/queue-v249.json).

## Homologação pendente

- Completar a revisão humana independente de pelo menos 100 alvos. A cobertura demonstrada segue em 23/44 no replay. A confirmação de ganho, as edições difíceis e os 13 aceites sem veredito condicionam a promoção da regra.
- Repetir as 30 seleções válidas com streaming real, verificar as edições pelo ouvido, ensaiar perda e retorno de rede, tela bloqueada e recuperação com conta autorizada. O bloqueio histórico de reprodução consecutiva permanece sem causa reproduzida.
- Medir latência, fluidez, memória, energia e loudness no Xiaomi sob carga representativa, com três blocos por condição. O p95 Spotify aquecido de 1.527 ms no AVD ficou acima da meta de 1.500 ms. A amostra local tem cinco consultas aquecidas.
- Auditar o histórico dos 777 casos no Xiaomi por tipo, idade, tentativas e arquivo, com leitura local e amostra estratificada. A simulação da trilha nova prova os cenários sintéticos de aprovação e interrupção. O histórico real depende da disponibilidade do aparelho.
- Concluir CI e revisão para a integração. A revisão permanece na branch local de auditoria. O APK Debug é o artefato local desta entrega.
