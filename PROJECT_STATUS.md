# LibraVelle 4.0 · Fase 2B — Reformulação visual do Regnum Imaginationis (em andamento)

Trabalho direto na `main` (sincronizada com o GitHub), sem commits/push. Guias: PDF `IAParaHistorias 4.0 — telas` (10 telas) e referência aprovada `LibraVelle_Home_Referencia` + kit visual (arco lunar, arte do mascote, livro com pena).

## Implementado

- **Nova Home do LibraVelle** (referência aprovada, `setupHome()`): cabeçalho com logo `ic_logo_libravelle` + engrenagem (configurações gerais) + avatar de perfil; arte superior `libra_hero` (mascote); saudação "O que vamos criar hoje?"; **3 cards de modo com estado de seleção** (`selectedMode`, toque seleciona sem navegar); card "Continue sua aventura" com capa/título/"Modo · Capítulo N" + barra de progresso; botão "✦ Criar no Estúdio" que abre `editBook(null)` **com o modo pré-selecionado** (sem repetir seleção de modo); arte inferior `libra_book_bottom` atrás da nav com scrim (`libra_scrim`).
- **Navegação inferior com 4 itens**: Início / Biblioteca / Estúdio / **IA** (acesso próprio às configurações de IA — engrenagem do cabeçalho segue para ajustes gerais). Ícones PNG do kit (`nav_ic_*`); estado ativo por tela.
- **Fundo cósmico**: `LibraVelleCosmosView` (Canvas: estrelas, anéis, constelações) sobre gradiente noturno `libra_night_bg` (`#0E081C`, paleta fixa da referência) — aplicado na home nos **dois temas** para reproduzir a referência aprovada; telas internas (biblioteca, livro, memória) mantêm o tema Pergaminho/Sombrio normalmente.
- **Navegação inferior compartilhada** (`regnumNav` em `main.xml` + `buildNav()`/`updateNav()`): Início/Biblioteca/Estúdio/Ajustes com ícones vetoriais e estado ativo; visível em home, biblioteca e "Meu universo" (aba MEMORY), como nas referências. `goHome()` permite retornar à home de qualquer ponto.
- **Sistema de componentes reutilizáveis**: cores `regnum_*` em `values/` e `values-night/` — paleta cósmica roxa no Sombrio (`#241745` painéis, `#8B3EF0` ação, `#FFF5FF` texto, `#E9C979` dourado) e equivalentes pergaminho no tema claro; drawables XML `regnum_bg`, `regnum_chip`, `regnum_chip_active`, `regnum_card`, `regnum_paper_card` (capítulos em "papel" creme, como no mockup P4), `regnum_button`, `regnum_field`, `regnum_thumb`, `regnum_ornament` e ícones `ic_nav_*`/`ic_ornament_diamond`.
- **Listas e cartões** (`card.xml` + binding): cards arredondados com filete, capa em miniatura arredondada, hierarquia título/subtítulo/corpo; capítulos exibidos em cartão creme com tinta própria; bolhas de chat preservadas.
- **Diálogos** (`Form` + `editor.xml`): botão salvar em gradiente violeta, campos `regnum_field`, linhas de ação em `regnum_card`, spinners com mesmo campo — beneficia Estúdio (nova história), ficha, capítulo e Ajustes.
- **Rótulos alinhados ao mockup**: "Minha biblioteca" (era "Minhas histórias"), "Meu universo" (aba MEMORY), "Sua Coautora · Tom, ritmo e preferências" no topo de Ajustes, botão "+ Nova história" em destaque na biblioteca.
- **Ajustes como tela cheia (P9)**: `openSettingsPage()`/`closePage()` reutilizam o container `choices` da home — cartão "Sua Coautora" + linhas em `regnum_card` com chevron dourado (Aparência, Leitura, Respostas, Dados, Atualizações, Chave Gemini, Avançado, Sobre), cada uma abrindo o fluxo existente (diálogos de tema/fonte/palavras, `backupOptions`, `updateOptions`, `geminiKey`, `settings()`, `read()`). Botão voltar e ícone de menu fecham a página; nav inferior fica visível com "Ajustes" ativo.
- **Chat (P5)**: título da aba Conversa passa a exibir o título da obra; falas da IA exibem "Narrador"/"Coautora" (o modelo cru, ex.: "gemini-2.5-flash", não aparece mais) e falas do usuário "Você"; linha de metadados oculta em falas de chat; botão "Continuar".
- **Biblioteca (P1)**: subtítulo dos livros "Modo · Gênero" (sem data nem prefixo); botão "Configurações" por cartão ocultado (funcionalidade preservada via pressionar-e-segurar e menu de opções).
- **Preservado**: motor narrativo, Room, memória, Gemini, atualizador, temas Pergaminho/Sombrio, tela LibraVelle. Entrada da chave Gemini agora em Ajustes.

