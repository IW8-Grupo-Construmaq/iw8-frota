'use strict';
// Controle de Frota — tela do escritório (IW8 Construmaq).
// Lê e grava direto no Supabase. O que cada pessoa pode ver e alterar
// é decidido pelas regras de acesso do banco (RLS), não por esta tela.

const sb = window.supabase.createClient(IW8.SUPABASE_URL, IW8.SUPABASE_KEY, {
  auth: { persistSession: true, autoRefreshToken: true },
});
const $ = id => document.getElementById(id);
let viagens = [], locais = [], veiculos = [], pessoas = [], vinculos = [], cfg = { raio_parada_m: 150, parada_min_minutos: 5 };
let aberta = null, mapa = null, eu = null, iniciado = false, instrucoesVistas = false;

// ---------- utilidades ----------
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const ms = v => v ? new Date(v).getTime() : 0;
const dataHora = v => v ? new Date(v).toLocaleString('pt-BR', {day:'2-digit', month:'2-digit', year:'2-digit', hour:'2-digit', minute:'2-digit'}) : '—';
const hora = v => new Date(v).toLocaleTimeString('pt-BR', {hour:'2-digit', minute:'2-digit'});
const data = v => new Date(v).toLocaleDateString('pt-BR');
const num = (n, d = 0) => (Number(n) || 0).toLocaleString('pt-BR', {minimumFractionDigits: d, maximumFractionDigits: d});
function dur(min) {
  min = Math.max(0, Math.round(min || 0));
  if (min < 60) return min + ' min';
  return Math.floor(min / 60) + 'h' + String(min % 60).padStart(2, '0');
}
function lerNum(txt) {
  let s = String(txt ?? '').trim().replace(/\s/g, '');
  if (!s) return null;
  if (s.includes(',')) s = s.replace(/\./g, '').replace(',', '.');
  else if (/^\d{1,3}(\.\d{3})+$/.test(s)) s = s.replace(/\./g, '');
  const n = Number(s);
  return isFinite(n) ? n : NaN;
}
const fmtNum = n => n == null ? '' : String(n).replace('.', ',');
const kmRodados = v => v.km_inicial != null && v.km_final != null ? Number(v.km_final) - Number(v.km_inicial) : null;
const duracaoMin = v => ((v.fim ? ms(v.fim) : Date.now()) - ms(v.inicio)) / 60000;
const mapsLink = (lat, lon) => `https://www.google.com/maps?q=${lat},${lon}`;
const z2 = n => String(n).padStart(2, '0');
const paraInputData = d => `${d.getFullYear()}-${z2(d.getMonth() + 1)}-${z2(d.getDate())}`;
function paraInputDH(v) { if (!v) return ''; const d = new Date(v); return `${paraInputData(d)}T${z2(d.getHours())}:${z2(d.getMinutes())}`; }
const deInputDH = s => s ? new Date(s).toISOString() : null;
const nomeVeiculo = id => { const v = veiculos.find(x => x.id === id); return v ? v.placa : ''; };
const novoId = () => 'e' + [...crypto.getRandomValues(new Uint8Array(12))].map(b => b.toString(16).padStart(2, '0')).join('');

let toastT;
function toast(msg) { const t = $('toast'); t.textContent = msg; t.classList.add('vis'); clearTimeout(toastT); toastT = setTimeout(() => t.classList.remove('vis'), 3600); }
function modal(titulo, corpoHtml, rotuloOk = 'OK', semCancelar = false) {
  return dialogo(titulo, corpoHtml, rotuloOk, null, { semCancelar });
}
// Janela com formulário: com aoConfirmar, só fecha quando ele termina sem erro
// (o erro aparece dentro da janela e o que foi digitado não se perde).
function dialogo(titulo, corpoHtml, rotuloOk, aoConfirmar, op = {}) {
  return new Promise(res => {
    const caixa = $('modal').querySelector('.caixa');
    $('mTitulo').textContent = titulo; $('mCorpo').innerHTML = corpoHtml; $('mSim').textContent = rotuloOk;
    $('mNao').hidden = !!op.semCancelar; $('mErro').hidden = true; $('mSim').disabled = false;
    caixa.classList.toggle('largo', !!op.largo);
    $('modal').classList.add('vis'); caixa.scrollTop = 0;
    const fim = v => { $('modal').classList.remove('vis'); caixa.classList.remove('largo'); res(v); };
    $('mNao').onclick = () => fim(false);
    $('mSim').onclick = async () => {
      if (!aoConfirmar) return fim(true);
      const b = $('mSim'); b.disabled = true; $('mErro').hidden = true;
      try { const r = await aoConfirmar(); fim(r === undefined ? true : r); }
      catch (e) { $('mErro').textContent = e.message; $('mErro').hidden = false; $('mErro').scrollIntoView({ block: 'nearest' }); }
      finally { b.disabled = false; }
    };
  });
}
// Traduz erros do banco para mensagens simples
function msgErro(e) {
  const m = (e && (e.message || e.erro)) || String(e);
  if (/JWT|session|not authenticated/i.test(m)) return 'Sua sessão expirou. Entre de novo.';
  if (/row-level security|permission denied|42501/i.test(m)) return 'Você não tem permissão para isso.';
  if (/Failed to fetch|NetworkError/i.test(m)) return 'Sem conexão com a internet.';
  return m;
}
async function q(promessa) {
  const { data, error } = await promessa;
  if (error) throw new Error(msgErro(error));
  return data;
}
// Busca todas as linhas, em blocos (o Supabase devolve no máximo 1000 por vez)
async function todas(montar, bloco = 1000) {
  let out = [], de = 0;
  for (;;) {
    const parte = await q(montar().range(de, de + bloco - 1));
    out = out.concat(parte);
    if (parte.length < bloco) return out;
    de += bloco;
  }
}
const contas = corpo => funcao('contas', corpo);
// Chama uma função do servidor e devolve a mensagem de erro dela em português
async function funcao(nome, corpo) {
  const { data, error } = await sb.functions.invoke(nome, { body: corpo });
  if (error) {
    let m = error.message;
    try { const j = await error.context.json(); if (j && j.erro) m = j.erro; } catch (_) {}
    throw new Error(m);
  }
  return data;
}

// ---------- abas e menu ----------
const ABAS = ['viagens', 'programadas', 'rotas', 'locais', 'veiculos', 'usuarios', 'celular', 'ajustes'];
function fecharMenus() {
  document.body.classList.remove('menu-aberto');
  $('btMenu').setAttribute('aria-expanded', 'false');
  $('subEng').hidden = true;
  $('btEng').setAttribute('aria-expanded', 'false');
}
function irPara(a) {
  fecharMenus();
  document.querySelectorAll('[data-aba]').forEach(x => x.classList.toggle('ativo', x.dataset.aba === a));
  $('btEng').classList.toggle('ativo', a === 'celular' || a === 'ajustes');
  ABAS.forEach(x => $('aba-' + x).hidden = x !== a);
  window.scrollTo(0, 0);
  if (a === 'locais') { carregarLocais(); setTimeout(() => mapaLocal && mapaLocal.invalidateSize(), 50); }
  if (a === 'usuarios') carregarPessoas();
  if (a === 'rotas') carregarRotas();
  if (a === 'programadas') carregarProg();
  if (a === 'veiculos') carregarVeiculos();
  if (a === 'celular') renderCelular();
  if (a === 'ajustes') { $('cRaio').value = fmtNum(cfg.raio_parada_m); $('cMin').value = fmtNum(cfg.parada_min_minutos); }
}
document.querySelectorAll('[data-aba]').forEach(b => b.onclick = () => irPara(b.dataset.aba));
$('btMenu').onclick = e => {
  e.stopPropagation();
  const abrir = !document.body.classList.contains('menu-aberto');
  fecharMenus();
  document.body.classList.toggle('menu-aberto', abrir);
  $('btMenu').setAttribute('aria-expanded', String(abrir));
};
$('btEng').onclick = e => {
  e.stopPropagation();
  const abrir = $('subEng').hidden;
  fecharMenus();
  $('subEng').hidden = !abrir;
  $('btEng').setAttribute('aria-expanded', String(abrir));
};
document.addEventListener('click', e => { if (!e.target.closest('#abas, #subEng')) fecharMenus(); });

// ---------- PIN com botão COPIAR ----------
function blocoPin(usuario, pin) {
  return `<div class="pin-caixa"><span class="pin-txt">Usuário: ${esc(usuario)} · PIN: ${esc(pin)}</span>
    <button type="button" class="btn sec peq" data-copiar>Copiar</button></div>`;
}
async function copiar(btn) {
  const alvo = btn.closest('.pin-caixa').querySelector('.pin-txt');
  try {
    if (!navigator.clipboard || !window.isSecureContext) throw new Error('sem área de transferência');
    await navigator.clipboard.writeText(alvo.textContent);
    btn.textContent = 'Copiado';
    clearTimeout(btn._t); btn._t = setTimeout(() => { btn.textContent = 'Copiar'; }, 2000);
  } catch (_) {
    // Sem permissão para copiar: deixa o texto selecionado para Ctrl+C
    const r = document.createRange(); r.selectNodeContents(alvo);
    const sel = window.getSelection(); sel.removeAllRanges(); sel.addRange(r);
    toast('Não consegui copiar. O texto está selecionado: use Ctrl+C.');
  }
}
document.addEventListener('click', e => { const b = e.target.closest('[data-copiar]'); if (b) copiar(b); });

// ---------- instruções ----------
function abrirInstrucoes() {
  fecharMenus();
  $('iOcultar').checked = !!(eu && eu.ocultar_instrucoes);
  $('instr').classList.add('vis');
  setTimeout(() => $('iFechar').focus(), 50);
}
async function fecharInstrucoes() {
  $('instr').classList.remove('vis');
  const ocultar = $('iOcultar').checked;
  if (!eu || ocultar === !!eu.ocultar_instrucoes) return;
  try {
    await q(sb.from('perfis').update({ ocultar_instrucoes: ocultar }).eq('id', eu.id));
    eu.ocultar_instrucoes = ocultar;
    if (ocultar) toast('As instruções não abrem mais sozinhas. Para rever: engrenagem → Instruções.');
  } catch (e) { toast('Não consegui salvar a preferência: ' + e.message); }
}
$('btInstr').onclick = abrirInstrucoes;
$('iFechar').onclick = fecharInstrucoes;
$('instr').addEventListener('click', e => {
  const b = e.target.closest('[data-ir]');
  if (b) { fecharInstrucoes(); irPara(b.dataset.ir); if (b.dataset.ir === 'usuarios') setTimeout(() => $('mNome').focus(), 100); return; }
  if (e.target === $('instr')) fecharInstrucoes();
});

// ---------- lista de viagens ----------
const COLS = 'id,motorista_id,motorista,veiculo_id,origem,destino,carga,notas,km_inicial,km_final,inicio,fim,status,fonte,rotulos,editado_escritorio,recebido_em,excluida_em,num_pontos,num_paradas,minutos_parado,distancia_gps_km,rota_id,programacao_id,itinerario,ida_volta,nfs';
const nomeRota = id => { const r = id && rotas.find(x => x.id === id); return r ? r.nome : ''; };
const nfsDe = v => Array.isArray(v.nfs) ? v.nfs : [];
// "A → B → C" do itinerário (ou origem → destino nas viagens antigas), com "+ volta"
function textoRoteiro(v) {
  const it = Array.isArray(v.itinerario) ? v.itinerario : [];
  const nomes = it.length >= 2 ? it.map(p => p.nome) : [v.origem, v.destino];
  return nomes.map(n => esc(n || '?')).join(' → ') + (v.ida_volta ? ' <span class="sec-txt">+ volta</span>' : '');
}
function filtradas() {
  const de = $('fDe').value ? new Date($('fDe').value + 'T00:00').getTime() : -Infinity;
  const ate = $('fAte').value ? new Date($('fAte').value + 'T23:59:59').getTime() : Infinity;
  const mot = $('fMot').value, vei = $('fVei').value, q2 = $('fBusca').value.trim().toLowerCase(), excl = $('fExcl').checked;
  return viagens.filter(v => (excl ? !!v.excluida_em : !v.excluida_em) &&
    ms(v.inicio) >= de && ms(v.inicio) <= ate && (!mot || v.motorista === mot) && (!vei || v.veiculo_id === vei) &&
    (!q2 || [v.origem, v.destino, v.carga, v.notas, v.motorista, nomeVeiculo(v.veiculo_id), nomeRota(v.rota_id), ...nfsDe(v),
      ...(v.itinerario || []).map(p => p.nome)].join(' ').toLowerCase().includes(q2)));
}
function situacao(v) {
  if (v.excluida_em) return '<span class="badge del">✕ Excluída</span>';
  if (v.status !== 'concluida') return '<span class="badge and">● Em viagem</span>';
  if (v.fonte === 'escritorio') return '<span class="badge esc">Lançada no escritório</span>';
  return '<span class="badge ok">✓ Concluída</span>';
}
function renderLista() {
  const motSel = $('fMot').value, veiSel = $('fVei').value;
  const mots = [...new Set(viagens.map(v => v.motorista).filter(Boolean))].sort();
  $('fMot').innerHTML = '<option value="">Todos</option>' + mots.map(m => `<option ${m === motSel ? 'selected' : ''}>${esc(m)}</option>`).join('');
  $('fVei').innerHTML = '<option value="">Todos</option>' + veiculos.map(x => `<option value="${esc(x.id)}" ${x.id === veiSel ? 'selected' : ''}>${esc(x.placa)}</option>`).join('');
  const lista = filtradas();
  let km = 0, tempo = 0, parado = 0;
  lista.forEach(v => { km += kmRodados(v) || 0; tempo += duracaoMin(v); parado += Number(v.minutos_parado) || 0; });
  $('kViagens').textContent = num(lista.length);
  $('kKm').textContent = num(km);
  $('kTempo').textContent = dur(tempo);
  $('kParado').textContent = dur(parado);
  $('tbViagens').innerHTML = lista.length ? lista.map(linhaViagem).join('') : '<tr><td colspan="10" class="vazio">Nenhuma viagem no período.</td></tr>';
  $('rodape').textContent = `Atualizado às ${hora(Date.now())} · a lista se atualiza sozinha a cada 30 s.`;
}
// Uma linha da tabela de viagens (aba VIAGENS e ficha do motorista)
function linhaViagem(v) {
    const k = kmRodados(v);
    return `<tr class="clic" data-id="${esc(v.id)}">
      <td>${dataHora(v.inicio)}</td><td>${esc(v.motorista)}</td><td>${esc(nomeVeiculo(v.veiculo_id))}</td>
      <td><b>${textoRoteiro(v)}</b>${v.rota_id || v.programacao_id ? `<span class="linha2">${v.rota_id ? `<span class="sec-txt">Rota: ${esc(nomeRota(v.rota_id) || '—')}</span> ` : ''}${v.programacao_id ? '<span class="badge ok">Programada</span>' : ''}</span>` : ''}</td>
      <td>${nfsDe(v).length ? esc(nfsDe(v).join(', ')) : v.carga ? `<span class="sec-txt" title="Carga (campo antigo)">${esc(v.carga)}</span>` : ''}</td>
      <td class="num">${k == null ? '<span class="sec-txt">—</span>' : num(k)}</td>
      <td class="num">${dur(duracaoMin(v))}</td>
      <td class="num">${v.num_pontos ? dur(v.minutos_parado) : '<span class="sec-txt">sem GPS</span>'}</td>
      <td class="num">${v.num_pontos ? v.num_paradas : ''}</td><td>${situacao(v)}</td></tr>`;
}
const CAB_VIAGENS = `<tr><th>Início</th><th>Motorista</th><th>Veículo</th><th>Roteiro</th><th>NFs</th><th class="num">KM</th><th class="num">Duração</th>
  <th class="num">Tempo parado</th><th class="num">Vezes parado</th><th>Situação</th></tr>`;
