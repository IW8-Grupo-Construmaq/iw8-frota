# IW8 Frota — controle de viagens dos caminhões

Sistema da IW8 Construmaq para registrar as viagens dos caminhões, com GPS e
tempo parado em cada lugar.

| Parte | Onde fica | O que faz |
|---|---|---|
| **App do motorista** (`app/`) | Celular Android | Grava o GPS com a tela bloqueada e envia ao banco pelo 4G/Wi-Fi |
| **Site do escritório** (`web/`) | Vercel | Lista de viagens, mapa, paradas, cadastros, exportação para Excel |
| **Banco e regras** (`supabase/`) | Supabase (projeto `iw8-frota`, São Paulo) | Dados, login, regras de acesso, cálculo das paradas |

## Como o app é gerado

A cada alteração na pasta `app/`, o GitHub compila o app sozinho (aba **Actions → Gerar APK**).
Com os dois segredos abaixo cadastrados, o APK é assinado e publicado para os motoristas
baixarem pelo QR code da aba **App do motorista** do site.

Segredos (repositório → Settings → Secrets and variables → Actions → New repository secret):

- `KEYSTORE_PASSWORD` — senha da chave de assinatura (`app/iw8-frota.jks.b64`).
- `APK_UPLOAD_TOKEN` — token que autoriza publicar o APK no Supabase.

O resumo da última compilação fica no ramo `resultado-build`, arquivo `RESULTADO.md`.

**Não troque a chave de assinatura** depois que o app estiver instalado: um app assinado com
outra chave não instala por cima, e o motorista perderia viagens ainda não enviadas.
Mantenha este repositório **privado**.

## Regras importantes

- Motorista entra no app com **usuário + PIN** (cadastrados no site, aba Acessos).
- Parada = ficar pelo menos 5 min num raio de 150 m (ajustável no site, aba Ajustes).
- Campos corrigidos pelo escritório não são sobrescritos pelo celular.
- Viagens excluídas podem ser restauradas (filtro “Mostrar excluídas”).

## Visual

Site e app seguem o **design system IW8** (repositório `iw8-design-systen`), tema claro:
paleta fechada de 5 cores, Archivo (títulos e texto) e JetBrains Mono (dados), canto vivo,
texto sempre preto sobre laranja.

- Site: cores e fontes em `web/tokens.css` (copiadas de `tokens/` do design system).
- App: cores no topo de `MainActivity.kt` e em `res/values/colors.xml`; fontes em
  `app/src/main/assets/fonts` (licença OFL); logotipo em `res/drawable/logotipo.xml`.

## Ramos e prévias

- `main` = oficial: publica o site e o app para todos.
- Qualquer outro ramo gera só uma **prévia**: o site ganha um endereço de teste na Vercel e o
  app é compilado sem ser publicado (baixe em Actions → Gerar APK → Artifacts). O resumo vai
  para o ramo `resultado-build-<nome-do-ramo>`.
