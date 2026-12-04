-- =====================================================================
-- IW8 Frota v4 — rotas, viagens programadas, veículos × motoristas,
-- histórico de KM. Migração ADITIVA: o app 3.0.103 e o site atual
-- continuam funcionando sem mudança.
-- =====================================================================

-- 1. Locais: link do Google Maps de onde saíram as coordenadas; desativar em vez de apagar.
alter table public.locais add column if not exists link_maps text not null default '';
alter table public.locais add column if not exists ativo boolean not null default true;

-- 2. Perfis: popup de instruções do site ("não mostrar novamente").
alter table public.perfis add column if not exists ocultar_instrucoes boolean not null default false;

-- 3. Quais motoristas usam quais veículos (muitos para muitos).
create table public.veiculo_motoristas (
  veiculo_id   uuid not null references public.veiculos(id) on delete cascade,
  motorista_id uuid not null references public.perfis(id) on delete cascade,
  criado_em    timestamptz not null default now(),
  primary key (veiculo_id, motorista_id)
);
create index veiculo_motoristas_motorista on public.veiculo_motoristas (motorista_id);

-- 4. Rotas: sequência ordenada de 2+ locais, veículos autorizados e estimativa de tempo/distância.
create table public.rotas (
  id                uuid primary key default gen_random_uuid(),
  nome              text not null check (length(trim(nome)) > 0),
  observacoes       text not null default '',
  duracao_s         integer check (duracao_s >= 0),      -- só ida
  distancia_m       integer check (distancia_m >= 0),    -- só ida
  estimado_em       timestamptz,
  estimativa_fonte  text,                                -- 'osrm' (gratuita); 'google' no futuro
  ativo             boolean not null default true,
  criado_por        uuid references public.perfis(id) default auth.uid(),
  criado_em         timestamptz not null default now()
);
create table public.rota_locais (
  rota_id  uuid not null references public.rotas(id) on delete cascade,
  ordem    smallint not null check (ordem >= 0),
  local_id uuid not null references public.locais(id),   -- sem cascade: local em uso não pode ser apagado
  primary key (rota_id, ordem)
);
create index rota_locais_local on public.rota_locais (local_id);
create table public.rota_veiculos (
  rota_id    uuid not null references public.rotas(id) on delete cascade,
  veiculo_id uuid not null references public.veiculos(id) on delete cascade,
  primary key (rota_id, veiculo_id)
);
create index rota_veiculos_veiculo on public.rota_veiculos (veiculo_id);

-- 5. Viagens programadas pelo escritório. Viram uma viagem real quando o motorista inicia.
--    itinerario = cópia dos pontos no momento da programação: [{local_id, nome, lat, lon}, ...]
create table public.programacoes (
  id           uuid primary key default gen_random_uuid(),
  data         date not null,
  hora         time,
  motorista_id uuid references public.perfis(id),
  veiculo_id   uuid references public.veiculos(id),
  rota_id      uuid references public.rotas(id) on delete set null,
  itinerario   jsonb not null default '[]'::jsonb check (jsonb_typeof(itinerario) = 'array'),
  ida_volta    boolean not null default false,
  nfs          text[] not null default '{}',
  observacoes  text not null default '',
  status       text not null default 'aberta' check (status in ('aberta', 'em_andamento', 'concluida', 'cancelada')),
  viagem_id    text references public.viagens(id) on delete set null,
  criado_por   uuid references public.perfis(id) default auth.uid(),
  criado_em    timestamptz not null default now(),
  constraint programacao_destinatario check (motorista_id is not null or veiculo_id is not null),
  constraint programacao_pontos check (jsonb_array_length(itinerario) >= 2),
  constraint programacao_ida_volta check (not ida_volta or jsonb_array_length(itinerario) = 2)
);
create index programacoes_abertas on public.programacoes (data) where status = 'aberta';
create index programacoes_motorista on public.programacoes (motorista_id);
create index programacoes_veiculo on public.programacoes (veiculo_id);

