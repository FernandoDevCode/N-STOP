# Conta Sonora — transferência privada pelo GitHub (v244)
 
Decisão do usuário: nenhuma infraestrutura própria, nenhuma conta por e-mail ou senha. A origem é seu celular e o destino imediato é o Android no Codex. Este checkpoint implementa transferência manual e aditiva de biblioteca, não um motor de replicação bidirecional. Não reativa qualquer serviço legado.

## Configuração única (proprietário)
1. Crie em https://github.com/new um repositório **privado**, com nome `Sonora-Sync` e README inicial. Não use o repositório de código.
2. Em https://github.com/settings/personal-access-tokens/new crie um token fine-grained, somente para esse repositório, com Contents: Read and write (Metadata: Read é implícita). Escolha prazo adequado e não habilite permissões extras. Nunca copie a credencial para issue, commit, chat ou log.
3. No APK v244 ou posterior integrado: Configurações → Contas → Conta Sonora → Configurar celular principal. Informe o proprietário GitHub e token diretamente no app.
4. Envie a biblioteca. Só depois copie o código de vinculação.
5. Instale o mesmo APK no emulador e, em Conta Sonora, selecione Entrar com código. Cole o código por um canal privado diretamente no app. A importação é iniciada após validar o código. Para novas transferências: enviar no celular e receber no emulador.
 
## Contrato de segurança
- Nenhum token no APK, repositório de código, arquivo remoto, backups ou logs. Código de vínculo é secreto: contém token (com acesso de escrita ao repositório exclusivo) e chave aleatória AES-256. Não é uma senha curta. Revogar o token no GitHub invalida todos os dispositivos; não há revogação por dispositivo no servidor.
- Arquivo `library.enc` é JSON de campos explicitamente permitidos, comprimido e cifrado por AES-GCM com nonce novo e AAD ligado ao repositório/branch. Não contém SQLite, DataStore, áudio, caminhos locais, cookies, credenciais de catálogo, identidade comunitária ou flags de downloads. Credencial local protegida por Android Keystore em noBackupFilesDir. Desvincular não apaga a biblioteca nem o arquivo remoto.
- Somente HTTPS api.github.com, repositório privado com nome fixo, branch original, sem redirects e sem logging de HTTP. Conteúdo validado antes de qualquer escrita Room. GitHub guarda histórico de arquivos cifrados e metadados de commits; anonimato em relação ao GitHub não é prometido.
- Escritor designado só sobrescreve a revisão que conhece (SHA exigido pelo Contents API); nunca substitui automaticamente arquivo criptografado com outra chave. Recebedor só lê. O app não publica em segundo plano.
- Limites explícitos: 8 MiB cifrados/32 MiB de JSON e contagens de registros. Sem truncar silenciosamente. Biblioteca acima desses limites requer evolução do formato.
 
## Conteúdo e semântica
- Curtidas locais e espelhos de curtidas importadas continuam distintos; playlists ativas CUSTOM e LIKED_SONGS, metadados/capa pública autorizada, ordem e repetições. Identidades Spotify/YouTube são usadas para resolver as faixas; conflitos não fundem versões. Faixas sem identificador portátil, bloqueadas e incompatíveis são omitidas/contadas. Álbuns e artistas derivados aparecem pelos vínculos existentes.
- Recepção aditiva e transacional. Nova playlist preserva a ordem relativa e as ocorrências; playlist existente ganha as ocorrências faltantes sem reordenar ou excluir. Mantém arquivos locais, configurações, bloqueios e remoções locais de memberships. Não sincroniza histórico, preferências, arquivos de áudio, downloads individuais sem curtida/playlist, exclusões remotas ou edição bidirecional. Não inicia download diretamente, não altera os controles de download existentes e não escreve aos provedores. Áudio precisa ser resolvido pelo motor já existente.
- Código perdido: não há recuperação por e-mail. Não desvincular o celular principal antes de guardar o código. A configuração inicial recusa repositório com arquivo já existente, evitando perda de dados. Promoção automática de um receptor a escritor não está implementada.
 
## Validação
Testes automatizados: criptografia/tamper, código, limite de leitura, API mock (repositório público, SHA e conflito) e Room (ordem, repetição, idempotência, arquivos locais, origem das curtidas). CI e teste real com dois aparelhos usando um repositório privado criado pelo proprietário são obrigatórios antes de declarar homologado.