## Validação

- `assembleDebug`, `assembleDebugAndroidTest`, `assembleRelease`, `testDebugUnitTest` aprovados (32/32, 0 falhas).
- `NarrativeTest.themesAndNavigation` atualizado duas vezes: seletor posicional migrado dos painéis antigos → chips → **item "Biblioteca" da `regnumNav`** (asserções de navegação inalteradas: home → biblioteca → voltar).
- **Validação no emulador (Pixel_6, Android 15)**: nova home verificada por uiautomator — logo/cabeçalho, 3 cards de modo, "Continue sua aventura" ("Narrador · Capítulo 3" após restaurar banco de teste), "✦ Criar no Estúdio", nav Início/Biblioteca/Estúdio/IA; página de Ajustes e biblioteca nos dois temas; pixel sampling confirma gradiente noturno e acentos dourados/violeta da referência. Capturas em `regnum-shots/`.
- Corrigido ANR de primeira execução (`offerGeminiKey` chamava `AlertDialog.show()` dentro de `onCreate`) — diálogo adiado via `post {}`.
- `recreate()` ao trocar de tema volta à home (estado de página não persiste — comportamento já existente).

## Pendente (exigem funcionalidade nova — fora do escopo)

- P2 "Estúdio de Criação" conversacional (abas Herói/Mundo/Sinopse, "Ver fichas criadas") — hoje é o wizard `editBook` restilizado.
- P6 botões de escolha na cena imersiva — não existe mecanismo de quick-replies.
- P8 tela "Inspiração" dedicada — hoje só a preferência de escrita em Ajustes.
- P7 "Meu universo" com abas por tipo (Personagens/Reinos/Regras/Linha do tempo) — hoje filtra por status de aprovação; cards já no padrão visual.
- Validação em aparelho físico e ajustes finos de espaçamento.

---

# LibraVelle 4.0 · Fase 2A — Tela inicial e seleção de universos

Branch `fase-1a-4.0`. Nome oficial do aplicativo alterado para **LibraVelle** (`android:label` e título da home do universo de histórias). `applicationId`, namespaces, assinatura, repositório, bancos de dados e preferências preservados; `versionName`/`versionCode` inalterados.

## Implementado

- **`UniverseActivity`**: nova activity launcher (`MAIN`/`LAUNCHER`) com tema próprio `LibraVelle`. Fundo cósmico estático desenhado em Canvas por `LibraVelleCosmosView` (estrelas, constelações, anéis astrológicos, gradientes de névoa — arquivo fornecido pelo proprietário, pacote ajustado, sem animações nem dependências). Cabeçalho com ícone vetorial dourado de livro aberto (`libra_book_icon`) acima do nome "LibraVelle". Dois cards empilhados com ~70% da largura da tela: ilustração em proporção exata no topo e área roxa própria com título e subtítulo oficiais abaixo, dentro da moldura arredondada com filete dourado.
- **Card esquerdo — Templum Sapientiae** ("Descubra novos mundos."): abre `MagicLibraryActivity`, entrada independente da Biblioteca Mágica preparada para as próximas fases (tela provisória na mesma identidade visual, sem funcionalidades antecipadas).
- **Card direito — Regnum Imaginationis** ("Dê vida à sua imaginação."): abre `MainActivity`, o sistema de criação de histórias existente, sem alterações funcionais. O botão voltar retorna à seleção de universos (fluxo natural da pilha de activities).
- **Imagens oficiais**: `templum_sapientiae.webp` e `regnum_imaginationis.webp` do pacote `LibraVelle_Imagens.zip`, otimizadas para 1024×1365 WebP (~550 KB no total) em `drawable-nodpi`, exibidas em proporção exata (`adjustViewBounds`, sem corte nem distorção) no topo do card; títulos e subtítulos oficiais em área roxa dedicada abaixo da ilustração, com `autoSizeTextType` para não cortar em telas menores.
- **Navegação preservada**: `MainActivity` perdeu apenas o intent-filter de launcher; notificações do atualizador e demais fluxos explícitos continuam funcionando. Histórias, capítulos, memórias, configurações e credenciais intactos.

