# Experimentos, testes e como conferir os resultados

**Fase A · v249 · 12/12/2026** · [Resultados após a implementação](VALIDACAO.md) · [Diagnóstico](DIAGNOSTICO.md) · [Baseline](BASELINE.md) · [Referência](MATCHING.md) · [Plano](PLANO.md)

A principal diferença entre as provas é a camada observada. No AVD houve seleção real e sinal no mixer. Os testes locais isolam causalidade em componentes. A análise de equivalência usa as respostas congeladas e as funções Kotlin da versão. Os três resultados têm limites diferentes.

## Índice da evidência sem conteúdo da biblioteca

| Arquivo | Conferência possível |
|---|---|
| [Antes](evidencias/before.json) e [depois](evidencias/after.json) | Totais agregados de biblioteca, fila e trabalho agendado. Nova leitura após remover a sonda e reabrir a Busca deu os mesmos totais finais. |
| [Atividade](evidencias/activity.ndjson) e [resumo](evidencias/summary.json) | 97 registros incluindo navegação, pilotos, retomada e 76 janelas com dados do host anteriores à retomada. A soma de registros não é o tamanho da sequência. |
| [Catálogos](evidencias/catalog.ndjson) | 27 chamadas de ensaio, com consultas numeradas, tempos, presença de continuação, concordância de títulos e CPU. Cada janela pode executar dois clientes. |
| [Perfetto](evidencias/frames.json) | 73 durações ordenadas de callbacks. Trace bruto mantido fora dos artefatos compartilháveis. |
| [Primeiras etapas](evidencias/match.json) e [decisão ampliada](evidencias/decisions.json) | Comparação do ATV isolada até álbum e replay incluindo expansão e WEB. O campo raw de decisão precoce mostra a seleção antes de exigir same_release. |
| [Fila](evidencias/audit_queue.json) e [JUnit](evidencias/tests.json) | Estados intermediários da fila sintética, hashes dos arquivos SQL, nomes e resultados por classe, saídas das quatro sondas controladas. |

**Como ler os eventos.** Em `activity`, `s0…s3` são os quatro destaques musicais. `w0.0…w3.5` designam as seleções WEB dos quatro grupos com tamanhos 7, 7, 6 e 6. `w3.6`, `w3.7` e `more_web0/1` são a extensão. `warm_sp_1`, `interruption`, `warm_sp_2` mostram o controle de recuperação. `real_quick` e `real_quick_check` mostram a rajada e a comparação com os três resultados. `cold_resume` marca a fronteira posterior à série inicial. Dois registros `artist_cold` pertencem a tentativas separadas.

- `events` traz milissegundos desde a marca Android, componente e campos técnicos filtrados. `states` traz ms de observação, estado, alteração de descrição e presença do título esperado. `label` compara o título ao fim. Essa verificação de texto não garante versão musical.
- `host` guarda duração em segundos, ocupação global de CPU em % e menor memória livre das duas leituras em MiB. `frames` usa deltas de gfxinfo. `mem` está em KiB exceto contadores de processos/objetos. `signalMs` segue a janela de observação. `nonSilent` conta as janelas qualificadas posteriores. `medianDb` é a mediana delas. Não usar um nível alto da faixa anterior para aprovar a próxima.
- Em `catalog`, as consultas de 1 a 12 são, na ordem, bound 2 slowed, Duality live, Pink Floyd, Time remastered, The Dark Side of the Moon, Björk Jóga, slpiknot duality, 夜に駆ける, Hurts Me, San Quentin, I Love Music Shekhinah e Bound 2. `both` distingue a chamada combinada. `block=0` é a referência e `block=1` inverte as condições. `equalPositions` compara os dez títulos com o primeiro bloco do mesmo texto. `soloWeb` indica os três controles WEB. `coldCatalog` significa criação de cliente, sem garantia de cache frio do SO.

## Controles com isolamento de causa

### Cache e pré-carregamento

Robolectric, implementação real de construção de fila, leitor de placeholder e cache de URL. DAO sem linha, controller e entrega HTTP simulados, resposta determinística por ID. Cada abertura recebeu uma nova fonte, evitando que a fixação por período explicasse o resultado.

| Entrada | Resultado observado na v249 | O que o controle distingue |
|---|---|---|
| Duas recomendações com ID local 0, vídeos A e B | A e A, uma resolução. Após remover apenas a chave 0 do cache sintético, B abriu B. | Reuso indevido da entrada por chave comum. O pedido B sequer chegou ao resolvedor. |
| Dois IDs locais distintos para A e B | A e B, duas resoluções | O mesmo leitor e resolvedor funcionam quando as chaves diferem. |
| Próximo item sem linha DAO, ID de vídeo B na fila | Pré-carregamento recebeu null. Abertura fria recebeu B. | Os caminhos reconstruíram alvos diferentes, antes de qualquer erro do provedor. |

