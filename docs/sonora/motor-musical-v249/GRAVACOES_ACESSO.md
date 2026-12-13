# Sonora · Busca e acesso ao áudio

12/12/2026 · Debug local · base v249 7097ba132c82880d570a6eb96a0b58313fd00716 com as alterações locais da revisão estrutural e do catálogo. Não houve integração, publicação, mudança de conta ou instalação de versão antiga.

## O que mudou na Busca

No AVD original, antes da alteração, Tudo em creep mostrava Creep de Radiohead e a seção Vídeos musicais. A aparência da capa não prova o tipo da primeira linha. Músicas também continha uma versão ao vivo. O problema verificável era a entrada de itens VIDEO no conjunto que alimentava o destaque e as seções.

A sessão musical agora usa a classificação do parser YTM antes de ordenar ou compor a tela. O parser já distingue art tracks (ATV), vídeos (OMV, UGC e OFFICIAL_SOURCE_MUSIC), outros tipos e a categoria nativa da resposta quando falta o tipo do endpoint. A projeção conservadora também descarta evidência contraditória no mesmo ID. A tela só aceita gravações, artistas e lançamentos nessa projeção. A existência de videoId e palavras do título não classificam um clipe. Continuam válidos o destaque por versão, os IDs originais, a ordem dos chips, o estado por chip e a paginação WEB sob demanda. Uma resposta musical composta só por vídeos fica vazia. Nada é transferido para a consulta WEB. O parser compartilhado, as importações, o matching e o esquema de dados ficaram intactos.

## Comparação técnica

- **v249.** A série histórica em BASELINE.md registrou 26 seleções WEB mais quatro extras com sinal no mixer. Os registros não identificam o cliente vencedor e a resposta de acesso para cada seleção nas condições de hoje. O caminho exato usava StreamSourceRegistry, YouTubeStreamResolver e PreviewUrlExtractor. InnerTubeClient descartava respostas sem formato direto antes de a validação de URL examinar o status. Isso permitia tratar uma recusa sem formatos como uma tentativa técnica sem resultado. O extrator também tratava exceções comuns como ausência de URL.
- **Revisão estrutural.** A recusa explícita passou a encerrar a resolução, inclusive sem formatos. O código entregava a resposta à função de avaliação da URL para que esta lançasse a exceção de acesso. A corrida de extração passou a propagar a recusa. O controle WEB anterior já registrava exigência de login. Mudaram também o tratamento de identidade, vínculo e erro na rota exata, além das salvaguardas de renovação.
- **Catálogo YTM antes deste ajuste.** A comparação dos hashes dos oito arquivos centrais com o mapa da revisão confirmou a mesma implementação de acesso, incluindo o módulo de rede, o cache e o leitor de renovação. A seleção nativa fornece o ID diretamente. O caminho exato impede que um vínculo Spotify compartilhado altere a gravação. Não foi identificada troca de dependência, ordem inicial dos clientes de áudio ou mecanismo de autenticação que explique a diferença. ANDROID_VR segue como primeira tentativa sem vencedor anterior. WEB e YTM na Busca identificam catálogos, não o cliente que obtém áudio. Somente WEB_REMIX recebe os cabeçalhos de autenticação da sessão musical nesse cliente e não participa da lista de áudio. Conectar a conta para recursos de catálogo não garante autorização para essa rota.
- **Este ajuste.** A decisão de acesso é tipada no próprio InnerTubeClient, antes do avaliador de formatos. LOGIN_REQUIRED se traduz em AUTHENTICATION. Verificação de idade e de conteúdo seguem como RESTRICTED. A classificação não depende de texto livre. PreviewUrlExtractor propaga a decisão ao YouTubeStreamResolver e a rota exata de PlayerRepositoryImpl chega a AUTH_REQUIRED e ao aviso da Busca. A indicação de desafio é apenas diagnóstico opcional, limitada a categorias fixas. Não são gravados em diagnóstico o texto bruto, chaves, URLs, cookies, tokens nem IDs do conteúdo. Não se restabeleceu a continuação após recusa.
- **Renovação.** A renovação de URL permanece limitada a uma tentativa elegível de 403 ou 410, preservando identidade, formato e posição e respeitando impedimentos de autenticação ou espera. Uma recusa antes da primeira URL não passa pelo leitor do Media3, expiração, renovação ou troca de fila.

## Verificações automatizadas

Na linha de base, 2 de 8 testes do cliente falharam. Ambos usavam LOGIN_REQUIRED como se significasse ausência técnica de formato. Os testes de ordem e do último cliente bem-sucedido agora simulam OK sem formatos. Casos separados verificam que as quatro recusas explícitas param no primeiro cliente sem chegar ao avaliador de URLs, que texto livre não cria um pedido de login e que o extrator propaga a recusa.

