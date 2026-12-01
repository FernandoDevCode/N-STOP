# Sonora — identidade visível e provedores

**Fonte de verdade:** `AGENTS.md`, `docs/sonora/SEARCH_REWORK_PLAN.md` e este gate.

## Contrato

- Marca visível: Sonora. `Stash` e `NØNSTOP` são históricos/internos, não publicidade ou nomes de UI.
- Contrato proposto no PR #127: Spotify para catálogo musical Top/Artistas/Álbuns/Músicas; ranking Top somente quando observado na resposta do provedor. YouTube WEB continua no chip independente. O áudio de faixas Spotify é identificado separadamente: YT Music primeiro, WEB somente após validação de equivalência por metadados. MusicBrainz complementa edições sem distribuir áudio. Sem motor de reprodução Spotify. Não chamar o áudio de original Spotify nem alegar master idêntico.
- A reprodução/baixa atual usa os mecanismos YouTube disponíveis. Não prometer FLAC nem chamar Qobuz, JioSaavn ou servidores do Stash para esse fluxo.
- Credenciais, backups e arquivos anteriores continuam intactos; chaves de banco, pacote `com.stash`, URIs legadas e avisos obrigatórios GPL preservados por compatibilidade.
- Recursos da infraestrutura antiga sem substituto Sonora (partilha de links, sync web) permanecem **desativados**, nunca apontados para um serviço fingindo ser o Sonora.

## Gate de revisão

`python3 tools/check_sonora_identity.py`: examina textos localizados, literais de apresentação, lista de resolvers e flags. O CI rejeita regressões nesses pontos.

**Limites do gate:** não garante a ausência de todos os textos montados dinamicamente, dependências transversais ou inconsistências visuais. Antes de aprovar, capturar manualmente Home, Explorar, Rádio, Busca, Biblioteca, Player, Configurações e cada submenu/diálogo em PT-BR, EN, modo escuro/claro e com/sem contas; testar aparelho Android 16 e teclado com mini-player. Conferir também todo destino de link externo acionável.

## Débitos explícitos

- Sem FLAC/Hi-Res novo ao excluir Qobuz; arquivos FLAC já baixados continuam reproduzíveis.
- Compartilhamento remoto por links requer infraestrutura Sonora própria; compartilhar informações por Android permanece.
- Sincronização web via serviço original não é permitida; a integração Sonora precisará de backend separado e aprovado.
- A Busca tem duas fontes de catálogo, sem painel de fontes. A mudança Spotify-first no PR #127 ainda requer validação real do ranking, equivalência, CI e aparelho. O catálogo YTM é insumo de resolução e navegação, não substituição silenciosa da consulta Spotify. Não declarar reprodução de edições MusicBrainz verificada até realizar testes em aparelho com uma conta YTM real.