-- 6. Viagens: rota, programação, itinerário, ida e volta, notas fiscais.
alter table public.viagens
  add column rota_id        uuid references public.rotas(id) on delete set null,
  add column programacao_id uuid references public.programacoes(id) on delete set null,
  add column itinerario     jsonb not null default '[]'::jsonb check (jsonb_typeof(itinerario) = 'array'),
  add column ida_volta      boolean not null default false,
  add column nfs            text[] not null default '{}';
alter table public.viagens add constraint viagem_ida_volta check (not ida_volta or jsonb_array_length(itinerario) = 2);
create index viagens_veiculo on public.viagens (veiculo_id, fim);
create index viagens_motorista on public.viagens (motorista_id, inicio);

-- 7. Ajustes manuais de quilometragem (troca de painel, uso sem app, correção).
create table public.km_ajustes (
  id         uuid primary key default gen_random_uuid(),
  veiculo_id uuid not null references public.veiculos(id) on delete cascade,
  km         numeric not null check (km >= 0),
  data       timestamptz not null default now(),
  motivo     text not null check (length(trim(motivo)) > 0),
  autor_id   uuid references public.perfis(id) default auth.uid(),
  autor      text not null default '',
  criado_em  timestamptz not null default now()
);
create index km_ajustes_veiculo on public.km_ajustes (veiculo_id, data);

-- =====================================================================
-- Funções auxiliares
-- =====================================================================

-- Pontos de uma rota, na ordem, no formato do itinerário.
create function public.itinerario_da_rota(p_rota uuid) returns jsonb
language sql stable security definer set search_path = '' as $$
  select coalesce(jsonb_agg(jsonb_build_object('local_id', l.id, 'nome', l.nome, 'lat', l.lat, 'lon', l.lon) order by rl.ordem), '[]'::jsonb)
    from public.rota_locais rl join public.locais l on l.id = rl.local_id
   where rl.rota_id = p_rota
$$;

-- Limpa um itinerário vindo do celular ou do site: local cadastrado → dados do cadastro;
-- texto livre → só o nome (sem coordenadas). Aceita localId ou local_id.
create function public.normalizar_itinerario(p jsonb) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare r jsonb := '[]'::jsonb; e jsonb; lid uuid; l public.locais; nome text;
begin
  if p is null or jsonb_typeof(p) <> 'array' then return '[]'::jsonb; end if;
  for e in select x from jsonb_array_elements(p) x limit 30 loop
    lid := null;
    begin lid := coalesce(e ->> 'local_id', e ->> 'localId')::uuid; exception when others then lid := null; end;
    if lid is not null then
      select * into l from public.locais where id = lid;
      if found then
        r := r || jsonb_build_array(jsonb_build_object('local_id', l.id, 'nome', l.nome, 'lat', l.lat, 'lon', l.lon));
        continue;
      end if;
    end if;
    nome := left(trim(coalesce(e ->> 'nome', '')), 120);
    if nome <> '' then
      r := r || jsonb_build_array(jsonb_build_object('local_id', null, 'nome', nome, 'lat', null, 'lon', null));
    end if;
  end loop;
  return r;
end $$;

-- Programação: copia o itinerário da rota e confere se o veículo pode fazer a rota.
create function public.programacao_antes() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.rota_id is not null and (tg_op = 'INSERT' or new.rota_id is distinct from old.rota_id)
     and jsonb_array_length(new.itinerario) = 0 then
    new.itinerario := public.itinerario_da_rota(new.rota_id);
  end if;
  if new.rota_id is not null and new.veiculo_id is not null
     and exists (select 1 from public.rota_veiculos where rota_id = new.rota_id)
     and not exists (select 1 from public.rota_veiculos where rota_id = new.rota_id and veiculo_id = new.veiculo_id) then
    raise exception 'Este veículo não está autorizado para esta rota.' using errcode = '23514';
  end if;
  new.nfs := array(select distinct trim(x) from unnest(new.nfs) x where trim(x) <> '');
  return new;
end $$;
create trigger programacoes_antes before insert or update on public.programacoes
  for each row execute function public.programacao_antes();

