# LibraVelle 4.1.0

**Dois universos. Infinitas histórias.**

LibraVelle, anteriormente denominado IAParaHistorias, é um aplicativo Android dedicado à criação de histórias com inteligência artificial, à leitura digital e à construção de universos narrativos.

O projeto reúne dois ambientes independentes dentro do mesmo aplicativo, com identidades visuais próprias e uma proposta de integração entre leitura e criação.

---

## Os dois universos

### Templum Sapientiae — Templo da Sabedoria

*Descubra novos mundos.*

Universo dedicado à leitura, à organização de bibliotecas pessoais e à exploração literária.

Funcionalidades planejadas ou em desenvolvimento:

- Biblioteca pessoal de livros digitais.
- Importação de arquivos EPUB e PDF.
- Organização de livros por categorias e coleções.
- Capas personalizadas.
- Busca, filtros e favoritos.
- Scanner de arquivos locais.
- Digitalização de páginas pela câmera com OCR.
- Descoberta de novos livros.
- Leitura offline.
- Personalização de fontes e temas.
- Marcadores, destaques e anotações.
- Diário de leitura.
- Estatísticas e metas literárias.
- Dicionário e tradução.
- Assistente literária com inteligência artificial.
- Proteção contra spoilers.
- Leitura em voz alta e audiolivros.

A integração com catálogos externos dependerá da disponibilidade das APIs, das licenças e dos termos de uso de cada serviço.

### Regnum Imaginationis — Reino da Imaginação

*Dê vida à sua imaginação.*

Universo dedicado à criação de histórias, romances, aventuras, personagens e mundos fictícios com inteligência artificial.

Possui três modos narrativos:

#### Modo Autor

Ambiente de coautoria voltado à escrita de livros, romances e capítulos.

- Criação e edição de capítulos.
- Reescrita de trechos.
- Histórico de versões.
- Comparação de textos.
- Aprovação de conteúdo.
- Controle do cânone narrativo.

#### Modo Narrador

Experiência narrativa em que o usuário orienta os acontecimentos e a inteligência artificial desenvolve a história.

- Desenvolvimento de acontecimentos.
- Construção de cenas.
- Interações entre personagens.
- Evolução do universo narrativo.
- Continuação da história sem necessidade de repetir o contexto.

#### Modo Imersivo

Experiência interativa em que o usuário assume o papel de um personagem dentro da história.

- Interações com personagens.
- Exploração de ambientes.
- Decisões narrativas.
- Conhecimento individual.
- Diário e pertences.
- Controle das ações e decisões do próprio personagem.

A inteligência artificial deve respeitar a autonomia do jogador, sem assumir automaticamente suas decisões, pensamentos ou falas.

---

## Identidade visual

O LibraVelle possui uma identidade inspirada na literatura, na fantasia e na exploração de novos universos.

- Fundo cósmico em tons de roxo.
- Estrelas e constelações.
- Elementos inspirados em astrolábios.
- Detalhes e bordas douradas.
- Ilustrações integradas à interface.
- Componentes visuais reutilizáveis.
- Navegação independente entre os dois universos.

O redesign está sendo implementado progressivamente, preservando as funcionalidades existentes.

---

## Inteligência artificial

A geração de texto utiliza a API do Google Gemini diretamente pelo aplicativo, através de HTTPS.

Não é necessário manter um computador ligado, executar um servidor Python ou contratar uma assinatura própria do LibraVelle.

O aplicativo utiliza uma chave de API fornecida pelo usuário, seguindo o modelo BYOK (Bring Your Own Key).

### Recursos disponíveis

- Geração de histórias.
- Conversas narrativas.
- Streaming de respostas por SSE.
- Cancelamento de geração.
- Seleção independente dos modelos de escrita e memória.
- Continuação automática de cenas.
- Botão CONTINUAR.
- Configuração da extensão das respostas.
- Tratamento de falhas de conexão e limites da API.

A disponibilidade, os limites e eventuais custos de geração dependem do modelo Gemini e das condições da conta utilizada.

A geração com Gemini exige conexão com a internet.

---

## Motor narrativo

O motor narrativo é responsável por organizar o contexto enviado à inteligência artificial, recuperar informações relevantes e preservar a continuidade das histórias.

Principais componentes:

