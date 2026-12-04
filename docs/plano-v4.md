# Plano v4 — Rotas, viagens programadas e histórico

Versão de 04/12/2026. Divisão do trabalho:

- **Claude do chat** (já feito): banco, regras de acesso, funções do servidor, testes do banco,
  simulação do app. Também revisa cada fase lendo o ramo no GitHub.
- **Claude Code** (você, nas fases 1 a 7): site e app, um ramo por fase.
- **Maria**: cola o prompt de cada fase, testa a prévia, aprova e junta no `main`.

Ordem obrigatória: site antes do app (o app depende de rotas, locais e programações cadastrados
no site). As fases 1–5 podem ir ao ar uma a uma; as fases 6 e 7 vão juntas.

---

## 1. Decisões já tomadas

| Tema | Decisão |
|---|---|
| Tempo estimado das rotas | Estimativa **gratuita** (OSRM / OpenStreetMap), tempo de **carro**. Mostrar como "≈ 2h10 (estimativa)". Trocar pelo Google no futuro muda só a função `estimar-rota`. |
| Origem/destino/paradas no app | Escolher da lista de **Locais**; se não achar, digitar ("Outro local"). Só dá para salvar como rota quando todos os pontos são Locais. |
| Veículo na viagem | O motorista **escolhe o veículo** ao iniciar. Os veículos associados a ele aparecem primeiro e o último usado já vem marcado. O KM inicial sugerido é o último KM do veículo. |
| Motoristas × veículos | Associação **muitos para muitos** (um motorista pode ter vários veículos e vice-versa), editada no site. |
| Programada só para veículo | Aparece para **todos os motoristas associados** àquele veículo; o primeiro que iniciar fica com ela. |
| Programada para motorista + veículo | Só aquele motorista vê; o veículo vem fixo. |
| Ida e volta | Uma única viagem, com marca "ida e volta". Só quando a rota tem exatamente 2 locais. O KM final cobre os dois trechos. |
| Notas fiscais | Lista de números (0 ou mais), não obrigatória. |
| Data da programada | Data obrigatória, hora opcional. |
| KM | Inicial e final **sempre obrigatórios no app**. O escritório não lança KM nem horários: "+ Nova viagem" no site cria uma viagem programada (correção de 04/12). |
| "Pontos gravados" | São as posições de GPS registradas (uma a cada poucos segundos), não KM. **Trocar por "KM pelo GPS"**: a distância percorrida calculada pelo trajeto. |
| "Paradas" | Daqui em diante, **"Paradas"** = pontos planejados do roteiro (entre origem e destino). As paradas detectadas pelo GPS passam a se chamar **"Tempo parado"** (lista "Onde o caminhão ficou parado"). |
| Campo "Carga" | Sai dos formulários novos (não estava na lista). A coluna continua no banco para as viagens antigas. **Confirmado pela Maria (04/12/2026).** Site: removido. App: tirar da tela na próxima fase do app (o campo continua sendo enviado, por compatibilidade). |
| Popup de instruções | Guardado no perfil (`perfis.ocultar_instrucoes`), vale em qualquer computador. Reabrir pelo menu. |

---

## 2. Contrato do banco (já aplicado no Supabase)

Migrações em `iw8-frota/supabase/migrations/`. Tudo abaixo já existe e foi testado.

### Tabelas novas e colunas novas

| Tabela | Campos | Quem lê / escreve |
|---|---|---|
| `locais` (+) | `link_maps text`, `ativo bool` | todos leem; escritório escreve. **Não apagar local usado em rota** (o banco recusa): oferecer "Desativar". |
| `perfis` (+) | `ocultar_instrucoes bool` | escritório |
| `veiculo_motoristas` | `veiculo_id`, `motorista_id` (chave dupla) | todos leem; escritório escreve |
| `rotas` | `id, nome, observacoes, duracao_s, distancia_m, estimado_em, estimativa_fonte, ativo, criado_por, criado_em` (duração e distância **só da ida**) | todos leem; escritório escreve (use `salvar_rota`) |
| `rota_locais` | `rota_id, ordem (0..n), local_id` | idem |
| `rota_veiculos` | `rota_id, veiculo_id` — vazio = qualquer veículo | idem |
| `programacoes` | `id, data, hora, motorista_id, veiculo_id, rota_id, itinerario, ida_volta, nfs text[], observacoes, status ('aberta','em_andamento','concluida','cancelada'), viagem_id, criado_por, criado_em` | escritório tudo; motorista vê só as **abertas** destinadas a ele ou a um veículo associado |
| `viagens` (+) | `rota_id, programacao_id, itinerario jsonb, ida_volta bool, nfs text[]` | como antes |
| `km_ajustes` | `id, veiculo_id, km, data, motivo, autor_id, autor (preenchido sozinho), criado_em` | só escritório |