$('tbViagens').onclick = e => { const tr = e.target.closest('tr[data-id]'); if (tr) abrir(tr.dataset.id); };
['fDe', 'fAte', 'fMot', 'fVei', 'fBusca', 'fExcl'].forEach(id => $(id).addEventListener('input', renderLista));

async function carregar() {
  try {
    const de = $('fDe').value ? new Date($('fDe').value + 'T00:00').toISOString() : null;
    viagens = await todas(() => {
      let r = sb.from('viagens').select(COLS).order('inicio', { ascending: false });
      if (de) r = r.gte('inicio', de);
      return r;
    });
    renderLista();
  } catch (e) { $('rodape').textContent = 'Não consegui ler os dados: ' + e.message; }
  contarProgramadas();
}
async function contarProgramadas() {
  const { count, error } = await sb.from('programacoes').select('id', { count: 'exact', head: true }).eq('status', 'aberta');
  $('kProg').textContent = error ? '—' : num(count || 0);
}
$('kProgBt').onclick = () => { $('pStatus').value = 'aberta'; $('pDe').value = $('pAte').value = ''; irPara('programadas'); };
$('fDe').addEventListener('change', carregar);

// ---------- paradas ----------
async function paradasDe(v) {
  if (!v.num_pontos) return [];
  const ps = await q(sb.rpc('calc_paradas', { p_viagem: v.id }));
  return ps.map(p => {
    const chave = String(ms(p.inicio));
    const out = { ...p, chave, local: '', localConhecido: false };
    const rot = (v.rotulos || {})[chave];
    if (rot) { out.local = rot; return out; }
    let melhor = Infinity;
    for (const l of locais) {
      const d = distancia(p.lat, p.lon, l.lat, l.lon);
      if (d <= (Number(l.raio) || 200) && d < melhor) { melhor = d; out.local = l.nome; out.localConhecido = true; }
    }
    return out;
  });
}
function distancia(lat1, lon1, lat2, lon2) {
  const r = 6371000, rad = Math.PI / 180;
  const a = Math.sin((lat2 - lat1) * rad / 2) ** 2 + Math.cos(lat1 * rad) * Math.cos(lat2 * rad) * Math.sin((lon2 - lon1) * rad / 2) ** 2;
  return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
}

// ---------- detalhe ----------
const CAMPOS = [
  ['motorista', 'Motorista', 'txt', ''], ['veiculo_id', 'Veículo', 'vei', ''], ['origem', 'Origem', 'txt', ''], ['destino', 'Destino', 'txt', ''],
  ['carga', 'Carga', 'txt', ''], ['km_inicial', 'KM inicial', 'km', ''], ['km_final', 'KM final', 'km', ''], ['status', 'Situação', 'sit', ''],
  ['inicio', 'Início', 'dh', 'l2'], ['fim', 'Fim', 'dh', 'l2'],
  ['notas', 'Notas', 'area', 'l4'],
];
function formHtml(v, p) {
  return CAMPOS.map(([k, rot, tipo, cls]) => {
    const id = p + k;
    let c;
    if (tipo === 'area') c = `<textarea id="${id}" rows="2">${esc(v[k])}</textarea>`;
    else if (tipo === 'dh') c = `<input id="${id}" type="datetime-local" value="${paraInputDH(v[k])}">`;
    else if (tipo === 'km') c = `<input id="${id}" value="${esc(fmtNum(v[k]))}" inputmode="decimal">`;
    else if (tipo === 'vei') c = `<select id="${id}"><option value="">—</option>${veiculos.filter(x => x.ativo || x.id === v[k]).map(x => `<option value="${esc(x.id)}" ${x.id === v[k] ? 'selected' : ''}>${esc(x.placa)} ${esc(x.descricao)}</option>`).join('')}</select>`;
    else if (tipo === 'sit') c = `<select id="${id}"><option value="em_andamento" ${v[k] !== 'concluida' ? 'selected' : ''}>Em viagem</option><option value="concluida" ${v[k] === 'concluida' ? 'selected' : ''}>Concluída</option></select>`;
    else c = `<input id="${id}" value="${esc(v[k])}">`;
    return `<div class="${cls}"><label for="${id}">${rot}</label>${c}</div>`;
  }).join('');
}
function lerForm(p, orig) {
  const out = {};
  for (const [k, rot, tipo] of CAMPOS) {
    const el = $(p + k);
    let val;
    if (tipo === 'km') { val = lerNum(el.value); if (Number.isNaN(val)) throw new Error(rot + ' inválido'); }
    else if (tipo === 'dh') val = deInputDH(el.value);
    else if (tipo === 'vei') val = el.value || null;
    else val = el.value.trim();
    if (!orig) { out[k] = val; continue; }
    if (tipo === 'dh') { if (Math.floor(ms(val) / 60000) !== Math.floor(ms(orig[k]) / 60000)) out[k] = val; continue; }
    if (tipo === 'km') { if ((val == null ? null : Number(val)) !== (orig[k] == null ? null : Number(orig[k]))) out[k] = val; continue; }
    if ((val ?? '') !== (orig[k] ?? '')) out[k] = val;
  }
  return out;
}

async function abrir(id, atualizando) {
  let v, pts, pars;
  try {
    v = await q(sb.from('viagens').select(COLS).eq('id', id).single());
    [pts, pars] = await Promise.all([
      v.num_pontos ? todas(() => sb.from('pontos').select('t,lat,lon,acc').eq('viagem_id', id).order('t')) : [],
      paradasDe(v),
    ]);
  } catch (e) { return toast(e.message); }
  v.pontos = pts; v.paradas = pars;
  aberta = v;
  document.body.classList.add('aberta');
  $('gTitulo').innerHTML = `${esc(v.origem || '?')}<span>→</span>${esc(v.destino || '?')}`;
  $('gBadge').innerHTML = situacao(v);
  if (!atualizando || !document.activeElement.closest('#gForm')) $('gForm').innerHTML = formHtml(v, 'g_');
  $('gObs').textContent = v.fonte === 'celular' ? 'Campos alterados aqui não são sobrescritos pelo celular.' : '';
  $('gExcluir').textContent = v.excluida_em ? 'Restaurar viagem' : 'Excluir viagem';
  $('gExcluir').className = v.excluida_em ? 'btn sec' : 'btn perigo';
  const k = kmRodados(v), d = duracaoMin(v);
  $('gMini').innerHTML = `
    <div><small>Duração</small><b>${dur(d)}</b></div>
    <div><small>KM (painel)</small><b>${k == null ? '—' : num(k, 1)}</b></div>
    <div><small>KM pelo GPS</small><b>${v.num_pontos ? num(v.distancia_gps_km, 1) : '—'}</b></div>
    <div><small>Tempo parado</small><b>${v.num_pontos ? dur(v.minutos_parado) : '—'}</b></div>
    <div><small>Em movimento</small><b>${v.num_pontos ? dur(d - v.minutos_parado) : '—'}</b></div>`;
  $('gParadas').innerHTML = pars.length ? pars.map((p, i) => `<tr>
      <td><span class="marc">${i + 1}</span></td>
      <td><input class="rot ${p.localConhecido ? 'conh' : ''}" data-chave="${p.chave}" value="${esc(p.local)}" placeholder="Dê um nome (ex.: Obra Cliente X)" title="${p.localConhecido ? 'Nome vindo dos locais conhecidos' : ''}"></td>
      <td>${dataHora(p.inicio)}</td><td>${p.em_andamento ? '<span class="badge and">ainda parado</span>' : hora(p.fim)}</td>
      <td class="num"><b>${dur(p.minutos)}</b></td>
      <td style="white-space:nowrap"><a class="btn sec peq" href="${mapsLink(p.lat, p.lon)}" target="_blank" rel="noopener">Google Maps</a>
        <button class="btn sec peq" data-salvar-local="${i}">Salvar como local</button></td></tr>`).join('')
    : `<tr><td colspan="6" class="vazio">${v.num_pontos ? 'Nenhuma parada de ' + num(cfg.parada_min_minutos) + ' min ou mais.' : 'Viagem sem trajeto de GPS.'}</td></tr>`;
  renderRoteiroViagem(v);
  $('gRodape').textContent = (v.num_pontos ? `${num(v.num_pontos)} pontos de GPS · último envio do celular em ${dataHora(v.recebido_em)}.` : '') +
    (v.status !== 'concluida' && !v.excluida_em ? ' Viagem em andamento: esta tela se atualiza a cada 30 s.' : '');
  desenharMapa(v, atualizando);
}
function renderRoteiroViagem(v) {
  const it = Array.isArray(v.itinerario) ? v.itinerario : [], nfs = nfsDe(v);
  const el = $('gRoteiro');
  el.hidden = !it.length && !nfs.length && !v.rota_id && !v.programacao_id;
  if (el.hidden) return;
  const info = [v.rota_id ? `Rota: <b>${esc(nomeRota(v.rota_id) || '—')}</b>` : '', v.programacao_id ? '<span class="badge ok">Programada</span>' : '',
    v.ida_volta ? '<span class="badge esc">Ida e volta</span>' : ''].filter(Boolean).join(' &nbsp; ');
  el.innerHTML = `<h3 style="margin:0 0 6px;font-size:18px">Roteiro planejado</h3>
    ${info ? `<p class="sec-txt" style="margin:0 0 4px">${info}</p>` : ''}
    ${it.length ? `<ol class="roteiro-lista">${it.map((p, i) => `<li><span class="marc cinza">${i + 1}</span>${esc(p.nome)}${p.local_id ? '' : '<span class="digitado">digitado</span>'}</li>`).join('')}
      ${v.ida_volta ? `<li><span class="marc cinza">↩</span>Volta para ${esc(it[0].nome)}</li>` : ''}</ol>` : '<p class="sec-txt">Sem roteiro planejado.</p>'}
    <p style="margin:12px 0 0"><span class="rot-campo" style="display:inline;margin-right:8px">NFs</span>${nfs.length ? nfs.map(n => `<span class="etq" style="padding-right:8px">${esc(n)}</span>`).join(' ') : '<span class="sec-txt">nenhuma</span>'}</p>`;
}
function fechar() { document.body.classList.remove('aberta'); aberta = null; }
function fecharFicha() { document.body.classList.remove('ficha'); fichaAtual = null; }
// o fundo escuro fecha o que estiver por cima: a viagem, depois a ficha
$('gFechar').onclick = fechar; $('fundo').onclick = () => document.body.classList.contains('aberta') ? fechar() : fecharFicha();
document.addEventListener('keydown', e => {
  if (e.key !== 'Escape') return;
  if ($('modal').classList.contains('vis')) $('mNao').click();
  else if ($('instr').classList.contains('vis')) fecharInstrucoes();
  else if (document.body.classList.contains('menu-aberto') || !$('subEng').hidden) fecharMenus();
  else if (document.body.classList.contains('aberta')) fechar();
  else fecharFicha();
});

function desenharMapa(v, manterVista) {
  const el = $('mapa');
  const vista = manterVista && mapa ? { c: mapa.getCenter(), z: mapa.getZoom() } : null;
  if (mapa) { mapa.remove(); mapa = null; }
  el.innerHTML = '';
  const plano = (Array.isArray(v.itinerario) ? v.itinerario : []).map((p, i) => ({ ...p, n: i + 1 })).filter(p => p.lat != null && p.lon != null);
  if (!v.pontos.length && !plano.length) { el.innerHTML = '<div class="mapa-off">Sem trajeto de GPS nesta viagem.</div>'; return; }
  if (typeof L === 'undefined') { el.innerHTML = '<div class="mapa-off">Mapa indisponível no momento. As paradas abaixo continuam valendo — use os links do Google Maps.</div>'; return; }
  mapa = L.map(el);
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© OpenStreetMap' }).addTo(mapa);
  // roteiro planejado: alfinetes numerados e linha reta, em cinza
  const area = plano.map(p => [p.lat, p.lon]);
  if (plano.length > 1) L.polyline(area, { color: '#6E7377', weight: 2, opacity: .9, dashArray: '4 6' }).addTo(mapa);
  plano.forEach(p => L.marker([p.lat, p.lon], { icon: L.divIcon({ className: '', html: `<span class="marc cinza">${p.n}</span>`, iconSize: [22, 22], iconAnchor: [11, 11] }) })
    .addTo(mapa).bindTooltip('Planejado ' + p.n + ': ' + esc(p.nome)));
  if (!v.pontos.length) {
    mapa.fitBounds(L.latLngBounds(area).pad(.2), { maxZoom: 15 });
    setTimeout(() => mapa && mapa.invalidateSize(), 250);
    return;
  }
  // trajeto do GPS em laranja
  const bons = v.pontos.filter(p => p.acc <= 100);
  const linha = (bons.length ? bons : v.pontos).map(p => [p.lat, p.lon]);
  const cor = getComputedStyle(document.documentElement).getPropertyValue('--laranja').trim() || '#f25c05';
  L.polyline(linha, { color: cor, weight: 4, opacity: .9 }).addTo(mapa);
  area.push(...linha);
  const ini = v.pontos[0], fim = v.pontos[v.pontos.length - 1];
  L.circleMarker([ini.lat, ini.lon], { radius: 7, color: '#F2F1EE', weight: 2, fillColor: '#141516', fillOpacity: 1 }).addTo(mapa).bindTooltip('Início ' + hora(ini.t));
  L.circleMarker([fim.lat, fim.lon], { radius: 7, color: '#F2F1EE', weight: 2, fillColor: '#6E7377', fillOpacity: 1 }).addTo(mapa).bindTooltip((v.status === 'concluida' ? 'Fim ' : 'Última posição ') + hora(fim.t));
  v.paradas.forEach((p, i) => {
    L.marker([p.lat, p.lon], { icon: L.divIcon({ className: '', html: `<span class="marc">${i + 1}</span>`, iconSize: [22, 22], iconAnchor: [11, 11] }) })
      .addTo(mapa).bindPopup(`<b>${esc(p.local || 'Parada ' + (i + 1))}</b><br>${hora(p.inicio)} – ${p.em_andamento ? 'agora' : hora(p.fim)}<br>Parado: <b>${dur(p.minutos)}</b>`);
  });
  if (vista) mapa.setView(vista.c, vista.z); else mapa.fitBounds(L.latLngBounds(area), { padding: [24, 24], maxZoom: 16 });
  setTimeout(() => mapa && mapa.invalidateSize(), 250);
}