-- Ajuste de KM: grava o nome de quem fez.
create function public.km_ajuste_autor() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  new.autor_id := auth.uid();
  new.autor := coalesce((select nome from public.perfis where id = auth.uid()), '');
  return new;
end $$;
create trigger km_ajustes_autor before insert on public.km_ajustes
  for each row execute function public.km_ajuste_autor();

-- O escritório corrigiu um campo? O celular não sobrescreve. Agora inclui os campos novos.
create or replace function public.marcar_edicao_escritorio() returns trigger
language plpgsql security definer set search_path = '' as $function$
declare ed text[] := new.editado_escritorio;
begin
  if not public.eh_escritorio() then return new; end if;
  if new.motorista  is distinct from old.motorista  then ed := array_append(ed, 'motorista');  end if;
  if new.origem     is distinct from old.origem     then ed := array_append(ed, 'origem');     end if;
  if new.destino    is distinct from old.destino    then ed := array_append(ed, 'destino');    end if;
  if new.carga      is distinct from old.carga      then ed := array_append(ed, 'carga');      end if;
  if new.notas      is distinct from old.notas      then ed := array_append(ed, 'notas');      end if;
  if new.km_inicial is distinct from old.km_inicial then ed := array_append(ed, 'km_inicial'); end if;
  if new.km_final   is distinct from old.km_final   then ed := array_append(ed, 'km_final');   end if;
  if new.inicio     is distinct from old.inicio     then ed := array_append(ed, 'inicio');     end if;
  if new.fim        is distinct from old.fim        then ed := array_append(ed, 'fim');        end if;
  if new.status     is distinct from old.status     then ed := array_append(ed, 'status');     end if;
  if new.veiculo_id is distinct from old.veiculo_id then ed := array_append(ed, 'veiculo_id'); end if;
  if new.itinerario is distinct from old.itinerario then ed := array_append(ed, 'itinerario'); end if;
  if new.ida_volta  is distinct from old.ida_volta  then ed := array_append(ed, 'ida_volta');  end if;
  if new.nfs        is distinct from old.nfs        then ed := array_append(ed, 'nfs');        end if;
  new.editado_escritorio := array(select distinct x from unnest(ed) x order by x);
  return new;
end $function$;

-- Salvar rota pelo site, de uma vez: pontos e veículos autorizados. Mudou os pontos → estimativa zera.
create function public.salvar_rota(p_id uuid, p_nome text, p_locais uuid[], p_veiculos uuid[] default '{}', p_obs text default '')
returns uuid language plpgsql security definer set search_path = '' as $$
declare rid uuid := p_id; antes uuid[];
begin
  if not public.eh_escritorio() then raise exception 'acesso negado' using errcode = '42501'; end if;
  if coalesce(array_length(p_locais, 1), 0) < 2 then raise exception 'A rota precisa de pelo menos dois locais.' using errcode = '22023'; end if;
  if exists (select 1 from unnest(p_locais) x where not exists (select 1 from public.locais l where l.id = x)) then
    raise exception 'Local inexistente na rota.' using errcode = '22023';
  end if;
  if rid is null then
    insert into public.rotas (nome, observacoes) values (trim(p_nome), coalesce(p_obs, '')) returning id into rid;
  else
    select array_agg(local_id order by ordem) into antes from public.rota_locais where rota_id = rid;
    update public.rotas set nome = trim(p_nome), observacoes = coalesce(p_obs, '') where id = rid;
    if not found then raise exception 'Rota não encontrada.' using errcode = '22023'; end if;
    if antes is distinct from p_locais then
      update public.rotas set duracao_s = null, distancia_m = null, estimado_em = null, estimativa_fonte = null where id = rid;
    end if;
    delete from public.rota_locais where rota_id = rid;
    delete from public.rota_veiculos where rota_id = rid;
  end if;
  insert into public.rota_locais (rota_id, ordem, local_id)
    select rid, (o - 1)::smallint, x from unnest(p_locais) with ordinality as t(x, o);
  insert into public.rota_veiculos (rota_id, veiculo_id)
    select distinct rid, x from unnest(coalesce(p_veiculos, '{}')) x;
  return rid;
end $$;