**`itinerario`** (viagens e programações) = lista ordenada de pontos:
`[{"local_id": "uuid ou null", "nome": "Pátio IW8", "lat": -23.5, "lon": -46.6}, ...]`.
Ponto digitado livremente tem `local_id`, `lat` e `lon` nulos. `origem` e `destino` continuam
existindo e são preenchidos com o primeiro e o último nome do itinerário.

Regras que o banco garante (e o site deve explicar bem quando acontecerem):
- programação precisa de motorista **ou** veículo, e de 2+ pontos;
- `ida_volta` só com exatamente 2 pontos;
- programação com rota preenche o itinerário sozinha (cópia: mudar a rota depois não altera programações já feitas);
- veículo fora da lista `rota_veiculos` da rota → erro "Este veículo não está autorizado para esta rota.";
- NFs repetidas ou vazias são removidas.

### Funções (RPC: `sb.rpc(nome, args)`)

| Função | Para quê | Retorno |
|---|---|---|
| `salvar_rota(p_id uuid\|null, p_nome, p_locais uuid[], p_veiculos uuid[], p_obs)` | Cria (p_id null) ou edita rota com pontos e veículos, de uma vez. Se os pontos mudarem, a estimativa é zerada. | `uuid` da rota |
| `itinerario_da_rota(p_rota)` | Itinerário pronto de uma rota | `jsonb` |
| `veiculos_do_motorista()` | **App:** veículos ativos com `km_atual` e `associado` (associados primeiro) | tabela |
| `sincronizar_viagem(v, pts)` | **App:** envia viagem + pontos de GPS (ver abaixo) | `{id, ok, aviso}` |

### Visões para histórico (consultar como tabela: `sb.from('veiculos_resumo').select()`)

| Visão | Colunas |
|---|---|
| `veiculos_resumo` | tudo de `veiculos` + `km_atual, km_atualizado_em, viagens_30d, km_30d, em_viagem, motoristas text[]` |
| `veiculo_historico` | por veículo, em ordem de data: `tipo ('viagem'\|'ajuste'), ref, quando, km_inicial, km, quem, descricao, km_anterior, diferenca, km_rodados` |
| `motoristas_resumo` | `id, nome, usuario, ativo, viagens, viagens_30d, km_total, km_30d, horas_total, horas_parado, ultima_viagem, em_viagem, veiculos text[]` |

`diferenca` = KM inicial da viagem menos o KM anterior registrado para o veículo.
**Positivo** = o veículo rodou sem registro no app; **negativo** = provável erro de digitação.
Zero = tudo certo.

### Funções do servidor (`POST /functions/v1/<nome>`, só escritório)

| Nome | Corpo | Resposta |
|---|---|---|
| `resolver-local` | `{"link": "<link do Google Maps ou 'lat, lon'>"}` | `{lat, lon, nome, precisao ('pino'\|'centro_do_mapa'), link}` ou `{erro}` |
| `estimar-rota` | `{"rota_id": "uuid"}` | `{ok, duracao_s, distancia_m, fonte}` (já grava na rota) ou `{erro}` |

`resolver-local` aceita links completos, links curtos (`maps.app.goo.gl/...`) e `lat, lon` digitado.
Link só com endereço de busca (sem coordenadas) volta com erro explicando como copiar o link do alfinete.
Quando `precisao = 'centro_do_mapa'`, avisar: "Coordenada aproximada (centro do mapa). Confira no mapa."

### Sincronização do app — campos novos em `v` (todos opcionais)

