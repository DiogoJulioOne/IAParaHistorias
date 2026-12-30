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
- A produção Android perdeu o cliente HTTP local, a configuração do servidor e as exceções de tráfego HTTP de depuração. O backend de referência perdeu a classe Simulation, o registro de provedor, a opção nos contratos e os exemplos que a selecionavam. Os endpoints históricos recebem provedores reais. Os testes usam substitutos locais.
- O APK contém o endereço HTTPS do Gemini. A inspeção não encontrou o simulador, a rota local, os endereços locais antigos ou padrões de chave no APK.

## Verificação

- Compilação de APK principal e instrumentado aprovada. Assinatura v2 verificada.
- 9 testes unitários Android, 19 instrumentados no Pixel 6 e 15 testes do backend de referência aprovados. Os testes instrumentados cobrem os três modos, abertura automática, duplicação, streaming, cancelamento, falha e repetição manual, revisões, contexto, memória, isolamento, migração e os dois temas.
- Lint de depuração com 0 erros e 81 avisos.
- Os testes automatizados usaram mocks. A validação do chat e da abertura com geração real, computador desligado e dados móveis depende do proprietário. A confirmação anterior da tela Gemini direto corresponde à fase 1.6A.

## Arquivos

Criados `NarrativeEngine.kt`, `ModelSelection.kt`, `FailureMessages.kt`, `NarrativeEngineTest.kt` e `ModelSelectionTest.kt`.

Atualizados `Studio.kt`, `MainActivity.kt`, `SceneState.kt`, `GenerationStream.kt`, `AIProvider.kt`, `GeminiProvider.kt`, `ContinuityTest.kt`, `app/build.gradle.kts`, `README.md` e `PROJECT_STATUS.md`. No backend de referência, atualizados `main.py`, `continuity.py`, `narrative.py`, `test_continuity.py`, `test_engine.py` e `test_gemini.py`.

Removidos `Server.kt`, `ServerTest.kt`, `Simulation.kt`, `app/src/debug/AndroidManifest.xml` e `app/src/debug/res/xml/network.xml`.

---

# IAParaHistorias 2.5 · Fase 1.6A (em validação física)

## Entrega Fase 1.6A

Versão de depuração **2.5**, código **7**. APK em `app/build/outputs/apk/debug/app-debug.apk`. Assinatura de depuração e `applicationId` (`br.com.iaparahistorias`) preservados. O chat principal continua usando FastAPI intencionalmente; a integração direta com Gemini está disponível em **Configurações → Gemini direto** como ação de teste isolada, sem modificar Room, histórias, memórias ou cânone.

## Trabalho reaproveitado e alterações concluídas

- Reaproveitados do Codex: `AIProvider.kt`, `GeminiProvider.kt`, `ApiKeyStore.kt`, `ApiKeyStoreTest.kt`, `GeminiProviderTest.kt`, dependência OkHttp `4.12.0`, `org.json:json:20250517`, `androidx.test:runner:1.7.0`, e a tela `directGemini()` em `MainActivity.kt` com `FLAG_SECURE`, campo protegido, alternância mostrar/ocultar, link para Google AI Studio, validação/substituição/remoção, seleção de modelo, streaming SSE, cancelamento e compatibilidade com os temas Pergaminho Antigo e Sombrio Moderno.
- Adicionados nesta etapa:
  - `app/src/main/res/xml/data_extraction_rules.xml` e `app/src/main/res/xml/backup_rules.xml` (referenciados em `app/src/main/AndroidManifest.xml`) para excluir explicitamente dados, preferências e credenciais de backup em nuvem e transferência entre dispositivos no Android 12+ e anteriores.
  - Dois novos testes unitários em `GeminiProviderTest.kt`: `doesNotRetryAfterPartialText` e `sseErrorPacketStopsWithoutRetry`, confirmando que não há repetição automática após recebimento de texto parcial.

## Validação Fase 1.6A

- **Testes unitários (`testDebugUnitTest`)**: 10 testes aprovados, 0 falhas, 0 erros (`GeminiProviderTest`: 8/8; `ServerTest`: 2/2).
- **Testes instrumentados (`emulator-5554`)**:
  - `ApiKeyStoreTest#encryptedReplaceAndRemove`: aprovado (0,351s) — criptografia AES-256-GCM no Android Keystore, IV único por gravação, substituição, detecção de corrupção e remoção.
  - `ApiKeyStoreTest#acrossProcessRestart`: aprovado (`phase=save` em 0,112s → `am force-stop br.com.iaparahistorias` → `phase=verify` em 0,089s).