$('gSalvar').onclick = async () => {
  if (!aberta) return;
  let mud;
  try { mud = lerForm('g_', aberta); } catch (e) { return toast(e.message); }
  const rot = { ...(aberta.rotulos || {}) }; let mudouRot = false;
  document.querySelectorAll('#gParadas .rot').forEach(inp => {
    const p = aberta.paradas.find(x => x.chave === inp.dataset.chave);
    const novo = inp.value.trim();
    if (p && p.localConhecido && novo === p.local) return; // nome automático, sem mudança
    const atual = rot[inp.dataset.chave] || '';
    if (novo !== atual) { mudouRot = true; if (novo) rot[inp.dataset.chave] = novo; else delete rot[inp.dataset.chave]; }
  });
  if (mudouRot) mud.rotulos = rot;
  if (!Object.keys(mud).length) return toast('Nada para salvar.');
  try { await q(sb.from('viagens').update(mud).eq('id', aberta.id)); toast('Salvo.'); await carregar(); abrir(aberta.id); }
  catch (e) { toast(e.message); }
};
$('gExcluir').onclick = async () => {
  if (!aberta) return;
  if (aberta.excluida_em) {
    try { await q(sb.from('viagens').update({ excluida_em: null }).eq('id', aberta.id)); toast('Viagem restaurada.'); await carregar(); abrir(aberta.id); } catch (e) { toast(e.message); }
    return;
  }
  if (!await modal('Excluir viagem?', `<p>${esc(aberta.origem)} → ${esc(aberta.destino)} em ${dataHora(aberta.inicio)}.</p><p class="sec-txt">Ela some da lista, mas dá para recuperar marcando “Mostrar excluídas”.</p>`, 'Excluir')) return;
  try { await q(sb.from('viagens').update({ excluida_em: new Date().toISOString() }).eq('id', aberta.id)); fechar(); toast('Viagem excluída.'); carregar(); } catch (e) { toast(e.message); }
};
$('gParadas').addEventListener('click', async e => {
  const b = e.target.closest('[data-salvar-local]'); if (!b || !aberta) return;
  const p = aberta.paradas[+b.dataset.salvarLocal];
  const nomeSug = document.querySelector(`#gParadas .rot[data-chave="${p.chave}"]`).value.trim();
  if (!await modal('Salvar como local conhecido', `<div class="form" style="grid-template-columns:3fr 1fr">
      <div><label for="slNome">Nome do local</label><input id="slNome" value="${esc(nomeSug)}"></div>
      <div><label for="slRaio">Raio (m)</label><input id="slRaio" value="200"></div></div>
      <p class="sec-txt">Paradas futuras (e passadas) dentro desse raio receberão esse nome.</p>`, 'Salvar')) return;
  const nome = $('slNome').value.trim(); const raio = lerNum($('slRaio').value) || 200;
  if (!nome) return toast('Informe o nome.');
  try { await q(sb.from('locais').insert({ nome, lat: p.lat, lon: p.lon, raio })); toast('Local salvo.'); await carregarLocais(true); abrir(aberta.id); } catch (e) { toast(e.message); }
});

// ---------- peças de formulário: NFs, roteiro, motorista e veículo ----------
// NFs em etiquetas: Enter ou vírgula cria uma etiqueta; Backspace apaga a última
function montarEtiquetas(box, iniciais = []) {
  const lista = [...iniciais];
  const inp = document.createElement('input');
  inp.placeholder = 'Nº da NF e Enter'; inp.setAttribute('aria-label', 'Número da nota fiscal'); inp.inputMode = 'numeric';
  const render = () => {
    box.querySelectorAll('.etq').forEach(e => e.remove());
    lista.forEach((v, i) => {
      const e = document.createElement('span'); e.className = 'etq';
      e.innerHTML = `${esc(v)}<button type="button" data-i="${i}" aria-label="Remover NF ${esc(v)}">✕</button>`;
      box.insertBefore(e, inp);
    });
  };
  const add = txt => { txt.split(/[,;\n]/).map(x => x.trim()).filter(Boolean).forEach(x => { if (!lista.includes(x)) lista.push(x); }); inp.value = ''; render(); };
  inp.addEventListener('keydown', e => {
    if (e.key === 'Enter' || e.key === ',') { e.preventDefault(); add(inp.value); }
    else if (e.key === 'Backspace' && !inp.value && lista.length) { lista.pop(); render(); }
  });
  inp.addEventListener('input', () => { if (/[,;\n]/.test(inp.value)) add(inp.value); });
  inp.addEventListener('blur', () => add(inp.value));
  box.addEventListener('click', e => { const b = e.target.closest('[data-i]'); if (b) { lista.splice(+b.dataset.i, 1); render(); } else inp.focus(); });
  box.appendChild(inp); render();
  return { valores: () => { add(inp.value); return lista.slice(); } };
}

const pontoDeLocal = l => ({ local_id: l.id, nome: l.nome, lat: Number(l.lat), lon: Number(l.lon) });
// Editor de roteiro: começar de uma rota (cópia) ou montar com locais; aceita local digitado.
function montarRoteiro(raiz, { pontos = [], rotaId = null, idaVolta = false } = {}) {
  let seq = pontos.map(p => ({ ...p })), rota = rotaId, foco = 0;
  const rotasAtivas = rotas.filter(r => r.ativo || r.id === rotaId);
  raiz.innerHTML = `<div class="grade-form">
    <div class="l2"><label class="rot-campo">Usar uma rota cadastrada</label>
      <select class="rt-rota" aria-label="Rota"><option value="">— Montar o roteiro aqui —</option>${rotasAtivas.map(r => `<option value="${esc(r.id)}">${esc(r.nome)}</option>`).join('')}</select></div>
    <div class="l2"><p class="dica rt-info" style="margin-top:22px"></p></div>
    <div class="l4"><span class="rot-campo">Pontos em ordem (origem, paradas, destino)</span>
      <ol class="seq rt-seq"></ol>
      <div class="busca-local"><input class="rt-busca" placeholder="Buscar local cadastrado ou digitar um nome" autocomplete="off" aria-label="Adicionar ponto"><div class="opcoes rt-opcoes" role="listbox"></div></div>
      <p class="dica rt-dica" style="margin-top:-4px"></p></div>
    <div class="l4"><label class="chk"><input type="checkbox" class="rt-iv"> Ida e volta</label><p class="dica rt-ivdica" style="margin:2px 0 0"></p></div>
  </div>`;
  const $r = c => raiz.querySelector(c);
  const selRota = $r('.rt-rota'), busca = $r('.rt-busca'), ops = $r('.rt-opcoes'), iv = $r('.rt-iv');
  iv.checked = !!idaVolta;
  if (rota && rotasAtivas.some(r => r.id === rota)) selRota.value = rota; else rota = null;
  const render = () => {
    const n = seq.length;
    $r('.rt-seq').innerHTML = seq.map((p, i) => `<li><span class="marc">${i + 1}</span>
      <span class="nome">${esc(p.nome)}${p.local_id ? '' : '<span class="digitado">digitado</span>'}</span>
      <span class="tipo">${i === 0 ? 'origem' : i === n - 1 ? 'destino' : 'parada'}</span>
      <button type="button" class="ico" data-m="${i}" data-d="-1" title="Subir" aria-label="Subir" ${i === 0 ? 'disabled' : ''}>↑</button>
      <button type="button" class="ico" data-m="${i}" data-d="1" title="Descer" aria-label="Descer" ${i === n - 1 ? 'disabled' : ''}>↓</button>
      <button type="button" class="ico x" data-x="${i}" title="Remover" aria-label="Remover">✕</button></li>`).join('');
    $r('.rt-dica').textContent = n === 0 ? 'Comece pela origem.' : n === 1 ? 'Adicione pelo menos mais um ponto (o destino).' :
      seq.some(p => !p.local_id) ? 'Pontos digitados não têm posição no mapa. Se puder, cadastre-os na aba LOCAIS.' : '';
    iv.disabled = n !== 2;
    if (n !== 2) iv.checked = false;
    $r('.rt-ivdica').textContent = n === 2 ? 'O caminhão volta ao ponto de origem. O KM final cobre os dois trechos.' : 'Só com exatamente 2 pontos (origem e destino).';
    const r = rota && rotas.find(x => x.id === rota);
    $r('.rt-info').innerHTML = r ? `Cópia da rota <b>${esc(r.nome)}</b>. Veículos autorizados: ${r.veiculos.length ? esc(r.veiculos.map(nomeVeiculo).join(', ')) : 'todos'}.` : '';
  };
  const mudouSeq = () => {
    if (rota) { rota = null; selRota.value = ''; toast('Roteiro alterado: deixa de seguir a rota.'); }
    render();
  };
  selRota.onchange = () => {
    rota = selRota.value || null;
    const r = rota && rotas.find(x => x.id === rota);
    if (r) seq = r.locais.map(id => locais.find(l => l.id === id)).filter(Boolean).map(pontoDeLocal);
    render();
  };
  const filtrar = () => {
    const t = busca.value.trim(), tl = t.toLowerCase();
    const lista = locais.filter(l => l.ativo !== false && (!tl || l.nome.toLowerCase().includes(tl))).slice(0, 30);
    const exato = lista.some(l => l.nome.toLowerCase() === tl);
    foco = 0;
    ops.innerHTML = lista.map(l => `<button type="button" role="option" data-l="${esc(l.id)}">${esc(l.nome)}</button>`).join('') +
      (t && !exato ? `<button type="button" role="option" class="livre" data-livre="1">Usar “${esc(t)}” (local não cadastrado)</button>` : '');
    const bs = ops.querySelectorAll('button'); if (bs[0]) bs[0].classList.add('foco');
  };
  const adicionar = b => {
    let p;
    if (b.dataset.livre) p = { local_id: null, nome: busca.value.trim().slice(0, 120), lat: null, lon: null };
    else { const l = locais.find(x => x.id === b.dataset.l); if (!l) return; p = pontoDeLocal(l); }
    const ult = seq[seq.length - 1];
    if (ult && ((p.local_id && ult.local_id === p.local_id) || (!p.local_id && ult.nome === p.nome))) return toast('Esse ponto já é o último da lista.');
    seq.push(p); busca.value = ''; ops.innerHTML = ''; mudouSeq(); // fecha a lista; reabre ao digitar ou clicar
  };
  busca.addEventListener('click', filtrar);
  busca.addEventListener('input', filtrar);
  busca.addEventListener('blur', () => setTimeout(() => { ops.innerHTML = ''; }, 120));
  busca.addEventListener('keydown', e => {
    const bs = [...ops.querySelectorAll('button')];
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault(); if (!bs.length) return filtrar();
      foco = (foco + (e.key === 'ArrowDown' ? 1 : -1) + bs.length) % bs.length;
      bs.forEach((b, i) => b.classList.toggle('foco', i === foco)); bs[foco].scrollIntoView({ block: 'nearest' });
    } else if (e.key === 'Enter') { e.preventDefault(); if (bs[foco]) adicionar(bs[foco]); else filtrar(); }
    else if (e.key === 'Escape' && ops.innerHTML) { e.stopPropagation(); ops.innerHTML = ''; }
  });
  ops.addEventListener('mousedown', e => e.preventDefault());
  ops.addEventListener('click', e => { const b = e.target.closest('button'); if (b) adicionar(b); });
  $r('.rt-seq').addEventListener('click', e => {
    const bm = e.target.closest('[data-m]'), bx = e.target.closest('[data-x]');
    if (bm) { const i = +bm.dataset.m, j = i + +bm.dataset.d; [seq[i], seq[j]] = [seq[j], seq[i]]; mudouSeq(); }
    if (bx) { seq.splice(+bx.dataset.x, 1); mudouSeq(); }
  });
  render();
  return {
    pontos: () => seq.map(p => ({ local_id: p.local_id || null, nome: p.nome, lat: p.lat ?? null, lon: p.lon ?? null })),
    rotaId: () => rota,
    idaVolta: () => iv.checked && seq.length === 2,
    soCadastrados: () => seq.length >= 2 && seq.every(p => p.local_id),
    aoMudar: f => { selRota.addEventListener('change', f); raiz.addEventListener('click', () => setTimeout(f, 0)); busca.addEventListener('keydown', () => setTimeout(f, 0)); },
  };
}
const motoristasLista = sel => pessoas.filter(p => p.papel === 'motorista' && (p.ativo || p.id === sel));
function opcoesMotorista(sel) {
  return '<option value="">— Nenhum (qualquer motorista do veículo) —</option>' +
    motoristasLista(sel).map(p => `<option value="${esc(p.id)}" ${p.id === sel ? 'selected' : ''}>${esc(p.nome)}${p.ativo ? '' : ' (desativado)'}</option>`).join('');
}
// Veículos do motorista primeiro (associação muitos-para-muitos), depois os outros
function opcoesVeiculo(motoristaId, sel, vazio = '— Nenhum —') {
  const assoc = new Set(motoristaId ? veiculosDe(motoristaId) : []);
  const vs = veiculos.filter(v => v.ativo || v.id === sel);
  const op = v => `<option value="${esc(v.id)}" ${v.id === sel ? 'selected' : ''}>${esc(v.placa)} · ${esc(v.descricao)}</option>`;
  const a = vs.filter(v => assoc.has(v.id)), o = vs.filter(v => !assoc.has(v.id));
  return `<option value="">${vazio}</option>` + (a.length
    ? `<optgroup label="Veículos deste motorista">${a.map(op).join('')}</optgroup><optgroup label="Outros veículos">${o.map(op).join('')}</optgroup>`
    : o.map(op).join(''));
}
function erroProgramacao(m) {
  if (/programacao_destinatario/.test(m)) return 'Escolha um motorista ou um veículo.';
  if (/programacao_pontos/.test(m)) return 'O roteiro precisa de pelo menos dois pontos.';
  if (/ida_volta/.test(m)) return 'Ida e volta só com exatamente dois pontos.';
  if (/não está autorizado/i.test(m)) return m + ' Escolha outro veículo, monte o roteiro sem a rota, ou libere o veículo na aba ROTAS.';
  return m;
}