O teste demonstra uma forma de abrir o endereço incorreto e outra de perder a identidade antes da resolução. Não reproduz travamento de todo o player após a primeira música. Não há decoder nem som real nesse ensaio.

### Privacidade

`V249PrivacyProbeTest` passou um marcador artificial em oito strings a `DiagnosticsRedactor.redact`. Bearer, access_token, cookie SID e cookie simples foram redigidos. O marcador permaneceu em key, q, sig e no segundo par de um cookie composto. São quatro exposições no método isolado. Não se usaram segredos reais. Não se atribui o mesmo resultado a todas as etapas do bundle sem teste adicional.

### Fila e recuperação

`audit_queue.py` valida o conteúdo normalizado de quatro arquivos versionados e carrega o esquema Room 56 e SQL dos DAOs em SQLite 3.50.4 na memória. Quatro casos artificiais sem sync ou playlist. Nenhuma violação de chave estrangeira.

1. FAILED/NO_MATCH solicitado com três tentativas e FAILED/UNKNOWN não solicitado com quatro passaram a zero após o reset. A consulta de pendências passou a conter o primeiro, embora o predicado de demanda ainda fosse falso.
2. Uma linha PENDING nova ativou a demanda. O seletor incluiu IDs 1 e 3. Ao simular o claim de 1, o estado virou IN_PROGRESS, a classe anterior passou a NONE e a mensagem sumiu. O resultado não determina qual item executaria primeiro no Android.
3. Na quarta linha, a aprovação simulada gravou vídeo e COMPLETED ainda com is_downloaded=0, file_path nulo e match_picked_at nulo. O reset dos itens IN_PROGRESS deixou essa conclusão intacta. O ensaio para antes da transferência. Não é prova de ocorrência no Xiaomi.

## Testes executados

Gradle 8.12, um worker, heap máximo de 2.400 MiB, JDK 21. A tentativa inicial offline não encontrou artefatos de teste e WebKit no cache. A execução com resolução de dependências terminou em 5 min 54 s, com 430 tarefas avaliadas. A compilação ficou separada da medição de desempenho. Na coleta complementar de metadados não se aproveitaram tempos.

| Módulo | Classes | Testes | Cobertura dirigida |
|---|---:|---:|---|
| data/ytmusic | 4 | 35 | Equivalência, parser, lookup, cancelamento, consulta WEB |
| core/data | 6 | 37 | Propriedade do vídeo, persistência privada, classificação de falhas, logs, loudness |
| core/media | 12 | 125 | Fila completa, retomada, renovação, cascata, exatidão, cancelamento e cache |
| data/download | 3 | 44 | Extração, reuso e conclusão |
| feature/search | 6 | 37 | Sessão, motor, ViewModel, parser, conteúdo e antecipação |
| feature/home | 2 | 7 | Descoberta local e geral |
| feature/sync | 1 | 6 | Validação da escolha de vídeo |
| **Total** | **34** | **291** | **0 falhas, 0 erros, 0 ignorados** |

São 287 testes existentes e quatro de caracterização externos. Os quatro **passam se reproduzirem o comportamento da v249**, inclusive as falhas. Na implementação é preciso inverter as expectativas afetadas. Os testes existentes incluem 403/410 no mesmo offset, 500 propagado, timeout, fonte/arquivo divergente, refresh exato, URI ou proteção alterada, rearme de cascata, duas ocorrências da mesma faixa e nova tentativa após cancelamento. Esses testes usam controles locais. Não houve injeção de falha no serviço real, expiração forçada de credencial ou corte de rede no emulador.

A verificação estática `python -X utf8 tools/check_sonora_identity.py` passou. O comando `python3` do Windows era um alias sem runtime funcional. Esse gate não cobre sozinho as rotas legadas de download nem a inspeção visual. Sem CI remoto, suíte integral, build de distribuição ou instalação de APK de produção.

## Reprodução dos ensaios

O pacote de laboratório local entregue com a revisão inclui fontes das sondas, scripts e uma cópia destes relatórios. Exclui chaves, binários, credenciais, logs brutos, áudio, trace, banco, respostas individuais e rótulos privados. Os diretórios `laboratorio` e `docs` abaixo são relativos ao **pacote extraído**. A cópia no repositório contém apenas relatórios e evidências filtradas.

### Conferência sem Android nem rede

Em PowerShell, na raiz extraída, executar `python -X utf8 conferir.py`. O verificador confere SHA-256, recalcula o resumo das séries, checa as quatro recuperações, tempos do trace e totais de testes e matching. Para repetir o SQL e os testes, usar a revisão de referência, com SDK e dependências de build disponíveis. Em um terminal dedicado, definir o caminho absoluto do worktree v249 na variável `$repo`.

```powershell
$lab = (Resolve-Path .\laboratorio).Path
Push-Location $repo
try {
    python -X utf8 -B "$lab\audit_queue.py"
    python -X utf8 tools/check_sonora_identity.py
} finally { Pop-Location }
Push-Location $lab
try {
    .\modular.ps1 -Repo $repo
    python -X utf8 test_report.py $repo
} finally { Pop-Location }
```