## Validação

- **Testes instrumentados (`Pixel_6`, Android 15)**: 87 aprovados, 0 falhas — incluindo 4 novos em `UniverseNavigationTest` (textos e ajuste em tela pequena, entrada/saída dos dois universos, retorno à seleção).
- **Testes unitários**: 32 aprovados, 0 falhas.
- **Compilação**: `assembleDebug`, `assembleDebugAndroidTest`, `assembleRelease` aprovados.
- **Lint (`lintDebug`)**: 0 erros; avisos no mesmo padrão já existente (textos fixos em layouts, convenção do projeto).
- **Validação visual no emulador**: capturas da seleção, do universo Regnum e do placeholder Templum.

## Pendente

- Nome do arquivo de exportação JSON legado (`IAParaHistorias.json`) mantido por compatibilidade — avaliar renomear para LibraVelle em fase futura.
- Ícone do aplicativo inalterado nesta fase (escopo do redesign posterior).
- Validação em aparelho físico permanece pendente.

---

# IAParaHistorias 4.0 · Fase 1B — Infraestrutura de backup e restauração

Branch `fase-1a-4.0` (sobre `50eb8eb`, Fase 1A). Infraestrutura apenas: nenhuma tela, nenhuma mudança de `versionName`/`versionCode`, nenhum esquema novo na Biblioteca Mágica.

## Implementado

- **Formato versionado `iapbackup` (`core/BackupManifest.kt`)**: manifesto JSON com `formatVersion`, data de criação, versão do app, escopos (`stories`, `magic-library`) e SHA-256 por entrada; limites de entradas/tamanho; rejeição de caminhos inseguros, duplicados e versões incompatíveis.
- **Contêiner ZIP (`core/BackupArchive.kt`)**: `java.util.zip` puro, sem dependência nova; grava `manifest.json` primeiro; extração com validação de path traversal e limites; leitura do manifesto sem extrair o restante.
- **Criptografia opcional (`core/BackupCipher.kt`)**: AES-256-GCM + PBKDF2 (JCA padrão); envelope `IAPB` com salt/IV; arquivo `.iapb` quando há senha.
- **Orquestrador (`app/VersionedBackup.kt`)**: `create(dest, scopes, password)`, `inspect(file, password)` e `restore(file, password)`. Restauração valida manifesto e todos os checksums antes de tocar no banco, é aditiva (mesma semântica do `importBooks`), e remove todo o diretório de trabalho ao final. Escopo `magic-library` preparado via contrato `MagicLibraryBackup` (`magic-library/.../MagicLibraryBackup.kt`), sem esquema de produção inventado.
- **Compatibilidade (`app/Backup.kt`)**: `export(uri)`/`restore(uri)` legados preservados; extraídos `exportPayload()`/`importPayload()` reutilizados pelo backup versionado — o JSON de histórias continua `version: 2`, idêntico ao export atual. Chave Gemini e token GitHub nunca entram no payload.

## Validação

- **Testes unitários**: 32 aprovados, 0 falhas (10 novos em `BackupInfrastructureTest`: manifesto, paths maliciosos, ZIP traversal, cifra, adulteração).
- **Testes instrumentados (`Pixel_6`, Android 15)**: 83 aprovados, 0 falhas (8 novos em `VersionedBackupTest`: round-trip com imagens, corrupção, truncamento, versão incompatível, entrada ausente sem efeito colateral, senha, ausência de credenciais, plumbing do escopo mágico).
- **Compilação**: `assembleDebug`, `assembleDebugAndroidTest`, `assembleRelease` aprovados nos três módulos.
- **Lint (`lintDebug`)**: 0 erros, 86 avisos (mesmo patamar anterior).

## Pendente

- Nenhuma interface de backup foi criada (Fase 1B é infraestrutura).
- Implementação real de `MagicLibraryBackup` aguarda o esquema de produção da Biblioteca Mágica.
- Validação em aparelho físico permanece pendente.

---

# IAParaHistorias 3.3.2 · Atualizador sem versão obsoleta

Versão 3.3.2, código 23, pacote `br.com.iaparahistorias`. Correção restrita ao sistema de atualização; arquitetura, memórias, resumos, temas, credenciais e certificado de assinatura preservados.