// ---------- nova viagem (lançamento manual) ----------
$('btNovo').onclick = async () => {
  const agora = paraInputDH(new Date().toISOString());
  const p = dialogo('Nova viagem (lançamento manual, sem GPS)', `<div class="grade-form">
      <div class="l2"><label for="nvMot">Motorista</label><input id="nvMot" list="nvMotLista" placeholder="Nome do motorista" autocomplete="off">
        <datalist id="nvMotLista">${motoristasLista().map(m => `<option value="${esc(m.nome)}">`).join('')}</datalist></div>
      <div class="l2"><label for="nvVei">Veículo</label><select id="nvVei">${opcoesVeiculo(null, '')}</select></div>
      <div class="secao-form"><h4>Roteiro</h4></div>
      <div class="l4" id="nvRoteiro"></div>
      <div class="l4"><label class="chk"><input type="checkbox" id="nvSalvarRota"> Salvar este roteiro como rota</label>
        <input id="nvNomeRota" placeholder="Nome da nova rota" hidden style="margin-top:8px"><p class="dica" id="nvRotaDica" style="margin:4px 0 0"></p></div>
      <div class="secao-form"><h4>Quilometragem e horários</h4></div>
      <div><label for="nvKmI">KM inicial</label><input id="nvKmI" class="mono" inputmode="decimal"></div>
      <div><label for="nvKmF">KM final</label><input id="nvKmF" class="mono" inputmode="decimal"></div>
      <div><label for="nvIni">Início</label><input id="nvIni" type="datetime-local" value="${agora}"></div>
      <div><label for="nvFim">Fim</label><input id="nvFim" type="datetime-local" value="${agora}"></div>
      <div class="secao-form"><h4>Notas fiscais e observações</h4></div>
      <div class="l4"><label class="rot-campo">NFs (Enter ou vírgula separa)</label><div class="etiquetas" id="nvNfs"></div></div>
      <div class="l4"><label for="nvObs">Observações</label><textarea id="nvObs" rows="2"></textarea></div>
    </div><p class="sec-txt">Viagens com GPS são criadas pelo motorista no app.</p>`, 'Salvar viagem', salvar, { largo: true });
  const rt = montarRoteiro($('nvRoteiro'));
  const nfs = montarEtiquetas($('nvNfs'));
  const motPorNome = () => motoristasLista().find(m => m.nome.toLowerCase() === $('nvMot').value.trim().toLowerCase());
  $('nvMot').addEventListener('change', () => { const m = motPorNome(), sel = $('nvVei').value; $('nvVei').innerHTML = opcoesVeiculo(m && m.id, sel); });
  const atualizarSalvarRota = () => {
    const pode = !rt.rotaId() && rt.soCadastrados();
    $('nvSalvarRota').disabled = !pode;
    if (!pode) $('nvSalvarRota').checked = false;
    $('nvNomeRota').hidden = !$('nvSalvarRota').checked;
    $('nvRotaDica').textContent = rt.rotaId() ? 'O roteiro já é uma rota cadastrada.' : !pode && rt.pontos().length >= 2 ? 'Só dá para salvar como rota quando todos os pontos são locais cadastrados.' : '';
  };
  rt.aoMudar(atualizarSalvarRota);
  $('nvSalvarRota').addEventListener('change', () => { atualizarSalvarRota(); if ($('nvSalvarRota').checked) { const ps = rt.pontos(); $('nvNomeRota').value ||= ps[0].nome + ' → ' + ps[ps.length - 1].nome; $('nvNomeRota').focus(); } });
  atualizarSalvarRota();
  let novoId_ = null;
  async function salvar() {
    const pts = rt.pontos();
    if (pts.length < 2) throw new Error('Monte o roteiro com pelo menos dois pontos (origem e destino).');
    const kmI = lerNum($('nvKmI').value), kmF = lerNum($('nvKmF').value);
    if (kmI == null || kmF == null) throw new Error('KM inicial e KM final são obrigatórios.');
    if (isNaN(kmI) || isNaN(kmF)) throw new Error('KM inválido: use só números.');
    if (kmF < kmI) throw new Error('O KM final não pode ser menor que o KM inicial.');
    const ini = deInputDH($('nvIni').value), fim = deInputDH($('nvFim').value);
    if (!ini || !fim) throw new Error('Informe início e fim.');
    if (ms(fim) < ms(ini)) throw new Error('O fim não pode ser antes do início.');
    const nomeMot = $('nvMot').value.trim(), m = motPorNome();
    let rotaId = rt.rotaId();
    if ($('nvSalvarRota').checked) {
      const nomeRota = $('nvNomeRota').value.trim();
      if (!nomeRota) throw new Error('Informe o nome da nova rota.');
      rotaId = await q(sb.rpc('salvar_rota', { p_id: null, p_nome: nomeRota, p_locais: pts.map(x => x.local_id), p_veiculos: [], p_obs: '' }));
      $('nvSalvarRota').checked = false; $('nvSalvarRota').disabled = true; // não cria de novo se a viagem falhar
      funcao('estimar-rota', { rota_id: rotaId }).catch(() => {}).finally(() => carregarRotas(true));
    }
    const reg = {
      id: novoId(), fonte: 'escritorio', status: 'concluida',
      motorista: m ? m.nome : nomeMot, motorista_id: m ? m.id : null, veiculo_id: $('nvVei').value || null,
      origem: pts[0].nome, destino: pts[pts.length - 1].nome, itinerario: pts, ida_volta: rt.idaVolta(), rota_id: rotaId,
      nfs: nfs.valores(), notas: $('nvObs').value.trim(), km_inicial: kmI, km_final: kmF, inicio: ini, fim,
    };
    await q(sb.from('viagens').insert(reg));
    novoId_ = reg.id;
  }
  if (!await p) return;
  toast('Viagem lançada.');
  await carregar(); abrir(novoId_);
};

// ---------- viagens programadas ----------
let programacoes = [];
const hojeTxt = () => paraInputData(new Date());
const dataBr = d => d ? d.split('-').reverse().join('/') : '';
const atrasada = pr => pr.status === 'aberta' && pr.data < hojeTxt();
function badgeProg(pr) {
  const b = { aberta: '<span class="badge ok">Aberta</span>', em_andamento: '<span class="badge and">● Em andamento</span>',
    concluida: '<span class="badge ok">✓ Concluída</span>', cancelada: '<span class="badge del">✕ Cancelada</span>' }[pr.status] || esc(pr.status);
  return b + (atrasada(pr) ? ' <span class="badge atr">Atrasada</span>' : '');
}
async function carregarProg() {
  const st = $('pStatus').value, de = $('pDe').value, ate = $('pAte').value;
  try {
    programacoes = await todas(() => {
      let r = sb.from('programacoes').select('*').order('data', { ascending: st === 'aberta' || st === 'em_andamento' }).order('hora', { ascending: true, nullsFirst: true });
      if (st) r = r.eq('status', st);
      if (de) r = r.gte('data', de);
      if (ate) r = r.lte('data', ate);
      return r;
    });
  } catch (e) { return toast(e.message); }
  renderProg();
}
function renderProg() {
  const t = $('pBusca').value.trim().toLowerCase(), hoje = hojeTxt();
  const nomePessoa = id => { const p = pessoas.find(x => x.id === id); return p ? p.nome : ''; };
  const lista = programacoes.filter(pr => !t || [nomeRota(pr.rota_id), nomePessoa(pr.motorista_id), nomeVeiculo(pr.veiculo_id), pr.observacoes,
    ...(pr.nfs || []), ...(pr.itinerario || []).map(x => x.nome)].join(' ').toLowerCase().includes(t));
  $('tbProg').innerHTML = lista.length ? lista.map(pr => {
    const quando = `<b>${dataBr(pr.data)}</b>${pr.hora ? ' ' + pr.hora.slice(0, 5) : ''}` +
      (pr.data === hoje ? '<span class="linha2 sec-txt">hoje</span>' : atrasada(pr) ? '<span class="linha2 sec-txt">data passada</span>' : '');
    const quem = [pr.motorista_id ? esc(nomePessoa(pr.motorista_id) || '(motorista)') : '<span class="sec-txt">Qualquer motorista do veículo</span>',
      pr.veiculo_id ? `<b>${esc(nomeVeiculo(pr.veiculo_id))}</b>` : ''].filter(Boolean).join('<br>');
    return `<tr class="${pr.status === 'cancelada' ? 'inativo' : ''}">
      <td style="white-space:nowrap">${quando}</td>
      <td>${pr.rota_id ? `<b>${esc(nomeRota(pr.rota_id) || 'Rota')}</b><span class="linha2 sec-txt">` : '<span>'}${textoRoteiro(pr)}</span>
        ${pr.observacoes ? `<span class="linha2 sec-txt">${esc(pr.observacoes)}</span>` : ''}</td>
      <td>${quem}</td>
      <td>${(pr.nfs || []).length ? esc(pr.nfs.join(', ')) : '<span class="sec-txt">—</span>'}</td>
      <td style="white-space:nowrap">${badgeProg(pr)}</td>
      <td style="text-align:right;white-space:nowrap">
        ${pr.status === 'aberta' ? `<button class="btn sec peq" data-pedit="${esc(pr.id)}">Editar</button> <button class="btn perigo peq" data-pcanc="${esc(pr.id)}">Cancelar</button>` : ''}
        ${pr.viagem_id ? `<button class="btn sec peq" data-pver="${esc(pr.viagem_id)}">Ver viagem</button>` : ''}</td></tr>`;
  }).join('') : '<tr><td colspan="6" class="vazio">Nenhuma viagem programada com esses filtros.</td></tr>';
}
['pStatus', 'pDe', 'pAte'].forEach(id => $(id).addEventListener('change', carregarProg));
$('pBusca').addEventListener('input', renderProg);
$('tbProg').onclick = async e => {
  const be = e.target.closest('[data-pedit]'), bc = e.target.closest('[data-pcanc]'), bv = e.target.closest('[data-pver]');
  if (bv) { irPara('viagens'); return abrir(bv.dataset.pver); }
  if (be) { const pr = programacoes.find(x => x.id === be.dataset.pedit); if (pr) formProgramacao(pr); return; }
  if (bc) {
    const pr = programacoes.find(x => x.id === bc.dataset.pcanc); if (!pr) return;
    if (!await modal('Cancelar programação?', `<p>${dataBr(pr.data)} · ${textoRoteiro(pr)}</p><p class="sec-txt">Ela some do app dos motoristas. Fica na lista como CANCELADA.</p>`, 'Cancelar programação')) return;
    try {
      const r = await q(sb.from('programacoes').update({ status: 'cancelada' }).eq('id', pr.id).eq('status', 'aberta').select('id'));
      toast(r && r.length ? 'Programação cancelada.' : 'Não deu: ela já foi iniciada por um motorista.');
      carregarProg(); contarProgramadas();
    } catch (err) { toast(err.message); }
  }
};
$('btProgramar').onclick = () => formProgramacao(null);

async function formProgramacao(pr) {
  const ed = !!pr;
  const p = dialogo(ed ? 'Editar viagem programada' : 'Programar viagem', `<div class="grade-form">
      <div><label for="pfData">Data</label><input type="date" id="pfData" value="${ed ? pr.data : hojeTxt()}"></div>
      <div><label for="pfHora">Hora (opcional)</label><input type="time" id="pfHora" value="${ed && pr.hora ? pr.hora.slice(0, 5) : ''}"></div>
      <div class="secao-form"><h4>Destinar a</h4><p class="dica" style="margin:4px 0 0">Motorista, veículo ou os dois. Só o veículo: aparece para todos os motoristas dele, e o primeiro que iniciar fica com ela.</p></div>
      <div class="l2"><label for="pfMot">Motorista</label><select id="pfMot">${opcoesMotorista(ed ? pr.motorista_id : '')}</select></div>
      <div class="l2"><label for="pfVei">Veículo</label><select id="pfVei">${opcoesVeiculo(ed ? pr.motorista_id : null, ed ? pr.veiculo_id : '')}</select></div>
      <div class="secao-form"><h4>Roteiro</h4></div>
      <div class="l4" id="pfRoteiro"></div>
      <div class="secao-form"><h4>Notas fiscais e observações</h4></div>
      <div class="l4"><label class="rot-campo">NFs (Enter ou vírgula separa)</label><div class="etiquetas" id="pfNfs"></div></div>
      <div class="l4"><label for="pfObs">Observações</label><textarea id="pfObs" rows="2">${esc(ed ? pr.observacoes : '')}</textarea></div>
    </div>`, ed ? 'Salvar alterações' : 'Programar', salvar, { largo: true });
  const rt = montarRoteiro($('pfRoteiro'), ed ? { pontos: pr.itinerario || [], rotaId: pr.rota_id, idaVolta: pr.ida_volta } : {});
  const nfs = montarEtiquetas($('pfNfs'), ed ? pr.nfs || [] : []);
  $('pfMot').addEventListener('change', () => { $('pfVei').innerHTML = opcoesVeiculo($('pfMot').value, $('pfVei').value); });
  async function salvar() {
    const data_ = $('pfData').value, pts = rt.pontos();
    if (!data_) throw new Error('Informe a data.');
    if (!$('pfMot').value && !$('pfVei').value) throw new Error('Escolha um motorista, um veículo ou os dois.');
    if (pts.length < 2) throw new Error('Monte o roteiro com pelo menos dois pontos (origem e destino).');
    const reg = {
      data: data_, hora: $('pfHora').value || null, motorista_id: $('pfMot').value || null, veiculo_id: $('pfVei').value || null,
      rota_id: rt.rotaId(), itinerario: pts, ida_volta: rt.idaVolta(), nfs: nfs.valores(), observacoes: $('pfObs').value.trim(),
    };
    try {
      if (!ed) await q(sb.from('programacoes').insert(reg));
      else {
        const r = await q(sb.from('programacoes').update(reg).eq('id', pr.id).eq('status', 'aberta').select('id'));
        if (!r || !r.length) throw new Error('Não deu para salvar: um motorista já iniciou esta viagem.');
      }
    } catch (e) { throw new Error(erroProgramacao(e.message)); }
  }
  if (!await p) return;
  toast(ed ? 'Programação salva.' : 'Viagem programada.');
  if (!ed && $('pStatus').value !== 'aberta' && $('pStatus').value !== '') $('pStatus').value = 'aberta';
  carregarProg(); contarProgramadas();
}