-- =====================================================================
-- Histórico (views com as regras de acesso de quem consulta)
-- =====================================================================

-- Eventos de KM de cada veículo: viagens concluídas e ajustes manuais.
create view public.veiculo_km_eventos with (security_invoker = true) as
  select v.veiculo_id, 'viagem'::text as tipo, v.id as ref, coalesce(v.fim, v.inicio) as quando,
         v.km_inicial, v.km_final as km, v.motorista as quem,
         (v.origem || ' → ' || v.destino) as descricao
    from public.viagens v
   where v.veiculo_id is not null and v.excluida_em is null and v.status = 'concluida'
  union all
  select a.veiculo_id, 'ajuste', a.id::text, a.data, null, a.km, a.autor, a.motivo
    from public.km_ajustes a;

-- Linha do tempo com "diferenca": KM inicial da viagem menos o KM anterior.
-- Diferente de zero = uso sem registro (positivo) ou erro de digitação (negativo).
create view public.veiculo_historico with (security_invoker = true) as
  select e.*,
         lag(e.km) over w as km_anterior,
         case when e.tipo = 'viagem' and lag(e.km) over w is not null then e.km_inicial - lag(e.km) over w end as diferenca,
         case when e.tipo = 'viagem' then e.km - e.km_inicial end as km_rodados
    from public.veiculo_km_eventos e
  window w as (partition by e.veiculo_id order by e.quando, e.tipo);

create view public.veiculos_resumo with (security_invoker = true) as
  select v.*,
         ult.km as km_atual, ult.quando as km_atualizado_em,
         (select count(*) from public.viagens x where x.veiculo_id = v.id and x.excluida_em is null
            and x.status = 'concluida' and x.fim > now() - interval '30 days') as viagens_30d,
         (select coalesce(sum(x.km_final - x.km_inicial), 0) from public.viagens x where x.veiculo_id = v.id
            and x.excluida_em is null and x.status = 'concluida' and x.fim > now() - interval '30 days') as km_30d,
         exists (select 1 from public.viagens x where x.veiculo_id = v.id and x.status = 'em_andamento' and x.excluida_em is null) as em_viagem,
         coalesce((select array_agg(p.nome order by p.nome) from public.veiculo_motoristas vm
                    join public.perfis p on p.id = vm.motorista_id where vm.veiculo_id = v.id), '{}') as motoristas
    from public.veiculos v
    left join lateral (select h.km, h.quando from public.veiculo_km_eventos h
                        where h.veiculo_id = v.id and h.km is not null order by h.quando desc limit 1) ult on true;

create view public.motoristas_resumo with (security_invoker = true) as
  select p.id, p.nome, p.usuario, p.ativo,
         count(x.id) filter (where x.status = 'concluida') as viagens,
         count(x.id) filter (where x.status = 'concluida' and x.fim > now() - interval '30 days') as viagens_30d,
         coalesce(sum(x.km_final - x.km_inicial) filter (where x.status = 'concluida'), 0) as km_total,
         coalesce(sum(x.km_final - x.km_inicial) filter (where x.status = 'concluida' and x.fim > now() - interval '30 days'), 0) as km_30d,
         round(coalesce(sum(extract(epoch from x.fim - x.inicio) / 3600) filter (where x.status = 'concluida'), 0)::numeric, 1) as horas_total,
         round(coalesce(sum(x.minutos_parado) filter (where x.status = 'concluida'), 0) / 60, 1) as horas_parado,
         max(x.inicio) as ultima_viagem,
         bool_or(x.status = 'em_andamento') as em_viagem,
         coalesce((select array_agg(v.placa order by v.placa) from public.veiculo_motoristas vm
                    join public.veiculos v on v.id = vm.veiculo_id where vm.motorista_id = p.id), '{}') as veiculos
    from public.perfis p
    left join public.viagens x on x.motorista_id = p.id and x.excluida_em is null
   where p.papel = 'motorista'
   group by p.id;