- NarrativeEngine.
- Studio.
- Recall.
- SceneState.
- NarrativeSummaries.
- AIProvider.
- GeminiProvider.

O contexto considera:

- Personagens.
- Relações entre personagens.
- Acontecimentos anteriores.
- Localizações.
- Regras do universo.
- Cronologia.
- Segredos e conhecimentos individuais.
- Estado da cena.
- Trechos recentes.
- Capítulos e memórias aprovadas.

O sistema distingue informações oficiais, sugestões, correções e registros descartados.

As sugestões da inteligência artificial não devem substituir automaticamente decisões já aprovadas pelo usuário.

---

## Memória narrativa persistente

Cada história possui sua própria memória, armazenada localmente através do Room e do SQLite.

O sistema organiza a memória em quatro camadas:

1. Informações permanentes e regras do universo.
2. Acontecimentos consolidados.
3. Pendências narrativas.
4. Estado imediato da cena.

A arquitetura permite:

- Preservar informações entre sessões.
- Retomar histórias antigas.
- Registrar mudanças de personagens.
- Controlar conhecimentos individuais.
- Distinguir acontecimentos da ordem de apresentação.
- Corrigir informações anteriores.
- Identificar possíveis contradições.
- Recuperar informações relevantes para a cena atual.
- Preservar a origem das informações.

A recuperação de informações utiliza FTS4 e Recall, combinando busca textual, conceitos, sinônimos e prioridades narrativas.

A memória não é ilimitada nem garante ausência absoluta de inconsistências. A qualidade da recuperação depende das informações registradas, do contexto selecionado e do modelo de inteligência artificial utilizado.

---

## Resumos hierárquicos

O aplicativo possui um sistema local de resumos organizado em quatro níveis:

- Cena.
- Capítulo.
- Arco narrativo.
- História.

Os resumos são produzidos a partir das informações existentes, sem exigir chamadas adicionais ao Gemini para essa tarefa.

Quando uma fonte é corrigida, os resumos relacionados são invalidados e atualizados.

Enquanto a atualização não termina, o motor pode utilizar as fontes originais para preservar a continuidade.

O sistema foi avaliado com histórias fictícias de até 200 capítulos.

Os resultados, a metodologia e as limitações estão disponíveis em [PROJECT_STATUS.md](PROJECT_STATUS.md).

---

## Busca semântica experimental

O LibraVelle possui uma infraestrutura experimental de embeddings locais.

Características:

- Modelo compacto pt19-int8-v1.
- Quantização de 8 bits.
- Vetores de 64 dimensões.
- Indexação em segundo plano.
- Funcionamento offline.
- Similaridade por cosseno.
- Isolamento entre histórias.
- Invalidação de vetores após alterações nas fontes.

O projeto também possui uma implementação experimental de recuperação híbrida, combinando resultados textuais e semânticos.

As avaliações realizadas demonstraram que a recuperação semântica e híbrida ainda não apresentam qualidade suficiente para substituir o mecanismo principal.

Por esse motivo, o chat continua utilizando FTS4 e Recall.

A documentação da licença do modelo está disponível em [pt19-LICENSE.txt](app/src/main/assets/pt19-LICENSE.txt).

---

## Arquitetura do aplicativo

O LibraVelle é desenvolvido em Kotlin, utilizando Android Views/XML e uma arquitetura modular.

### Módulo :app

Responsável pelo universo Regnum Imaginationis e pelas funcionalidades existentes de criação narrativa.

- Interface de criação.
- Editor de capítulos.
- Modos narrativos.
- Motor de continuidade.
- Memória narrativa.
- Banco de histórias.
- Integração das funcionalidades do aplicativo.

### Módulo :core

Responsável pelos recursos compartilhados.

- Cliente Gemini.
- Armazenamento de credenciais.
- Android Keystore.
- Seleção de modelos.
- Configurações compartilhadas.
- Armazenamento privado.
- Infraestrutura de backup.
- Comunicação com o GitHub.

### Módulo :magic-library

Responsável pelo desenvolvimento independente do universo Templum Sapientiae.

A infraestrutura modular e o isolamento do banco de dados já foram preparados. O esquema definitivo e as funcionalidades de leitura serão implementados nas respectivas etapas de desenvolvimento.

---

## Banco de dados

O projeto adota a separação entre os dados de criação e os dados de leitura.

