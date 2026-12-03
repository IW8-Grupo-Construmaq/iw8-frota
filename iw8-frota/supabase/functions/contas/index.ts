// Função "contas": cadastro de pessoas do escritório e de motoristas.
// Motoristas entram no app com USUÁRIO + PIN de 6 dígitos. Por baixo, o Supabase
// usa um e-mail interno (<usuario>@motorista.iw8.invalid) que nunca recebe mensagens.
import { createClient } from "npm:@supabase/supabase-js@2";

const URL_SB = Deno.env.get("SUPABASE_URL")!;
const SERVICE = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const admin = createClient(URL_SB, SERVICE, { auth: { persistSession: false } });

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const resp = (corpo: unknown, status = 200) =>
  new Response(JSON.stringify(corpo), { status, headers: { ...CORS, "Content-Type": "application/json" } });
const erro = (msg: string, status = 400) => resp({ erro: msg }, status);

export const DOMINIO_MOTORISTA = "motorista.iw8.invalid";
const usuarioValido = (u: string) => /^[a-z0-9._-]{3,30}$/.test(u);
const pinValido = (p: string) => /^\d{6}$/.test(p);
const pinFraco = (p: string) => /^(\d)\1{5}$/.test(p) || "0123456789".includes(p) || "9876543210".includes(p);

async function sha256(txt: string) {
  const b = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(txt));
  return [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, "0")).join("");
}

async function quemChama(req: Request) {
  const tok = (req.headers.get("Authorization") || "").replace(/^Bearer\s+/i, "");
  if (!tok) return null;
  const { data, error } = await admin.auth.getUser(tok);
  if (error || !data.user) return null;
  const { data: p } = await admin.from("perfis").select("id,papel,ativo").eq("id", data.user.id).maybeSingle();
  return p && p.ativo ? p : null;
}

async function criarUsuario(email: string, senha: string, perfil: Record<string, unknown>) {
  const { data, error } = await admin.auth.admin.createUser({ email, password: senha, email_confirm: true });
  if (error || !data.user) {
    const m = error?.message || "";
    if (/already|registered|exists/i.test(m)) throw new Error("Já existe alguém cadastrado com esse login.");
    throw new Error("Não consegui criar o acesso: " + m);
  }
  const { error: e2 } = await admin.from("perfis").insert({ id: data.user.id, ...perfil });
  if (e2) {
    await admin.auth.admin.deleteUser(data.user.id);
    throw new Error("Não consegui salvar o perfil: " + e2.message);
  }
  return data.user.id;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return erro("método não permitido", 405);
  let b: Record<string, any>;
  try { b = await req.json(); } catch { return erro("dados inválidos"); }
  const acao = String(b.acao || "");

  try {
    // ---------- primeiro acesso: cria a primeira pessoa do escritório com o código de uso único ----------
    if (acao === "primeiro_acesso") {
      const codigo = String(b.codigo || "").trim().toUpperCase();
      const email = String(b.email || "").trim().toLowerCase();
      const senha = String(b.senha || "");
      const nome = String(b.nome || "").trim();
      if (!codigo || !email.includes("@") || !nome) return erro("Preencha código, nome e e-mail.");
      if (senha.length < 10) return erro("A senha precisa ter pelo menos 10 caracteres.");
      const h = await sha256(codigo);
      const { data: apagado } = await admin.from("primeiro_acesso").delete().eq("codigo_hash", h).select();
      if (!apagado || !apagado.length) return erro("Código inválido ou já usado.", 403);
      try {
        await criarUsuario(email, senha, { nome, email, papel: "escritorio" });
      } catch (e) {
        await admin.from("primeiro_acesso").insert({ codigo_hash: h }); // devolve o código se falhou
        throw e;
      }
      return resp({ ok: true });
    }

    // ---------- demais ações: só para o escritório ----------
    const eu = await quemChama(req);
    if (!eu || eu.papel !== "escritorio") return erro("Acesso permitido só ao escritório.", 403);

    if (acao === "criar_motorista") {
      const nome = String(b.nome || "").trim();
      const usuario = String(b.usuario || "").trim().toLowerCase();
      const pin = String(b.pin || "").trim();
      if (!nome) return erro("Informe o nome do motorista.");
      if (!usuarioValido(usuario)) return erro("Usuário: 3 a 30 letras minúsculas, números, ponto ou traço, sem espaços.");
      if (!pinValido(pin) || pinFraco(pin)) return erro("O PIN precisa ter 6 números e não pode ser sequência (123456) nem repetido (111111).");
      const id = await criarUsuario(`${usuario}@${DOMINIO_MOTORISTA}`, pin, { nome, usuario, papel: "motorista" });
      return resp({ ok: true, id });
    }

    if (acao === "criar_escritorio") {
      const nome = String(b.nome || "").trim();
      const email = String(b.email || "").trim().toLowerCase();
      const senha = String(b.senha || "");
      if (!nome || !email.includes("@") || email.endsWith(DOMINIO_MOTORISTA)) return erro("Informe nome e e-mail válidos.");
      if (senha.length < 10) return erro("A senha precisa ter pelo menos 10 caracteres.");
      const id = await criarUsuario(email, senha, { nome, email, papel: "escritorio" });
      return resp({ ok: true, id });
    }

    if (acao === "novo_pin" || acao === "nova_senha") {
      const id = String(b.id || "");
      const { data: p } = await admin.from("perfis").select("papel").eq("id", id).maybeSingle();
      if (!p) return erro("Pessoa não encontrada.", 404);
      const senha = String(b.senha || b.pin || "");
      if (p.papel === "motorista" && (!pinValido(senha) || pinFraco(senha))) return erro("O PIN precisa ter 6 números, sem sequência nem repetição.");
      if (p.papel === "escritorio" && senha.length < 10) return erro("A senha precisa ter pelo menos 10 caracteres.");
      const { error } = await admin.auth.admin.updateUserById(id, { password: senha });
      if (error) return erro(error.message);
      return resp({ ok: true });
    }

    if (acao === "ativar") {
      const id = String(b.id || "");
      const ativo = !!b.ativo;
      if (id === eu.id && !ativo) return erro("Você não pode desativar o seu próprio acesso.");
      const { error } = await admin.from("perfis").update({ ativo }).eq("id", id);
      if (error) return erro(error.message);
      await admin.auth.admin.updateUserById(id, { ban_duration: ativo ? "none" : "876000h" });
      return resp({ ok: true });
    }

    return erro("ação desconhecida");
  } catch (e) {
    return erro((e as Error).message || String(e), 400);
  }
});