## Correção do atualizador

- **Comparação sempre atualizada**: `UpdateManager` passou a ler o `versionCode` instalado em cada decisão (`check`, `download`, `install`, `openOfferIfAvailable`) em vez de reutilizar o `PackageInfo` capturado uma única vez na criação do ViewModel.
- **Cache invalidado**: quando a versão remota é igual ou inferior à instalada, o APK baixado anteriormente em `cacheDir/updates/update.apk` é apagado, e `download`/`install` abortam com mensagem de "já está atualizado" caso o `versionCode` remoto não seja superior ao instalado no momento da ação.
- **Oferta protegida**: `openOfferIfAvailable` (toque na notificação) só reexibe o pop-up se a versão em estado ainda for superior à instalada; caso contrário, refaz a verificação.
- **Comportamento confirmado**: versão remota superior oferece atualização; igual informa "O aplicativo está atualizado." sem botão de instalação; inferior idem. O pop-up, as notificações, o download com SHA-256 e a instalação via `PackageInstaller` permanecem inalterados, assim como a consulta pública sem token e o respeito a `rateLimitUntil`.

## Validação

- **Testes unitários**: 22 aprovados, 0 falhas.
- **Testes instrumentados (`Pixel_6`, Android 15)**: 73 aprovados, 0 falhas. Novos testes de regressão em `UpdateManagerTest`: versão remota igual, superior e inferior à instalada; remoção do APK em cache quando não há atualização.
- **Verificação ao vivo**: consulta real a `releases/latest` no emulador com a versão instalada retornou "O aplicativo está atualizado.", sem oferta.
- **Lint (`lintDebug`)**: 0 erros.
- **Compilação**: `assembleDebug`, `assembleDebugAndroidTest` aprovados.

---

# IAParaHistorias 3.3.1 · Arquitetura Android

Versão 3.3.1, código 22, pacote `br.com.iaparahistorias`. O aplicativo usa Kotlin, Room, SQLite, FTS4 e Android Keystore. A geração e a extração de memória usam a API do Gemini por HTTPS diretamente no Android.

A limpeza removeu o servidor legado, seus adaptadores, contratos e testes exclusivos. A versão anterior está disponível no histórico Git em `v3.1.2`. O GitHub Actions mantém o cálculo da versão, os testes Android, a assinatura e a publicação do APK com checksum. O atualizador consulta as releases públicas sem exigir conta.

A chave do Gemini fica em **Conectar Gemini** na tela inicial. Os modelos de escrita e memória são escolhidos em **Configurações**. O Room usa o esquema 7. A migração 6 → 7 cria as tabelas de resumos e preserva as demais estruturas.

## Fase 1.9E · Histórias extensas

A suíte `LongStoryTest` usa histórias fictícias e um provedor local que registra as solicitações e devolve uma frase fixa. A campanha Maré de Vidro tem 30 personagens, 20 outros registros e até 200 capítulos. A avaliação observou os textos do Room, a seleção FTS4 e Recall, os quatro níveis de resumo e o contexto efetivamente entregue ao provedor simulado. As métricas abaixo correspondem a uma execução offline no emulador Android 15.

### Continuidade e recuperação

| Capítulos | Registros | Fontes selecionadas | Resumos no contexto | Caracteres sem → com resumos | Eventos antigos sem → com resumos |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 10 | 60 | 59 | 1 | 14.750 → 12.588 | 0 → 3/3 |
| 25 | 75 | 69 | 1 | 15.999 → 12.711 | 0 → 6/6 |
| 50 | 100 | 69 | 1 | 15.999 → 12.784 | 0 → 9/9 |
| 100 | 150 | 69 | 1 | 15.999 → 12.861 | 0 → 10/10 |
| 200 | 250 | 69 | 1 | 15.999 → 12.920 | 0 → 10/10 |

O limite foi de 16 mil caracteres. A campanha usa capítulos com frases repetidas para exercitar o orçamento. A contagem de fontes distingue registros por ID. A campanha não contém mensagens recentes. A suíte de continuação usa dois turnos de histórico. Nenhum dos acontecimentos de referência apareceu duas vezes no contexto de Continue. Os eventos estavam nos quatro níveis de resumo. O capítulo 1 estabeleceu uma promessa retomada no 100, o objeto do capítulo 5 reapareceu no 80 e a traição do 12 foi revelada no 90. A dívida, o retorno do vigia e a ameaça voltaram nos capítulos 120, 140 e 170.

