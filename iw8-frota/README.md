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

Todas as cores e a fonte do site estão em `web/tokens.css`. No app, em
`app/src/main/res/values/colors.xml` e no topo de `MainActivity.kt`.
Para aplicar o design system IW8 2027, basta trocar esses valores.
