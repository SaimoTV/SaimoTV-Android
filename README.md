# Saimo TV — Android TV / Google TV

<p align="center">
  Saimo TV: <b>TV Box</b> · <a href="https://github.com/gabrielsaimo/Saimo-Cell-V2">Celular</a> · <a href="https://github.com/gabrielsaimo/SaimoWin">Windows</a> · <a href="https://github.com/gabrielsaimo/SaimoPlayer">Mac e catálogo</a> · <a href="https://github.com/gabrielsaimo/Saimo-TV">Site</a> · <a href="https://github.com/gabrielsaimo">todos os apps</a>
</p>

Canais ao vivo com guia de programação, filmes, séries, animes e doramas, feitos
para TV Box e controle remoto. Funciona do **Android 6** em diante (quem ainda
tem Android 5 fica na 2.0.2).

O APK sai no mesmo release dos outros apps (página de releases do repositório
[SaimoPlayer](https://github.com/gabrielsaimo/SaimoPlayer)).

**App sem listas:** o app não traz canal, filme, rádio nem tabela de guia
nenhuma, nem endereço de lista (nem em código, nem em recursos). Na primeira
abertura a tela mostra "Bem-vindo ao Saimo!" e o controle vai direto aos botões:

- **Adicionar lista (M3U ou usuário e senha):** um link **M3U** (só ele já basta) ou
  **servidor + usuário + senha** (Xtream; usuário e senha são opcionais, só para
  listas que pedem login). Cole direto um link `…/get.php?username=…&password=…`
  e o app o reconhece como conta Xtream (`Xtream.kt`): lê os canais pela API do
  servidor (`player_api.php`, com as categorias) ou, se ela não responde, pelo
  M3U. Cada canal ganha as fontes `.m3u8` e `.ts`. A conta é guardada como esse
  link, então viaja pelo Saimo Connect como qualquer outra lista. Os canais entram
  no Ao vivo, na Busca, no Guia e nos Eventos (`MinhasListas.canaisDaTela`).
  Testes: `XtreamTest`, `LeitorM3uTest`.
- **Informar endereços de lista do Saimo:** em **Ajustes > Listas**, os dois
  endereços-base no formato do Saimo (com teste de `catalogo.txt` / `indice.txt`),
  sem padrão de fábrica; campo em branco desativa a lista (nenhum pedido de rede).
  Quem já usava um endereço o mantém. Os campos aceitam texto do celular pelo
  Saimo Connect. O endereço é normalizado (`Enderecos.normalizar`). Na sincronia
  pelo Saimo Connect, quem nunca escolheu (`linksEm` 0) adota o que o outro enviou.
- Endereço dos canais (formato do Saimo): `catalogo.txt`, `canais.txt`,
  `restritos.txt`, `radios.txt` e `guia.txt` (tabelas do guia: códigos
  meuguia/guiadetv, apelidos, feeds XMLTV, Pluto; ver `GuiaTabelas.kt`). Seção de
  cada canal = `categoria:` do catálogo; sem categoria, "Outros".
- Endereço dos filmes (formato do Saimo): espelho da pasta `vod/` (índices,
  fichas, destaques etc.). Filmes e séries das listas da própria pessoa ainda não
  entram no On Demand: por ora as listas da pessoa alimentam o Ao vivo.
- O controle chega aos botões da tela vazia (o conteúdo vazio por baixo não toma
  o foco): `MenuGlobal.mostrarVazio`.

**Atualização:** o app lê o `versao.json` anexado à última release (`Atualizacao.URL_VERSAO`, independente das listas)
(`arquivos.tvbox`) e oferece a versão na
tela. Só aceita download `https` de `github.com/<dono>/<repo>/releases/download/…`
(ou dos hosts de redirecionamento `objects.githubusercontent.com` e
`release-assets.githubusercontent.com`) e, se o `sha256` vier no JSON, recusa o
arquivo que não bater. Se o `versao.json` não abrir, vale como "sem atualização".

## Listas cifradas

Endereço de listas que publica `c/k` é lido cifrado (AES-256-GCM), e a cópia no aparelho também fica cifrada (`Cofre.kt`). O build precisa de `../chaves/listas.json` (ou `SAIMO_CHAVES_LISTAS`), fora do Git: a chave entra em código nativo (`src/main/cpp`). Formato e limites: `SaimoCatalogos/docs/listas-cifradas.md`.

## Ao vivo: filtro de lista

- **Filtro de lista no Ao vivo:** escolha todas as listas ou só uma que você colocou (lista principal, "Minhas listas" ou addon de canais). Na TV é a primeira pílula da lista de canais; no celular, o botão acima da busca.

## Filme e série: a fonte caiu no meio

- `RetomaDataSource` (só arquivo, nunca ao vivo): se o servidor fecha a conexão antes do fim, reabre no mesmo byte, com esperas de 0 a 10 s (8 tentativas). O player segue no buffer (até 2 min; 30 s nos aparelhos de pouca memória).
- Se o erro ou o "fim" chegar ao player com mais de 2 min por tocar, ele pede a mesma fonte no mesmo ponto (0, 2, 4 e 8 s) e só então troca de fonte. Não fecha o filme.

## Ao vivo: fonte lembrada por canal

Cada canal abre na última fonte que você assistiu nele (a que tocou ou a que você escolheu), por perfil. Guardada pelo endereço, não pelo número; se ela saiu do catálogo, volta à primeira. Se ela não abrir, a troca automática passa pelas outras, dando a volta. TV Box, tela dupla e celular: `FonteDoCanal.kt`.

## App de celular nativo (variante `celular`)

O mesmo projeto monta dois apps (`productFlavors` em `app/build.gradle.kts`):

| Variante | App | Id | Chave | Comando |
|---|---|---|---|---|
| `tv` | TV Box (o de sempre) | `br.com.saimo.tv` | `keystore.properties` | `./gradlew assembleTvRelease` |
| `celular` | celular, no lugar do app em React Native (43 MB) | `com.saimo.tv` | `keystore-celular.properties` (a chave do app antigo, `chaves/saimo-cell.jks`) | `./gradlew assembleCelularRelease` |

O código de `src/main` (listas, guia, perfis, conta, sincronia, addons, player) é
dos dois; as telas de toque do celular ficam em `src/celular` (manifesto próprio:
sem leanback, outra porta de entrada, autoridade de busca `com.saimo.tv.busca`).
Sem motor de torrent: fontes torrent só com Debrid, como no TV Box. Meta: no
máximo 10 MB (a primeira etapa saiu com 4,4 MB).

Etapas: 1) ao vivo, guia e favoritos (`CelularActivity`, `CelularPlayerActivity`:
fonte que não abre em 15 s passa para a seguinte, deslizar troca de canal,
janelinha); 2) filmes, séries, ficha e player com episódios; 3) conta, perfis e
sincronia (e trazer os dados do app antigo); 4) downloads, Chromecast e
notificações; 5) Connect, eventos, rádios, novelinhas e addons. Até o fim, o app
publicado continua sendo o em React Native. O `release.sh` monta a variante `tv`.

Visual: o da TV Box, em pé — o fundo aurora (`res/drawable-nodpi/fundo_app.jpg`
do celular, 11 KB), o ciano de destaque e os cartões escuros translúcidos (`Ui.kt`).
As telas da TV Box que o celular reaproveita (Ajustes, Busca, A a Z, Programação,
Rádios, Novelinhas, Addons, Acessibilidade, Apoie, Perfis) abrem em pé com layouts
próprios em `src/celular/res/layout` (mesmos ids) e, no lugar do menu de TV, um
cabeçalho com voltar (`TelaComMenu`). No celular: teclado do aparelho (não o
`TecladoSaimo`), painéis como folha que sobe de baixo (`Painel`), diálogos na
largura da tela. `Rotas` leva "abrir ficha", "assistir canal", "tocar rádio" e
"conta" das telas comuns para as do celular (`RotasDoCelular`).