// ---------- exportar (CSV que abre no Excel) ----------
function baixarCsv(nome, linhas) {
  const cel = x => { const s = x == null ? '' : String(x); return /[;"\n\r]/.test(s) ? '"' + s.replace(/"/g, '""') + '"' : s; };
  const txt = '﻿' + linhas.map(l => l.map(cel).join(';')).join('\r\n');
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([txt], { type: 'text/csv;charset=utf-8' }));
  a.download = nome; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 2000);
}
const dec = (n, d = 1) => n == null ? '' : Number(n).toFixed(d).replace('.', ',');
const periodo = () => ($('fDe').value || 'inicio') + '_a_' + ($('fAte').value || 'hoje');
$('btCsvViagens').onclick = () => csvViagens(filtradas(), `viagens_${periodo()}.csv`);
function csvViagens(lista, nome) {
  const l = [['Data início', 'Hora início', 'Data fim', 'Hora fim', 'Situação', 'Motorista', 'Veículo', 'Origem', 'Destino', 'Roteiro', 'Rota',
    'Programada', 'Ida e volta', 'NFs', 'Carga', 'KM inicial', 'KM final', 'KM rodados', 'KM pelo GPS', 'Duração (min)', 'Tempo parado (min)',
    'Vezes parado', 'Notas', 'Lançada por']];
  lista.slice().reverse().forEach(v => l.push([data(v.inicio), hora(v.inicio), v.fim ? data(v.fim) : '', v.fim ? hora(v.fim) : '',
    v.status === 'concluida' ? 'Concluída' : 'Em viagem', v.motorista, nomeVeiculo(v.veiculo_id), v.origem, v.destino,
    (v.itinerario || []).map(x => x.nome).join(' > '), nomeRota(v.rota_id), v.programacao_id ? 'Sim' : '', v.ida_volta ? 'Sim' : '',
    nfsDe(v).join(', '), v.carga,
    dec(v.km_inicial), dec(v.km_final), dec(kmRodados(v)), v.num_pontos ? dec(v.distancia_gps_km) : '',
    Math.round(duracaoMin(v)), v.num_pontos ? Math.round(v.minutos_parado) : '', v.num_pontos ? v.num_paradas : '', v.notas,
    v.fonte === 'escritorio' ? 'Escritório' : 'Celular']));
  baixarCsv(nome, l);
}
$('btCsvParadas').onclick = async () => {
  const b = $('btCsvParadas'); b.disabled = true; const txt = b.textContent; b.textContent = 'Calculando…';
  try {
    const lista = filtradas().slice().reverse().filter(v => v.num_paradas > 0);
    const l = [['Data', 'Motorista', 'Veículo', 'Viagem', 'Chegada', 'Saída', 'Tempo parado (min)', 'Local', 'Latitude', 'Longitude', 'Mapa']];
    for (let i = 0; i < lista.length; i += 6) {
      const lote = lista.slice(i, i + 6);
      const res = await Promise.all(lote.map(paradasDe));
      lote.forEach((v, j) => res[j].forEach(p => l.push([data(p.inicio), v.motorista, nomeVeiculo(v.veiculo_id), `${v.origem} → ${v.destino}`,
        hora(p.inicio), p.em_andamento ? '' : hora(p.fim), Math.round(p.minutos), p.local, dec(p.lat, 6), dec(p.lon, 6), mapsLink(p.lat, p.lon)])));
    }
    baixarCsv(`tempo_parado_${periodo()}.csv`, l);
  } catch (e) { toast(e.message); }
  finally { b.disabled = false; b.textContent = txt; }
};

// ---------- locais ----------
let editandoLocal = null, mapaLocal = null, alfinete = null, circulo = null, linkResolvido = '', pedidoLink = 0;
const coord = n => n == null || isNaN(n) ? '' : Number(n).toFixed(6).replace('.', ',');
function linhaLocal(l) {
  return `<tr class="${l.ativo === false ? 'inativo' : ''}">
    <td><b>${esc(l.nome)}</b><a class="lk" href="${mapsLink(l.lat, l.lon)}" target="_blank" rel="noopener">Abrir no Google Maps</a></td>
    <td class="num">${dec(l.lat, 6)}</td><td class="num">${dec(l.lon, 6)}</td><td class="num">${num(l.raio)} m</td>
    <td>${l.ativo === false ? '<span class="badge esc">Inativo</span>' : '<span class="badge ok">✓ Ativo</span>'}</td>
    <td style="text-align:right;white-space:nowrap">
      <button class="btn sec peq" data-editar="${esc(l.id)}">Editar</button>
      ${l.ativo === false ? `<button class="btn sec peq" data-reativar="${esc(l.id)}">Reativar</button>` : ''}
      <button class="btn perigo peq" data-del="${esc(l.id)}">Excluir</button></td></tr>`;
}
function renderLocais() {
  const inat = $('lInativos').checked, busca = $('lBusca').value.trim().toLowerCase();
  const lista = locais.filter(l => (inat || l.ativo !== false) && (!busca || l.nome.toLowerCase().includes(busca)));
  const ocultos = locais.filter(l => l.ativo === false).length;
  $('tbLocais').innerHTML = lista.length ? lista.map(linhaLocal).join('')
    : `<tr><td colspan="6" class="vazio">${locais.length ? 'Nenhum local encontrado.' : 'Nenhum local cadastrado.'}</td></tr>`;
  $('lInativos').parentElement.lastChild.textContent = ` Mostrar inativos${ocultos ? ' (' + ocultos + ')' : ''}`;
}
async function carregarLocais(silencioso) {
  try { locais = await q(sb.from('locais').select('*').order('nome')); } catch (e) { if (!silencioso) toast(e.message); return; }
  renderLocais();
}
['lBusca', 'lInativos'].forEach(id => $(id).addEventListener('input', renderLocais));

// aviso abaixo do link: tipo '' (atenção, laranja), 'erro' ou 'info'
function statusLocal(txt, tipo = '') {
  const el = $('lStatus');
  el.hidden = !txt; el.innerHTML = txt ? `<div class="aviso ${tipo}">${esc(txt)}</div>` : '';
}
// Link do Google Maps → coordenadas, pela função resolver-local do servidor
// Só consulta de novo se o texto mudou (ou com Enter), para a tela não pular ao sair do campo
async function resolverLink(forcar) {
  const link = $('lLink').value.trim();
  if (!link || (link === linkResolvido && forcar !== true)) return;
  linkResolvido = link;
  const meu = ++pedidoLink;
  statusLocal('Buscando as coordenadas do link…', 'info');
  let r;
  try { r = await funcao('resolver-local', { link }); }
  catch (e) { if (meu === pedidoLink) statusLocal(msgErro(e), 'erro'); return; }
  if (meu !== pedidoLink) return; // chegou resposta de um link antigo
  if (!r || r.erro) { statusLocal(r && r.erro || 'Não consegui ler esse link.', 'erro'); return; }
  $('lLat').value = coord(r.lat); $('lLon').value = coord(r.lon);
  if (!$('lNome').value.trim() && r.nome) $('lNome').value = r.nome;
  if (r.precisao === 'centro_do_mapa') statusLocal('Coordenada aproximada (centro do mapa). Confira no mapa.');
  else statusLocal('');
  atualizarMapaLocal(true);
}
$('lLink').addEventListener('paste', () => setTimeout(() => resolverLink(true), 0));
$('lLink').addEventListener('blur', () => resolverLink());
$('lLink').addEventListener('keydown', e => { if (e.key === 'Enter') resolverLink(true); });