-- Para o app: veículos ativos com o último KM conhecido; os associados ao motorista vêm primeiro.
create function public.veiculos_do_motorista()
returns table (id uuid, placa text, descricao text, km_atual numeric, associado boolean)
language sql stable security definer set search_path = '' as $$
  select v.id, v.placa, v.descricao,
         (select h.km from public.veiculo_km_eventos h where h.veiculo_id = v.id and h.km is not null
           order by h.quando desc limit 1),
         exists (select 1 from public.veiculo_motoristas vm where vm.veiculo_id = v.id and vm.motorista_id = auth.uid())
    from public.veiculos v
   where v.ativo and public.papel_atual() is not null
   order by 5 desc, v.placa
$$;

-- =====================================================================
-- Sincronização do celular v2 (compatível com o app 3.0.103)
-- Chaves novas, todas opcionais: veiculoId, programacaoId, itinerario,
-- idaVolta, nfs, salvarRota (nome da rota a criar a partir do itinerário).
-- =====================================================================
create or replace function public.sincronizar_viagem(v jsonb, pts jsonb default '[]'::jsonb)
returns jsonb language plpgsql security definer set search_path = '' as $function$
declare
  uid uuid := auth.uid();
  v_papel text; v_nome text;
  ex public.viagens;
  pr public.programacoes;
  vid text := v ->> 'id';
  ed text[];
  v_fim timestamptz;
  v_status text;
  v_vei uuid; v_prog uuid; v_rota uuid;
  v_itin jsonb; v_iv boolean; v_nfs text[];
  v_origem text; v_destino text;
  aviso text := null;