| Banco | Responsabilidade |
|---|---|
| literatura.db | Histórias, capítulos e memória narrativa |
| biblioteca_magica.db | Infraestrutura destinada à biblioteca de leitura |

A separação busca evitar que informações de livros externos sejam incorporadas automaticamente à memória das histórias.

A transferência de referências entre os dois universos deverá depender de uma ação explícita do usuário.

O banco narrativo preserva as migrações existentes da versão 7 do esquema Room.

---

## Segurança e privacidade

O projeto prioriza o armazenamento local dos dados.

- Histórias e memórias permanecem no dispositivo.
- Credenciais são protegidas pelo Android Keystore.
- Não existe dependência obrigatória de Firebase.
- Não existe dependência de servidor próprio.
- Não é necessário utilizar uma conta do LibraVelle.
- As credenciais não devem ser incluídas nos backups.
- A atualização preserva os dados existentes quando realizada sobre uma instalação compatível.

Durante a geração, o contexto selecionado é enviado ao Gemini para processamento.

O tratamento dessas informações pelo serviço externo está sujeito aos termos e às políticas do Google.

---

## Backup e restauração

O sistema mantém a exportação e a importação de histórias em JSON.

Também foi implementada uma infraestrutura de backup versionado, preparada para os dois universos.

Características:

- Formato iapbackup.
- Contêiner ZIP.
- Manifesto versionado.
- Verificação de integridade por SHA-256.
- Criptografia opcional AES-256-GCM.
- Derivação de chave por PBKDF2.
- Validação antes da restauração.
- Proteção contra caminhos de arquivos maliciosos.
- Separação por escopo.
- Restauração aditiva.
- Exclusão de credenciais do backup.

A interface do backup versionado e a integração definitiva com a Biblioteca Mágica permanecem em desenvolvimento.

Os arquivos JSON e backups sem criptografia podem conter conteúdo privado legível. Devem ser armazenados com cuidado.

Desinstalar o aplicativo pode apagar as histórias e os arquivos armazenados localmente.

---

## Atualizações automáticas

O LibraVelle possui um sistema integrado de atualização através do GitHub Releases.

O GitHub Actions é responsável por:

1. Compilar o aplicativo.
2. Executar os testes automatizados.
3. Validar a compilação.
4. Assinar o APK.
5. Gerar o checksum SHA-256.
6. Publicar a versão.

O aplicativo consulta as releases públicas ao abrir e periodicamente em segundo plano.

Quando uma versão mais recente e compatível está disponível, o usuário pode receber um aviso de atualização.

O processo inclui:

- Consulta da versão disponível.
- Download do APK.
- Barra de progresso.
- Verificação de integridade.
- Verificação do identificador do aplicativo.
- Verificação da assinatura.
- Confirmação de instalação pelo Android.

Não é necessário baixar manualmente um APK a cada nova versão.

A instalação depende da confirmação do usuário e das permissões exigidas pelo Android.

---

## Instalação

