# Conta Sonora — transferência pelo GitHub (v244+)

Utiliza o repositório existente FernandoDevCode/Sonora (anteriormente N-STOP, mesmo ID 1420013032) e a branch de dados sonora-sync, que contém apenas README e o arquivo cifrado library.enc. Não integrar essa branch à nonstop. Não exige outro repositório, servidor ou cadastro. O repositório é público: somente ciphertext deve ser publicado. O código de vinculação é a chave AES-256 aleatória, sem token de escrita. O receptor lê pela API pública do GitHub.

## Configuração única
1. Gere um token fine-grained em https://github.com/settings/personal-access-tokens/new, exclusivamente para o repositório Sonora (N-STOP antes da renomeação), com Contents: Read and write. Não habilite permissões extras. O token pode escrever no repositório de código; nunca o compartilhe nem coloque no APK.
2. No celular com v244 ou posterior, abra Configurações → Contas → Conta Sonora → Configurar celular principal e insira o token.
3. Envie a biblioteca, copie o código de vinculação. No emulador com a mesma versão, entre com o código. A primeira associação já recebe a biblioteca. Depois, enviar no celular e receber no emulador.
4. O código contém somente a chave de leitura/descriptografia. Guarde-o. O token permanece no Android Keystore do publicador. Não cole credenciais em chats ou commits.

## Contrato
Transferência manual aditiva de curtidas e playlists, com identidade, ordem e repetições, sem áudio, dados de login externos, SQLite ou DataStore. Recepção transacional preserva biblioteca existente, remoções locais e arquivos locais. Sem propagação de exclusões/edições remotas, histórico ou replicação bidirecional. Não reativa servidores legados.

AES-GCM autentica o snapshot, vinculado ao repositório e branch; controle de revisão SHA para escrita. GitHub mantém histórico público de ciphertext e metadados de commits. Não publicar texto puro. Limites 8 MiB cifrados, 32 MiB descomprimidos. Sem truncamento silencioso. API pública sujeita a rate limit. Desvincular não remove o arquivo remoto; perder o código impede decifrar a biblioteca. Sem revogação de códigos individuais. O token pode ser revogado pelo GitHub.

CI e validação real em celular/emulador são necessários. Não declarar homologação somente por build.

## Renomeação do repositório
Instale v245 ou posterior por cima da v244 no publicador e nos receptores antes de renomear N-STOP para Sonora. A v244 não segue redirecionamentos. A v245 verifica o ID 1420013032 nos dois nomes; não altera a chave, o domínio criptográfico v1, as credenciais locais ou o arquivo existente. Não desvincule o aparelho nem regenere o código. Depois da renomeação, valide leitura no receptor e envio no publicador, preservando a branch sonora-sync. Atualize a URL origin dos clones. A existência do arquivo não prova a importação real.