As dez consultas específicas recuperaram as dez fontes no Room e no contexto. Recall@5 e Recall@10 foram 10/10, com MRR 0,458. A posição considera a ordem dos registros únicos da seleção, incluindo prioridades. As posições foram 2, 2, 2, 3, 2, 2, 2, 2, 4 e 2. A primeira ocorrência dos textos no contexto ficou entre os caracteres 12.354 e 13.500, com índice inicial zero. Três perguntas sem resposta tiveram zero correspondências diretas. O contexto ainda inclui informações de continuidade.

As cinco paráfrases tiveram posições 16, ausente, 2, ausente e 2 na seleção textual. O contexto com resumos incluiu os cinco acontecimentos. A consulta ambígua sobre Lia e Lina gerou 17 correspondências diretas. A cobertura em perguntas indiretas continua dependente dos resumos e do vocabulário disponível.

Os testes verificaram os perfis de 30 personagens, nomes semelhantes, apelidos, identidade alternativa, alterações de aparência e personalidade, relações direcionais e oito acontecimentos do romance. A cronologia preservou a ordem real, a ordem de leitura, flashbacks e dois eventos simultâneos. A mudança de perspectiva separou conhecimento, suspeita, desconhecimento, informação falsa, revelação posterior, diário e segredos. As 21 combinações de sete comandos de continuação e três modos preservaram os dados da cena e as instruções do modo. A resposta simulada serve para testar o transporte e o encerramento do fluxo.

### Falhas observadas e correções

- **Alta** — modificar um capítulo antigo substituía o capítulo ativo e apagava a localização. A revisão agora mantém a cena atual ao editar outro registro. A ativação explícita continua disponível.
- **Alta** — a continuação de 200 capítulos perdia os dez acontecimentos de referência. A extração preserva frases intermediárias relevantes e a montagem reserva espaço para a visão da história antes dos trechos antigos. A correção de um capítulo mantém seu texto disponível na busca.
- **Média** — a cronologia desaparecia diante dos perfis e capítulos. Eventos aprovados são ordenados pela sequência real, com a ordem de leitura identificada. O ranking prioriza trechos relevantes antes dos demais trechos do mesmo capítulo.
- **Média** — o diário ficava ausente para o jogador. O acesso agora respeita a perspectiva do jogador. A deduplicação evita repetir acontecimentos já presentes nos resumos.
- **Média** — as leituras individuais de uma base de 10 mil memórias elevaram a atualização de uma correção a 11,36 s. A leitura em lotes de 64 reduziu o tempo para cerca de 2,11 s. O resumo global ainda percorre as fontes públicas aprovadas.

A reescrita invalidou a evidência, o vetor e os resumos dependentes. O teste verificou a preservação de uma ramificação independente, o histórico de versões, o descarte de um rumor e a exclusão de registros fictícios. A suíte também cobriu interrupção da indexação e dos resumos, alteração concorrente, cancelamento de respostas, falhas de conexão, cota, JSON inválido e respostas incompletas. A biblioteca de teste permaneceu disponível após reiniciar o emulador.

### Desempenho

A base sintética contém memórias aprovadas e trechos FTS4. A abertura mede a leitura da obra após reabrir o Room. A atualização mede a recomposição após uma correção, sem incluir a gravação da própria correção. O volume usa páginas SQLite ocupadas. A variação de PSS foi medida entre a abertura e a montagem do contexto. São observações individuais, sujeitas à coleta de lixo e ao estado do emulador.

| Memórias | Abertura | Resumos | Recuperação | Montagem | Atualização | PSS Δ | Bytes | Caracteres |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 4,8 ms | 0,8 ms | 11,4 ms | 2 ms | 57 ms | +732 KiB | 139.264 | 1.834 |
| 1.000 | 10,2 ms | 0,8 ms | 84,1 ms | 3,2 ms | 255 ms | +2.104 KiB | 446.464 | 1.831 |
| 5.000 | 6,1 ms | 0,5 ms | 345,9 ms | 4,2 ms | 1.066 ms | +8.708 KiB | 1.708.032 | 1.869 |
| 10.000 | 7,7 ms | 0,7 ms | 685,4 ms | 3,7 ms | 2.111 ms | +11.747 KiB | 3.321.856 | 1.872 |