```json
{
  "id": "a3f...", "kmInicial": 152340, "kmFinal": null, "inicio": 1796390000000,
  "fim": 0, "status": "em_andamento", "notas": "Observações", "atualizadoEm": 1796390000000,
  "veiculoId": "uuid",
  "programacaoId": "uuid ou ausente",
  "itinerario": [{"localId": "uuid"}, {"nome": "Obra X (digitado)"}],
  "idaVolta": false,
  "nfs": ["12345", "12346"],
  "salvarRota": "Nome da rota (só se o motorista marcou 'Salvar como rota')"
}
```

- Com `programacaoId`, o banco usa o roteiro, NFs e ida/volta **da programação** (o escritório manda) e liga a programação à viagem.
- `aviso` na resposta (mostrar ao motorista uma vez, sem bloquear):
  - `programacao_ja_iniciada` → "Outro motorista já iniciou esta viagem programada. A sua foi registrada como viagem avulsa."
  - `programacao_cancelada` → "O escritório cancelou esta programação. A viagem foi registrada como avulsa."
  - `programacao_de_outro` → mesmo texto do anterior, trocando por "não está mais destinada a você".
  - `rota_nao_salva_locais_livres` → "A rota não foi salva porque há locais digitados. Peça ao escritório para cadastrá-los."
- Leitura para o app (REST, com o token do motorista):
  - `GET /rest/v1/rpc/veiculos_do_motorista` (POST com `{}` também funciona)
  - `GET /rest/v1/locais?ativo=eq.true&select=id,nome,lat,lon&order=nome`
  - `GET /rest/v1/programacoes?status=eq.aberta&select=*,rotas(nome),veiculos(placa)&order=data,hora`

---

## 3. Fases

Cada fase: crie o ramo, implemente, faça push, confira a prévia, e só então passe para a próxima.
Os prompts abaixo são para colar no Claude Code.

### Fase 1 — Site: menu, Usuários, instruções  (ramo `fase-1-menu-usuarios`)

> Leia CLAUDE.md e docs/plano-v4.md. Implemente a Fase 1 no site (`iw8-frota/web`):
> 1. **Menu sem rolagem.** Abas: VIAGENS · PROGRAMADAS · ROTAS · LOCAIS · VEÍCULOS · USUÁRIOS, e um botão de engrenagem com submenu (App do motorista, Ajustes, Instruções). Nada de barra de rolagem horizontal em nenhuma largura: abaixo de ~1100px as abas viram um botão "MENU" que abre uma lista vertical. As abas PROGRAMADAS e ROTAS podem mostrar "em breve" até as fases 3 e 4.
> 2. **"Acessos" vira "Usuários"** (aba, títulos e textos). Na tabela, para motoristas, mostrar os veículos associados (de `veiculo_motoristas`) e um botão "Veículos" que abre um modal com caixas de seleção para associar/desassociar.
> 3. **Botão COPIAR** sempre que um PIN aparecer (cadastro e "Novo PIN"): copia "Usuário: x · PIN: 123456" com `navigator.clipboard`, mostra "Copiado" por 2s; se a cópia falhar, seleciona o texto.
> 4. **Popup de instruções** ao entrar, se `perfis.ocultar_instrucoes` for falso: passos numerados (1 Cadastre LOCAIS, 2 Cadastre ROTAS, 3 Cadastre VEÍCULOS, 4 Cadastre MOTORISTAS, e o fecho "Programe uma VIAGEM!"), cada passo com botão que leva à aba. Caixa "Não mostrar novamente" grava `ocultar_instrucoes = true` no próprio perfil. Reabrir pelo menu engrenagem → Instruções.
> Siga o design system descrito no CLAUDE.md. Não mexa no app nem no banco.

**Aceite:** nenhuma rolagem horizontal de 360px a 1920px; PIN copiado cola certo no WhatsApp; popup some para sempre ao marcar a caixa e volta pelo menu.

### Fase 2 — Site: Locais com link do Google Maps  (ramo `fase-2-locais`)

