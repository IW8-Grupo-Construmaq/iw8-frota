// Função "publicar-apk": a compilação do GitHub envia o APK novo para cá.
// Protegida por um token próprio (guardado no GitHub como APK_UPLOAD_TOKEN); no banco fica só o hash.
import { createClient } from "npm:@supabase/supabase-js@2";

const admin = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, {
  auth: { persistSession: false },
});
async function sha256(txt: string) {
  const b = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(txt));
  return [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, "0")).join("");
}

function iguais(a: string, b: string) {
  if (!a || a.length !== b.length) return false;
  let d = 0;
  for (let i = 0; i < a.length; i++) d |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return d === 0;
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return new Response("método não permitido", { status: 405 });
  const tok = req.headers.get("x-upload-token") || "";
  const { data: seg } = await admin.from("segredos").select("hash").eq("nome", "apk_upload").maybeSingle();
  if (!tok || !seg || !iguais(await sha256(tok), seg.hash)) {
    return new Response(JSON.stringify({ erro: "token inválido" }), { status: 401 });
  }
  const versao = (req.headers.get("x-versao") || "").slice(0, 40);
  const corpo = new Uint8Array(await req.arrayBuffer());
  // APK é um arquivo ZIP: começa com "PK"
  if (corpo.length < 1000 || corpo[0] !== 0x50 || corpo[1] !== 0x4b) {
    return new Response(JSON.stringify({ erro: "arquivo não parece um APK" }), { status: 400 });
  }
  const { error } = await admin.storage.from("app").upload("IW8-Caminhao.apk", corpo, {
    contentType: "application/vnd.android.package-archive",
    upsert: true,
    cacheControl: "60",
  });
  if (error) return new Response(JSON.stringify({ erro: error.message }), { status: 500 });
  await admin.from("config").update({ apk_versao: versao || null, apk_atualizado_em: new Date().toISOString() }).eq("id", 1);
  return new Response(JSON.stringify({ ok: true, versao }), { headers: { "Content-Type": "application/json" } });
});