begin
  select p.papel, p.nome into v_papel, v_nome from public.perfis p where p.id = uid and p.ativo;
  if v_papel is distinct from 'motorista' then
    raise exception 'acesso negado' using errcode = '42501';
  end if;
  if vid is null or vid !~ '^[A-Za-z0-9_-]{1,64}$' then
    raise exception 'id de viagem inválido' using errcode = '22023';
  end if;
  v_fim := case when coalesce((v ->> 'fim')::bigint, 0) > 0 then to_timestamp((v ->> 'fim')::float8 / 1000) end;
  v_status := case when v ->> 'status' = 'concluida' then 'concluida' else 'em_andamento' end;

  -- campos novos (opcionais)
  begin v_vei := (v ->> 'veiculoId')::uuid; exception when others then v_vei := null; end;
  if v_vei is not null and not exists (select 1 from public.veiculos where id = v_vei) then v_vei := null; end if;
  begin v_prog := (v ->> 'programacaoId')::uuid; exception when others then v_prog := null; end;
  v_itin := public.normalizar_itinerario(v -> 'itinerario');
  v_iv := coalesce((v ->> 'idaVolta')::boolean, false) and jsonb_array_length(v_itin) = 2;
  v_nfs := case when jsonb_typeof(v -> 'nfs') = 'array'
                then array(select distinct left(trim(x), 60) from jsonb_array_elements_text(v -> 'nfs') x where trim(x) <> '')
                else '{}' end;

  -- viagem programada: o escritório manda no roteiro
  if v_prog is not null then
    select * into pr from public.programacoes where id = v_prog for update;
    if not found then
      v_prog := null;
    elsif pr.viagem_id is not null and pr.viagem_id <> vid then
      aviso := 'programacao_ja_iniciada'; v_prog := null;
    elsif pr.status = 'cancelada' then
      aviso := 'programacao_cancelada'; v_prog := null;
    elsif not (pr.motorista_id = uid
               or (pr.motorista_id is null and exists (select 1 from public.veiculo_motoristas vm
                    where vm.veiculo_id = pr.veiculo_id and vm.motorista_id = uid))) then
      aviso := 'programacao_de_outro'; v_prog := null;
    else
      v_itin := pr.itinerario; v_iv := pr.ida_volta; v_nfs := pr.nfs; v_rota := pr.rota_id;
      v_vei := coalesce(pr.veiculo_id, v_vei);
    end if;
  end if;

  if jsonb_array_length(v_itin) >= 2 then
    v_origem := v_itin -> 0 ->> 'nome';
    v_destino := v_itin -> -1 ->> 'nome';
  end if;

  select * into ex from public.viagens where id = vid for update;
  if found then
    if ex.motorista_id is distinct from uid then
      raise exception 'viagem de outro motorista' using errcode = '42501';
    end if;
    if ex.excluida_em is not null then
      return jsonb_build_object('id', vid, 'ok', true, 'excluida', true);
    end if;
    ed := ex.editado_escritorio;
    update public.viagens set
      origem     = case when 'origem'     = any(ed) then origem     else coalesce(v_origem, v ->> 'origem', '') end,
      destino    = case when 'destino'    = any(ed) then destino    else coalesce(v_destino, v ->> 'destino', '') end,
      carga      = case when 'carga'      = any(ed) then carga      else coalesce(v ->> 'carga', '') end,
      notas      = case when 'notas'      = any(ed) then notas      else coalesce(v ->> 'notas', '') end,
      km_inicial = case when 'km_inicial' = any(ed) then km_inicial else (v ->> 'kmInicial')::numeric end,
      km_final   = case when 'km_final'   = any(ed) then km_final   else (v ->> 'kmFinal')::numeric end,
      fim        = case when 'fim'        = any(ed) then fim        else v_fim end,
      status     = case when 'status'     = any(ed) then status     else v_status end,
      veiculo_id = case when 'veiculo_id' = any(ed) or v_vei is null then veiculo_id else v_vei end,
      itinerario = case when 'itinerario' = any(ed) or jsonb_array_length(v_itin) = 0 then itinerario else v_itin end,
      ida_volta  = case when 'ida_volta'  = any(ed) or v ->> 'idaVolta' is null and v_prog is null then ida_volta else v_iv end,
      nfs        = case when 'nfs'        = any(ed) or (v -> 'nfs' is null and v_prog is null) then nfs else v_nfs end,
      programacao_id = coalesce(v_prog, programacao_id),
      rota_id    = coalesce(rota_id, v_rota),
      atualizado_em_cel = greatest(atualizado_em_cel, coalesce((v ->> 'atualizadoEm')::bigint, 0)),
      recebido_em = now()
    where id = vid;
  else
    insert into public.viagens (id, motorista_id, motorista, origem, destino, carga, notas,
                                km_inicial, km_final, inicio, fim, status, fonte, atualizado_em_cel,
                                veiculo_id, programacao_id, rota_id, itinerario, ida_volta, nfs)
    values (vid, uid, v_nome, coalesce(v_origem, v ->> 'origem', ''), coalesce(v_destino, v ->> 'destino', ''),
            coalesce(v ->> 'carga', ''), coalesce(v ->> 'notas', ''),
            (v ->> 'kmInicial')::numeric, (v ->> 'kmFinal')::numeric,
            to_timestamp((v ->> 'inicio')::float8 / 1000), v_fim, v_status, 'celular',
            coalesce((v ->> 'atualizadoEm')::bigint, 0),
            v_vei, v_prog, v_rota, v_itin, v_iv, v_nfs);
  end if;

  -- a programação passa a apontar para esta viagem e acompanha o status dela
  if v_prog is not null then
    update public.programacoes
       set viagem_id = vid,
           status = case when (select status from public.viagens where id = vid) = 'concluida' then 'concluida' else 'em_andamento' end
     where id = v_prog;
  end if;
  update public.programacoes set status = 'concluida'
   where viagem_id = vid and status = 'em_andamento'
     and (select status from public.viagens where id = vid) = 'concluida';

  -- "salvar como rota": só quando todos os pontos são locais cadastrados
  if coalesce(trim(v ->> 'salvarRota'), '') <> ''
     and (select rota_id from public.viagens where id = vid) is null then
    select itinerario into v_itin from public.viagens where id = vid;
    if jsonb_array_length(v_itin) >= 2
       and not exists (select 1 from jsonb_array_elements(v_itin) e where e ->> 'local_id' is null) then
      insert into public.rotas (nome, criado_por) values (left(trim(v ->> 'salvarRota'), 80), uid) returning id into v_rota;
      insert into public.rota_locais (rota_id, ordem, local_id)
        select v_rota, (o - 1)::smallint, (e ->> 'local_id')::uuid from jsonb_array_elements(v_itin) with ordinality t(e, o);
      select veiculo_id into v_vei from public.viagens where id = vid;
      if v_vei is not null then insert into public.rota_veiculos values (v_rota, v_vei); end if;
      update public.viagens set rota_id = v_rota where id = vid;
    else
      aviso := coalesce(aviso, 'rota_nao_salva_locais_livres');
    end if;
  end if;

  insert into public.pontos (viagem_id, t, lat, lon, acc)
  select vid, to_timestamp((e ->> 't')::float8 / 1000), (e ->> 'lat')::float8, (e ->> 'lon')::float8,
         coalesce((e ->> 'acc')::real, 0)
    from jsonb_array_elements(coalesce(pts, '[]'::jsonb)) e
   where (e ->> 't')::bigint > 0
     and abs((e ->> 'lat')::float8) <= 90 and abs((e ->> 'lon')::float8) <= 180
     and not ((e ->> 'lat')::float8 = 0 and (e ->> 'lon')::float8 = 0)
  on conflict do nothing;

  perform public.recalcular_viagem(vid);
  return jsonb_build_object('id', vid, 'ok', true, 'aviso', aviso);