function lerCoords() {
  const lat = lerNum($('lLat').value), lon = lerNum($('lLon').value);
  const valido = lat != null && lon != null && !isNaN(lat) && !isNaN(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
  return valido ? { lat, lon } : null;
}
function atualizarMapaLocal(centralizar) {
  const el = $('lMapa'), c = lerCoords(), raio = lerNum($('lRaio').value) || 200;
  if (!c) {
    if (mapaLocal) { mapaLocal.remove(); mapaLocal = alfinete = circulo = null; }
    el.innerHTML = '<div class="mapa-off">Cole um link para ver o local no mapa.</div>';
    return;
  }
  if (typeof L === 'undefined') { el.innerHTML = '<div class="mapa-off">Mapa indisponível no momento. As coordenadas continuam valendo.</div>'; return; }
  const pos = [c.lat, c.lon];
  if (!mapaLocal) {
    el.innerHTML = '';
    mapaLocal = L.map(el).setView(pos, 16);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© OpenStreetMap' }).addTo(mapaLocal);
    const cor = getComputedStyle(document.documentElement).getPropertyValue('--laranja').trim() || '#F25C05';
    circulo = L.circle(pos, { radius: raio, color: cor, weight: 2, fillColor: cor, fillOpacity: .15 }).addTo(mapaLocal);
    alfinete = L.marker(pos, { draggable: true, icon: L.divIcon({ className: '', html: '<span class="marc">●</span>', iconSize: [22, 22], iconAnchor: [11, 11] }) }).addTo(mapaLocal);
    alfinete.on('drag', () => circulo.setLatLng(alfinete.getLatLng()));
    alfinete.on('dragend', () => {
      const p = alfinete.getLatLng();
      $('lLat').value = coord(p.lat); $('lLon').value = coord(p.lng);
      statusLocal('Posição ajustada no mapa.', 'info');
    });
    centralizar = true;
  }
  alfinete.setLatLng(pos); circulo.setLatLng(pos); circulo.setRadius(raio);
  if (centralizar) mapaLocal.fitBounds(L.latLng(pos).toBounds(raio * 2.4), { maxZoom: 17 });
  setTimeout(() => mapaLocal && mapaLocal.invalidateSize(), 50);
}
['lLat', 'lLon', 'lRaio'].forEach(id => $(id).addEventListener('input', () => atualizarMapaLocal(false)));
['lLat', 'lLon'].forEach(id => $(id).addEventListener('change', () => atualizarMapaLocal(true)));

function limparFormLocal() {
  editandoLocal = null; linkResolvido = ''; pedidoLink++;
  ['lNome', 'lLink', 'lLat', 'lLon'].forEach(i => $(i).value = '');
  $('lRaio').value = '200';
  $('lTitulo').textContent = 'Novo local';
  $('btAddLocal').textContent = 'Adicionar local';
  $('btCancLocal').hidden = true;
  statusLocal('');
  atualizarMapaLocal();
}
function editarLocal(l) {
  editandoLocal = l.id; pedidoLink++;
  $('lNome').value = l.nome; $('lLink').value = linkResolvido = l.link_maps || '';
  $('lLat').value = coord(l.lat); $('lLon').value = coord(l.lon); $('lRaio').value = fmtNum(l.raio);
  $('lTitulo').textContent = 'Editar local';
  $('btAddLocal').textContent = 'Salvar alterações';
  $('btCancLocal').hidden = false;
  statusLocal(l.ativo === false ? 'Este local está inativo: não aparece nas listas de escolha.' : '', 'info');
  window.scrollTo({ top: 0, behavior: 'smooth' });
  atualizarMapaLocal(true);
  $('lNome').focus({ preventScroll: true });
}
$('btCancLocal').onclick = limparFormLocal;
$('btAddLocal').onclick = async () => {
  const nome = $('lNome').value.trim(), c = lerCoords(), raio = lerNum($('lRaio').value);
  if (!nome) return toast('Informe o nome do local.');
  if (!c) return toast('Informe latitude e longitude (cole o link do Google Maps).');
  if (!(raio > 0)) return toast('Informe o raio em metros.');
  const link = $('lLink').value.trim();
  const reg = { nome, lat: c.lat, lon: c.lon, raio, link_maps: /^https?:\/\//i.test(link) ? link : '' };
  const b = $('btAddLocal'); b.disabled = true;
  try {
    if (editandoLocal) { await q(sb.from('locais').update(reg).eq('id', editandoLocal)); toast('Local salvo.'); }
    else { await q(sb.from('locais').insert(reg)); toast('Local adicionado.'); }
    limparFormLocal(); carregarLocais();
  } catch (e) { toast(e.message); }
  finally { b.disabled = false; }
};
async function ativarLocal(id, ativo) {
  try { await q(sb.from('locais').update({ ativo }).eq('id', id)); toast(ativo ? 'Local reativado.' : 'Local desativado.'); carregarLocais(); }
  catch (e) { toast(e.message); }
}
$('tbLocais').onclick = async e => {
  const be = e.target.closest('[data-editar]'), br = e.target.closest('[data-reativar]'), bd = e.target.closest('[data-del]');
  if (be) { const l = locais.find(x => x.id === be.dataset.editar); if (l) editarLocal(l); return; }
  if (br) return ativarLocal(br.dataset.reativar, true);
  if (!bd) return;
  const l = locais.find(x => x.id === bd.dataset.del); if (!l) return;
  if (!await modal('Excluir local?', `<p><b>${esc(l.nome)}</b></p><p class="sec-txt">As paradas nesse lugar deixam de receber o nome automaticamente.</p>`, 'Excluir')) return;
  try {
    await q(sb.from('locais').delete().eq('id', l.id));
    if (editandoLocal === l.id) limparFormLocal();
    toast('Local excluído.'); carregarLocais();
  } catch (err) {
    if (!/foreign key|23503|rota_locais/i.test(err.message)) return toast(err.message);
    if (l.ativo === false) return toast('Este local está em uma rota e não pode ser excluído. Ele já está inativo.');
    if (await modal('Este local está em uma rota', `<p><b>${esc(l.nome)}</b> faz parte de pelo menos uma rota, então não pode ser excluído.</p>
      <p class="sec-txt">Você pode <b>desativá-lo</b>: ele sai das listas de escolha, mas as rotas e as viagens antigas continuam com ele. Dá para reativar depois.</p>`, 'Desativar')) ativarLocal(l.id, false);
  }
};

// ---------- rotas ----------
let rotas = [], rotaEdit = null, rSeq = [], mapaRota = null, rotaEstado = {};
const kmTxt = m => (m / 1000) < 10 ? num(m / 1000, 1) + ' km' : num(m / 1000) + ' km';
const durS = s => dur(s / 60);
const nomeLocal = id => { const l = locais.find(x => x.id === id); return l ? l.nome : '(local apagado)'; };
const ll = l => `${Number(l.lat).toFixed(6)},${Number(l.lon).toFixed(6)}`;
// Link de rota do Google Maps: origem, destino e paradas no meio, de carro
function linkGoogleRota(ids) {
  const pts = ids.map(id => locais.find(x => x.id === id)).filter(Boolean);
  if (pts.length < 2) return '';
  const meio = pts.slice(1, -1).map(ll).join('|');
  return 'https://www.google.com/maps/dir/?api=1&origin=' + ll(pts[0]) + '&destination=' + ll(pts[pts.length - 1]) +
    (meio ? '&waypoints=' + encodeURIComponent(meio) : '') + '&travelmode=driving';
}
const AVISO_GM = n => `Esta rota tem ${n} paradas no meio do caminho. O Google Maps pode cortar algumas (o limite costuma ser 9).`;

async function carregarRotas(silencioso) {
  try {
    const [rs, rl, rv] = await Promise.all([
      q(sb.from('rotas').select('*').order('nome')),
      q(sb.from('rota_locais').select('rota_id,ordem,local_id').order('ordem')),
      q(sb.from('rota_veiculos').select('rota_id,veiculo_id')),
      carregarLocais(true), carregarVeiculos(true),
    ]);
    rs.forEach(r => {
      r.locais = rl.filter(x => x.rota_id === r.id).sort((a, b) => a.ordem - b.ordem).map(x => x.local_id);
      r.veiculos = rv.filter(x => x.rota_id === r.id).map(x => x.veiculo_id);
    });
    rotas = rs;
  } catch (e) { if (!silencioso) toast(e.message); return; }
  renderRotas();
}
function celEstimativa(r) {
  const st = rotaEstado[r.id];
  if (st === 'calculando') return '<span class="sec-txt">Calculando…</span>';
  if (r.duracao_s != null && r.distancia_m != null)
    return `<span class="est"><b>≈ ${durS(r.duracao_s)} · ${kmTxt(r.distancia_m)}</b><small>estimativa</small></span>`;
  return `<span class="sec-txt" ${st ? `title="${esc(st)}"` : ''}>sem estimativa</span>
    <button class="btn sec peq" data-estimar="${esc(r.id)}" style="margin-left:6px">${st ? 'Calcular de novo' : 'Calcular'}</button>`;
}
function renderRotas() {
  const inat = $('rInativas').checked, busca = $('rFiltro').value.trim().toLowerCase();
  const lista = rotas.filter(r => (inat || r.ativo) &&
    (!busca || [r.nome, ...r.locais.map(nomeLocal)].join(' ').toLowerCase().includes(busca)));
  const ocultas = rotas.filter(r => !r.ativo).length;
  $('rInativas').parentElement.lastChild.textContent = ` Mostrar inativas${ocultas ? ' (' + ocultas + ')' : ''}`;
  $('tbRotas').innerHTML = lista.length ? lista.map(r => {
    const placas = r.veiculos.map(nomeVeiculo).filter(Boolean).sort();
    const gm = linkGoogleRota(r.locais);
    return `<tr class="${r.ativo ? '' : 'inativo'}">
      <td><b>${esc(r.nome)}</b>${r.observacoes ? `<div class="sec-txt">${esc(r.observacoes)}</div>` : ''}</td>
      <td class="seqtd">${r.locais.map(id => esc(nomeLocal(id))).join('<span class="seta">→</span>')}</td>
      <td>${celEstimativa(r)}</td>
      <td>${placas.length ? esc(placas.join(', ')) : 'Todos'}</td>
      <td>${r.ativo ? '<span class="badge ok">✓ Ativa</span>' : '<span class="badge esc">Inativa</span>'}</td>
      <td style="text-align:right;white-space:nowrap">
        <button class="btn sec peq" data-editar-rota="${esc(r.id)}">Editar</button>
        ${gm ? `<a class="btn sec peq" href="${esc(gm)}" target="_blank" rel="noopener" data-gm="${r.locais.length - 2}">Google Maps</a>` : ''}
        <button class="btn ${r.ativo ? 'perigo' : 'sec'} peq" data-ativar-rota="${esc(r.id)}" data-v="${r.ativo ? 0 : 1}">${r.ativo ? 'Desativar' : 'Reativar'}</button>
      </td></tr>`;
  }).join('') : `<tr><td colspan="6" class="vazio">${rotas.length ? 'Nenhuma rota encontrada.' : 'Nenhuma rota cadastrada. Use “+ Nova rota”.'}</td></tr>`;
}
['rFiltro', 'rInativas'].forEach(id => $(id).addEventListener('input', renderRotas));

// Estimativa de tempo e distância (função do servidor; grava na rota)
async function estimarRota(id, avisar) {
  rotaEstado[id] = 'calculando'; renderRotas();
  try {
    const r = await funcao('estimar-rota', { rota_id: id });
    if (!r || r.erro) throw new Error(r && r.erro || 'Falha na estimativa.');
    const rota = rotas.find(x => x.id === id);
    if (rota) { rota.duracao_s = r.duracao_s; rota.distancia_m = r.distancia_m; rota.estimado_em = new Date().toISOString(); }
    delete rotaEstado[id];
    if (avisar) toast('Estimativa calculada.');
  } catch (e) {
    rotaEstado[id] = msgErro(e) || 'Falha na estimativa.';
    toast('Sem estimativa: ' + rotaEstado[id]);
  }
  renderRotas();
}

$('tbRotas').onclick = async e => {
  const be = e.target.closest('[data-editar-rota]'), ba = e.target.closest('[data-ativar-rota]'),
    bx = e.target.closest('[data-estimar]'), gm = e.target.closest('[data-gm]');
  if (gm && +gm.dataset.gm > 9) {
    e.preventDefault();
    if (await modal('Abrir no Google Maps', `<p>${esc(AVISO_GM(+gm.dataset.gm))}</p><p class="sec-txt">Confira se todas as paradas aparecem no Google Maps.</p>`, 'Abrir mesmo assim'))
      window.open(gm.href, '_blank', 'noopener');
    return;
  }
  if (bx) return estimarRota(bx.dataset.estimar, true);
  if (be) { const r = rotas.find(x => x.id === be.dataset.editarRota); if (r) abrirFormRota(r); return; }
  if (ba) {
    const ativo = ba.dataset.v === '1';
    if (!ativo && !await modal('Desativar rota?', '<p>Ela sai das listas de escolha (viagens programadas e app). As viagens já feitas continuam com ela. Dá para reativar depois.</p>', 'Desativar')) return;
    try { await q(sb.from('rotas').update({ ativo }).eq('id', ba.dataset.ativarRota)); toast(ativo ? 'Rota reativada.' : 'Rota desativada.'); carregarRotas(); }
    catch (err) { toast(err.message); }
  }
};

// ----- formulário de rota -----
function abrirFormRota(r) {
  rotaEdit = r ? r.id : null;
  rSeq = r ? r.locais.slice() : [];
  $('rTitulo').textContent = r ? 'Editar rota' : 'Nova rota';
  $('rNome').value = r ? r.nome : '';
  $('rObs').value = r ? r.observacoes || '' : '';
  const marc = new Set(r ? r.veiculos : []);
  const vs = veiculos.filter(v => v.ativo || marc.has(v.id));
  $('rVeiculos').innerHTML = vs.length ? vs.map(v => `<label><input type="checkbox" value="${esc(v.id)}" ${marc.has(v.id) ? 'checked' : ''}>
      <b>${esc(v.placa)}</b><span>${esc(v.descricao)}${v.ativo ? '' : ' (fora de uso)'}</span></label>`).join('')
    : '<p class="sec-txt" style="padding:10px 12px;margin:0;border-bottom:1px solid var(--border);border-right:1px solid var(--border)">Nenhum veículo cadastrado: a rota vale para todos.</p>';
  $('rBuscaBox').hidden = true; $('rBusca').value = ''; $('rOpcoes').innerHTML = '';
  $('rPainel').hidden = false; $('rNova').hidden = true;
  renderSeq();
  window.scrollTo({ top: 0, behavior: 'smooth' });
  if (!rSeq.length) mostrarBuscaLocal(); else $('rNome').focus({ preventScroll: true });
}
function fecharFormRota() {
  rotaEdit = null; rSeq = [];
  $('rPainel').hidden = true; $('rNova').hidden = false;
  if (mapaRota) { mapaRota.remove(); mapaRota = null; }
}
$('rNova').onclick = () => abrirFormRota(null);
$('rCancelar').onclick = fecharFormRota;

function renderSeq() {
  const n = rSeq.length;
  $('rSeq').innerHTML = rSeq.map((id, i) => {
    const l = locais.find(x => x.id === id);
    const tipo = i === 0 ? 'origem' : i === n - 1 ? 'destino' : 'parada';
    return `<li><span class="marc">${i + 1}</span>
      <span class="nome">${esc(l ? l.nome : '(local apagado)')}${l && l.ativo === false ? ' <span class="sec-txt">(inativo)</span>' : ''}</span>
      <span class="tipo">${tipo}</span>
      <button class="ico" data-mover="${i}" data-d="-1" title="Subir" aria-label="Subir" ${i === 0 ? 'disabled' : ''}>↑</button>
      <button class="ico" data-mover="${i}" data-d="1" title="Descer" aria-label="Descer" ${i === n - 1 ? 'disabled' : ''}>↓</button>
      <button class="ico x" data-remover="${i}" title="Remover" aria-label="Remover">✕</button></li>`;
  }).join('');
  $('rDicaLocais').textContent = n === 0 ? 'Comece pela origem.' : n === 1 ? 'Adicione pelo menos mais um local (o destino).' : '';
  const meio = Math.max(0, n - 2);
  $('rAvisoGm').hidden = meio <= 9;
  $('rAvisoGm').textContent = meio > 9 ? AVISO_GM(meio) : '';
  desenharMapaRota();
}
$('rSeq').onclick = e => {
  const bm = e.target.closest('[data-mover]'), br = e.target.closest('[data-remover]');
  if (bm) { const i = +bm.dataset.mover, j = i + +bm.dataset.d; [rSeq[i], rSeq[j]] = [rSeq[j], rSeq[i]]; renderSeq(); }
  if (br) { rSeq.splice(+br.dataset.remover, 1); renderSeq(); }
};

// busca de local para adicionar
let opcaoFoco = 0;
function mostrarBuscaLocal() {
  $('rBuscaBox').hidden = false; $('rBusca').value = ''; filtrarOpcoes(); $('rBusca').focus({ preventScroll: true });
}
function filtrarOpcoes() {
  const t = $('rBusca').value.trim().toLowerCase();
  const ops = locais.filter(l => l.ativo !== false && (!t || l.nome.toLowerCase().includes(t))).slice(0, 40);
  opcaoFoco = 0;
  $('rOpcoes').innerHTML = ops.length ? ops.map((l, i) => `<button type="button" role="option" data-local="${esc(l.id)}" class="${i === 0 ? 'foco' : ''}">${esc(l.nome)}</button>`).join('')
    : `<div class="vazio">${locais.length ? 'Nenhum local com esse nome.' : 'Nenhum local cadastrado. Cadastre na aba LOCAIS.'}</div>`;
}
function adicionarLocal(id) {
  if (rSeq[rSeq.length - 1] === id) return toast('Esse local já é o último da lista.');
  rSeq.push(id); renderSeq();
  $('rBusca').value = ''; $('rOpcoes').innerHTML = ''; $('rBusca').focus({ preventScroll: true });
}
$('rAddLocal').onclick = mostrarBuscaLocal;
$('rBusca').addEventListener('input', filtrarOpcoes);
$('rBusca').addEventListener('keydown', e => {
  const bs = [...$('rOpcoes').querySelectorAll('button')];
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault(); if (!bs.length) return filtrarOpcoes();
    opcaoFoco = (opcaoFoco + (e.key === 'ArrowDown' ? 1 : -1) + bs.length) % bs.length;
    bs.forEach((b, i) => b.classList.toggle('foco', i === opcaoFoco)); bs[opcaoFoco].scrollIntoView({ block: 'nearest' });
  } else if (e.key === 'Enter') { e.preventDefault(); if (bs[opcaoFoco]) adicionarLocal(bs[opcaoFoco].dataset.local); }
  else if (e.key === 'Escape') { e.stopPropagation(); $('rBuscaBox').hidden = true; }
});
$('rOpcoes').addEventListener('mousedown', e => e.preventDefault()); // não tira o foco da busca
$('rOpcoes').onclick = e => { const b = e.target.closest('[data-local]'); if (b) adicionarLocal(b.dataset.local); };
document.addEventListener('click', e => { if (!e.target.closest('#rBuscaBox, #rAddLocal') && $('rOpcoes').innerHTML) $('rOpcoes').innerHTML = ''; });
$('rBusca').addEventListener('click', filtrarOpcoes);

function desenharMapaRota() {
  const el = $('rMapa');
  const pts = rSeq.map(id => locais.find(x => x.id === id)).filter(Boolean);
  if (mapaRota) { mapaRota.remove(); mapaRota = null; }
  if (!pts.length) { el.innerHTML = '<div class="mapa-off">Escolha os locais para ver a rota no mapa.</div>'; return; }
  if (typeof L === 'undefined') { el.innerHTML = '<div class="mapa-off">Mapa indisponível no momento.</div>'; return; }
  el.innerHTML = '';
  mapaRota = L.map(el);
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© OpenStreetMap' }).addTo(mapaRota);
  const linha = pts.map(l => [l.lat, l.lon]);
  if (linha.length > 1) L.polyline(linha, { color: '#141516', weight: 3, opacity: .8, dashArray: '6 6' }).addTo(mapaRota);
  // numera cada parada da sequência; o mesmo local repetido ganha os dois números
  const porLocal = new Map();
  rSeq.forEach((id, i) => { if (!porLocal.has(id)) porLocal.set(id, []); porLocal.get(id).push(i + 1); });
  porLocal.forEach((ns, id) => {
    const l = locais.find(x => x.id === id); if (!l) return;
    const txt = ns.join('/'), w = 14 + txt.length * 8;
    L.marker([l.lat, l.lon], { icon: L.divIcon({ className: '', html: `<span class="marc" style="width:${w}px">${txt}</span>`, iconSize: [w, 22], iconAnchor: [w / 2, 11] }) })
      .addTo(mapaRota).bindTooltip(esc(l.nome));
  });
  mapaRota.fitBounds(L.latLngBounds(linha).pad(0.15), { maxZoom: 15 });
  setTimeout(() => mapaRota && mapaRota.invalidateSize(), 60);
}

$('rSalvar').onclick = async () => {
  const nome = $('rNome').value.trim();
  if (!nome) return toast('Informe o nome da rota.');
  if (rSeq.length < 2) return toast('A rota precisa de pelo menos dois locais.');
  const veics = [...$('rVeiculos').querySelectorAll('input:checked')].map(i => i.value);
  const b = $('rSalvar'); b.disabled = true;
  let id;
  try {
    id = await q(sb.rpc('salvar_rota', { p_id: rotaEdit, p_nome: nome, p_locais: rSeq, p_veiculos: veics, p_obs: $('rObs').value.trim() }));
  } catch (e) { b.disabled = false; return toast(e.message); }
  b.disabled = false;
  toast('Rota salva.');
  fecharFormRota();
  await carregarRotas();
  const r = rotas.find(x => x.id === id);
  // estimativa só quando falta (rota nova ou locais mudaram: o banco zera a anterior)
  if (r && r.duracao_s == null) estimarRota(id, false);
};

// ---------- usuários (motoristas e escritório) ----------
const veiculosDe = motoristaId => vinculos.filter(x => x.motorista_id === motoristaId).map(x => x.veiculo_id);
async function carregarPessoas(silencioso) {
  try {
    [pessoas, vinculos] = await Promise.all([
      q(sb.from('perfis').select('*').order('papel').order('nome')),
      q(sb.from('veiculo_motoristas').select('veiculo_id,motorista_id')),
    ]);
  } catch (e) { if (!silencioso) toast(e.message); return; }
  $('tbPessoas').innerHTML = pessoas.map(p => {
    const mot = p.papel === 'motorista';
    const placas = mot ? veiculosDe(p.id).map(nomeVeiculo).filter(Boolean).sort() : [];
    return `<tr class="${p.ativo ? '' : 'inativo'} ${mot ? 'clic' : ''}" ${mot ? `data-ficha-mot="${esc(p.id)}" title="Abrir a ficha do motorista"` : ''}>
    <td><b>${esc(p.nome)}</b>${p.id === eu.id ? ' <span class="sec-txt">(você)</span>' : ''}</td>
    <td>${mot ? 'Motorista' : 'Escritório'}</td>
    <td>${esc(p.usuario || p.email || '')}</td>
    <td>${mot ? (placas.length ? esc(placas.join(', ')) : '<span class="sec-txt">Nenhum</span>') : ''}</td>
    <td>${p.ativo ? '<span class="badge ok">✓ Ativo</span>' : '<span class="badge del">✕ Desativado</span>'}</td>
    <td>${data(p.criado_em)}</td>
    <td style="text-align:right;white-space:nowrap">
      ${mot ? `<button class="btn sec peq" data-veiculos="${esc(p.id)}">Veículos</button>` : ''}
      <button class="btn sec peq" data-senha="${esc(p.id)}">${mot ? 'Novo PIN' : 'Nova senha'}</button>
      ${p.id === eu.id ? '' : `<button class="btn ${p.ativo ? 'perigo' : 'sec'} peq" data-ativar="${esc(p.id)}" data-v="${p.ativo ? 0 : 1}">${p.ativo ? 'Desativar' : 'Reativar'}</button>`}
    </td></tr>`;
  }).join('');
}
function pinAleatorio() {
  for (;;) {
    const n = crypto.getRandomValues(new Uint32Array(1))[0] % 1000000;
    const s = String(n).padStart(6, '0');
    if (!/^(\d)\1{5}$/.test(s) && !'0123456789'.includes(s) && !'9876543210'.includes(s)) return s;
  }
}
$('btPinAleat').onclick = () => { $('mPin').value = pinAleatorio(); };
$('btAddMot').onclick = async () => {
  const nome = $('mNome').value.trim(), usuario = $('mUsuario').value.trim().toLowerCase(), pin = $('mPin').value.trim();
  const b = $('btAddMot'); b.disabled = true;
  try {
    await contas({ acao: 'criar_motorista', nome, usuario, pin });
    await modal('Motorista cadastrado', `<p><b>${esc(nome)}</b> já pode entrar no app com:</p>
      ${blocoPin(usuario, pin)}
      <p class="sec-txt">Copie e envie ao motorista. Por segurança, o PIN não fica visível depois; se ele esquecer, gere um novo.</p>`, 'Pronto', true);
    ['mNome', 'mUsuario', 'mPin'].forEach(i => $(i).value = '');
    carregarPessoas();
  } catch (e) { toast(e.message); }
  finally { b.disabled = false; }
};
$('btAddEsc').onclick = async () => {
  const nome = $('eNome').value.trim(), email = $('eEmail').value.trim(), senha = $('eSenha').value;
  const b = $('btAddEsc'); b.disabled = true;
  try {
    await contas({ acao: 'criar_escritorio', nome, email, senha });
    toast('Usuário do escritório criado.');
    ['eNome', 'eEmail', 'eSenha'].forEach(i => $(i).value = '');
    carregarPessoas();
  } catch (e) { toast(e.message); }
  finally { b.disabled = false; }
};
$('tbPessoas').onclick = async e => {
  const bs = e.target.closest('[data-senha]'), ba = e.target.closest('[data-ativar]'), bv = e.target.closest('[data-veiculos]');
  if (!e.target.closest('button')) { const tr = e.target.closest('[data-ficha-mot]'); if (tr) return fichaMotorista(tr.dataset.fichaMot); }
  if (bv) editarVeiculosDoMotorista(bv.dataset.veiculos);
  if (bs) {
    const p = pessoas.find(x => x.id === bs.dataset.senha); const mot = p.papel === 'motorista';
    const sug = mot ? pinAleatorio() : '';
    if (!await modal(mot ? 'Novo PIN para ' + p.nome : 'Nova senha para ' + p.nome,
      `<div class="form" style="grid-template-columns:1fr"><div><label for="npVal">${mot ? 'PIN (6 números)' : 'Senha (mín. 10 caracteres)'}</label><input id="npVal" value="${sug}" autocomplete="off"></div></div>`, 'Salvar')) return;
    const val = $('npVal').value.trim();
    try { await contas({ acao: mot ? 'novo_pin' : 'nova_senha', id: p.id, senha: val }); } catch (err) { return toast(err.message); }
    if (!mot) return toast('Senha trocada.');
    await modal('PIN trocado', `<p>Novo acesso de <b>${esc(p.nome)}</b> no app:</p>${blocoPin(p.usuario, val)}
      <p class="sec-txt">Copie e envie ao motorista. O PIN antigo já não funciona.</p>`, 'Pronto', true);
  }
  if (ba) {
    const ativo = ba.dataset.v === '1';
    if (!ativo && !await modal('Desativar usuário?', '<p>A pessoa deixa de entrar e de enviar dados na hora. As viagens dela continuam guardadas. Dá para reativar depois.</p>', 'Desativar')) return;
    try { await contas({ acao: 'ativar', id: ba.dataset.ativar, ativo }); toast(ativo ? 'Usuário reativado.' : 'Usuário desativado.'); carregarPessoas(); } catch (err) { toast(err.message); }
  }
};

async function editarVeiculosDoMotorista(id) {
  const p = pessoas.find(x => x.id === id); if (!p) return;
  const atuais = new Set(veiculosDe(id));
  const lista = veiculos.filter(v => v.ativo || atuais.has(v.id));
  const corpo = lista.length
    ? `<p class="sec-txt">Marque os veículos que ${esc(p.nome)} usa. No app, eles aparecem primeiro na hora de iniciar uma viagem.</p>
      <div class="marcar">${lista.map(v => `<label><input type="checkbox" value="${esc(v.id)}" ${atuais.has(v.id) ? 'checked' : ''}>
        <b>${esc(v.placa)}</b><span>${esc(v.descricao)}${v.ativo ? '' : ' (fora de uso)'}</span></label>`).join('')}</div>`
    : '<p>Nenhum veículo cadastrado. Cadastre os veículos na aba VEÍCULOS.</p>';
  if (!await modal('Veículos de ' + p.nome, corpo, lista.length ? 'Salvar' : 'OK', !lista.length) || !lista.length) return;
  const marcados = new Set([...document.querySelectorAll('#mCorpo .marcar input:checked')].map(i => i.value));
  const add = [...marcados].filter(v => !atuais.has(v)), rem = [...atuais].filter(v => !marcados.has(v));
  if (!add.length && !rem.length) return toast('Nada para salvar.');
  try {
    if (add.length) await q(sb.from('veiculo_motoristas').insert(add.map(v => ({ veiculo_id: v, motorista_id: id }))));
    if (rem.length) await q(sb.from('veiculo_motoristas').delete().eq('motorista_id', id).in('veiculo_id', rem));
    toast('Veículos salvos.');
  } catch (e) { toast(e.message); }
  carregarPessoas();
}

// ---------- veículos ----------
const kmFmt = n => n == null ? '—' : (Number(n) % 1 ? num(n, 1) : num(n));
async function carregarVeiculos(silencioso) {
  // veiculos_resumo = veículos + KM atual, uso nos últimos 30 dias, motoristas e se está em viagem
  try { veiculos = await q(sb.from('veiculos_resumo').select('*').order('placa')); } catch (e) { if (!silencioso) toast(e.message); return; }
  $('tbVeiculos').innerHTML = veiculos.length ? veiculos.map(v => `<tr class="clic ${v.ativo ? '' : 'inativo'}" data-ficha-vei="${esc(v.id)}" title="Abrir a ficha do veículo">
    <td><b>${esc(v.placa)}</b></td><td>${esc(v.descricao)}</td>
    <td class="num">${v.km_atual == null ? '<span class="sec-txt">sem registro</span>' : `<b>${kmFmt(v.km_atual)}</b><span class="linha2 sec-txt">${dataHora(v.km_atualizado_em)}</span>`}</td>
    <td class="num">${num(v.viagens_30d)}</td><td class="num">${kmFmt(v.km_30d)}</td>
    <td>${(v.motoristas || []).length ? esc(v.motoristas.join(', ')) : '<span class="sec-txt">Nenhum</span>'}</td>
    <td>${v.em_viagem ? '<span class="badge and">● Em viagem</span>' : v.ativo ? '<span class="badge ok">✓ Em uso</span>' : '<span class="badge esc">Fora de uso</span>'}</td>
    <td style="text-align:right"><button class="btn sec peq" data-vei="${esc(v.id)}" data-v="${v.ativo ? 0 : 1}">${v.ativo ? 'Tirar de uso' : 'Voltar a usar'}</button></td></tr>`).join('')
    : '<tr><td colspan="8" class="vazio">Nenhum veículo cadastrado.</td></tr>';
}
$('btAddVei').onclick = async () => {
  const placa = $('vPlaca').value.trim().toUpperCase().replace(/[^A-Z0-9]/g, ''), descricao = $('vDesc').value.trim();
  if (placa.length < 7) return toast('Informe a placa (7 caracteres).');
  try { await q(sb.from('veiculos').insert({ placa, descricao })); $('vPlaca').value = $('vDesc').value = ''; toast('Veículo adicionado.'); carregarVeiculos(); }
  catch (e) { toast(/duplicate|unique/i.test(e.message) ? 'Essa placa já está cadastrada.' : e.message); }
};
$('tbVeiculos').onclick = async e => {
  const b = e.target.closest('[data-vei]');
  if (!b) { const tr = e.target.closest('[data-ficha-vei]'); if (tr) fichaVeiculo(tr.dataset.fichaVei); return; }
  try { await q(sb.from('veiculos').update({ ativo: b.dataset.v === '1' }).eq('id', b.dataset.vei)); carregarVeiculos(); } catch (err) { toast(err.message); }
};

// ---------- fichas (veículo e motorista) ----------
let fichaAtual = null, historico = [], viagensMot = [];
function abrirFicha(titulo, badge) {
  $('fTitulo').innerHTML = titulo; $('fBadge').innerHTML = badge || '';
  document.body.classList.add('ficha');
  $('fCorpo').scrollTop = 0;
}
$('fFechar').onclick = fecharFicha;
// clique numa viagem dentro da ficha abre o detalhe por cima
$('fCorpo').addEventListener('click', e => {
  const tr = e.target.closest('tr[data-id]'); if (tr && !e.target.closest('button, a')) abrir(tr.dataset.id);
});

// Diferença = KM inicial da viagem − KM anterior registrado do veículo
function celDiferenca(d) {
  if (d == null || Number(d) === 0) return '';
  const n = Number(d);
  return n > 0 ? `<span class="badge dif-pos" title="O veículo rodou sem registro no app">+${kmFmt(n)} km sem registro</span>`
    : `<span class="badge dif-neg" title="KM inicial menor que o último registrado">−${kmFmt(-n)} km: conferir digitação</span>`;
}
async function fichaVeiculo(id) {
  let v, hist;
  try {
    [v, hist] = await Promise.all([
      q(sb.from('veiculos_resumo').select('*').eq('id', id).single()),
      todas(() => sb.from('veiculo_historico').select('*').eq('veiculo_id', id).order('quando', { ascending: false }).order('tipo', { ascending: false })),
      carregarPessoas(true),
    ]);
  } catch (e) { return toast(e.message); }
  fichaAtual = { tipo: 'veiculo', id, v }; historico = hist;
  const motoristas = veiculosMotoristasIds(id).map(m => pessoas.find(p => p.id === m)).filter(Boolean);
  abrirFicha(`${esc(v.placa)}<span>·</span>${esc(v.descricao || 'Veículo')}`,
    v.em_viagem ? '<span class="badge and">● Em viagem</span>' : v.ativo ? '' : '<span class="badge esc">Fora de uso</span>');
  const ajustes = hist.filter(h => h.tipo === 'ajuste').length;
  const alertas = hist.filter(h => h.diferenca != null && Number(h.diferenca) !== 0).length;
  $('fCorpo').innerHTML = `
    <div class="km-topo">
      <div><small>KM atual</small><div class="km-grande">${kmFmt(v.km_atual)}<span>km</span></div>
        <small style="margin-top:4px">${v.km_atualizado_em ? 'registrado em ' + dataHora(v.km_atualizado_em) : 'nenhum KM registrado ainda'}</small></div>
      <span class="esp"></span>
      <button class="btn" id="fAjustarKm">Ajustar KM</button>
    </div>
    <div class="mini">
      <div><small>Viagens 30 dias</small><b>${num(v.viagens_30d)}</b></div>
      <div><small>KM 30 dias</small><b>${kmFmt(v.km_30d)}</b></div>
      <div><small>Eventos na linha do tempo</small><b>${num(hist.length)}</b></div>
      <div><small>Ajustes manuais</small><b>${num(ajustes)}</b></div>
      <div><small>Diferenças a conferir</small><b>${num(alertas)}</b></div>
    </div>
    <div class="cab-secao"><h3>Motoristas associados</h3><span class="esp"></span><button class="btn sec peq" id="fEditarMot">Editar motoristas</button></div>
    <div class="painel" style="margin:0">${motoristas.length ? motoristas.map(m => `<span class="etq" style="padding-right:8px;margin:0 6px 6px 0">${esc(m.nome)}${m.ativo ? '' : ' (desativado)'}</span>`).join('')
      : '<span class="sec-txt">Nenhum motorista associado. No app, este veículo aparece para todos, mas não fica entre os primeiros da lista de ninguém.</span>'}</div>
    <div class="cab-secao"><h3>Linha do tempo de KM</h3><span class="sec-txt">Mais recente primeiro. Viagens concluídas e ajustes manuais.</span><span class="esp"></span>
      <button class="btn sec peq" id="fCsvHist">↓ Linha do tempo (Excel)</button></div>
    <div class="tabela"><table>
      <thead><tr><th>Data</th><th>Tipo</th><th>Motorista / autor</th><th>Descrição</th><th class="num">KM inicial → final</th><th class="num">KM rodados</th><th>Diferença</th></tr></thead>
      <tbody>${hist.length ? hist.map(h => `<tr class="${h.tipo === 'ajuste' ? 'ajuste' : 'clic'}" ${h.tipo === 'viagem' ? `data-id="${esc(h.ref)}" title="Abrir a viagem"` : ''}>
        <td style="white-space:nowrap">${dataHora(h.quando)}</td>
        <td>${h.tipo === 'ajuste' ? '<span class="badge esc">Ajuste</span>' : '<span class="badge ok">Viagem</span>'}</td>
        <td>${esc(h.quem)}</td><td>${esc(h.descricao)}</td>
        <td class="num" style="white-space:nowrap">${h.tipo === 'viagem' ? `${kmFmt(h.km_inicial)} → ${kmFmt(h.km)}` : `→ <b>${kmFmt(h.km)}</b>`}</td>
        <td class="num">${h.km_rodados == null ? '' : kmFmt(h.km_rodados)}</td>
        <td>${celDiferenca(h.diferenca)}</td></tr>`).join('')
      : '<tr><td colspan="7" class="vazio">Nenhuma viagem concluída nem ajuste para este veículo.</td></tr>'}</tbody>
    </table></div>
    <p class="sec-txt"><b>Diferença</b> = KM inicial da viagem menos o último KM registrado. Positivo: o veículo rodou sem registro no app. Negativo: provável erro de digitação.
      Viagens sem veículo (app antigo) não entram aqui; escolha o veículo no detalhe da viagem.</p>`;
  $('fAjustarKm').onclick = () => ajustarKm(v);
  $('fEditarMot').onclick = () => editarMotoristasDoVeiculo(v);
  $('fCsvHist').onclick = () => {
    const l = [['Data', 'Hora', 'Tipo', 'Motorista / autor', 'Descrição', 'KM inicial', 'KM final', 'KM rodados', 'KM anterior', 'Diferença', 'Situação da diferença']];
    hist.forEach(h => {
      const d = h.diferenca == null ? null : Number(h.diferenca);
      l.push([data(h.quando), hora(h.quando), h.tipo === 'ajuste' ? 'Ajuste' : 'Viagem', h.quem, h.descricao, dec(h.km_inicial), dec(h.km), dec(h.km_rodados),
        dec(h.km_anterior), d ? dec(d) : '', !d ? '' : d > 0 ? 'Sem registro' : 'Conferir digitação']);
    });
    baixarCsv(`linha_do_tempo_${v.placa}.csv`, l);
  };
}
const veiculosMotoristasIds = veiculoId => vinculos.filter(x => x.veiculo_id === veiculoId).map(x => x.motorista_id);

async function ajustarKm(v) {
  const p = dialogo('Ajustar KM · ' + v.placa, `<div class="grade-form">
      <div class="l2"><label for="ajKm">KM do painel</label><input id="ajKm" class="mono" inputmode="decimal" placeholder="${v.km_atual == null ? 'Ex.: 152340' : esc(kmFmt(v.km_atual))}"></div>
      <div class="l2"><label for="ajData">Data e hora da leitura</label><input id="ajData" type="datetime-local" value="${paraInputDH(new Date().toISOString())}"></div>
      <div class="l4"><label for="ajMotivo">Motivo (obrigatório)</label><textarea id="ajMotivo" rows="2" placeholder="Ex.: troca do painel; viagem feita sem o app; correção de digitação"></textarea></div>
    </div>
    <p class="sec-txt">KM atual registrado: <b>${kmFmt(v.km_atual)}</b>${v.km_atualizado_em ? ' em ' + dataHora(v.km_atualizado_em) : ''}. O ajuste entra na linha do tempo com o seu nome
      e vira o KM atual se for o registro mais recente.</p>`, 'Salvar ajuste', async () => {
    const km = lerNum($('ajKm').value), dataH = deInputDH($('ajData').value), motivo = $('ajMotivo').value.trim();
    if (km == null || isNaN(km) || km < 0) throw new Error('Informe o KM (só números).');
    if (!dataH) throw new Error('Informe a data e a hora.');
    if (ms(dataH) > Date.now() + 5 * 60000) throw new Error('A data não pode ser no futuro.');
    if (!motivo) throw new Error('Informe o motivo do ajuste.');
    await q(sb.from('km_ajustes').insert({ veiculo_id: v.id, km, data: dataH, motivo }));
  });
  setTimeout(() => $('ajKm') && $('ajKm').focus(), 50);
  if (!await p) return;
  toast('Ajuste de KM salvo.');
  carregarVeiculos(true); fichaVeiculo(v.id);
}

async function editarMotoristasDoVeiculo(v) {
  const atuais = new Set(veiculosMotoristasIds(v.id));
  const lista = pessoas.filter(p => p.papel === 'motorista' && (p.ativo || atuais.has(p.id)));
  if (!lista.length) return modal('Motoristas de ' + v.placa, '<p>Nenhum motorista cadastrado. Cadastre na aba USUÁRIOS.</p>', 'OK', true);
  const p = dialogo('Motoristas de ' + v.placa, `<p class="sec-txt">Marque quem usa este veículo. No app, ele aparece primeiro para esses motoristas.</p>
    <div class="marcar">${lista.map(m => `<label><input type="checkbox" value="${esc(m.id)}" ${atuais.has(m.id) ? 'checked' : ''}>
      <b>${esc(m.nome)}</b><span>${esc(m.usuario || '')}${m.ativo ? '' : ' (desativado)'}</span></label>`).join('')}</div>`, 'Salvar', async () => {
    const marc = new Set([...document.querySelectorAll('#mCorpo .marcar input:checked')].map(i => i.value));
    const add = [...marc].filter(x => !atuais.has(x)), rem = [...atuais].filter(x => !marc.has(x));
    if (add.length) await q(sb.from('veiculo_motoristas').insert(add.map(m => ({ veiculo_id: v.id, motorista_id: m }))));
    if (rem.length) await q(sb.from('veiculo_motoristas').delete().eq('veiculo_id', v.id).in('motorista_id', rem));
  });
  if (!await p) return;
  toast('Motoristas salvos.');
  carregarVeiculos(true); fichaVeiculo(v.id);
}

async function fichaMotorista(id) {
  let r, vs;
  try {
    [r, vs] = await Promise.all([
      q(sb.from('motoristas_resumo').select('*').eq('id', id).maybeSingle()),
      todas(() => sb.from('viagens').select(COLS).eq('motorista_id', id).is('excluida_em', null).order('inicio', { ascending: false })),
    ]);
  } catch (e) { return toast(e.message); }
  if (!r) return toast('Motorista não encontrado.');
  fichaAtual = { tipo: 'motorista', id }; viagensMot = vs;
  abrirFicha(esc(r.nome), (r.em_viagem ? '<span class="badge and">● Em viagem</span> ' : '') + (r.ativo ? '' : '<span class="badge del">✕ Desativado</span>'));
  $('fCorpo').innerHTML = `
    <div class="mini seis">
      <div><small>Viagens</small><b>${num(r.viagens)}</b></div>
      <div><small>Viagens 30 dias</small><b>${num(r.viagens_30d)}</b></div>
      <div><small>KM total</small><b>${kmFmt(r.km_total)}</b></div>
      <div><small>KM 30 dias</small><b>${kmFmt(r.km_30d)}</b></div>
      <div><small>Horas em viagem</small><b>${dur(Number(r.horas_total) * 60)}</b></div>
      <div><small>Horas paradas</small><b>${dur(Number(r.horas_parado) * 60)}</b></div>
    </div>
    <div class="mini tres">
      <div><small>Usuário do app</small><b style="font-size:15px">${esc(r.usuario || '—')}</b></div>
      <div><small>Última viagem</small><b style="font-size:15px">${r.ultima_viagem ? dataHora(r.ultima_viagem) : '—'}</b></div>
      <div><small>Veículos associados</small><b style="font-size:15px">${(r.veiculos || []).length ? esc(r.veiculos.join(', ')) : 'nenhum'}</b></div>
    </div>
    <div class="cab-secao"><h3>Viagens</h3><span class="sec-txt">${num(vs.length)} no total, mais recentes primeiro. Clique para abrir.</span><span class="esp"></span>
      <button class="btn sec peq" id="fVeicMot">Veículos</button>
      <button class="btn sec peq" id="fCsvMot">↓ Viagens (Excel)</button></div>
    <div class="tabela"><table><thead>${CAB_VIAGENS}</thead>
      <tbody>${vs.length ? vs.map(linhaViagem).join('') : '<tr><td colspan="10" class="vazio">Nenhuma viagem deste motorista.</td></tr>'}</tbody></table></div>
    <p class="sec-txt">Totais de viagens concluídas. Viagens antigas lançadas só com o nome digitado (sem o cadastro do motorista) não aparecem aqui.</p>`;
  $('fCsvMot').onclick = () => csvViagens(vs, `viagens_${(r.usuario || r.nome).replace(/[^\w.-]+/g, '_')}.csv`);
  $('fVeicMot').onclick = async () => { await editarVeiculosDoMotorista(id); fichaMotorista(id); };
}

// ---------- celular ----------
function qrImg(texto) {
  if (typeof qrcode === 'undefined') return '<p class="erro-txt">Gerador de QR indisponível.</p>';
  const qq = qrcode(0, 'M'); qq.addData(texto); qq.make();
  return `<img alt="QR code para baixar o app" src="${qq.createDataURL(8, 2)}">`;
}
async function renderCelular() {
  $('qrApk').innerHTML = qrImg(IW8.APK_URL);
  try { cfg = await q(sb.from('config').select('*').eq('id', 1).single()); } catch (_) {}
  $('txtApk').innerHTML = cfg.apk_versao
    ? `Versão ${esc(cfg.apk_versao)} · publicada em ${dataHora(cfg.apk_atualizado_em)}<br><a href="${esc(IW8.APK_URL)}">baixar por aqui</a>`
    : '<span class="erro-txt">O app ainda não foi publicado. Ele aparece aqui depois da primeira compilação no GitHub.</span>';
}

// ---------- ajustes ----------
$('btCfg').onclick = async () => {
  const raio = lerNum($('cRaio').value), min = lerNum($('cMin').value);
  if (!(raio > 0) || !(min > 0)) return toast('Informe valores maiores que zero.');
  const b = $('btCfg'); b.disabled = true;
  try { await q(sb.rpc('salvar_config_paradas', { p_raio: raio, p_min: min })); cfg.raio_parada_m = raio; cfg.parada_min_minutos = min; toast('Salvo. Viagens recalculadas.'); carregar(); }
  catch (e) { toast(e.message); }
  finally { b.disabled = false; }
};
$('btSenha').onclick = async () => {
  const s = $('sNova').value;
  if (s !== $('sNova2').value) return toast('As senhas não conferem.');
  if (s.length < 10) return toast('A senha precisa ter pelo menos 10 caracteres.');
  try { await q(sb.auth.updateUser({ password: s })); $('sNova').value = $('sNova2').value = ''; toast('Senha trocada.'); } catch (e) { toast(e.message); }
};

// ---------- login ----------
function mostrarLogin(msg) {
  $('login').hidden = false; $('lgErro').textContent = msg || '';
  $('lgEntrarBox').hidden = false; $('lgPrimeiroBox').hidden = true;
  setTimeout(() => $('lgEmail').focus(), 50);
}
async function entrar() {
  $('lgErro').textContent = '';
  const { error } = await sb.auth.signInWithPassword({ email: $('lgEmail').value.trim(), password: $('lgSenha').value });
  if (error) { $('lgErro').textContent = /invalid/i.test(error.message) ? 'E-mail ou senha incorretos.' : msgErro(error); return; }
  $('lgSenha').value = '';
  await iniciarApp();
}
$('lgEntrar').onclick = entrar;
['lgEmail', 'lgSenha'].forEach(id => $(id).addEventListener('keydown', e => { if (e.key === 'Enter') entrar(); }));
$('lgIrPrimeiro').onclick = () => { $('lgEntrarBox').hidden = true; $('lgPrimeiroBox').hidden = false; $('lgErro').textContent = ''; };
$('lgVoltar').onclick = () => mostrarLogin();
$('paCriar').onclick = async () => {
  const s = $('paSenha').value;
  if (s !== $('paSenha2').value) { $('lgErro').textContent = 'As senhas não conferem.'; return; }
  try {
    await contas({ acao: 'primeiro_acesso', codigo: $('paCodigo').value, nome: $('paNome').value, email: $('paEmail').value, senha: s });
    const { error } = await sb.auth.signInWithPassword({ email: $('paEmail').value.trim(), password: s });
    if (error) throw error;
    await iniciarApp();
  } catch (e) { $('lgErro').textContent = msgErro(e); }
};
$('btSair').onclick = $('btSair2').onclick = async () => { await sb.auth.signOut(); location.reload(); };

// ---------- início ----------
async function iniciarApp() {
  const { data: { user } } = await sb.auth.getUser();
  if (!user) return mostrarLogin();
  let p;
  try { p = await q(sb.from('perfis').select('*').eq('id', user.id).maybeSingle()); } catch (e) { return mostrarLogin(e.message); }
  if (!p || !p.ativo || p.papel !== 'escritorio') {
    await sb.auth.signOut();
    return mostrarLogin(p && p.papel === 'motorista' ? 'Motoristas usam o app no celular. Este site é do escritório.' : 'Seu acesso não está ativo no escritório.');
  }
  eu = p;
  $('login').hidden = true;
  $('quem').textContent = $('quem2').textContent = p.nome;
  try { cfg = await q(sb.from('config').select('*').eq('id', 1).single()); } catch (_) {}
  await Promise.all([carregarRotas(true), carregarPessoas(true)]); // rotas já carrega locais e veículos
  await carregar();
  if (!p.ocultar_instrucoes && !instrucoesVistas) { instrucoesVistas = true; abrirInstrucoes(); }
  if (iniciado) return;
  iniciado = true;
  setInterval(() => { if (!document.hidden && $('login').hidden) carregar(); }, 30000);
  setInterval(() => {
    if (aberta && aberta.status !== 'concluida' && !document.hidden && !document.activeElement.closest('#gaveta')) abrir(aberta.id, true);
  }, 30000);
}
(function () {
  const hoje = new Date(), ini = new Date(); ini.setDate(ini.getDate() - 30);
  $('fDe').value = paraInputData(ini); $('fAte').value = paraInputData(hoje);
  iniciarApp();
})();