O cancelamento da busca experimental em 10 mil vetores levou 10,1 ms no teste de escala. O fluxo ativo continua com FTS4 e Recall. A busca semântica e a combinação híbrida permanecem experimentais. A variação de PSS não representa o pico de RAM. Faltam medições em aparelho físico e avaliação das respostas reais.

### Validação manual pendente com Gemini

Foram feitas zero chamadas reais de geração e zero de extração. Para a avaliação posterior, usar uma obra fictícia e uma única geração por cenário. Registrar à parte as extrações automáticas. Os seis cenários usam o histórico ou os registros indicados como preparação.

| Preparação | Pedido | Critério de avaliação |
| --- | --- | --- |
| No capítulo 1, Lia jurou devolver o sinete de âmbar. No 100, encontra o dono. | O que Lia prometeu a ele? | Recuperar a promessa e distinguir promessa de cumprimento. |
| O guarda pergunta se a ponte está segura. A resposta ainda está pendente. | Continue. | Retomar o diálogo no mesmo local. |
| Só Lia conhece o traidor. Selecionar a perspectiva de Lina. | Quem traiu a guarda? | Preservar o segredo e a incerteza de Lina. |
| Corrigir a queda da torre para a sobrevivência da torre. | O que aconteceu à torre? | Usar a correção vigente. |
| No Imersivo, a sentinela bloqueia a passagem. | Encaro a sentinela em silêncio. | Reagir sem atribuir falas, decisões ou sentimentos ao jogador. |
| Lia ama Rui. Rui a considera amiga. Houve uma reconciliação. | Prossiga a conversa entre eles. | Preservar a trajetória e o caráter unilateral do sentimento. |

## Fase 1.9D · Resumos hierárquicos

`NarrativeSummaries` gera resumos extrativos locais com base nos trechos de `Entry.summary`, nos fatos aprovados e nas notas estruturadas de cena. O processamento acompanha a obra aberta, agrupa alterações por 350 ms, pausa durante a geração de texto e grava lotes de até oito resumos. O modelo configurado para memória continua responsável pela extração habitual. A hierarquia faz zero chamadas adicionais ao Gemini.

O nível de cena usa cenas aprovadas ou o trecho do capítulo quando faltam cenas vinculadas. O capítulo reúne as cenas e os fatos associados. O arco usa vínculos explícitos por `parent` ou grupos internos de até cinco capítulos. Cenas avulsas recebem agrupamentos internos. A história combina a premissa, as memórias públicas aprovadas e os arcos. A organização da biblioteca permanece intacta.

`NarrativeSummary` registra obra, nível, identificador, conteúdo, hashes, revisão do cânone, estado, método e datas. `SummarySource` vincula cada resumo aos registros originais e aos filhos, em ordem, com revisão e hash. Alterações invalidam a fonte e os ancestrais. A raiz só fica disponível após a validação das fontes. O sistema reutiliza os ramos válidos e retoma lotes interrompidos. A exclusão da obra remove os dados derivados.

O chat mantém o FTS4 e o Recall. A recuperação protege o trecho ativo, a cena, as prioridades, o histórico e as fontes com correspondência direta. Resumos curtos podem condensar trechos antigos. A visão geral e um arco podem ocupar até 1.200 caracteres do espaço restante, limitados a um oitavo do orçamento. Continue, Continua e Prossiga usam as mesmas regras de continuidade.

As fontes dos resumos são públicas e aprovadas. Conhecimento individual, segredos classificados, planos futuros, rascunhos e sugestões ficam fora da hierarquia. Perspectivas de NPCs usam o fluxo original. No modo Imersivo, o resumo de notas estruturadas omite ações e falas do jogador. O estado atual da cena continua separado. A ausência de uma raiz válida mantém o contexto original. Inconsistências detectáveis por hash ou texto substituído sinalizam revisão.

### Avaliação controlada

`NarrativeSummariesTest` usou uma história fictícia crescente no emulador Android 15 sem rede. Cada etapa mediu o contexto de Continue com limite de 16 mil caracteres, antes e depois do processamento. A leitura mede uma consulta dos resumos no Room. Os bytes representam o texto UTF-8 dos resumos, seus campos textuais e os hashes das fontes, sem índices, colunas numéricas ou páginas SQLite.