Passaram 191 testes direcionados em 18 classes, com zero erros, falhas ou ignorados. Busca 68, mídia 73, YTM 29 e extrator 21. Incluem composição, versão, vídeo no destaque, conflito de ID, resposta só de vídeos, cancelamento, sessão, troca rápida, renovação e recuperação. No controle de fila simulado, 31 seleções com falha na 13ª entregaram os 30 IDs restantes na ordem esperada. O controle simula a resolução e não comprova saída de áudio. Passaram também a verificação de identidade e git diff --check.

## Observações do AVD original

Medium Phone API 37, app Debug atualizado no lugar com o mesmo certificado e código 249. O SHA-256 do APK instalado é 6b5f001c1585a17e4c87ec0d868de20e494d0cfb82d22d42678a463e32234a81. Foi preservada a instalação com Room 57. A leitura consistente do banco e WAL, validada em memória, passou no quick_check. Os resumos dos campos originais de identidade, curtidas, vínculos e arquivos das faixas, das linhas Spotify, playlists, ocorrências e fila de downloads coincidiram antes e depois das seleções. Não havia arquivo local para um controle offline neste perfil. A cópia anterior compatível é Sonora-YTM-debug.apk no diretório de validação local.

| Seleção explícita | Acesso | Desfecho a partir do toque instrumentado |
|---|---|---|
| APK YTM anterior · Músicas · Creep de Radiohead | ANDROID_VR, StreamAccessException | Aviso de login em 1.047 ms. Sem observação direta do campo de status neste APK |
| APK novo · Músicas · Creep de Radiohead | ANDROID_VR, HTTP 200, LOGIN_REQUIRED, NONE, VERIFICATION | Mesmo aviso em 730 ms |
| APK novo · YouTube · Radiohead - Creep | ANDROID_VR, HTTP 200, LOGIN_REQUIRED, NONE, VERIFICATION | Mesmo aviso em 409 ms |

O primeiro item de Músicas foi selecionado pela mesma consulta, título, crédito e posição. O controle WEB foi escolhido à parte e representa outro conteúdo. O diagnóstico não grava IDs para comparar as respostas de rede. Tempos são observações individuais até a falha, sem valor de benchmark. Nenhuma tentativa chegou à fila e não houve etapa LOOKUP. O HTTP 200 confirma o recebimento do JSON. O status interno da resposta do provedor exige login para verificar se o acesso é humano. NONE significa ausência de cookie efetivo nessa requisição. Não permite concluir qual é a situação de uma conta em outro cliente.

A mudança interna relevante explica por que a recusa agora fica visível. Os dados não permitem afirmar que a v249 teria sucesso agora, que já recebia a mesma recusa durante os 30 inícios, ou qual alteração externa desencadeou a verificação. Não há evidência de falso positivo no aviso medido. Para os dois pedidos atuais, a recusa efetiva é a causa imediata. Outros conteúdos e sessões podem ter condições diferentes.

Alternativas autorizadas incluem arquivos locais já disponíveis com permissão, conteúdo permitido para a sessão atual ou o cliente oficial YouTube/YouTube Music com login e verificação quando solicitados. A autenticação no cliente oficial não é transferida para o Sonora. Nenhuma nova autenticação foi implementada. Permanecem pendentes, com acesso permitido, a sequência real, troca rápida, recuperação após falha e confirmação auditiva da gravação. Não há evidência de reprodução restabelecida nem homologação física.

## Busca real

As sete consultas foram feitas em Tudo e Músicas. Nenhuma mostrou a seção Vídeos musicais. A ordem observada foi Tudo, Músicas, Artistas, Álbuns e YouTube. Em creep, foram abertos também Artistas e Álbuns e o retorno a Tudo preservou o destaque. O chip YouTube retornou o vídeo apenas quando solicitado. As observações da interface dizem respeito à região visível. A exclusão em toda a lista e a separação por tipo são verificadas no código e em testes com respostas controladas.

| Consulta | Observação em Tudo |
|---|---|
| creep | Creep e Radiohead no destaque. Versões ao vivo e acústica visíveis em Músicas |
| psychosocial | Psychosocial e Slipknot |
| plastic love | Plastic Love |
| duality live | Duality, Slipknot e indicação live |
| creep acoustic | Creep, Radiohead e indicação acoustic |
| plastic love remix | Plastic Love e indicação remix. Músicas manteve também o cover na ordem do catálogo |
| bound 2 slowed | Aviso de versão não confirmada, sem destaque forçado |

[Eventos sanitizados, classes de teste e hashes dos arquivos desta intervenção](evidencias/gravacoes-acesso.json). Os termos em top e visible registram apenas palavras de controle presentes nas áreas observadas. Tempos de eventos de busca podem abranger entradas parciais durante a digitação. Não houve medição comparativa de latência. O build com testes levou 5 min 15 s.
