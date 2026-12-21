<p align="center">
  <img src="app/src/main/res/drawable-nodpi/sonora_launcher_final.webp" alt="Sonora" width="112">
</p>

<h1 align="center">Sonora</h1>

<p align="center">Sua música. Sua biblioteca.</p>

<p align="center">
  <a href="https://github.com/FernandoDevCode/N-STOP/releases"><strong>Baixar para Android</strong></a> ·
  <a href="https://github.com/FernandoDevCode/N-STOP/issues">Issues</a> ·
  <a href="LICENSE">GPL-3.0-or-later</a>
</p>

Sonora é um aplicativo Android de música com biblioteca unificada, busca musical, reprodução e gerenciamento de downloads. Um projeto independente, em desenvolvimento, com identidade visual própria e uma experiência local-first.

## Experiência

- **Biblioteca:** curtidas, playlists locais e importadas, artistas e álbuns.
- **Busca:** catálogo musical Spotify e resultados YouTube em categoria independente. O catálogo identifica a gravação; a reprodução utiliza as fontes de áudio disponíveis, não o streaming do Spotify.
- **Player:** reprodução de arquivos locais, fila, letras, mini-player e experiência visual reativa à música.
- **Offline:** controle de downloads por música e playlist, independente das curtidas.
- **Descoberta:** Home, Explorar e Rádio, com recomendações e apresentação editorial.
- **Conta Sonora:** transferência manual e criptografada de curtidas e playlists entre dispositivos, utilizando o próprio GitHub, sem servidor Sonora dedicado.

## Instalação

Android 8.0 ou superior (API 26). As pré-releases de desenvolvimento são publicadas em [Releases](https://github.com/FernandoDevCode/N-STOP/releases).

Escolha a pré-release com tag **sonora-preview-v...** e APK **Sonora-v...-debug.apk** de maior número de versão. Não utilize o marcador genérico Latest do GitHub: ele pode apontar para uma distribuição histórica. Para atualizar, instale sobre a versão anterior compatível; não desinstale se deseja preservar a biblioteca e configurações locais. Os APKs de desenvolvimento usam `com.stash.app.debug` por compatibilidade.

Os builds são testados no GitHub Actions. Uma compilação aprovada não substitui a validação no aparelho.

## Sincronização entre dispositivos

Em Configurações → Contas → Conta Sonora, configure o celular principal com um token GitHub limitado ao repositório. Envie a biblioteca e copie o código de vinculação. No outro dispositivo, entre com esse código.

A transferência é aditiva e manual: preserva os dados locais e não transporta arquivos de áudio nem credenciais Spotify/YouTube. O arquivo cifrado fica na branch `sonora-sync`, que não deve ser mesclada à branch de desenvolvimento. A branch está em um repositório público; a biblioteca não deve ser publicada em texto puro.

Consulte o [guia da Conta Sonora](docs/sonora/PRIVATE_LIBRARY_SYNC.md) para configuração, limites e segurança.

## Desenvolvimento

Kotlin, Jetpack Compose, Room, Hilt e AndroidX Media3. A branch canônica é `nonstop`. Para compilar e rodar os testes, configure o JDK 21 em `JAVA_HOME` e no Gradle do Android Studio. Instale a plataforma Android SDK 37.1 e use o Gradle Wrapper do projeto. Os testes do InnerTubeX carregam classes Java 21. Os módulos Android continuam gerando bytecode JVM 17.

As versões ficam em [gradle/libs.versions.toml](gradle/libs.versions.toml). O Sonora continua exigindo Android 8.0 (API 26) ou superior. O app e os testes das bibliotecas usam a API 35 como alvo.

```bash
./gradlew compileDebugUnitTestKotlin
./gradlew :app:assembleDebug
./gradlew testDebugUnitTest
python3 tools/check_sonora_identity.py
```

No Windows, utilize `gradlew.bat`. Consulte [AGENTS.md](AGENTS.md), [regras de UI](docs/sonora/UI_RULES.md) e [contrato da busca](docs/sonora/SEARCH_REWORK_PLAN.md) antes de alterar o projeto.

## Privacidade e serviços

Sonora não exige cadastro próprio. Conexões opcionais de catálogo e sincronização usam os serviços correspondentes. Letras, metadados e imagens podem depender de provedores externos. Não confundir biblioteca criptografada com anonimato de rede. Nunca publique tokens, cookies, códigos de vinculação ou backups pessoais em issues ou commits.

Sonora é independente e não possui afiliação oficial com Spotify, YouTube ou Google. O uso deve respeitar os direitos autorais, as licenças e os termos aplicáveis.

## Origem e licença

Sonora deriva do projeto de código aberto [Stash](https://github.com/rawnaldclark/Stash), de Rawnald Clark e colaboradores, e mantém a licença GNU GPL v3 ou posterior. Os nomes internos históricos são preservados quando necessários à compatibilidade. Créditos aos projetos de base, incluindo [yt-dlp](https://github.com/yt-dlp/yt-dlp), [youtubedl-android](https://github.com/JunkFood02/youtubedl-android), [Media3](https://github.com/androidx/media) e [ytmusicapi](https://github.com/sigma67/ytmusicapi).

Copyright © 2026 Rawnald Clark (projeto original).

O código modificado é disponibilizado sob os mesmos termos da [GNU General Public License](LICENSE), sem garantia.