- **Abas**: TV · On Demand · Downloads · Favoritos · Mais. O coração do Apoie
  (colorido, pulsando) fica no topo das abas TV e On Demand, e em destaque no topo do Mais.
- **On Demand** (`AbaVod`), filmes e séries juntos como na TV Box: destaque do topo, a fileira
  Categorias (Filmes, Séries, Animes, Doramas, Novelas, Novelinhas, Kids, Favoritos — cartões
  coloridos com capas; abrem a página de cada uma), continuar, em alta, filmes novos, séries
  novas e "Filmes de <gênero>".
- **Filmes e Séries** (páginas de categoria): destaque do topo como na TV Box (cartões largos com a imagem
  do título, ano, gêneros e sinopse), continuar, destaques, lançamentos e uma
  fileira por gênero (com "Ver tudo"), mais os catálogos dos addons.
- **O que mostrar** (Ajustes, na primeira tela, e `OnDemandFiltro`): Filmes, Séries, Animes,
  Doramas, Novelas, Novelinhas, Kids e Eventos, cada um ligado ou desligado por perfil. O que
  fica desligado some de tudo: categorias, fileiras, grades, "continuar", a busca, a prateleira de
  jogos, o Mais e o Android Auto. Também vale na TV Box (a aba Eventos some do menu).
- **Minhas listas** à vista na primeira tela dos Ajustes (cada lista com o que trouxe; tocar
  atualiza, desativa ou remove), "Adicionar por link/arquivo" e os endereços das listas do Saimo
  (Mais > Minhas listas é a única porta: o Ajustes do celular não tem "Adicionar lista").
- **Transmitir para a TV** (`TransmitirParaTv`): canais ao vivo (aba TV, player), filmes, séries
  (ficha e cada episódio) e jogos têm o botão; conectado, vai direto; senão, uma folha lista as TVs
  da rede (TV Box, app na TV, Mac, Windows) e envia assim que parear. O botão flutuante do
  controle fica à vista com a última TV lembrada (apagado até conectar; tocar reconecta) e o
  controle abre como **gaveta** sobre o app (`Theme.Saimo.Celular.Gaveta`).
- **Achar a TV sozinho**: o app procura TVs na rede ao abrir (e a cada 30 s enquanto não há nenhuma);
  assim que acha, só o botão flutuante do controle aparece (sem aviso em texto; apagado até
  conectar). Tocar no botão abre a gaveta com a lista de TVs para conectar.
- **Engrenagem do On Demand** (`FiltroDoOnDemand`): ao lado esquerdo da busca; "O que mostrar"
  (categorias e Eventos) e "Filtrar" com os filtros da grade do TV Box (gênero, ano, idade, país,
  nota), aplicados nas fileiras; acende enquanto há filtro. Não está mais no Ajustes do celular.
- **Baixar pergunta a fonte**: com mais de uma fonte baixável (versão e servidor), uma folha pergunta qual.
- **Favoritos**: logos de canal inteiros (sem cortar) e títulos casados com o acervo (tipo, letra e ano),
  então filme não aparece em série, e a ficha mostra os episódios.
- **Player de canal** (`OsdDoCanal`): cartão como no app antigo (logo, número, nome, categoria,
  resolução, programa com hora, sinopse, barra, quanto falta e o próximo) e o guia do canal.
- **Aba TV**: prateleira "Jogos ao vivo agora" (escudos, placar, canal) no topo.
- **Downloads agrupados**: filmes soltos; séries num cartão com a capa, "N episódios baixados" e
  "N baixando"; tocar abre os episódios por temporada com o andamento e a % assistida.
- **Novelinhas no celular**: tela cheia em pé; deslizar para cima/baixo troca de episódio, toque
  pausa, barra arrastável, botões de anterior/próximo e uma grade com todos os episódios. Os botões somem
  sozinhos depois de ~3,5 s e voltam ao tocar na tela.
- **Android Auto (tudo, só som)**: raiz com Continuar, TV, On Demand e Rádios. TV: favoritos,
  Eventos e canais por categoria; On Demand: Filmes, Séries (temporadas e episódios), Animes,
  Doramas, Novelas, Novelinhas e Kids, por letra; busca e pedido por voz ("tocar Globo no
  Saimo"); retoma de onde parou. No carro aparece o nome do canal e o programa no ar (guia já
  baixado no aparelho); tocar um canal ou rádio monta a fila com a pasta dele, e o avançar/voltar
  do volante troca de canal (no último volta ao primeiro). Vídeo no Android Auto (celular ligado no
  carro) o Google não libera para apps fora do programa de teste dele; com o carro andando, nunca.
  Android Auto só lista por padrão apps instalados pela Play Store: instalando o APK por fora, ligue
  "Fontes desconhecidas" nas opções de desenvolvedor do Android Auto.
- **Android Automotive (carros com Android embutido)**: o mesmo pacote entra como app de vídeo
  estacionado (`android:appCategory="video"`, telas
  sem exigir tela em pé, barra de voltar do sistema com `display_compatibility`). Parado, abre e toca
  vídeo como no celular, deitado; quando o carro anda o sistema cobre a tela e o vídeo pausa (`Carro.kt`
  pausa no onPause; os players também pausam no onStop) e volta ao estacionar. O Media Center do carro
  lista o Saimo (som). Testado no emulador `SaimoCarro` (Automotive 15): marcha e velocidade por
  `adb shell cmd car_service inject-vhal-event 0x11400400 8` (D) e `0x11600207 30` (km/h).
  Controle do TV Box pelo celular testado ponta a ponta (ver `SaimoTV-Android/README.md`, seção Saimo Connect).

- **Conta** (`CelularContaActivity`): entrar, criar conta, esqueci a senha (código
  no e-mail), trocar a senha, sincronizar, entrar numa TV (código ou o QR dela, que
  abre o app por `saimo://conectar` ou `saimo-tv.com.br/conectar`), sair e apagar. O link do site é verificado
  (`autoVerify`): o site serve `/.well-known/assetlinks.json` com as chaves do APK
  do site, de upload e de assinatura da Play.
- **Rádios** (`CelularRadioActivity`, `RadioServico`): tocam com a tela apagada,
  com controles na notificação, na tela de bloqueio e no fone; anterior/próxima.
- **Android Auto**: teste no emulador `./gradlew connectedCelularDebugAndroidTest`
  (`CarroTeste`: navega raiz → pastas e toca um item, como o carro; no fim o Gradle
  desinstala o app do emulador). `RadioServico` é um `MediaLibraryService` — no carro aparecem
  rádios recentes, por estilo, todas, e o som dos canais favoritos (só áudio).
- **Apoie**: "Copiar Pix copia e cola" (o QR é para ler de outro aparelho).

O `release.sh` publica este APK como `SaimoCell.apk` (`SAIMO_CELL_RN=1` volta ao
app em React Native). Mesma chave e id do app antigo: atualiza por cima.

- **Saimo Connect** (`RemotoActivity`, `ConnectCliente`, `SomDaTv`): o layout do app
  antigo — aparelhos na rede, IP/PIN manual, pergunta do que sincronizar; no
  controle, o canal no ar com a logo, multi tela e áudio, chips de fonte, áudio e
  legenda, favorito, canal anterior, timer, brilho e "ir para" (abrem ali mesmo),
  voltar/início/menu/escrever, setas, VOL/CH, 123 e multi; com filme ou série na
  TV a tela vira o controle do filme (capa, barra que anda sozinha, ±10/±30 s,
  episódios, próximo, ouvir aqui). Som no fone: só o áudio é decodificado e
  acompanha a TV pelo algoritmo do app antigo (mediana das medidas, acelera ou
  freia até 8%, pula acima de 1 s mirando à frente, pausa após 3 pulos sem
  encaixar); atraso do fone de −10 a +30 s (ajuste fino e saltos). Canal sem
  régua na TV: toca e mostra "Ajuste manual".