1. Acesse a seção [Releases](https://github.com/DiogoJulioOne/IAParaHistorias/releases) do repositório.
2. Baixe o APK assinado da versão mais recente.
3. Autorize a instalação de aplicativos dessa origem, caso o Android solicite.
4. Instale o aplicativo.

Caso já possua uma versão anterior compatível, instale a atualização sobre ela.

Não desinstale a versão anterior antes de atualizar, para evitar a perda dos dados locais.

### Configuração do Gemini

1. Abra o LibraVelle.
2. Entre no universo Regnum Imaginationis.
3. Selecione Conectar Gemini.
4. Cadastre sua chave de API.
5. Valide e salve.
6. Escolha os modelos de escrita e memória nas configurações.

A chave pode ser obtida através do [Google AI Studio](https://aistudio.google.com/).

---

## Integração entre os universos

A integração entre Templum Sapientiae e Regnum Imaginationis faz parte do planejamento do projeto.

Entre os recursos previstos estão:

- Transformar histórias próprias em livros digitais.
- Transferir histórias para a biblioteca pessoal.
- Exportar livros em EPUB, PDF e DOCX.
- Personalizar capas e elementos editoriais.
- Utilizar referências literárias na criação de histórias.
- Aproveitar anotações e técnicas narrativas.
- Revisar histórias através de uma experiência de leitura.

Nenhuma referência externa deverá ser incorporada automaticamente ao cânone narrativo.

---

## Estúdio de Criação

O futuro Estúdio de Criação será um ambiente conversacional para desenvolver histórias sem exigir o preenchimento de formulários extensos.

O objetivo é permitir que o usuário comece com uma ideia simples e desenvolva progressivamente:

- Personagens.
- Personalidades.
- Características físicas.
- Relacionamentos.
- Cenários.
- Regras do mundo.
- Conflitos.
- Tramas.
- Objetivos narrativos.

A inteligência artificial poderá fazer perguntas e apresentar sugestões.

Informações explicitamente determinadas pelo usuário poderão ser registradas na memória, enquanto sugestões e informações ambíguas deverão passar pelo fluxo de aprovação.

---

## Tecnologias

| Tecnologia | Finalidade |
|---|---|
| Kotlin | Linguagem principal |
| Android Views/XML | Interface |
| Gradle | Compilação |
| Room | Persistência local |
| SQLite | Banco de dados |
| FTS4 | Busca textual |
| Gemini API | Geração de texto |
| HTTPS/SSE | Comunicação e streaming |
| Android Keystore | Proteção de credenciais |
| AES-256-GCM | Criptografia opcional de backups |
| SHA-256 | Verificação de integridade |
| GitHub Actions | Integração e publicação automatizadas |
| GitHub Releases | Distribuição de atualizações |

---

## Compilação e testes

Para compilar o projeto no ambiente de desenvolvimento Android:

```powershell
.\gradlew.bat :app:assembleDebug
```

Testes unitários:

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

Análise de código:

```powershell
.\gradlew.bat :app:lintDebug
```

Compilação release:

```powershell
.\gradlew.bat :app:assembleRelease
```

Testes instrumentados em dispositivo compatível ou emulador:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest
```

Os resultados específicos de cada etapa, as limitações e os registros de desenvolvimento estão disponíveis em [PROJECT_STATUS.md](PROJECT_STATUS.md).

---

## Estado do desenvolvimento

### Implementado nas etapas anteriores

- Integração direta com Gemini.
- Três modos narrativos.
- Biblioteca de histórias próprias.
- Editor de capítulos.
- Streaming e cancelamento.
- Memória narrativa persistente.
- Conhecimento individual por personagem.
- Histórico de versões e correções.
- FTS4 e Recall.
- Resumos hierárquicos.
- Embeddings experimentais.
- Atualizações pelo GitHub.
- Modularização do aplicativo.
- Infraestrutura de backup versionado.
- Separação da infraestrutura de armazenamento.
- Portal inicial LibraVelle.

### Em desenvolvimento

- Nova identidade visual.
- Redesign do Regnum Imaginationis.
- Componentes visuais compartilhados.
- Templum Sapientiae.
- Biblioteca e leitor digital.

### Etapas futuras

- Estúdio de Criação conversacional.
- Meu Universo.
- Exportação editorial.
- Integração entre leitura e criação.
- Assistente literária.
- Descoberta de livros.
- Scanner por câmera e OCR.
- Diário, estatísticas e metas.
- Dicionário e tradução.
- Leitura em voz alta.
- Audiolivros.
- Polimento visual e validação geral.

A implementação ocorre progressivamente, preservando os dados, a compatibilidade e os recursos existentes.

---

## Histórico de versões

O histórico das versões anteriores permanece disponível neste repositório.

- Versões 1.x a 3.x: IAParaHistorias.
- Versão 4.0.0: início da identidade LibraVelle e estrutura dos dois universos.
- Versão 4.1.0: continuidade da reformulação visual do Regnum Imaginationis.

O número apresentado neste documento corresponde à versão de referência desta etapa. As versões efetivamente publicadas podem ser consultadas na seção Releases.

---

## Projeto

**Nome:** LibraVelle

**Projeto original:** IAParaHistorias

**Plataforma:** Android

**Desenvolvedor:** DiogoJulioOne

**Identificador Android:** br.com.iaparahistorias

**Repositório:** [GitHub](https://github.com/DiogoJulioOne/IAParaHistorias)

---

### LibraVelle

**Templum Sapientiae**

*Descubra novos mundos.*

**Regnum Imaginationis**

*Dê vida à sua imaginação.*

**Dois universos. Infinitas histórias.**