`baseline.init.gradle` injeta apenas os testes locais de `controlled` nos módulos correspondentes. Não é necessário alterar scripts do projeto. Comparar os novos JSON do laboratório aos de `evidencias` pelo conteúdo. O SQL confere os hashes antes de executar e não deve ser aplicado sem revisão a outra versão.

### Matching sem repetir consultas

No diretório local original, que já contém `private`, ou numa cópia privada de trabalho com os mesmos scripts e dados, verificar os dois hashes de [Matching](MATCHING.md). Usar o wrapper Gradle 8.12 já preparado e JDK 21. Não executar seleção ou coleta novamente para a comparação congelada.

```powershell
.\compile-replay.ps1 -Repo $repo
python -X utf8 evaluate.py
python -X utf8 finish.py final
```

O primeiro relatório equivale a `match.json`, o segundo a `decisions.json`. Ambos foram recalculados sem novas consultas e conferidos contra os resultados entregues. Os arquivos privados por caso são derivados localmente. Manter a referência congelada e não usar os 22 casos de reserva para escolher regras. Os scripts do replay caracterizam a v249 e terão de ser adaptados caso mudem os modelos de entrada.

### Coleta inicial, para replicação controlada

Procedimento de referência, sem necessidade de nova execução agora. As sondas pressupõem o Debug v249 do AVD com o layout indicado em [Baseline](BASELINE.md), sem transferência ativa. A automação usa coordenadas dessa tela. Verificar idioma, foco, layout, sessão ociosa e serial antes de tocar. Os comandos de instrumentação reiniciam o processo do alvo. Guardar dados gerados fora do repositório.

1. Em uma pasta de trabalho limpa do laboratório, `python -X utf8 inventory.py` registra os totais. `sample.py` fixa a v249 original até o ID 1141, separa a reserva e cria `private/targets.json` sem sobrescrever. A estratificação não se aplica automaticamente a outra biblioteca.
2. Para a série visual seguir a ordem do baseline. Após o piloto, iniciar `sequence.py` em Top com duality slipknot já carregada. Os itens adicionais 7 e 8 do último grupo foram acionados via `select` depois da série principal. Em YouTube, executar `nav.py` para chips, três ciclos e um quarto com Perfetto. `frames.py` recebe o PID observado antes do trace. `known.py` e `retry.py` usam uma consulta de vínculo já validado. A cópia distribuída recebe termo e título esperados em `SONORA_KNOWN_QUERY` e `SONORA_KNOWN_TITLE`. `profile.py` requer o campo de Busca visível. Os scripts auxiliares não automatizam todos os gestos do piloto e da retomada. Não rodar cegamente em outra versão.
3. Preparar a sonda antes de cronometrar, com `.\make-audit.ps1 -Repo $repo`. Requer SDK 35, build-tools 35.0.0 e assinatura Debug compatível já existente. Em AVD sem pacote de teste prévio, instalar somente `adb -s emulator-5554 install -t --no-streaming .\build-instrument\audit.apk`. O alvo instalado é mantido. Aguardar estabilização, sem build. Em processos próprios, executar `python -X utf8 instrument.py pairs`, depois modo `search` para a comparação de clientes e `albums` para os detalhes. A coleta privada deduplica IDs já presentes. Finalizar a medição de desempenho antes de outros builds.
4. Revisar cartões com `python -X utf8 blind.py 1 110 development` e, separadamente, `python -X utf8 blind.py 1 110 validation all`. No desenvolvimento o visualizador prioriza semelhança textual e fontes para reduzir volume. Na reserva mostra todos. Registrar em `private/dev.txt` número, índices positivos, negativos e incertos separados por vírgulas em cada coluna, hífen para lista vazia e justificativa. A reserva usa `private/validation.ndjson` com number, positive, negative, unsure e note. Congelar com `python -X utf8 evaluate.py freeze` antes de rodar a regra.
5. Compilar o replay e executar `evaluate.py`, `expand_ids.py`, `instrument.py expanded`, `finish.py intermediate`, `instrument.py web` e `finish.py final` na revisão de referência. O recorte original exigiu 95 expansões e 78 consultas WEB. Os scripts verificam essa coorte. Não usar os controles da v249 como se fossem uma amostra universal.
6. Após a coleta, desinstalar apenas o teste criado nesta execução com `adb -s emulator-5554 uninstall local.sonora.audit`. Verificar APK e totais. Retomar a Busca em silêncio. Em cada conjunto novo, separar arquivos NDJSON para não contar tentativas duplicadas. `metrics.py` recalcula as séries a partir de activity e catalog. O pacote contém as versões filtradas de ambos.

O pacote local não requer qualquer operação de Git remoto. A implementação e a homologação continuam condicionadas ao fluxo indicado no [plano](PLANO.md).
