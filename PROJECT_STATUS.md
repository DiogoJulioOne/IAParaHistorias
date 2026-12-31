# IAParaHistorias 3.1.3 · Arquitetura Android

Versão 3.1.3, código 17, pacote `br.com.iaparahistorias`. O aplicativo usa Kotlin, Room, SQLite, FTS4 e Android Keystore. A geração e a extração de memória usam a API do Gemini por HTTPS diretamente no Android.

A limpeza removeu o servidor legado, seus adaptadores, contratos e testes exclusivos. A versão anterior está disponível no histórico Git em `v3.1.2`. O GitHub Actions mantém o cálculo da versão, os testes Android, a assinatura e a publicação do APK com checksum. O atualizador consulta as releases públicas sem exigir conta.

A chave do Gemini fica em **Conectar Gemini** na tela inicial. Os modelos de escrita e memória são escolhidos em **Configurações**. O banco continua na versão 5.

## Histórico de versões

As notas abaixo registram o estado de cada versão na época da entrega.

# IAParaHistorias 3.1.1 · Atualizações públicas e acesso direto às histórias

Versão **3.1.1**, `versionCode = 15`, `applicationId = br.com.iaparahistorias`. Assinatura de produção, Room/dados, temas e armazenamento da chave Gemini no Android Keystore preservados. `FLAG_SECURE` permanece desativado.

## Melhorias implementadas

- **Atualizador sem token (`GitHubUpdates.kt`, `UpdateManager.kt`, `UpdateScheduler.kt`)**: o repositório é público, então `latest()` e `download()` aceitam token nulo e omitem o cabeçalho `Authorization`. Um token salvo que venha a falhar com erro de autenticação dispara nova tentativa sem credencial. A tela de Atualizações não pede mais token: informa que a consulta é pública e mantém "Verificar atualizações". O job em segundo plano também consulta sem conta.
- **Limite de requisições do GitHub**: `X-RateLimit-Remaining`/`X-RateLimit-Reset` e `Retry-After` viram `rateLimitUntil` nas preferências; verificações automáticas e o job aguardam o reset em vez de insistir. `UpdateError` ganhou `retryAt`.
- **GitHub Actions público (`.github/workflows/android.yml`)**: removida a condição `github.event.repository.private`; o job roda em push para `main` no repositório público e continua publicando releases assinadas com o certificado de produção.
- **Correção de permissão (`AndroidManifest.xml`)**: adicionado `ACCESS_NETWORK_STATE`, exigido pelo `JobScheduler` para o job com restrição de rede — sem ele o agendamento lançava `SecurityException` ao criar o `UpdateManager`.
- **Chave Gemini na tela inicial (`MainActivity.kt`)**: novo botão "Conectar Gemini" imediatamente abaixo de "Minha biblioteca", abrindo a configuração/validação da chave existente (`geminiKey()`), que segue protegida pelo Keystore.
- **Acesso direto às histórias (`MainActivity.kt`, `card.xml`)**: tocar no cartão de uma história abre direto a conversa no modo correspondente (Coautora, Narrador ou Imersivo), sem passar pelas opções. As configurações da história ficam disponíveis pelo novo botão "Configurações" dentro do cartão.
- **Pop-up de atualização preservado**: cartão flutuante com comparação de versão, notas, progresso de download, "Atualizar agora"/"Mais tarde"/"Cancelar download", download com SHA-256 e instalação via `PackageInstaller` inalterados.

## Validação

- **Testes unitários (`testDebugUnitTest`)**: 18 aprovados, 0 falhas (`GitHubUpdatesTest`: 7 — inclui `publicReleaseOmitsAuthorization` e `rateLimitWaitsWithoutAskingForCredentials`; `GeminiProviderTest`: 8; `ModelSelectionTest`: 1; `ResponseLengthTest`: 2).
- **Testes instrumentados (`emulator-5556`, Pixel 6 / Android 15)**: 36 aprovados, 0 falhas (`UpdateManagerTest`: 7 — inclui fallback público com token inválido/corrompido e verificação sem token; `ApiKeyStoreTest` e demais suítes preservadas).
- **Lint (`lintDebug`)**: 0 erros, 86 avisos.
- **Compilação**: `assembleDebug`, `assembleDebugAndroidTest` e `assembleRelease` aprovados.

---

# IAParaHistorias 3.1.0 · Atualização automática e notificações

Versão **3.1.0**, `versionCode = 14`, `applicationId = br.com.iaparahistorias`. Assinatura de produção e compatibilidade com Room/dados/credenciais preservadas. `FLAG_SECURE` permanece desativado.

## Melhorias implementadas

