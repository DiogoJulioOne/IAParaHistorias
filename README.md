# IAParaHistorias 3.3.1

O aplicativo Android usa Kotlin, Views/XML e Room. A geração de texto funciona por HTTPS diretamente com o Gemini. A biblioteca, as memórias e os capítulos ficam no celular. O computador só é necessário para desenvolver ou compilar o app.

## Instalação e teste

1. Instale o APK em `app/build/outputs/apk/debug/app-debug.apk` sobre a versão anterior com a mesma assinatura. Mantenha a instalação existente para preservar as histórias e a chave.
2. Na tela inicial, toque em **Conectar Gemini** para cadastrar, substituir ou corrigir a chave. Preencha o campo protegido e toque em **Validar e salvar**.
3. Em **Configurações**, selecione os modelos de escrita e conversa e de memória de forma independente.
4. Desconecte o USB, desligue o computador e ative os dados móveis. Crie uma história com um ponto de partida próprio. A abertura começa automaticamente. Envie uma mensagem e, após receber a resposta, encerre o app. Reabra a obra e envie `continue`.
5. Se a abertura falhar, toque no cartão e escolha **Tentar novamente**. O app preserva a história. Em caso de indisponibilidade, escolha outro modelo disponível nas configurações.

## Arquitetura

A interface usa Studio, NarrativeEngine, AIProvider e GeminiProvider. O motor monta o contexto a partir do Room, do FTS4, da cena, do trecho ativo, das memórias e das mensagens recentes. O Gemini recebe os dados selecionados, a tarefa e as regras do modo narrativo. A chave fica no armazenamento privado protegido pelo Keystore. O app usa a API do Gemini diretamente e recebe os fragmentos por SSE. A execução local exige apenas o Android. O GitHub Actions calcula a versão, executa os testes, assina e publica o APK e seu SHA-256.

As respostas são sugestões. A aprovação e a aplicação de texto ao rascunho são ações explícitas. O app mantém as versões anteriores. O cancelamento interrompe a chamada e uma revisão desatualizada impede a aplicação automática.

## Uso

- Escolha o modo na tela inicial e crie uma obra. Use a engrenagem para alterar a aparência e as preferências de escrita e leitura.
- No Modo Autor, abra Capítulos, edite um rascunho e aprove o texto para torná-lo oficial. Para reescrever um trecho, selecione o texto e escolha Trecho. Toque na resposta para comparar ou aplicar a versão. Histórico permite restaurar versões anteriores.
- Nos modos Narrador e Imersivo, toque na resposta e escolha Salvar como cena para registrar a sugestão. No Imersivo, use o ícone de personagem para abrir a ficha, o diário, os pertences e a perspectiva da cena.
- Em Conhecimento, cadastre os fatos, crenças, rumores e segredos de cada personagem. Use a perspectiva do NPC em cena para limitar os dados enviados. O diário e a opção O que você sabe usam a perspectiva do jogador. Mantenha nomes de personagens distintos. Os registros de conhecimento podem ser associados ao identificador do personagem.
- Toque na resposta para cadastrar uma sugestão. Revise o estado do registro para aprová-lo. Em Memória, a opção Contexto mostra a última seleção durante a sessão.

## Memória e dados

O Room mantém as quatro camadas de memória, os vínculos entre entidades, o histórico de correções e o estado da cena. A extração usa o modelo de memória selecionado após a conclusão de turnos relevantes.

A recuperação do chat combina FTS4 e vetores esparsos de conceitos com um vocabulário local de sinônimos e relações. O aplicativo gera resumos locais de cenas, capítulos, arcos e da história em segundo plano para a obra em uso. O Room registra as fontes e suas revisões. Quando uma fonte muda, o chat usa o contexto original até a atualização dos resumos afetados. Os capítulos e as memórias aprovadas continuam sendo as fontes de referência. A detecção de possíveis contradições compara registros oficiais com o mesmo título, categoria e destinatário. A compreensão de paráfrases depende do vocabulário e das relações cadastradas.

Os resumos aproveitam trechos e fatos públicos aprovados, sem chamadas adicionais ao Gemini. A correção de capítulos antigos conserva a cena ativa. A cronologia distingue a ordem dos acontecimentos da ordem de leitura. O diário e os pertences ficam disponíveis na perspectiva do jogador. A recuperação mantém o trecho ativo, as informações da cena e os resultados textuais específicos. A [validação com histórias fictícias de até 200 capítulos](PROJECT_STATUS.md) inclui os resultados, as limitações e seis cenários para avaliação manual com o Gemini.

A busca semântica local é um componente experimental separado do chat. O Room 7 mantém vetores de 64 dimensões gerados por `pt19-int8-v1` e seus vínculos com os trechos. O índice é atualizado em segundo plano. A consulta só considera trechos já indexados e válidos para a história e a perspectiva solicitadas. O modelo funciona offline e usa a [licença MIT](app/src/main/assets/pt19-LICENSE.txt).

A recuperação híbrida experimental combina até cinco resultados textuais prioritários com até dez resultados semânticos e o restante do ranking textual. O mecanismo exige uma correspondência textual relevante para complementar a busca, mantém as fontes e verifica a perspectiva e a revisão antes de montar o contexto. Os testes independentes mostraram perda de cobertura, por isso o chat continua com FTS4 e Recall. Os resultados e as limitações estão em [PROJECT_STATUS.md](PROJECT_STATUS.md).

Configurações → Dados e armazenamento permite exportar um JSON com histórias, registros e imagens. A importação adiciona cópias à biblioteca. O JSON inclui conteúdo privado em texto legível. Desinstalar o app apaga o banco local e as imagens.

## Atualizações

O aplicativo consulta as releases públicas do GitHub ao abrir e em segundo plano. A verificação manual fica em **Configurações → Atualizações**. O Android pede confirmação para instalar o APK após a verificação da integridade, do pacote e da assinatura.

## Compilação e testes Android

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:connectedDebugAndroidTest
```

[Gemini 3.8 Flash](https://aistudio.google.com/docs/models/gemini-3.8-flash#pricing) · [Gemini 3.6 Flash](https://aistudio.google.com/docs/models/gemini-3.6-flash#pricing)
