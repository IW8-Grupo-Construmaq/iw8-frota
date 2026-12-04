// Função "resolver-local": recebe um link do Google Maps (ou "lat, lon") e devolve
// latitude, longitude e, quando o link traz, o nome do lugar. Só para o escritório.
// Não usa chave do Google: lê as coordenadas que o próprio link carrega.
import { CORS, erro, quemChama, resp } from "./acesso.ts";

const HOSTS = /(^|\.)(google\.[a-z.]+|goo\.gl|g\.co)$/i;
const num = (s: string) => Number(s.replace(",", "."));
const ok = (lat: number, lon: number) =>
  isFinite(lat) && isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && !(lat === 0 && lon === 0);

function extrair(u: string) {
  const d = decodeURIComponent(u);
  // 1) pino do lugar (mais preciso): ...!3d-23.55!4d-46.63
  let m = d.match(/!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)/);
  if (m) return { lat: num(m[1]), lon: num(m[2]), precisao: "pino" };
  // 2) parâmetros com "lat,lon"
  m = d.match(/[?&](?:q|query|ll|destination|daddr|center)=(-?\d+(?:\.\d+)?),\s*\+?(-?\d+(?:\.\d+)?)/);
  if (m) return { lat: num(m[1]), lon: num(m[2]), precisao: "pino" };
  // 3) /search/-23.5,-46.6  ou  /place/-23.5,-46.6
  m = d.match(/\/(?:search|place)\/(-?\d+(?:\.\d+)?),\s*\+?(-?\d+(?:\.\d+)?)/);
  if (m) return { lat: num(m[1]), lon: num(m[2]), precisao: "pino" };
  // 4) centro do mapa: @-23.55,-46.63,17z (menos preciso)
  m = d.match(/@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)/);
  if (m) return { lat: num(m[1]), lon: num(m[2]), precisao: "centro_do_mapa" };
  return null;
}

function nomeDoLink(u: string) {
  const m = u.match(/\/place\/([^/@?]+)/);
  if (!m) return "";
  const n = decodeURIComponent(m[1].replace(/\+/g, " ")).trim();
  return /^-?\d/.test(n) ? "" : n.slice(0, 120);
}

async function seguirRedirecionamentos(link: string) {
  let atual = link;
  for (let i = 0; i < 6; i++) {
    const host = new URL(atual).hostname;
    if (!HOSTS.test(host)) throw new Error("O link levou para fora do Google Maps.");
    if (extrair(atual)) return atual;
    const r = await fetch(atual, { redirect: "manual", headers: { "User-Agent": "Mozilla/5.0 (IW8 Frota)" } });
    const prox = r.headers.get("location");
    if (!prox) return atual;
    atual = new URL(prox, atual).toString();
  }
  return atual;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return erro("método não permitido", 405);
  const quem = await quemChama(req);
  if (!quem || quem.papel !== "escritorio") return erro("acesso negado", 403);
  let b: Record<string, unknown>;
  try { b = await req.json(); } catch { return erro("dados inválidos"); }
  const texto = String(b.link || "").trim().slice(0, 2000);
  if (!texto) return erro("Cole o link do Google Maps.");

  // "lat, lon" digitado direto
  const direto = texto.match(/^(-?\d+(?:[.,]\d+)?)\s*[,;\s]\s*(-?\d+(?:[.,]\d+)?)$/);
  if (direto) {
    const lat = num(direto[1]), lon = num(direto[2]);
    if (!ok(lat, lon)) return erro("Coordenadas fora do mapa.");
    return resp({ lat, lon, nome: "", precisao: "pino", link: "" });
  }

  let url: URL;
  try { url = new URL(texto.match(/https?:\/\/\S+/)?.[0] || texto); } catch { return erro("Isso não parece um link."); }
  if (!HOSTS.test(url.hostname)) return erro("Use um link do Google Maps (maps.google.com ou maps.app.goo.gl).");

  try {
    const final = await seguirRedirecionamentos(url.toString());
    const c = extrair(final);
    if (!c || !ok(c.lat, c.lon)) {
      return erro("Não achei as coordenadas nesse link. No Google Maps, toque no lugar para fixar um alfinete e use Compartilhar → Copiar link.", 422);
    }
    return resp({ ...c, nome: nomeDoLink(final), link: final });
  } catch (e) {
    return erro(e instanceof Error ? e.message : "Não consegui abrir o link.", 422);
  }
});
