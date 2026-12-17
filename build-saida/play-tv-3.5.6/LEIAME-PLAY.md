# Saimo TV para TV Box/Android TV na Google Play (3.5.6)

Pacote: `SaimoTV-TVBox-3.5.6-play.aab` (branch `loja-tvbox`, `./gradlew bundleTvLoja`)
- id `com.saimo.tv` (o mesmo cadastro do app de celular), versão 1030506 (3.5.6), Android 7+ (minSdk 24, exigência da Proteção Automática)
- assinado com a chave de upload (SHA-256 6C:8B:0D:16:…)
- exige `android.software.leanback`, não exige tela de toque, banner 320x180, `LEANBACK_LAUNCHER`
- sem `REQUEST_INSTALL_PACKAGES`, sem atualização por fora, sem Apoie, addons, Debrid, endereços do
  Saimo e Eventos; binários alinhados a 16 KB

## Onde subir (Play Console > Saimo TV)

1. Testar e lançar > Configurações avançadas > Formatos > **Adicionar formato: Android TV**, com
   **faixa dedicada** (a TV tem lançamentos e revisão próprios; o celular não muda).
2. Concordar com os requisitos de qualidade do Android TV.
3. Na faixa de Android TV (primeiro teste interno/fechado, depois produção): criar versão, enviar
   o AAB, notas da versão abaixo.
4. Página da loja > Android TV: **banner** `banner-tv-1280x720.png` e as **capturas** de `capturas/`
   (1920x1080, mínimo 1, até 8).

## Acesso ao app (para o revisor) — Política > Conteúdo do app > Acesso ao app

"Todas as funcionalidades estão disponíveis sem restrições de acesso" NÃO basta: o app vem vazio.
Marcar "Todas ou algumas funcionalidades são restritas" e adicionar instrução:

> O Saimo TV é um player: não traz conteúdo. Para testar, abra o app, escolha "Entrar sem login",
> clique em "Adicionar lista (M3U ou usuário e senha)" e cole o link
> https://saimo-tv.com.br/demo.m3u (vídeos de licença aberta: Big Buck Bunny, Tears of Steel e
> exemplos da Apple e da Akamai). Depois, Ao vivo ou Início > escolher o vídeo. Tudo funciona pelo
> controle remoto (setas, OK e Voltar).

## Notas da versão (pt-BR)

```
<pt-BR>
Saimo TV para Android TV e Google TV: o seu player de listas M3U e Xtream no controle remoto.
- Lista de canais na lateral, guia de programação, favoritos e perfis.
- Continuar assistindo na tela inicial da TV e busca por voz do sistema.
- Conta Saimo opcional: leve favoritos e onde parou entre TV e celular.
</pt-BR>
```

## Descrição para a página da loja (se pedir texto de TV; vale para o app todo)

O Saimo TV é um player de vídeo para as listas que você mesmo adiciona: link M3U, lista com
usuário e senha (Xtream) ou arquivo. O app não vende, não inclui e não indica canais, filmes ou
séries: você usa o conteúdo a que já tem acesso.

- Feito para o controle remoto da TV, sem mouse e sem toque
- Lista de canais na lateral sem parar o vídeo, guia de programação (EPG da sua lista)
- Favoritos, perfis (até 10) e controle parental com senha
- Continuar assistindo na tela inicial do Android TV e busca por voz
- Legendas com tamanho, cor e posição ajustáveis
- Conta Saimo opcional para levar favoritos e onde parou para o celular

## Checagem antes de enviar

- [ ] Segurança dos dados: o app envia estatísticas de uso anônimas (Ajustes > Sistema > dados de
      uso, pode desligar) e, com a Conta Saimo, e-mail e progresso. Igual ao celular.
- [ ] Classificação de conteúdo: a mesma do celular (o app tem controle parental e trava de adulto).
- [ ] Política de privacidade: https://saimo-tv.com.br/privacidade
- [ ] Capturas sem logos de terceiros (as de `capturas/` usam só os vídeos de demonstração).