> Implemente a Fase 2 de docs/plano-v4.md na aba LOCAIS do site:
> 1. Formulário: Nome, **Link do Google Maps** (campo principal) e Raio. Ao colar o link (evento paste/blur), chamar a função `resolver-local`; preencher latitude e longitude (campos visíveis, editáveis, em mono) e sugerir o nome se vier vazio. Mostrar o aviso de "coordenada aproximada" quando `precisao = 'centro_do_mapa'`. Guardar o link em `link_maps`.
> 2. Editar um local (hoje só dá para excluir). Mostrar um mini mapa (Leaflet, já usado no site) com o alfinete e o raio.
> 3. Excluir: se o banco recusar por estar em rota, oferecer "Desativar" (`ativo = false`). Locais inativos aparecem esmaecidos com filtro "Mostrar inativos".
> 4. Link "Abrir no Google Maps" em cada local.

**Aceite:** link longo, link curto `maps.app.goo.gl` e "-23.5, -46.6" funcionam; link de busca por endereço mostra a explicação.

### Fase 3 — Site: Rotas  (ramo `fase-3-rotas`)

> Implemente a Fase 3 de docs/plano-v4.md: aba ROTAS.
> 1. Lista: nome, sequência de locais ("Pátio → Cliente A → Cliente B"), distância e tempo estimados ("≈ 2h10 · 145 km", estimativa), veículos autorizados (placas ou "Todos"), botões Editar, Google Maps, Desativar.
> 2. Formulário de rota: nome, locais em ordem (escolher de uma lista com busca; botões subir/descer/remover; "+ Adicionar local"; mínimo 2), veículos autorizados (caixas de seleção; nenhuma marcada = todos), observações. Salvar com `salvar_rota`. Depois de salvar, chamar `estimar-rota` e atualizar a linha; se a estimativa falhar, mostrar "sem estimativa" com botão "Calcular de novo".
> 3. **Exportar para o Google Maps:** `https://www.google.com/maps/dir/?api=1&origin=LAT,LON&destination=LAT,LON&waypoints=LAT,LON|LAT,LON&travelmode=driving`. Se tiver mais de 9 paradas intermediárias, avisar que o Google Maps pode cortar algumas.
> 4. Mini mapa com os locais numerados e uma linha reta entre eles (sem traçado de ruas).

**Aceite:** criar rota de 3 locais, reordenar, ver a estimativa, abrir no Google Maps com os pontos na ordem.

### Fase 4 — Site: viagens programadas e nova viagem  (ramo `fase-4-programadas`)

> Implemente a Fase 4 de docs/plano-v4.md.
> 1. Aba **PROGRAMADAS**: filtro por período e status (padrão: abertas de hoje em diante + atrasadas). Linhas: data/hora, rota ou roteiro, motorista e/ou veículo, NFs, status (ABERTA, EM ANDAMENTO, CONCLUÍDA, CANCELADA, e etiqueta "ATRASADA" para abertas com data passada). Ações: Editar (só aberta), Cancelar (só aberta), Ver viagem (quando houver `viagem_id`).
> 2. Botão "**+ Programar viagem**": Data (obrigatória), Hora (opcional), Destinar a: Motorista e/ou Veículo (ao menos um; ao escolher motorista, listar primeiro os veículos associados a ele), Rota (lista) **ou** montar roteiro na hora (locais em ordem, como na fase 3), "Ida e volta" (só habilita com exatamente 2 pontos), NFs (campo que vira etiquetas ao digitar Enter ou vírgula), Observações. Inserir em `programacoes`; tratar a mensagem de veículo não autorizado.
> 3. "**+ Nova viagem**" (lançamento manual, já existe): passar a usar o mesmo formulário de roteiro + veículo + ida/volta + NFs + observações + KM inicial e final (obrigatórios), com caixa "Salvar este roteiro como rota" (cria pela `salvar_rota` antes e grava `rota_id`).
> 4. Aba VIAGENS: mostrar o veículo, a rota e uma etiqueta "PROGRAMADA" quando `programacao_id` existir. No detalhe: roteiro planejado (lista e alfinetes numerados no mapa, em cinza, além do trajeto de GPS em laranja), NFs, ida/volta. Renomear a seção de paradas detectadas para "**Tempo parado**" ("Onde o caminhão ficou parado").
> 5. Indicadores da aba VIAGENS: manter os quatro atuais e acrescentar "Programadas abertas" (clique leva à aba PROGRAMADAS).

