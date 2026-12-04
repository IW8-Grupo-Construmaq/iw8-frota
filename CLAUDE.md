# IW8 Frota — instruções para o Claude Code

Sistema de viagens dos caminhões da IW8 Construmaq. Tudo fica em `iw8-frota/`:

| Pasta | O que é | Como publica |
|---|---|---|
| `iw8-frota/web/` | Site do escritório: HTML + JS puro, sem build (`index.html`, `app.js`, `tokens.css`, `config.js`) | Push no `main` → GitHub Actions publica na Vercel |
| `iw8-frota/app/` | App Android do motorista: Kotlin, telas montadas em código (sem XML de layout, sem bibliotecas de UI) | Push no `main` → GitHub Actions gera o APK, assina e publica no Supabase |
| `iw8-frota/supabase/` | Migrações SQL e funções do servidor (Edge Functions) | **Aplicadas pelo Claude do chat, não pelo Claude Code** |

O plano em andamento está em `docs/plano-v4.md`. Leia antes de começar qualquer fase.

## Regras de trabalho

1. **Nunca faça push no `main`.** Trabalhe num ramo (`fase-N-nome`). Qualquer ramo gera prévia:
   o site ganha um endereço de teste na Vercel e o app vira um APK de teste em
   Actions → Gerar APK → Artifacts. A dona do projeto revisa e só então junta no `main`.
2. **Não altere o banco.** O esquema já está aplicado no Supabase e descrito em
   `docs/plano-v4.md` (seção "Contrato do banco"). Se faltar algo no banco, não contorne:
   escreva o pedido em `docs/pedidos-banco.md` e avise.
3. **Compatibilidade:** há celulares com versões antigas do app. Nunca remova nem renomeie
   campos que o app envia hoje (`sincronizar_viagem`); só acrescente.
4. **Erros de compilação do app:** não há Android SDK local. Depois do push, leia o arquivo
   `RESULTADO.md` do ramo `resultado-build-<seu-ramo>` (`git fetch origin resultado-build-<ramo>`).
5. Textos da interface em **português do Brasil**, curtos e diretos. Sem emoji.

## Visual: design system IW8 (repositório `IW8-Grupo-Construmaq/iw8-design-systen`)

- Tema **claro**: fundo `#F2F1EE`, cards `#FAF9F7`, bordas `#D3D1C8`. Chumbo `#2E3134` só no topo,
  cabeçalhos de tabela e blocos de destaque. Nunca `#FFFFFF`.
- Paleta fechada: laranja `#F25C05`, chumbo, preto `#141516`, cinza `#6E7377`, branco técnico.
  **Sem verde, azul ou amarelo.** Estados: `✓` (ok), `✕` (erro/excluído), laranja (atenção/em andamento),
  vermelho `#B4282D`/`#E5484D` só para erro.
- **Texto sobre laranja é sempre preto.**
- Fontes: Archivo (títulos condensados em CAIXA ALTA, texto corrido) e JetBrains Mono
  (dados, números, rótulos, botões). Site: Google Fonts; app: `app/src/main/assets/fonts`.
- Canto vivo (raio 0), sem sombra, sem gradiente. Filete laranja de 3px: um destaque por tela.
- Site: use sempre as variáveis de `web/tokens.css`. App: as cores no topo de `MainActivity.kt`.

## Conexão com o banco

- Site: `supabase-js` (CDN) com a chave pública de `web/config.js`; o login define o que cada um vê.
- App: chamadas REST em `Sync.kt` (`chamar(...)`), token do login do motorista.
- Funções do servidor: `POST {SUPABASE_URL}/functions/v1/<nome>` com `Authorization: Bearer <token do login>`.