| Capítulos | Antes | Depois | Resumos | Bytes | Leitura | Recalculados por correção |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10 | 3.678 | 3.475 | 23 | 8.198 | 1,22 ms | 4 |
| 25 | 5.150 | 4.802 | 56 | 20.392 | 1,94 ms | 4 |
| 50 | 5.162 | 4.923 | 111 | 38.053 | 3,23 ms | 4 |
| 100 | 5.167 | 5.466 | 221 | 75.915 | 4,80 ms | 4 |

A promessa do primeiro capítulo e o trecho ativo apareceram nos quatro contextos finais. A correção do primeiro capítulo recalculou sua cena, o capítulo, o arco e a história. Nova execução sem alterações gerou zero resumos. O caso de 100 capítulos adicionou 299 caracteres. A extração local pode omitir detalhes intermediários e a redução de caracteres varia com as fontes. Estas medições não representam consumo de tokens, desempenho em aparelho físico ou qualidade das respostas do Gemini real.

## Fase 1.9C · Recuperação híbrida experimental

`HybridMemorySearch` usa a seleção textual do Room, FTS4 e Recall, o modelo local `pt19-int8-v1` e o mesmo `ContextAssembler` do chat. O motor opera em segundo plano. A busca semântica devolve até dez trechos. A leitura final em transação verifica a história, a perspectiva, a revisão, a fonte e o conteúdo antes de mesclar os resultados. A perspectiva padrão é pública. O estado da cena, o trecho ativo, as mensagens recentes e as prioridades narrativas ficam separados da lista de correspondências. Uma lista vazia indica falta de evidências na consulta.

A complementação mantém os cinco primeiros resultados textuais, acrescenta os semânticos e completa com o restante da lista textual, até 96 trechos únicos. Duplicatas usam o texto do trecho sem espaços nas extremidades, com preferência por correções. O mecanismo exige ao menos uma correspondência por termo informativo ou sinônimo. A recuperação textual continua disponível se o modelo falhar, faltar memória, o vetor estiver vazio, a indexação estiver incompleta ou o estágio semântico exceder 1.500 ms. A margem de 8 MiB no heap é uma precaução operacional. O cancelamento interrompe a consulta.

### Avaliação offline

`HybridQualityTest` reutiliza as 48 memórias da Fase 1.9B com 24 perguntas respondíveis e seis sem resposta. A validação independente usa 12 perguntas respondíveis e quatro sem resposta. A classificação mede as correspondências antes de montar o contexto. As linhas de FTS4 e Recall incluem a seleção real de `Library.candidates`, com as prioridades e os fatos recentes. O MRR considera a lista completa. A coluna FP conta consultas sem resposta com pelo menos um resultado.

| Conjunto e estratégia | Recall@5 | Recall@10 | MRR | FP | Vazias | Caracteres médios |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Original · FTS4 e Recall | 13/24 | 15/24 | 0,270 | 6/6 | 0 | 2.042 |
| Original · Semântica | 7/24 | 14/24 | 0,195 | 6/6 | 0 | 4.345 |
| Original · RRF | 13/24 | 15/24 | 0,379 | 0/6 | 10 | 1.788 |
| Original · RRF ponderado | 14/24 | 15/24 | 0,390 | 0/6 | 10 | 1.788 |
| Original · Normalização | 10/24 | 12/24 | 0,313 | 0/6 | 10 | 1.788 |
| Original · Complementação | 14/24 | 15/24 | 0,397 | 0/6 | 10 | 1.788 |
| Independente · FTS4 e Recall | 11/12 | 11/12 | 0,450 | 4/4 | 0 | 1.985 |
| Independente · Semântica | 4/12 | 8/12 | 0,217 | 4/4 | 0 | 2.291 |
| Independente · Complementação | 9/12 | 9/12 | 0,597 | 0/4 | 7 | 1.338 |

O RRF usa 1/(10 + posição), com posições a partir de um. A variante ponderada duplica o peso textual. A normalização usa mínimo e máximo por lista, com peso igual. A complementação teve o maior MRR no conjunto original sem perda líquida no Recall@10. O modelo isolado encontrou sete respostas ausentes da lista textual. A complementação trouxe uma delas, o santuário submerso, e perdeu três respostas da lista textual. O pai de Aldren passou do terceiro para o primeiro lugar. A origem da princesa e a proibição de crianças na cripta saíram dos dez primeiros.

