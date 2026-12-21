# Sonora · Recentes, artista e biblioteca

Implementação para revisão a partir de `44e000353` da `nonstop`. A numeração segue o backlog reconstruído em 16/12/2026. Os cenários abaixo exigem conferência em aparelho.

## Mudanças e verificação

| Grupo | Caminho | Conferência |
|---|---|---|
| B01–B05 | A busca mantém o filtro musical. Um retorno Item do player registra a faixa com a identidade do catálogo. Esse retorno indica seleção aceita, sem comprovação de áudio audível. | Tocar duas edições homônimas, fechar o app e abrir Recentes. Reproduzir as duas sem refazer a consulta de catálogo. Confirmar que um erro não muda a ordem e que remover uma linha não dispara áudio. |
| P01–P03 | V8 e modo compatível abrem o álbum pelo título, oferecem escolha de crédito e atalho para o equalizador. | Testar faixa sem álbum, convidado, nome de banda com vírgula e faixa trocada durante a consulta. Voltar à fila sem trocar a música. Conferir o álbum retornado para edições diferentes. |
| P04 e L03 | Pressão longa em uma gravação musical abre ações da linha. O coração aparece também na biblioteca. Ações de áudio usam o ID selecionado. | Curtir sem reproduzir, testar toques repetidos, reiniciar e comparar coração, player e coleção. Conferir que uma curtida importada não produz escrita remota. Testar salvamento, compartilhamento, download e fila em uma faixa diferente da atual. |
| A01–A07 | Carrosséis adicionais com destinos reconhecidos aparecem no perfil. A lista de faixas é solicitada quando a pessoa abre a playlist. Vídeos identificados possuem ação explícita. | Conferir dois artistas com catálogos diferentes, títulos traduzidos e nomes de seção repetidos. Abrir playlist, vídeo e participação. Fechar a folha, validar a posição da lista e repetir sem rede. |
| L01–L04 | A aba Curtidas e o cartão da Home reutilizam a coleção agregada do app. | Testar os seis destinos em largura reduzida, escala aumentada e TalkBack. Voltar e tocar novamente sem acumular telas. Conferir filtros na biblioteca. |
| D01–D03 | A busca de tradução abre uma pesquisa externa pelo título, artista e termo traduzido. | Confirmar abertura só após toque, acentos e caracteres especiais. O texto da letra não entra na consulta. |

## Limites

- O modelo de faixa atual não fornece IDs estruturados de todos os créditos e do álbum ao player. A resolução por nome pode confundir homônimos. A separação dos créditos usa o parser existente.
- Os carrosséis adicionais dependem dos itens e tipos entregues pelo YouTube Music. O leitor considera cartões de duas linhas com destinos conhecidos. A prévia de playlist solicita até quatro páginas. Não há navegação geral por todas as continuações de cada seção. A presença de uma playlist na página não comprova a autoria.
- As decisões de F01, F03, D04, D05 e C01 conservam os motores atuais. Repetir o ensaio de 30 faixas online, com confirmação auditiva, rede intermitente e tela bloqueada. Conferir a fila restaurada, níveis de áudio e independência dos podcasts no Xiaomi.
- As extensões opcionais F02, C02 e C03 permanecem fora desta entrega. A revisão não incorpora código visual do Metrolist nem altera o banco de dados ou a assinatura.

## Referências de implementação

Comparação funcional com MetrolistGroup/Metrolist em `1f125f4d587dfa741ea2186731fa5d288b4c4baf`. As referências incluem o histórico de gravações em SearchViewModel, a leitura de destinos em YouTubeResponseParser e YouTubeItemParser e a navegação em PlayerScreen. A implementação usa os tipos do Sonora e as APIs atuais dos módulos de busca, áudio e biblioteca.