- **Lint (`lintDebug`)**: 0 erros, 79 avisos (nenhum aviso `DataExtractionRules` restante).
- **Varredura de credenciais**: 0 ocorrências de chaves `AIza...` em `app/src` e em 36 entradas verificadas do APK (`dex`, `xml`, `txt`, `json`, `properties`).
- **Compilação (`assembleDebug` e `assembleDebugAndroidTest`)**: aprovada.
- **Pendente de validação do proprietário**: instalar o APK no celular físico, inserir a própria chave Gemini, desconectar o cabo USB, desligar o computador, usar dados móveis e gerar texto real diretamente pela ação **Testar geração** em **Configurações → Gemini direto**.

---

# Histórico · IAParaHistorias 2.4 · Fase 1.6

## Entrega

Versão de depuração 2.4, código 6. APK em `app/build/outputs/apk/debug/app-debug.apk`. A atualização usa a assinatura de depuração anterior. A interface existente usa Kotlin e Views/XML. O servidor permanece em FastAPI e HTTPX, com configuração local no PyCharm.

## Diagnóstico e correções

- A autenticação e a consulta do modelo responderam HTTP 200. A geração com Gemini 3.8 Flash retornou 503 UNAVAILABLE por alta demanda. Uma chamada posterior teve sucesso no Modo Autor. Outras três atingiram o tempo limite. O 3.8 permanece configurado em `backend/.env`. A alternativa 3.6 Flash foi confirmada na lista da mesma chave, na documentação da modalidade gratuita e em geração real.
- O código anterior incluía cenas e diálogos fixos no simulador e uma substituição local quando a conexão falhava. O APK agora usa somente os modelos Gemini selecionados. A sonda de testes repete dados recebidos. O backend distingue indisponibilidade, cota, bloqueio, resposta incompleta e timeout.
- O endpoint antigo aceitava um contrato diferente do versionado. O endpoint versionado não publicava um exemplo válido. Ambos agora oferecem exemplos verificáveis. O servidor devolve 422 para campos inválidos, histórias inconsistentes ou revisões divergentes. A causa exata de uma chamada anterior não pode ser confirmada sem o corpo enviado.
- O app salva uma única entrada de abertura por criação, junto com a obra, o universo e a ficha jogável. O histórico recupera a abertura sem solicitar outra. Uma tentativa manual reutiliza a entrada em caso de falha. O texto gerado permanece uma sugestão. A proteção de geração, cancelamento e revisão continua ativa.
- A migração Room 3 → 4 adiciona `Book.opening` com valor vazio por padrão. Os backups preservam o novo campo e aceitam arquivos anteriores. As migrações 1 → 2 e 2 → 3 permanecem disponíveis.
- A configuração local foi conferida. A chave encontrada em `backend/.env.example` foi removida do exemplo. A verificação de arquivos e do conteúdo do APK não encontrou a chave fora do arquivo privado. A credencial foi compartilhada no pedido e deve ser substituída após os testes.

## Validação

- Python, 16 testes aprovados. Incluem os dois exemplos OpenAPI, revisão, isolamento, seleção explícita de modelo, streaming, desconexão, cancelamento e erros 429 e 503 simulados.
- Android, 2 testes unitários e 15 testes instrumentados aprovados. Incluem migração, reabertura, histórico, revisão, tema, prevenção de duplicação e repetição após interrupção.
- Lint de depuração com 0 erros e 62 avisos. A compilação passou.
- Geração real pelo endpoint versionado com histórias fictícias. O sal da coroa usou 3.8 Flash no Modo Autor. O último sinal, Dois cafés e Última edição usaram 3.6 Flash nos modos Narrador e Imersivo. A abertura imersiva descreveu uma percepção do jogador. A instrução foi refinada para evitar esse comportamento e a nova tentativa real excedeu o tempo de espera. A correção ainda precisa de validação narrativa.
- Pixel 6 com Android 35. A criação de Aurora iniciou a geração sem mensagem do usuário. A abertura usou a piloto Ema e o sinal de Marte. Após encerrar o app e reiniciar o servidor, a mesma abertura foi recuperada. A solicitação continue avançou a investigação. A interface foi inspecionada nos dois temas.
- O celular físico não estava conectado. A conexão USB e o redirecionamento permanecem pendentes de verificação física. Não foi provocada uma falha de cota real.

## Arquivos

Criados `Server.kt`, `ServerTest.kt`, `app/schemas/br.com.iaparahistorias.Stories/4.json` e este relatório. O arquivo `Simulation.kt` foi transferido para os testes Android.

Modificados `MainActivity.kt`, `Studio.kt`, `Data.kt`, `SceneState.kt`, `GenerationStream.kt`, `Backup.kt`, `ContinuityTest.kt`, `NarrativeTest.kt`, `app/build.gradle.kts`, `local.properties`, `main.xml`, `editor.xml`, os dois arquivos `styles.xml` e `network.xml`.

Backend atualizado em `main.py`, `continuity.py`, `narrative.py`, `gemini.py`, `test_continuity.py`, `test_gemini.py`, `requirements.txt` e `.env.example`.

Instruções no [README](README.md).