**Aceite:** programar para veículo sem motorista; programar com veículo não autorizado mostra o erro; atrasada aparece destacada; manual sem KM final não salva.

### Fase 5 — Site: histórico de veículos e motoristas  (ramo `fase-5-historico`)

> Implemente a Fase 5 de docs/plano-v4.md.
> 1. Aba VEÍCULOS lê `veiculos_resumo`: placa, descrição, **KM atual** (e data), viagens e KM nos últimos 30 dias, motoristas associados, etiqueta "EM VIAGEM". Clique abre a **ficha do veículo**:
>    - cabeçalho com KM atual grande (mono) e botão "**Ajustar KM**" (modal: KM, data/hora, motivo obrigatório; grava em `km_ajustes`);
>    - motoristas associados (editar com caixas de seleção);
>    - linha do tempo de `veiculo_historico` (mais recente primeiro): data, tipo (VIAGEM / AJUSTE), motorista ou autor, descrição, KM inicial → KM final, KM rodados, e a coluna **Diferença**: zero não mostra nada; positivo em laranja "+5 km sem registro"; negativo em vermelho "−12 km: conferir digitação";
>    - exportar a linha do tempo para Excel (CSV, como as exportações atuais).
> 2. Aba USUÁRIOS: para motoristas, clique abre a **ficha do motorista** com `motoristas_resumo` (viagens, KM total e em 30 dias, horas em viagem, horas paradas, última viagem, veículos) e a lista das viagens dele (mesmas colunas da aba VIAGENS) com exportação.

**Aceite:** um ajuste manual aparece na linha do tempo e vira o KM atual; uma viagem com KM inicial maior que o último KM mostra a diferença em laranja.

### Fase 6 — App: dados e sincronização  (ramo `fase-6-7-app`)

> Implemente a Fase 6 de docs/plano-v4.md no app (`iw8-frota/app`), sem mudar telas ainda:
> 1. `Dados.kt`: versão 3 do SQLite (migração sem perder viagens) com, na viagem: `veiculoId`, `programacaoId`, `itinerario` (JSON), `idaVolta`, `nfs` (JSON), `salvarRota`, `revisada` (bool). Tabelas de cache: `cache_veiculos`, `cache_locais`, `cache_programacoes` (guardar o JSON cru e a data da última atualização).
> 2. `Viagem.json()`: enviar os campos novos com os nomes do contrato (`veiculoId`, `programacaoId`, `itinerario` como `[{"localId"}|{"nome"}]`, `idaVolta`, `nfs`, `salvarRota`). Não remover nenhum campo atual.
> 3. `Sync.kt`: ao abrir o app e a cada sincronização com internet, baixar veículos (`veiculos_do_motorista`), locais e programações abertas para o cache. Ler `aviso` da resposta de `sincronizar_viagem` e guardar para mostrar uma vez.
> 4. Calcular "KM pelo GPS" localmente (soma das distâncias entre pontos com precisão ≤ 100 m, ignorando saltos > 160 km/h), para a tela de viagem.

### Fase 7 — App: telas novas  (mesmo ramo `fase-6-7-app`)