- **Notificações em segundo plano (`UpdateNotifications.kt` e `UpdateScheduler.kt`)**: agendamento periódico via `JobScheduler` (6h, requer rede, persistente após reinício) que verifica novas releases no GitHub quando o app está fechado e envia notificação única (`POST_NOTIFICATIONS` no Android 13+) sem duplicar para a mesma versão. Ao tocar na notificação, o app abre diretamente o pop-up da atualização.
- **Pop-up renovado (`MainActivity.kt` e `ic_update.xml`)**: cartão flutuante compatível com **Pergaminho Antigo** e **Sombrio Moderno**, com ícone de atualização, título "Nova atualização disponível", comparação entre versão instalada e nova versão, novidades/correções roláveis, barra e porcentagem de download, botão "Atualizar agora", botão "Mais tarde" (que vira "Cancelar download" durante o download) e mensagens claras em caso de falha.
- **Supressão de duplicatas e proteção de token (`UpdateManager.kt`)**: registra `dismissedCode` e `notifiedCode`, evita pop-ups/notificações repetidos para a mesma versão, verifica atualizações ao retornar ao app (`checkIfDue()`, intervalo de 5 min), trata falhas de leitura/corrupção do Android Keystore com `authError = true` orientando a substituição do token, e aceita tokens válidos `github_pat_` e `ghp_`.
- **Workflow e assinatura**: reaproveitado `.github/workflows/android.yml` (v3.0.1 confirmada publicada em `v3.0.1` / `IAParaHistorias-13.apk` com run `52811395335` bem-sucedido).

## Validação

- **Testes unitários**: 16 aprovados (`GeminiProviderTest`: 8, `GitHubUpdatesTest`: 5, `ModelSelectionTest`: 1, `ResponseLengthTest`: 2).
- **Testes instrumentados (`emulator-5556`)**: 7 aprovados (`UpdateManagerTest`: 5, incluindo supressão de pop-up duplicado, reabertura forçada e credencial corrompida; `ApiKeyStoreTest`: 2).
- **Lint (`lintDebug`)**: 0 erros, 83 avisos.
- **Compilação**: `assembleDebug` e `assembleDebugAndroidTest` aprovados.

---

# IAParaHistorias 2.6 · Fase 1.6B

APK de depuração 2.6, versionCode 8, applicationId `br.com.iaparahistorias`. O certificado SHA-256 coincide com a versão anterior. O APK foi instalado sobre a versão 2.5 no Pixel 6 emulado.

## Migração

- Studio usa NarrativeEngine para o chat, a abertura, a análise, o planejamento e a reescrita. O motor reúne contexto limitado por história, reconhece comandos de continuidade e aplica a política de Autor, Narrador ou Imersivo. O AIProvider recebe a solicitação e o GeminiProvider a transmite diretamente por HTTPS com streaming SSE.
- A chave vem do ApiKeyStore existente. O chat prioriza o modelo selecionado no Gemini direto. O modelo de memória mantém sua preferência própria. A abertura é registrada uma única vez e admite nova tentativa em caso de falha.
- SceneState, geração por UUID, revisões de trabalho e cânone, aplicação transacional de sugestões, histórico, isolamento, fichas, capas e temas permanecem. A versão do Room continua 4, sem migração adicional.
- O aplicativo passou a comunicar-se diretamente com o Gemini.
- A inspeção confirmou o endereço HTTPS do Gemini no APK.

## Verificação

- Compilação de APK principal e instrumentado aprovada. Assinatura v2 verificada.
- 9 testes unitários Android, 19 instrumentados no Pixel 6 aprovados. Os testes instrumentados cobrem os três modos, abertura automática, duplicação, streaming, cancelamento, falha e repetição manual, revisões, contexto, memória, isolamento, migração e os dois temas.
- Lint de depuração com 0 erros e 81 avisos.
- Os testes automatizados usaram mocks. A validação do chat e da abertura com geração real, computador desligado e dados móveis depende do proprietário. A confirmação anterior da tela Gemini direto corresponde à fase 1.6A.

## Arquivos

Criados `NarrativeEngine.kt`, `ModelSelection.kt`, `FailureMessages.kt`, `NarrativeEngineTest.kt` e `ModelSelectionTest.kt`.

Atualizados `Studio.kt`, `MainActivity.kt`, `SceneState.kt`, `GenerationStream.kt`, `AIProvider.kt`, `GeminiProvider.kt`, `ContinuityTest.kt`, `app/build.gradle.kts`, `README.md` e `PROJECT_STATUS.md`.

Removidos os componentes de transporte local e a simulação de geração.