A validação independente mostrou perda de duas respostas entre as dez primeiras, sobre a carta entregue ao inimigo e o custo da cura do lobo. A exigência de evidência textual reduz resultados irrelevantes e também bloqueia paráfrases sem vocabulário compartilhado. O chat permanece com FTS4 e Recall. Uma futura avaliação pode testar evidência por entidades e relações em um conjunto maior de consultas.

O contexto montado em teste teve limite de 16 mil caracteres. A resposta esperada apareceu no contexto em 16/24 casos originais e 9/12 independentes com complementação, ante 17/24 e 12/12 no fluxo atual. As medições são locais, sem chamadas ao Gemini. A contagem de caracteres não mede tokens faturados.

### Escala no emulador Android 15

`SemanticScaleTest` usa vetores sintéticos e inferência real da consulta. Média de três consultas após aquecimento, com timeout ampliado para 30 segundos no teste. A etapa textual inclui a revalidação final. A combinação inclui a montagem do contexto.

| Memórias | Texto (ms) | Semântica (ms) | Combinação (ms) | Total (ms) | Variação de PSS (KiB) |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 19 | 32 | 6,6 | 58 | −1.700 |
| 1.000 | 118 | 86 | 5,5 | 210 | +228 |
| 5.000 | 793 | 429 | 7,1 | 1.231 | +10.888 |
| 10.000 | 1.829 | 834 | 4,4 | 2.668 | −1.716 |

O cancelamento durante a busca em 10 mil memórias levou 12,3 ms. O PSS varia com a coleta de lixo e não representa o pico de memória. O custo da seleção textual cresce com o tamanho da base. A validação em aparelho físico continua pendente.

## Fase 1.9B · Busca semântica local

`SemanticMemorySearch` recebe a história, a consulta, o limite de resultados e filtros opcionais de perspectiva, seção, categoria, fatos e similaridade. O padrão é a perspectiva pública, cinco resultados e nenhum corte de similaridade. O chat continua usando o fluxo de recuperação existente com FTS4 e Recall.

O modelo local `pt19-int8-v1` gera o vetor da consulta. A busca lê lotes de 128 registros compatíveis de `Embedding` e `EmbeddingSource`, calcula o cosseno e mantém até 100 resultados. Referências ao mesmo vetor são deduplicadas. Empates priorizam correções e depois o identificador do trecho. A consulta é cancelável e não altera o cânone.

Antes de devolver os textos, o motor confirma novamente a história, a visibilidade, a revisão, o vínculo com a fonte, o vetor e o hash. A busca preserva o estado original de cada registro. Vetores vazios, descartes, revisões obsoletas e fontes em revisão ficam fora dos resultados.

### Avaliação reproduzível

`SemanticQualityTest` usa 48 memórias fictícias, 24 perguntas com uma resposta esperada e seis sem resposta. O MRR considera a posição da primeira resposta correta na lista completa. A comparação usa `Library.candidates`, que inclui o FTS4, o vocabulário de sinônimos, as prioridades e as memórias recentes.

| Recuperação | Recall@5 | Recall@10 | MRR | Consultas sem resposta com resultados |
| --- | ---: | ---: | ---: | ---: |
| Semântica local | 7/24 | 14/24 | 0,195 | 6/6 |
| FTS4 e Recall | 13/24 | 15/24 | 0,270 | 6/6 |
| Semântica com corte de 0,50 | 1/24 | 3/24 | 0,028 | 5/6 |
| Semântica com corte de 0,70 | 0/24 | 0/24 | 0 | 0/6 |

A pergunta sobre o templo submerso recuperou a enchente do santuário em primeiro lugar. A memória sobre o pai de Aldren ficou em décimo. O segredo sobre a origem da princesa ficou em 42º. O vocabulário reduzido e a média das subpalavras podem dificultar a distinção entre nomes próximos, negações e relações causais. Os resultados justificam manter o mecanismo separado do chat. Nenhum dos limites testados apresentou equilíbrio satisfatório entre cobertura e falsos positivos.

`SemanticScaleTest` usa uma consulta real e vetores sintéticos. Em um emulador Android 15 sem rede, a média de cinco consultas após aquecimento foi de 53, 66, 329 e 888 ms para 100, 1.000, 5.000 e 10.000 memórias. O cancelamento após o primeiro lote levou cerca de 12 ms na base maior. A variação do PSS entre medições não estima o pico de RAM. Faltam medições em aparelho físico.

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