> Implemente a Fase 7 de docs/plano-v4.md. Mantenha o login como está.
> 1. **Início:** botão grande "**+ NOVA VIAGEM**". Ao tocar, duas opções: "**Inserir viagem**" e "**Viagens programadas (N)**" (N = abertas no cache; mostrar "atualizado às HH:MM" e avisar se estiver offline).
> 2. **Inserir viagem:** Veículo (lista: associados primeiro, último usado marcado; "Outro veículo" mostra os demais) → Origem e Destino (escolher Local com busca, ou "Outro local" para digitar) → "**+ Adicionar parada**" (entre origem e destino, com remover/subir/descer) → "Ida e volta" (só aparece com exatamente 2 pontos) → NFs (opcional, várias) → Observações → **KM inicial** (obrigatório; já preenchido com o KM atual do veículo, editável; se diferente, mostrar "Último KM registrado: X") → caixa "Salvar como rota" + nome (só habilitada se todos os pontos forem Locais) → **INICIAR**.
> 3. **Viagens programadas:** lista do cache ordenada por data (HOJE, ATRASADA, data futura), com roteiro, veículo, NFs e observações. Tocar abre: resumo + veículo (fixo se a programação tem veículo; senão escolher) + **KM inicial** → **INICIAR**. Data futura pede confirmação.
> 4. **Viagem em andamento:** como hoje, trocando "Pontos gravados" por "**KM pelo GPS**"; mostrar o roteiro (origem → paradas → destino, "+ volta" quando ida e volta) e o veículo.
> 5. **Encerrar:** botão ENCERRAR pede o **KM final** (obrigatório, ≥ KM inicial) → **tela de revisão** com tudo (veículo, roteiro, NFs, observações, KM inicial, KM final, KM rodados, KM pelo GPS, duração) e dois botões: **CONFIRMAR** (conclui e envia) e **EDITAR** (volta para os campos, depois revisão de novo). Se KM rodados e KM pelo GPS diferirem muito (mais de 30%), mostrar um aviso para conferir, sem bloquear.
> 6. Mostrar os `aviso`s do servidor uma vez, num bloco laranja com texto preto.
> 7. Funciona sem internet: listas do cache; viagem fica guardada e é enviada depois (como hoje).

**Aceite (APK de teste):** iniciar programada sem internet e enviar depois; inserir viagem com local digitado e ver o aviso da rota; encerrar → revisão → editar KM → confirmar; aparecer no site com veículo, roteiro e NFs.

### Fase 8 — Fechamento (Claude do chat + Maria)

- Atualizar a simulação do app para o fluxo novo.
- Teste de campo com um motorista: 1 viagem programada e 1 inserida, com parada de 10 minutos.
- Pedir aos motoristas para atualizar o app (o QR do site). Versões antigas continuam enviando, mas sem veículo nem roteiro.

---

## 4. Gaps e pontos de atenção

1. **Celulares com app antigo:** as viagens chegam sem veículo, então não entram no histórico de KM do veículo. O escritório pode preencher o veículo pelo site (o detalhe da viagem já permite editar). Futuro: avisar no app que há versão nova.
2. **Estimativa gratuita:** é tempo de carro e o servidor público do OSRM não tem garantia de disponibilidade. Por isso a estimativa é calculada uma vez e gravada na rota, com botão para recalcular.
3. **Link do Google Maps só com endereço** não traz coordenadas. A orientação é usar o link do alfinete (Compartilhar → Copiar link).
4. **Limite do Google Maps:** links de rota com mais de 9 paradas intermediárias podem ser cortados no celular.
5. **Conflito na programada para veículo:** se dois motoristas iniciarem a mesma programada sem internet, o segundo vira viagem avulsa (com aviso). Nada se perde.
6. **Rota muda depois de programada:** a programação guarda uma cópia do roteiro, então não muda. Isso é intencional.
7. **KM inicial diferente do último KM do veículo:** o app avisa, mas não bloqueia. O histórico mostra a diferença para o escritório investigar.
8. **Plano gratuito da Vercel** (uso pessoal/não comercial): continua pendente de avaliação.
9. **Campo "Carga"**: sai dos formulários. Confirmado; no site já saiu, no app sai na próxima fase do app.

## 5. Teste final (checklist)

- [ ] Cadastrar 3 locais por link (longo, curto, coordenadas)
- [ ] Criar rota com 3 locais e 1 veículo autorizado; estimativa aparece; abre no Google Maps
- [ ] Associar motorista ao veículo
- [ ] Programar viagem para o veículo (sem motorista)
- [ ] No app: a programada aparece; iniciar sem internet; ligar internet; aparece no site como EM ANDAMENTO
- [ ] Encerrar: KM final → revisão → editar → confirmar
- [ ] Ficha do veículo: viagem na linha do tempo, KM atual atualizado
- [ ] Ajuste manual de KM aparece e vira o KM atual
- [ ] Inserir viagem no app com 1 local digitado + salvar rota → aviso de rota não salva
- [ ] Ficha do motorista com os totais certos