end $function$;

-- =====================================================================
-- Regras de acesso (RLS)
-- =====================================================================
alter table public.veiculo_motoristas enable row level security;
alter table public.rotas enable row level security;
alter table public.rota_locais enable row level security;
alter table public.rota_veiculos enable row level security;
alter table public.programacoes enable row level security;
alter table public.km_ajustes enable row level security;

-- leitura para qualquer usuário ativo; escrita só escritório
create policy veiculo_motoristas_ler on public.veiculo_motoristas for select to authenticated using ((select public.papel_atual()) is not null);
create policy veiculo_motoristas_escr on public.veiculo_motoristas for all to authenticated using ((select public.eh_escritorio())) with check ((select public.eh_escritorio()));
create policy rotas_ler on public.rotas for select to authenticated using ((select public.papel_atual()) is not null);
create policy rotas_escr on public.rotas for all to authenticated using ((select public.eh_escritorio())) with check ((select public.eh_escritorio()));
create policy rota_locais_ler on public.rota_locais for select to authenticated using ((select public.papel_atual()) is not null);
create policy rota_locais_escr on public.rota_locais for all to authenticated using ((select public.eh_escritorio())) with check ((select public.eh_escritorio()));
create policy rota_veiculos_ler on public.rota_veiculos for select to authenticated using ((select public.papel_atual()) is not null);
create policy rota_veiculos_escr on public.rota_veiculos for all to authenticated using ((select public.eh_escritorio())) with check ((select public.eh_escritorio()));
create policy km_ajustes_escr on public.km_ajustes for all to authenticated using ((select public.eh_escritorio())) with check ((select public.eh_escritorio()));

-- programações: escritório tudo; motorista vê as abertas destinadas a ele ou a um veículo dele
create policy programacoes_escr on public.programacoes for all to authenticated using ((select public.eh_escritorio())) with check ((select public.eh_escritorio()));
create policy programacoes_motorista on public.programacoes for select to authenticated using (
  status = 'aberta' and (
    motorista_id = (select auth.uid())
    or (motorista_id is null and veiculo_id in (select vm.veiculo_id from public.veiculo_motoristas vm where vm.motorista_id = (select auth.uid())))
  ));

-- funções: só usuários logados
revoke execute on function public.itinerario_da_rota(uuid), public.normalizar_itinerario(jsonb),
  public.salvar_rota(uuid, text, uuid[], uuid[], text), public.veiculos_do_motorista() from public, anon;
grant execute on function public.itinerario_da_rota(uuid), public.salvar_rota(uuid, text, uuid[], uuid[], text),
  public.veiculos_do_motorista() to authenticated;
revoke execute on function public.programacao_antes(), public.km_ajuste_autor() from public, anon, authenticated;
revoke all on public.veiculo_km_eventos, public.veiculo_historico, public.veiculos_resumo, public.motoristas_resumo from anon;
