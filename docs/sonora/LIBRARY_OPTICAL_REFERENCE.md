# Biblioteca — referência óptica e critérios de revisão

Base visual: captura de 768 × 1536 fornecida pelo usuário na conversa de 30/11/2026. A referência é visual, não um layout a ser rasterizado. Preservar as decisões posteriores explícitas: sem marca SONORA no topo, quatro categorias, origem segmentada antes das ações, sem overflow permanente por faixa, shuffle sem estado ativo fictício.

## Medição e correção
- Escala de comparação: largura de 393 dp (fator 393/768).
- Barra original: aproximadamente 54 dp de largura e 2–2,5 dp de núcleo. Limitar a largura a 44 dp conforme a especificação posterior.
- Centro da referência em (250,312) px. Canal vermelho médio em distâncias simétricas de aproximadamente 2, 3, 4, 6 e 8 dp: 95, 76, 64, 49, 44 (captura original, sem correção de gamma). Fundo local variável, aproximadamente 23–34 nos arredores; não confundir fundo com halo.
- Captura anterior API 34: fundo 17, halo ausente. Captura API 28: halo curto, por exemplo 48/38 aos 3 px acima/abaixo do núcleo.
- Novo renderizador: duas convoluções gaussianas normalizadas pelo pico da máscara, opacidades máximas .55/.20, núcleo mineral independente. Sigma calibrado por ajuste do perfil (1 e 5 dp); não confundir sigma com raio visual. Máscara em cache, limitada a 1,5 px/dp, núcleo à resolução nativa; mesma implementação em todos os Androids. Não depende de RenderEffect.
- Fundo procedural local (base #111318, variação atmosférica próxima de #191C25 e #171B24), sem foto ou textura incorporada.
- Geometria da faixa: arte de 44 dp, margem 20 dp, lacuna 16 dp, altura normal 56 dp, glifo de reprodução à esquerda do título, barra lateral centralizada a aproximadamente 3 dp da borda. Tipografia de faixa 14/12 sp; cabeçalho 25 sp.

## Gate visual
- Renderizar LibraryContent real em API 28 e 34, 360/393 dp, fontes 100% e 150%. O relatório contém capturas e sondas de pixel do glow.
- A sonda exige núcleo nítido, halo próximo e distante mensurável, emissão dos dois lados e dissipação até o fundo. Não é suficiente compilar.
- As capturas de fixture não incluem as capas remotas, status bar, player ou navegação global. Não apresentar essas capturas como réplica pixel a pixel da imagem original nem como homologação física.
- Confirmar visual e fluidez em Android real antes de considerar a identidade óptica aprovada. Não alterar outros componentes compartilhados que não optam por libraryAppearance.