- **Eventos** (`CelularEventosActivity`): jogos por quando, com escudos, logo do
  campeonato, placar e logo do canal; com a TV conectada pergunta se abre na TV
  ou no celular. Os dados vêm de `AgendaDeJogos` (o mesmo da tela da TV Box).

## O que tem

Fontes sem endereço à mostra: as listas de fontes (canais e filmes) mostram só
"Fonte N", o nome da fonte (ex.: "Temporada 3") e a qualidade; nunca o servidor
nem o endereço.

**Navegação**
- Abertura animada na partida a frio pelo launcher: o logo montado peça por
  peça (`res/raw/abertura_h.mp4`, e o 9:16 quando a tela está em pé), sem som,
  cobrindo a tela, com fade de 250 ms para o Início, que carrega por baixo.
  Qualquer tecla ou toque pula. Link `saimo://`, volta do segundo plano e
  rotação não repetem. A janela e a tela do sistema (Android 12+) abrem no
  mesmo azul (#0B0F2A), sem ícone. Se o vídeo falhar ou o primeiro quadro não
  vier em 1,5 s, a abertura sai na hora (`Abertura.kt`).
- Menu do topo em todas as telas — Início, Ao vivo, Filmes, Séries, Animes,
  Doramas, Favoritos, Buscar e Ajustes. Seta para cima chega nele de qualquer
  lugar; VOLTAR sempre leva à tela inicial.
- Tela inicial em fileiras: continuar assistindo, destaques, lançamentos,
  gêneros e canais no ar. O destaque do topo acompanha o cartão em foco.
  Quando o catálogo publica um trailer direto (MP4/HLS) para o título, ele
  começa sem som depois de 5 s de foco parado; se tocou e o foco ficou ali
  mais 15 s, a ficha abre. Sem trailer, nada abre sozinho (`Destaque.kt`).
- Rádios no formato da tela inicial: ouvidas por último, uma fileira por estilo
  e todas de A a Z, com o logo de cada emissora. A lista aparece na hora (a
  guardada ou a que vem no app) e se atualiza por trás. Tocando, a tela mostra
  o logo, o nome, o estilo e um equalizador; cima/baixo trocam de estação e
  esquerda/VOLTAR voltam às rádios.
- On Demand como a tela inicial: destaque, cartões das quatro categorias com
  colagem de capas, fileiras e o A a Z no fim.
- Eventos em fileiras por horário (ao vivo agora, em breve, hoje, amanhã), com
  os escudos, o placar ao vivo da ESPN e o canal de cada jogo. A agenda vem só
  do Saimo (`eventos-extra.json`); nenhum site de streaming de terceiros é
  consultado (desde a 3.0.1 o app não tem regra nem endereço de site de
  terceiros: toca só o que a lista traz, com os cabeçalhos dela). Os jogos não dependem de todas as
  fontes: a ESPN só enfeita (o que não chega em 6 s fica de fora), o DNS do
  aparelho vem antes do DNS-over-HTTPS, a última agenda fica guardada em disco
  (vale por um dia, sem os jogos encerrados) e a tela lê a lista de canais
  sozinha, sem precisar abrir o Ao vivo antes.
- Páginas de Filmes/Séries/Animes/Doramas com fileiras e, na segunda fileira,
  "Filtrar e explorar": a grade inteira com filtros de gênero, ano, idade
  (classificação indicativa), nota mínima e ordem (mais novos, A a Z, mais bem
  avaliados, mais populares), cada um num painel lateral. Os dados vêm do
  `detalhes.txt` do catálogo (`InfoDosTitulos.kt`); títulos repetidos em duas
  pastas aparecem uma vez só.
- Busca única (canais, filmes, séries, atores) com teclado na tela, voz,
  tolerância a erro de digitação e histórico.
- Ícones Material em tudo (nada de emoji, que vira quadrado em box antigo).
- Carrosséis estáveis: a capa não cresce no foco (o contorno ciano mostra onde
  está), andar para o lado nunca rola a tela, a seta para na ponta da fileira
  e só cima/baixo trocam de fileira — a fileira nova sobe sempre para o mesmo
  lugar. Capas com canto arredondado; logo PNG de canal sem a letra atrás
  (`Cartoes.kt`, `Inicio.Filas`).

**Canais ao vivo**
- **Minhas listas** (Ajustes > Minhas listas): a pessoa traz o **link** de uma
  lista `.m3u` comum (digitado no teclado da TV ou enviado pelo celular via
  Saimo Connect, como o "Endereço das listas") ou escolhe um **arquivo**
  (seletor do sistema, SAF; se a TV só tem o "stub" ou nenhum app de arquivos,
  o app lista os `.m3u`/`.m3u8`/`.m3` de Download e Documents para escolher com
  o controle; no Android 13+ essa lista alternativa não vê arquivos, aí vale o
  link). Os canais entram no Ao vivo na seção **Minhas listas** (depois das
  demais), com logo, ordenados por nome, e a Busca os encontra. Tudo fica só no
  aparelho: índice em SharedPreferences e um JSON de canais por lista em
  `files/minhas_listas/`. **Editar nome e link** (3.5.11): OK numa lista mostra o
  link e abre o diálogo com nome e link preenchidos; link novo é baixado antes
  (`MinhasListas.trocarLink`) e o antigo vai para as remoções; só o nome:
  `renomear`. Link repetido é recusado.
  `files/minhas_listas/`. Até 10 listas; ativar/desativar, atualizar e remover
  (com confirmação). Lista de link atualiza sozinha ao abrir o app se passou de
  12 h (em segundo plano; se falhar, fica a guardada); lista de arquivo não tem
  link e "Atualizar" pede o arquivo de novo. O link nunca é mostrado nem
  registrado. Grupo ou nome adulto (`adult`, `xxx`, `porn`, `+18`...; "Adult
  Swim" não conta) fica restrito: só aparece depois do desbloqueio do controle
  parental, que não foi tocado (`Unlock` é o mesmo; sem lista restrita oficial o
  código nunca desbloqueia e eles ficam fora). Canal com nome igual a um do
  catálogo ganha o nome da lista entre parênteses. Sem nenhuma lista o app
  carrega exatamente como antes. Código: `LeitorM3u.kt` (leitor, Kotlin puro,
  testado contra os gabaritos em `LeitorM3uTest`), `MinhasListas.kt` (guardar,
  baixar, juntar aos canais), `MinhasListasTela.kt` (telas) e o ponto de junção
  em `MainActivity.reorder`/`BuscaActivity` (`MinhasListas.somar`).
- O vídeo abre espaço para os menus: com a lista de canais ele encolhe para a
  direita (abaixo do menu do topo, acima da prévia) e, com um painel lateral
  (fontes, opções, áudio), para a esquerda — inteiro, na proporção da tela e
  sem escurecer, com cantos arredondados (`Cantos.kt`). Só escala e posição,
  animadas pela GPU (`Palco.kt`).
- Lista com seções (TV Aberta, Esportes, Notícias…), prévia do programa do canal
  em foco e números fixos por canal.
- Segurar a seta acelera (1, 3, 10 canais por passo); CH+/CH− na lista pula de
  seção; o app abre no último canal e LAST volta ao anterior.
- Guia de programação, lembretes de programa e timer de sono.
- Troca de fonte automática quando uma cai, e manual pela lista.
- Série: o próximo episódio (automático, botão ou painel) começa pela mesma fonte do anterior: mesmo servidor, senão mesma posição; se não abrir, a troca automática segue normal.
- Ao vivo não pausa: PLAY/PAUSE do controle e do Assistant não param o canal.
- **Multi tela** (`MultiTela.kt`): dois canais lado a lado, em "Multi tela" nas
  opções (segurar OK ou MENU). A tela divide ao meio, a direita começa vazia e
  a lista abre para escolher o canal dela. Cada metade mostra no alto o logo,
  o número e o nome do canal. Só a metade ativa (contorno ciano)
  tem som, e é nela que a lista, as setas e os números sintonizam; cada uma
  troca de fonte sozinha quando a dela cai. Cada metade fica limitada a 720p
  (480p em aparelho de pouca memória) e o segundo player só existe enquanto a
  multi tela está aberta. Aparelho que não toca dois vídeos ao mesmo tempo
  avisa e volta a uma tela só. Ao sair, o player principal solta o
  decodificador da metade e recomeça em tela cheia, sem limite de qualidade
  (reaproveitado, alguns decodificadores desenhavam o quadro pequeno num
  canto). Não aparece na rádio nem no óculos. No
  celular e no tablet entra pelo botão Opções da barra, e tocar na outra
  metade passa o som e a lista para ela.

**Filmes e séries**
- No topo do player, com a barra de progresso, a logo do filme ou da série
  (a do TMDB, em português quando há) à esquerda do nome.
- Ficha com sinopse, elenco, temporadas e episódios, e "Mais como este".
- Player próprio: pula abertura e recapitulação com os tempos do
  [TheIntroDB](https://theintrodb.org), cartão do próximo episódio nos créditos,
  "ainda está assistindo?", continuar de onde parou.
- **Episódios** dentro do player (botão, ou seta para baixo com a barra
  escondida): faixa na parte de baixo com as temporadas em pílulas e os
  episódios em cartões com a imagem da cena (TMDB w300; sem ela, a imagem da
  série), quanto já foi visto e o selo "Assistindo". Abre no episódio no ar;
  esquerda/direita nas pílulas já troca a temporada, para baixo volta aos
  episódios, OK troca de episódio (no que está no ar só fecha), VOLTAR fecha.
- Botão **Fonte N**: escolhe entre todas as fontes (versão e servidor) sem
  perder o ponto. Fonte que não abre em 15 s, ou que "termina" nos primeiros
  segundos, cai para a seguinte sozinha.
- Áudio, legendas (tamanho, fundo, idioma) e qualidade. Filmes e séries ganham
  legendas do OpenSubtitles (pt-BR, pt-PT, inglês, espanhol) com ajuste de
  sincronia, no mesmo painel — sem chave nem cadastro.

**Óculos de VR e celular (modo toque)**
- O mesmo APK reconhece sozinho quando está num óculos Android (Meta Quest e
  Meta VR Glasses no Horizon OS, Pico, Vive Focus, Galaxy XR e demais Android
  XR) ou num celular/tablet, e liga o que falta para o toque (olhar e pinçar,
  no óculos) fazer tudo o que o D-pad faz: barra sobre o vídeo no ao vivo
  (lista, canal acima/abaixo, guia, fontes, anterior, número, opções), lista e
  teclado que fecham tocando fora, painéis com "Fechar", barra de tempo que se
  arrasta ou aceita um toque (no celular só vale o toque que começa em cima da
  barra: tocar no tempo escrito ao lado não leva o filme ao começo nem ao fim), ±10 s, botão Voltar nas telas (no óculos) e dicas de tela em
  linguagem de toque. O vídeo usa TextureView nesse modo.
- No celular e no tablet o app fica em tela cheia: as barras de navegação e
  de status somem em todas as telas e painéis (`Vr.telaCheia`); um deslize da
  borda mostra por um instante.
- O voltar preditivo do Android 13+ está desligado
  (`android:enableOnBackInvokedCallback="false"` no manifesto): com ele, o
  Android 16 deixa de entregar a tecla VOLTAR ao `onKeyDown`, e o Voltar da
  barra de toque (que simula a tecla) não fazia nada.
- No TV Box nada disso aparece. Para testar em qualquer aparelho:
  `adb shell am start -n br.com.saimo.tv/.EscolhaActivity --es saimo_vr sim`
  (`nao` desliga, `auto` volta à detecção).

**Google TV**
- "Continuar assistindo" do sistema (Watch Next), canal do app na tela inicial e
  busca do sistema. Links `saimo://assistir`, `saimo://titulo` e `saimo://canal`.
  No Google TV mais novo o sistema só mostra isso para apps parceiros.

**Nada de terceiros**: nenhum recurso depende de outro app instalado (o trailer
via YouTube saiu na 2.0 por isso).

## Motor de torrent (de volta na 3.5.5)

**Connect com Fire TV novo (Vega)**: o celular deixa a 8999 sempre aberta (`TvReversa.abrirSalao`); o Saimo do Fire
TV acha o celular na rede e liga sozinho (`tvhello` com `plataforma: vega`), aparece na lista de TVs como "Fire TV"
(`Marca.VEGA`, sem abrir app nela) e conecta ao tocar (ou sozinho, se for a última TV). A escrita da conexão
reversa saiu da thread principal (o Android derrubava o envio feito por ela).

**Canais de addon** (`AddonsCanais.kt`): addon Stremio com catálogo de tipo que não é filme nem série
(`tv`, `channel`, `events`, `sport`...), como o Fenix TV, entra no Ao vivo (TV Box e celular) como uma lista
a mais, na categoria com o nome do addon (`Fenix TV`, `Fenix TV · Eventos Ao Vivo`). Até 10 páginas de 100
por catálogo, recarregadas a cada 20 min. O canal guarda `stremio-canal:<addon>/<tipo>/<id>` e o vídeo só é
pedido ao addon ao sintonizar (`/stream/...`, os links vencem): link direto toca, link externo (página de
assinatura) e torrent ficam fora. Endereço sem `.m3u8` que redireciona para a playlist é seguido e marcado
como HLS (`Source.hls`). Nome repetido ganha "(Fenix TV)". Testado no emulador: Canal Futura do Fenix tocando.

Na 3.3.6 o motor saiu da TV Box (era metade do APK). Na 3.5.5 ele voltou, leve: o `SaimoTorrent` perdeu as bibliotecas em C (SHA em Rust puro, sem TLS) e o `libsaimotorrent.so` ocupa 1,8 MB (arm64) e 1,6 MB (armv7) comprimidos. TV Box ~7,9 MB, celular ~9,3 MB. Fonte torrent de addon sem Debrid toca pelo motor (`MotorTorrent.kt`, servidor em 127.0.0.1); com Debrid, vai pelo Debrid, e se o Debrid não tiver o torrent pronto (fora do cache) toca pelo motor em vez de pular a fonte. Testado no emulador arm64: Sintel com 33 pares, vídeo saindo pelo servidor local.

## Celular: janelinha (picture-in-picture)

- **Filmes, séries e ao vivo** (`Janelinha.kt`): botão **Janelinha** no player (na fila de botões do filme/série; ícone no topo do ao vivo). Ao sair do app com o vídeo tocando (Home ou gesto), entra sozinha (Android 12+ com `setAutoEnterEnabled`; antes, pelo `onUserLeaveHint`).
- Na janelinha: botão tocar/pausar, proporção do vídeo, sem controles por cima. Fechar no X encerra o player (o ponto do filme fica guardado).
- O `PlayerActivity` só tem PiP no celular (`app/src/celular/AndroidManifest.xml`); lá o `<layout minWidth=720dp>` dos óculos é removido, senão a janelinha ficava do tamanho da tela. TV Box não muda.

## Celular: ao vivo, transmissão e downloads (3.5.5)

- **Lista de canais na lateral** (`GavetaDeCanais.kt`): no player ao vivo, o botão de lista ou deslizar para a direita a partir do terço esquerdo abre as categorias e os canais por cima do vídeo, como no TV Box; o canal continua tocando e escolher outro troca sem sair. Voltar ou tocar fora fecha.
- **Cadeado** (`TravaDaTela.kt`), igual ao de filmes e séries: trancada, deslizar não troca de canal e nada abre sem querer; tocar mostra o cadeado de destravar.
- **Chromecast** (`Chromecast.kt`): antes de mandar, o app pede o começo da fonte como o Chromecast pediria (sem os cabeçalhos do app, com Origin) e descobre o tipo real (lista de canais tem HLS sem `.m3u8` no nome, que ia como MP4 e falhava calado), se o servidor libera o Chromecast (HLS/DASH precisam de CORS) e se o formato abre lá (MPEG-TS puro, RTMP, arquivo local e o motor de torrent não abrem). O que não pode ir é avisado com o motivo; se outra fonte do canal puder, o app oferece. Se a TV aceitar e não abrir, avisa.
- **TVs da rede por DLNA** (`Dlna.kt`, 3.5.13): o botão Transmitir abre "Transmitir para" com Chromecast/Google TV e as TVs DLNA/UPnP achadas na hora por SSDP (Samsung, LG, Sony, Philips, TCL, Xbox, Kodi...). Tocar numa manda o vídeo com SetAVTransportURI + Play e metadados DIDL-Lite; a TV busca direto da fonte. Fonte que exige cabeçalho não vai (tenta as outras do canal). Funciona sem Google Play Services. Teste na rede (só procura): `SAIMO_DLNA_REDE=1 ./gradlew testCelularDebugUnitTest --tests '*DlnaTest*'`.
- **Downloads** (`BaixadorRapido.kt`): o gerenciador de downloads do Android (uma conexão, buffer pequeno) deu lugar a um baixador com blocos de 8 MB e até 6 conexões ao mesmo tempo, retomada depois de fechar o app (`<arquivo>.saimo`), recuo quando o servidor recusa conexões extras (403/429/503) e notificação com velocidade. No mesmo servidor: 1 conexão 1,3 MB/s, 6 conexões 11,4 MB/s. Episódio de 419 MB baixado no emulador em cerca de 1 minuto, blocos conferidos com a origem. Downloads antigos (id ≥ 0) continuam pelo gerenciador do Android. Dentro de uma série, cada episódio baixado aparece com a imagem dele (TMDB, como na ficha) e o número por cima.

## Ajustes e acessibilidade

Os Ajustes abrem com os grupos (Reprodução, Legendas, Aparência e acessibilidade, Listas e conteúdo, Geral, Sistema, Controle parental); OK entra, VOLTAR volta ao mesmo lugar (`AjustesActivity`). Aparência e acessibilidade > Acessibilidade (`AcessibilidadeActivity`, `TamanhoDaTela.kt`): tamanho do texto (Normal, Grande, Muito grande, Enorme: fontScale da tela), texto em negrito (Android 12+, `fontWeightAdjustment`) e foco reforçado (contorno amarelo desenhado por cima de qualquer tela). Cada OK muda só a prévia ao lado; Aplicar leva ao app e recria as telas abertas. O menu do topo cresce junto com o tamanho (`MenuGlobal.kt`); ampliado, as abas ficam só com texto para as dez caberem.

On Demand: a página montada fica em memória (`PaginaActivity.guardadas`) e reaparece na hora ao trocar de aba; a primeira visita usa as contagens guardadas da última vez e completa o acervo por trás. Memória apertada esquece as páginas guardadas.

## Controle

Ao vivo:

| Tecla | Ação |
|---|---|
| OK | mostra a programação do canal (rodapé) |
| OK com o rodapé na tela | escolhe a fonte |
| segurar OK, ou MENU | opções: áudio, fontes, favorito, timer |
| ↑ / ↓, CH+ / CH− | canal anterior / seguinte |
| ← | lista de canais; dentro dela, as seções |
| →, GUIA | programação; dentro da lista, as fontes do canal |
| LAST | volta ao canal anterior |
| 0–9 | número do canal |
| VOLTAR | fecha a lista |
| PLAY/PAUSE | nada: ao vivo sempre toca |

Na multi tela:

| Tecla | Ação |
|---|---|
| ← / → | escolhe a metade ativa (a que tem som) e mostra o canal dela |
| OK | programação do canal da metade ativa (o rodapé, sobre ela) |
| OK com o rodapé na tela | lista de canais da metade ativa |
| ↑ / ↓, CH+ / CH−, 0–9 | troca o canal da metade ativa |
| segurar OK, ou MENU | lista, sair da multi tela, tela inicial |
| VOLTAR | sai: o canal da metade ativa fica em tela cheia |

Filmes e séries: ← / → avançam e voltam (segurar acelera), OK mostra os
controles, ↓ leva aos botões, VOLTAR sai guardando o ponto.

O controle da Xiaomi não tem MENU nem números: tudo que depende deles tem
caminho alternativo (segurar OK, teclado na tela).

## Leve em aparelho de 1 GB

Um TV Box de 1 GB mata o app sem aviso quando a memória aperta. O que foi feito
para isso não acontecer:

- Guia XMLTV lido em fluxo, sem expressão regular por programa; o regex do
  Android copia a entrada para memória nativa, e isso derrubava o canal no ar.
- Cache do guia lido e gravado em fluxo (`JsonReader`/`JsonWriter`); em
  aparelho fraco a grade cobre 30 h e os feeds só completam canais sem guia.
- Buffer do vídeo com teto em bytes, cache de imagens de tamanho fixo e
  bitmaps RGB_565 em aparelho fraco.
- Arquivo de gêneros e índice de busca compactos, lidos em fluxo.
- O guia já na memória não é relido a cada abertura do Ao vivo, e só uma carga
  roda por vez (`Epg.load`); datas do XMLTV contadas à mão, sem `Calendar`.
- Filmes com buffer limitado (15–30 s e 32 MB no aparelho fraco; 96 MB nos
  outros), e o Ao vivo com teto de 96 MB também fora dele.
- Fora da tela, o Ao vivo para os relógios e, depois de 45 s, solta o fluxo e o
  decodificador; voltando, o canal recomeça sozinho. Com o app em segundo
  plano, `onTrimMemory` solta índices de busca, fichas, legendas e capas
  guardados (`Memoria.kt`, mapas com limite de itens); tudo volta do disco.
- Painel da rádio a 20 qps num ritmo só, com os gradientes reaproveitados.
- Listas de canais atualizam só o programa no ar a cada 20 s, com id fixo
  por canal; perfil de compilação antecipada (`baseline-prof.txt`).
- Catálogo baixado com ETag (no máximo uma conferência a cada 10 min), DNS do
  DoH guardado por 5 min, rede e certificados preparados fora da tela.

Medido no emulador de 1 GB (12/10/2026, antes → depois): Ao vivo abrindo em
5,3 s → 0,8 s; Programação em 1,8 s → 0,2 s; filme com 150 MB → 75 MB de
memória; rádio com 33% → 18% de CPU; multi tela com 32% → 20%.

Detecção de "pouca memória" em `Aparelho.kt` (isLowRamDevice ou até 1,5 GB). "Memória modesta" (até 2,5 GB, TV Box de 2 GB): buffer do Ao vivo de até 60 s/48 MB, cache de imagens de 32 MB e, ao abrir o guia pela seta direita, o canal para de vez (decodificador e buffer soltos) e volta ao sair do guia, ou toca só o canal escolhido nele. Uma Aquário STV-3000 Plus (Android 11, 2 GB) congelava abrindo o guia de canal em canal.

## Estrutura

| Arquivo | Papel |
|---|---|
| `EscolhaActivity` | tela inicial (fileiras) |
| `Abertura` | vídeo de abertura na partida a frio |
| `MainActivity` | TV ao vivo |
| `MultiTela` | segunda metade da multi tela (player, troca de fonte) |
| `PlayerActivity`, `PainelEpisodios` | player de filmes e séries e a faixa de episódios |
| `FichaActivity`, `AtorActivity` | ficha do título e do ator |
| `PaginaActivity`, `GradeActivity` | páginas por tipo e grade A–Z |
| `BuscaActivity`, `BuscaDoSistema` | busca do app e do Google TV |
| `GuideActivity`, `Lembretes` | guia e lembretes |
| `AjustesActivity`, `Preferencias` | ajustes |
| `MenuGlobal` | menu do topo e fundo, herdados por `TelaComMenu` |
| `Epg`, `MeuGuia`, `GuiaDeTv` | guia de programação |
| `Vod`, `Titulos`, `Generos`, `Progresso` | acervo, resolução de título, fichas e progresso |
| `Pulos` | TheIntroDB |
| `Vr` | modo toque: detecção de óculos/celular e as peças de toque |
| `Legendas` | OpenSubtitles pelo id do TMDB (via `vod/imdb/`) |
| `ProximaNaTv`, `CanalNaTv`, `Links` | integração com o Google TV |
| `Remote`, `Catalog`, `FontesDesativadas` | lista de canais publicada |
| `Telemetria` | contagem anônima de uso (desligável nos Ajustes) |
| `Connect`, `ConnectHls`, `Sincronia` | Saimo Connect: controle pelo celular (porta 8999, `/info`, `/ws`) e o som no celular sincronizado (abaixo) |
| `SincroniaConnect` | Sincronia pelo Saimo Connect (`{"t":"dados"}`, mesmo formato na TV Box, Mac, Windows e celular): ao conectar e a cada mudança vão onde parou em filmes e episódios, títulos favoritos, canais favoritos, os dois endereços das listas (vale o escolhido por último; quem nunca escolheu fica com o do outro aparelho) e as listas adicionadas por link (união; a que veio de arquivo fica só no aparelho). |

**Saimo Connect 2** (TV Box 3.2.1+): o estado enviado ao celular traz `versaoConnect: 2`,
`recursos` (o que esta TV sabe fazer), `fontes` [{rotulo, detalhe}] e `fonteAtual`,
`faixas` {audio, legendas, semLegenda}, `favorito` e `timer` (minutos). Comandos novos:
`{t:"fonte", indice}` (sem `indice`, o `delta` de antes), `{t:"faixa", tipo:"audio"|"legenda", indice}`
(-1 desliga a legenda), `{t:"favorito"}`, `{t:"anterior"}`, `{t:"timer", min}` (0 desliga) e
`{t:"abrir", tela}` (inicio, aovivo, ondemand, eventos, radios, busca, ajustes, perfis). Lado da
TV em `Connect.kt` e `ConnectFaixas.kt`; o celular mostra só o que vier em `recursos`.


## Telemetria por amostra

O monitor é cobrado por pedido, então só uma fatia fixa dos aparelhos fala com
ele (`Amostra`, em `Telemetria.kt`): FNV-1a 32 bits do `deviceId` em
minúsculas, dentro quando `hash % 10000 < amostraPct * 100` — a mesma conta do
`worker.js`. O percentual (padrão 5) vem de `/telemetria.json` (arquivo
estático, grátis), relido no máximo uma vez por dia e guardado; o `hello`
também pode atualizá-lo. Fora da amostra não sai hello, batida nem evento —
só `crash`. Dentro, batidas fora do relógio (pausa, troca de título, parada)
saem no máximo uma a cada 30 s; a última, ao ir para segundo plano, sempre.
A lista de servidores desligados (`/v1/fontes`) vale uma hora e fica guardada
entre aberturas; a agenda do monitor (`/v1/eventos`) só é pedida com a tela de
Eventos aberta, a cada 3 min (na hora ao abrir, se a guardada tem mais de
1 min). Teste: `AmostraTest`.

## Som no celular (Saimo Connect)

O celular conectado pode tocar o som de uma tela (ou das duas) junto com a
imagem da TV. Os dois abrem o canal cada um por conta própria, então precisam
de uma régua comum (`Sincronia`): a hora real do trecho quando a lista traz
`EXT-X-PROGRAM-DATE-TIME` ou é DASH; a régua contínua do proxy (abaixo)
quando não traz; e a posição no filme no VOD.

- `GET /hls?u=<lista>&r=<referer>&ua=<agente>` (`ConnectHls`): a TV baixa a
  lista com os cabeçalhos certos e devolve com endereços absolutos. Os
  pedaços o celular busca direto na origem.
- `Historico`: muitos canais guardam só 10 a 15 s na lista, e a TV costuma
  tocar mais atrás que isso; o trecho que ela mostrava já tinha saído da lista
  quando o celular pedia, e ele ficava pulando sem nunca chegar (som mudo).
  A TV lembra os trechos dos últimos 2 minutos e devolve a lista estendida.
  Sem marca de horário no canal, escreve uma régua contínua pela duração real
  de cada trecho (EXTINF), ancorada no relógio; listas de outros celulares ou
  de outra qualidade do mesmo canal reaproveitam a mesma âncora. A TV converte
  a própria posição (trecho que toca e quanto já tocou dele, contando para
  trás quando está antes do começo da lista) para essa régua.
- O `pong` devolve o `c0` do celular, que mede a ida e volta.
- Com o som no celular ligado, a TV manda a cada segundo
  `{t:"pos", wall, screens:[{idx, st, playing}]}`.

Medido no emulador (TV + tablet): fica dentro de ±40 ms por minutos seguidos,
com ou sem marca de horário no canal.

## Versões

Build com Gradle 9.8, Android Gradle Plugin 9.4 (Kotlin embutido, 2.4) e
Android 37. Player Media3 1.11, imagens Coil 3.6, rede OkHttp 5.5 com
DNS-over-HTTPS.

## Compilar

SDK, Gradle e emuladores ficam no SSD
(`/Volumes/SSD 1TB/DEV/AndroidDev`, com links em `~/Library/Android/sdk`).

```bash
export ANDROID_HOME="/Volumes/SSD 1TB/DEV/AndroidDev/sdk" JAVA_HOME=/opt/homebrew/opt/openjdk@17
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

O APK de release (R8, recursos enxugados, assinado com a chave da pasta
`chaves`) é montado pelo `release.sh` do SaimoPlayer, que publica todos os apps
juntos.

## Testes

```bash
gradle testDebugUnitTest
```

## Verificar

Cada mudança é conferida em emulador, não só compilada:

- **SaimoTV** — Google TV, API 34, 2 GB.
- **SaimoATV** — Android TV clássico, API 31, 1 GB: o "TV Box fraco". Sem swap,
  ele é mais severo que um aparelho real; app pesado de terceiros (YouTube,
  WebView) morre ali.

```bash
emulator -avd SaimoATV -no-snapshot-save
adb shell am start -a android.intent.action.VIEW -d "saimo://canal?n=Band"
```

## Canais e ícones

```bash
# (a lista de reserva embutida foi removida: o app não traz listas)
python3 scripts/gen_icons.py     # ícone (legado e em camadas) e banner a partir da arte do Mac, com folga para o Fire TV
```

## QR Code (3.5.4)

`QrCodeGerador.kt` (QR da Conta Saimo e dos Add-ons) gerava QR que nenhum leitor aceitava: o polinômio de Reed-Solomon tinha um termo a mais e era lido ao contrário, e da versão 7 em diante o alinhamento sobre a linha de tempo não era desenhado. Conferido com o leitor do macOS (CoreImage) e o zbar nas versões 1 a 10; `QrCodeGeradorTest` usa o vetor da norma ("HELLO WORLD" 1-M).

## Perfis, Kids e controle parental (3.2.0)

Contrato comum dos apps: `SaimoPlayer/docs/perfis.md`. Até 10 perfis, cada um com avatar (21, de
`SaimoPlayer/docs/avatares`), os seus favoritos, onde parou e recentes; listas, fontes e ajustes valem
para o aparelho todo. O perfil principal usa os dados de antes (ninguém perde nada ao atualizar).
Com 2 ou mais perfis o app abre em "Quem está assistindo?". Perfil Kids: só filmes e séries com
classificação até a faixa etária escolhida (`idadeMax`: Livre, 10, 12, 14 ou 16; padrão 12; sem
classificação, escondido), nada adulto, sem addons; sair dele, gerenciar perfis e abrir os Ajustes
pedem o código de 4 dígitos. PIN opcional em qualquer perfil (3.5.7, inclusive o principal): pede o
PIN para entrar, editar e apagar; tirar o PIN é editar (pede o atual). O `codigo` é SHA-256 de
`saimo-kids:<id>:<PIN>` (o PIN em si não é guardado), viaja na sincronia com o perfil, junto de
`idadeMax` no Kids; Kids sem `codigo` não existe. Controle
parental visível no fim dos Ajustes, discreto: senha padrão 0000, trocável; no Kids nunca libera.

Aqui: `Perfis.kt` (arquivos de preferências `nome@id`), `PerfisActivity.kt` (telas), `Kids.kt` (filtro em `Vod`/`Destaques` e a senha em `Parental`), `CaixaDeCodigo.kt`; o avatar fica no lugar do ícone do menu. A sincronia (`SincroniaConnect.kt`) leva `perfis` e `perfisRemovidos`.

## Brilho do app, timer e teclado

- **Brilho do app** (`Camada.kt`, Ajustes > Brilho do app e Saimo Connect): véu preto por cima de
  todas as telas, 0 a 100 (100 = normal). Em até 5% a tela está apagada e qualquer botão (menos o
  volume) só traz o brilho de volta, em 1,5 s; a tecla não chega ao app.
- **Timer** (`TimerDeSono.kt`): fecha o app (não desliga a TV); enquanto ligado, "Fecha em N min"
  pequeno no canto superior direito.
- **Teclado do Saimo** (`TecladoSaimo.kt`): os campos de texto abrem um teclado próprio, escuro e
  igual em todo aparelho (o do sistema de algumas TV Box, como Xiaomi, não digitava letras ou abria
  com texto branco no fundo branco). "Teclado do aparelho" continua à mão. As janelas usam sempre
  tema escuro (`Theme_Material_Dialog_Alert`), nunca o do aparelho.

## Filmes e séries das listas

`Classificar.kt` + `AcervoLista.kt`: cada item de uma lista M3U/Xtream vira canal, filme ou
episódio (`SaimoPlayer/docs/listas-m3u.md`, teste `ClassificarTest`). A lista é lida em fluxo e os
itens vão para arquivos temporários por letra; o acervo é montado uma letra por vez (uma lista de
300 mil itens cabe numa TV Box de 1 GB) em `minhas_listas/<id>-acervo/`, e o `Vod` lê junto do
publicado. O On Demand não refaz a página ao voltar de um filme (só o "continuar assistindo").

## Conta Saimo (opcional)

Ajustes > Conta Saimo mostra o QR e o código (o celular ou o site logado aprova) e tem "Entrar com e-mail e senha" pelo teclado do Saimo. Logado: sincronizar agora e sair. Código em `Conta.kt` e `ContaTela.kt`; sincroniza pelo pacote do Connect (`SincroniaConnect`). O build de depuração usa o servidor local (`http://10.0.2.2:8787`); o de produção, `https://conta.saimo-tv.com.br`. Contrato: SaimoPlayer/docs/conta.md. Sem conta, nada muda.

Ao receber: série sem ano entra no nome que já existe aqui ("Dark (2017)"), letra vazia vira a do acervo e o favorito sem ano casa com o de mesmo título. Quando a sincronia termina com o Início aberto, as fileiras se refazem (`EscolhaActivity` assina `Conta`).

Remoções (3.3.3): o que sai do Continuar assistindo, dos favoritos e das Minhas listas é anotado em `Remocoes.kt` (arquivo de perfil `remocoes`) e viaja no pacote, para a sincronia não trazer de volta (regras em SaimoPlayer/docs/perfis.md). Uma sincronia é um pedido só (PUT com mudança, GET sem), no máximo um envio a cada 2 min. O QR para de perguntar quando o código vence e espera o OK em "Gerar novo código".

## Recursos pessoais (3.1.1)

- Estatísticas em Ajustes, botão de velocidade e "Marcar como visto" no player.
- Filtro de país na grade, aviso de episódio novo (séries favoritas), cor e posição da legenda.

## Ajustes da 3.3.4

- **On Demand com cache**: `Destaques` abre com a cópia em disco (qualquer idade) e a página confere a novidade por trás (`Destaques.novidades`), remontando só se o arquivo mudou.

## Fontes só das listas (22/11/2026)

Filmes e séries só têm as fontes que vêm das listas colocadas pela pessoa (como no Mac). `Resolvedor404.fontes` não busca mais nada por conta própria e devolve vazio: antes consultava FenixFlix, Magnetflix, FrostStream, Hollymovies, a cadeia RedeFlix e uma Nixplay fixa pelo número do TMDB (chegou a mostrar 15 fontes, uma delas um filme adulto no lugar do título). Novelinhas não mudam.

## 3.5.7 — vídeo 4K/HDR no celular

O celular fica sempre em SDR (`CorDoVideo`): tela HDR de celular ligava o modo HDR da janela e o sistema escurecia o resto da tela e mudava as cores a cada troca de faixa. O decodificador converte HDR para SDR em qualquer tela (`SaimoRenderersFactory`, Android 13+) e, no Android 15+, a janela pede folga HDR 1.0 (`setDesiredHdrHeadroom`), então mesmo o decodificador que ignora a conversão sai em SDR pelo sistema. O TV Box continua em modo HDR quando a TV aceita. O APK do celular foi trocado no release v3.5.7 (mesma versão).

## Fontes 4K e ordem igual ao Mac

`Vod` lê `marcas.txt` do acervo (endereço `base:id` + qualidade): em cada versão a fonte 4K vai primeiro (4K, FHD/HDR, sem marca, HD, SD; ordem do catálogo entre iguais) e o player mostra "Fonte N · 4K". O Upscaling (shader CAS) existe no TV Box e no celular: vídeo que já é 4K (largura ≥ 3800 ou altura ≥ 2100) não recebe o shader nem o selo, e HDR/BT.2020 também fica de fora (no celular o decodificador converte HDR para SDR, mas o formato ainda diz HDR; o shader lia os quadros SDR como HDR e escurecia/arroxeava a imagem).

## Licença

Código aberto sob a licença MIT (arquivo `LICENSE`). Bibliotecas de terceiros seguem as licenças delas.


## Build da loja (Google Play) — celular

`./gradlew bundleCelularLoja` gera o AAB da Play (tipo de build `loja`, `BuildConfig.LOJA = true`).
Diferenças do APK direto:

- sem a permissão `REQUEST_INSTALL_PACKAGES` e sem oferta de atualização por APK (a Play atualiza);
- sem **Apoie** (Pix), **Addons** (Stremio), **Debrid** e sem os **endereços prontos das listas do Saimo**:
  o app só toca o que a pessoa colocar (link M3U, Xtream ou arquivo), como os outros players de IPTV.

Ainda manual antes de enviar: assinar com a chave de upload (`chaves/saimo-cell-play.p12`), política de
privacidade (URL), formulário de Segurança dos dados (a conta Saimo guarda e-mail e progresso cifrados),
classificação de conteúdo, e a descrição da loja sem prometer canais, filmes ou séries prontos.

## 3.5.0 (em preparo, sem release)

- **Brilho** nas opções do canal ao vivo (segurar o OK), no player de filmes e séries e no player do
  celular (`Brilho.kt`: camada escura sobre a janela; vale também na TV, que não deixa mexer na luz).
- **Assistidos**: filtro no On Demand (TV Box: botão ao lado dos filtros; celular: engrenagem > Filtrar).
- **Coleção** (3.5.11): botão na grade do On Demand (TV Box e celular) com franquias (Marvel, DC, Star Wars...), estúdios e canais (Pixar, Netflix, HBO...) e temas, cada um com o grupo e quantos títulos a grade tem. Dados do `colecoes.txt` do catálogo (`ColecoesVod.kt`).
  Desde a 3.5.12 os **filtros são globais**: a fileira **Filtrar o acervo** fica no alto do On Demand (TV Box: botões compactos, `Inicio.Tipo.FILTRO`, `item_filtro.xml`; celular: cartões em `AbaVod.filtros`) com Todo o acervo, Tipo, Gênero, Ano, Idade, Nota, País, Coleção, Assistidos e Ordem. Cada um abre a grade do acervo inteiro (`GradeActivity.TUDO`, filmes e séries juntos, com o filtro novo **Tipo**) já com o menu daquele filtro aberto (`abrirComFiltro`); em Filmes e Séries a fileira abre a grade do tipo. A conta dos filtros da grade roda fora da thread da tela (`GradeActivity.filtrar`, com 37 mil títulos ela engasgava a TV Box) e o foco volta à primeira capa depois da passada de layout. Testado em emulador Android TV 12 com 2 GB (os 10 filtros pelo controle, 15 ciclos guia/troca de canal: sem ANR, sem quadro pulado, memória estável).
  Desde a 3.5.12 também à vista: fileira **Coleções** logo abaixo das Categorias no On Demand do TV Box (e em Filmes e Séries) e do celular (`AbaVod`, mesmos `ColecoesVod.resumos`), um cartão por coleção com colagem dos mais populares e quantos títulos tem; o cartão abre a grade da coleção (`GradeActivity.COLECAO`, filmes e séries juntos). O menu da grade conta as coleções com uma consulta por título, fora da thread da tela (título × coleção na thread principal travava a TV Box e o Android fechava a grade).
- Segurar o OK no canal abre as opções mesmo em controles que só repetem a tecla.
- Busca: a lista de resultados não é mais compartilhada com o adaptador (travava e voltava à tela inicial).
- Fora da tela o filme/canal não toca mais (sessão de mídia solta no `onStop`).
- Sincronia de conta: addons que chegam sem manifesto (ou que o aparelho não entende) são instalados
  pelo endereço, em vez de ficarem de fora.

## 3.5.3 (em preparo)

- Add-on removido não volta mais pela Conta Saimo: o servidor guarda `addonsRemovidos`
  (`[{url, em}]`) e o add-on só reaparece se foi adicionado depois da remoção.
  `AddonsStore` anota a remoção e manda no pacote da sincronia.
- Celular: botão **x** (e toque longo) nos cartões de Continuar assistindo; capas dos
  favoritos não se fundem mais quando duas séries têm o mesmo nome; o Continuar mostra
  até 40 títulos e não descarta mais título com `|d` no nome.
- Celular: sem a logo grande no topo do player (fica só o nome).
- Capas: `fichas.txt` sem a linha `capa:` usa a base do TMDB.
- Eventos: filtro por esporte e por campeonato (`FiltroEventos`; o esporte sai do nome do
  campeonato e dos times, o resto é futebol). TV Box: fileiras embaixo dos jogos; celular: pílulas no topo.
- TV Box: sinopse cortada em 4 linhas ganha foco; OK abre o texto inteiro com rolagem.
- `LembrancaDoTitulo`: versão (dub/leg), fonte do add-on e id do add-on (kitsu:…) por título;
  o Continuar volta legendado e com a fonte do add-on.

## 3.5.2

- Celular: segurar um canal abre as opções — **Trancar canal** (só abre com a senha
  do controle parental, padrão 0000; vale também ao trocar de canal no player e nos
  Eventos) e **Ocultar canal** (some da lista e dos favoritos; volta em Mais > Canais
  ocultos). Por perfil, em `CanaisDaPessoa`.
- Celular: barra de navegação some nos players de filme/série e ao vivo (e volta a
  sumir depois de diálogos).
- Celular: pílulas de categoria não ficam mais achatadas depois de abrir um jogo
  (RecyclerView sem cache de medida).
- Celular: capa dos favoritos pelo nome com ano.
- Saimo Connect com TVs LG/Samsung: LG também pela porta 3001 (wss) e Samsung pela
  8002 (wss), para TVs de sistema novo.
- Add-ons na sincronia: lê e grava os nomes de campo de todos os apps; add-on sem
  manifesto é instalado pelo endereço.

## Tipo e nome do acervo na sincronia e nos favoritos (3.5.11)
`Generos.tipoCerto(título, série)`: se só há ficha do outro tipo com esse nome, vale o outro. Usado ao receber onde parou (filme que o Roku mandava como série "T1 E1"; os que já tinham entrado são convertidos em filme em `SincroniaConnect.aplicarDoPerfil`) e favoritos. `VodFavoritos.casar` troca o favorito pelo nome e tipo do acervo (ex.: "Como Eu Conheci Sua Mãe (2005)" × acervo sem ano), no TV Box (grade e Início) e no celular: o favorito vindo de outro aparelho não abria a ficha, embora a busca achasse.

## Filtro Origem (3.5.13)

Na grade do acervo e na fileira "Filtrar o acervo" do On Demand (TV Box e celular), **Origem** separa o
que a pessoa colocou: Tudo, Saimo (acervo publicado, se ligado), cada lista dela com filmes/séries e cada
addon ativo. Lista e Saimo filtram pela origem guardada em cada entrada do índice (`Vod.Entrada.origem`:
"saimo" ou "lista:<id>", lido do `busca.txt` de cada origem). Addon mostra o catálogo dele
(`AddonsService.itensDoAddon`, até 12 catálogos × 100 títulos, sem repetir). Só aparece com alguma lista
com acervo ou addon ativo. Conferido no emulador de Android TV com uma lista de teste de 4 filmes.


## Favoritos e Continuar resistem à troca de fontes (17/12)

- Favoritos e "Continue assistindo" reencontram o título no acervo de hoje (id do TMDB, depois nome normalizado): mudar fonte, letra ou grafia não quebra mais o atalho.

## Série "sem fonte" no TV Box (17/12)

`Vod.episodios` usava só a cópia em disco do pedaço de episódios (conferida por trás a cada 6 h). Com a cópia velha, ou um download que falhou, a série era achada e vinha sem episódio algum: o TV Box mostrava "sem fonte" e o celular, com cópia mais nova, tocava. Agora, achando a série e nenhum episódio, baixa de novo a letra e o pedaço sem passar pelo disco.

**The Boys (17/12):** dois defeitos no mesmo caminho. (1) `Vod.episodios` não carregava a lista de servidores antes de montar os links "servidor:id"; abrindo direto do Continuar/Favoritos/Connect (índice ainda não lido, comum no TV Box que perde o processo) os episódios só com esse formato sumiam. Agora carrega as bases primeiro, como `filmesBruto` já fazia. (2) `gavetaDaLetra` tirava "The/O/A" e mandava "The Boys" para a letra B; o catálogo usa a primeira letra do nome (T). Agora igual ao gerador.

## Tempo de uso total da conta (17/12)

`Estatisticas` ganhou o contador do aparelho (todos os perfis) que viaja no pacote da conta (`uso`); o total mostrado soma todos os aparelhos. Ao vivo também conta (TV Box e celular; o filme já contava no PlayerActivity).

## Canais regionais (17/12)
Modo Agrupar (padrão) / Todos / Escolher para Globo, SBT, Record e Band. Contrato: SaimoPlayer/docs/canais-regionais.md.

## Rádios: filtros
A lista `radios.txt` agora vem como `nome|endereço|logo|estilo|uf`. A tela de rádios filtra por estilo (15 estilos) e por estado, com fileiras "Rádios de <UF>"; sem as colunas novas, o estilo sai do nome da rádio.
