// Função "estimar-rota": tempo e distância de carro entre os locais de uma rota, em ordem.
// Usa o OSRM (OpenStreetMap), gratuito e sem chave. É uma estimativa de carro: caminhão
// costuma levar mais. Grava o resultado na rota. Só para o escritório.
// Para trocar pelo Google no futuro, mude só a função "calcular".
import { CORS, admin, erro, quemChama, resp } from "./acesso.ts";

async function calcular(pontos: { lat: number; lon: number }[]) {
  const coords = pontos.map((p) => `${p.lon.toFixed(6)},${p.lat.toFixed(6)}`).join(";");
  const r = await fetch(`https://router.project-osrm.org/route/v1/driving/${coords}?overview=false&alternatives=false`, {
    headers: { "User-Agent": "IW8-Frota/1.0 (estimativa de rotas internas)" },
  });
  if (!r.ok) throw new Error("O serviço de rotas não respondeu (" + r.status + "). Tente de novo em instantes.");
  const j = await r.json();
  if (j.code !== "Ok" || !j.routes?.length) throw new Error("Não foi possível traçar um caminho entre esses locais.");
  return { duracao_s: Math.round(j.routes[0].duration), distancia_m: Math.round(j.routes[0].distance) };
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return erro("método não permitido", 405);
  const quem = await quemChama(req);
  if (!quem || quem.papel !== "escritorio") return erro("acesso negado", 403);
  let b: Record<string, unknown>;
  try { b = await req.json(); } catch { return erro("dados inválidos"); }
  const rotaId = String(b.rota_id || "");
  if (!/^[0-9a-f-]{36}$/i.test(rotaId)) return erro("Informe rota_id.");

  const { data: rl, error } = await admin.from("rota_locais")
    .select("ordem, locais(lat, lon)").eq("rota_id", rotaId).order("ordem");
  if (error) return erro(error.message, 500);
  const pontos = (rl || []).map((x: any) => x.locais).filter(Boolean);
  if (pontos.length < 2) return erro("A rota precisa de pelo menos dois locais.");

  try {
    const est = await calcular(pontos);
    const { error: e2 } = await admin.from("rotas").update({
      ...est, estimado_em: new Date().toISOString(), estimativa_fonte: "osrm",
    }).eq("id", rotaId);
    if (e2) return erro(e2.message, 500);
    return resp({ ok: true, ...est, fonte: "osrm" });
  } catch (e) {
    return erro(e instanceof Error ? e.message : "Falha na estimativa.", 502);
  }
});
