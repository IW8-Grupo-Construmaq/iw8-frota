package br.com.iw8construmaq.caminhao

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** Endereço do Supabase. A chave pública pode ficar no app: o acesso é controlado pelas regras do banco. */
object Servidor {
    const val URL = "https://apyoefoznnkztbqtjenr.supabase.co"
    const val CHAVE = "sb_publishable_EvDMmaGqyskopnh62bwH8A_yvBbi3pn"
    const val DOMINIO_MOTORISTA = "motorista.iw8.invalid"
}

class ErroSessao(msg: String) : IOException(msg)
class ErroAcesso(msg: String) : IOException(msg)

class Resposta(val codigo: Int, val corpo: String)

/** Faz uma chamada HTTPS ao Supabase. Chamar fora da thread principal. */
fun chamar(metodo: String, caminho: String, corpo: String?, token: String?): Resposta {
    var con: HttpURLConnection? = null
    try {
        con = URL(Servidor.URL + caminho).openConnection() as HttpURLConnection
        con.connectTimeout = 10000
        con.readTimeout = 30000
        con.requestMethod = metodo
        con.setRequestProperty("apikey", Servidor.CHAVE)
        if (token != null) con.setRequestProperty("Authorization", "Bearer $token")
        con.setRequestProperty("Accept", "application/json")
        if (corpo != null) {
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            con.outputStream.use { it.write(corpo.toByteArray(Charsets.UTF_8)) }
        }
        val code = con.responseCode
        val st = if (code in 200..299) con.inputStream else con.errorStream
        val txt = st?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        return Resposta(code, txt)
    } finally {
        con?.disconnect()
    }
}

/** Login do motorista (usuário + PIN) e a sessão guardada no celular. */
object Conta {
    private fun p(c: Context) = c.getSharedPreferences("conta", Context.MODE_PRIVATE)
    private val trava = Any()

    fun logado(c: Context) = p(c).getString("refresh", "").orEmpty().isNotEmpty()
    fun uid(c: Context): String = p(c).getString("uid", "") ?: ""
    fun nome(c: Context): String = p(c).getString("nome", "") ?: ""
    fun usuario(c: Context): String = p(c).getString("usuario", "") ?: ""
    fun ultimaSync(c: Context): Long = p(c).getLong("ultimaSync", 0L)
    fun erro(c: Context): String = p(c).getString("erro", "") ?: ""

    fun registrar(c: Context, ok: Boolean, erro: String) {
        val e = p(c).edit().putString("erro", erro)
        if (ok) e.putLong("ultimaSync", System.currentTimeMillis())
        e.apply()
    }

    private fun guardarSessao(c: Context, j: JSONObject) {
        val expira = System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000
        p(c).edit()
            .putString("access", j.getString("access_token"))
            .putString("refresh", j.getString("refresh_token"))
            .putLong("expira", expira)
            .putString("uid", j.getJSONObject("user").getString("id"))
            .apply()
    }

    /** Entra com usuário e PIN. Devolve mensagem de erro ou null se deu certo. Fora da thread principal. */
    fun entrar(c: Context, usuario: String, pin: String): String? {
        val u = usuario.trim().lowercase()
        if (!Regex("^[a-z0-9._-]{3,30}$").matches(u)) return "Usuário inválido."
        if (!Regex("^\\d{6}$").matches(pin)) return "O PIN tem 6 números."
        val r = try {
            chamar("POST", "/auth/v1/token?grant_type=password",
                JSONObject().put("email", "$u@${Servidor.DOMINIO_MOTORISTA}").put("password", pin).toString(), null)
        } catch (e: Exception) {
            return "Sem internet. Conecte-se para entrar pela primeira vez."
        }
        if (r.codigo == 400 || r.codigo == 401) return "Usuário ou PIN incorretos."
        if (r.codigo == 429) return "Muitas tentativas. Aguarde alguns minutos."
        if (r.codigo !in 200..299) return "O servidor não respondeu (erro ${r.codigo})."
        val j = JSONObject(r.corpo)
        val uid = j.getJSONObject("user").getString("id")
        val tok = j.getString("access_token")
        val perf = chamar("GET", "/rest/v1/perfis?id=eq.$uid&select=nome,papel,ativo", null, tok)
        val arr = if (perf.codigo in 200..299) JSONArray(perf.corpo) else JSONArray()
        if (arr.length() == 0) return "Cadastro não encontrado. Fale com o escritório."
        val pf = arr.getJSONObject(0)
        if (pf.optString("papel") != "motorista") return "Este acesso não é de motorista."
        if (!pf.optBoolean("ativo", false)) return "Seu acesso está desativado. Fale com o escritório."
        synchronized(trava) {
            guardarSessao(c, j)
            p(c).edit().putString("nome", pf.optString("nome")).putString("usuario", u).putString("erro", "").apply()
        }
        return null
    }

    fun sair(c: Context) {
        p(c).edit().clear().apply()
        Db.get(c).limparCache()
        Avisos.limpar(c)
    }

    /** Token válido para chamar o servidor (renova sozinho quando vence). Fora da thread principal. */
    fun token(c: Context, forcarRenovacao: Boolean = false): String {
        synchronized(trava) {
            val pr = p(c)
            val access = pr.getString("access", "") ?: ""
            if (!forcarRenovacao && access.isNotEmpty() && pr.getLong("expira", 0) - 120_000 > System.currentTimeMillis()) return access
            val refresh = pr.getString("refresh", "") ?: ""
            if (refresh.isEmpty()) throw ErroSessao("Entre de novo com seu usuário e PIN.")
            val r = chamar("POST", "/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", refresh).toString(), null)
            if (r.codigo == 400 || r.codigo == 401 || r.codigo == 403) {
                pr.edit().remove("access").remove("refresh").apply()
                throw ErroSessao("Sua sessão expirou ou o acesso mudou. Entre de novo com seu usuário e PIN.")
            }
            if (r.codigo !in 200..299) throw IOException("HTTP ${r.codigo}")
            guardarSessao(c, JSONObject(r.corpo))
            return pr.getString("access", "") ?: ""
        }
    }
}

/**
 * Avisos do servidor (campo `aviso` da resposta de sincronizar_viagem), guardados para mostrar
 * ao motorista uma vez só, sem bloquear nada.
 */
object Avisos {
    private fun p(c: Context) = c.getSharedPreferences("avisos", Context.MODE_PRIVATE)

    fun texto(codigo: String): String? = when (codigo) {
        "programacao_ja_iniciada" -> "Outro motorista já iniciou esta viagem programada. A sua foi registrada como viagem avulsa."
        "programacao_cancelada" -> "O escritório cancelou esta programação. A viagem foi registrada como avulsa."
        "programacao_de_outro" -> "Esta programação não está mais destinada a você. A viagem foi registrada como avulsa."
        "rota_nao_salva_locais_livres" -> "A rota não foi salva porque há locais digitados. Peça ao escritório para cadastrá-los."
        else -> null
    }

    /** Guarda um aviso (um por viagem e código, sem repetir). */
    @Synchronized
    fun guardar(c: Context, viagemId: String, codigo: String) {
        val txt = texto(codigo) ?: return
        val chave = "$viagemId|$codigo"
        val pr = p(c)
        if (pr.getBoolean("visto:$chave", false)) return
        val a = try { JSONArray(pr.getString("fila", "[]")) } catch (e: Exception) { JSONArray() }
        for (i in 0 until a.length()) if (a.getJSONObject(i).optString("chave") == chave) return
        a.put(JSONObject().put("chave", chave).put("texto", txt))
        pr.edit().putString("fila", a.toString()).apply()
    }

    /** Devolve os avisos ainda não mostrados e os marca como vistos. */
    @Synchronized
    fun pegar(c: Context): List<String> {
        val pr = p(c)
        val a = try { JSONArray(pr.getString("fila", "[]")) } catch (e: Exception) { JSONArray() }
        if (a.length() == 0) return emptyList()
        val e = pr.edit().putString("fila", "[]")
        val l = (0 until a.length()).map { a.getJSONObject(it) }
        l.forEach { e.putBoolean("visto:" + it.optString("chave"), true) }
        e.apply()
        return l.map { it.optString("texto") }
    }

    fun limpar(c: Context) = p(c).edit().clear().apply()
}

/** Envia ao Supabase as viagens e os pontos ainda não enviados. Chamar fora da thread principal. */
object Sync {
    private val trava = Any()
    private const val MAX_PONTOS = 3000

    private const val CACHE_INTERVALO = 10 * 60_000L

    @Volatile
    var executando = false
        private set

    /**
     * Baixa para o celular os veículos, os locais e as programações abertas do motorista.
     * Com [forcar] = false, só baixa se a última atualização tiver mais de 10 minutos
     * (o envio roda a cada 30 s durante a viagem; não precisa baixar listas toda vez).
     * Falha aqui não impede o envio das viagens.
     */
    fun atualizarListas(c: Context, forcar: Boolean): Boolean {
        val db = Db.get(c)
        val ultima = listOf(Db.CACHE_VEICULOS, Db.CACHE_LOCAIS, Db.CACHE_PROGRAMACOES).minOf { db.cacheAtualizadoEm(it) }
        if (!forcar && System.currentTimeMillis() - ultima < CACHE_INTERVALO) return true
        return try {
            val vei = baixar(c, "POST", "/rest/v1/rpc/veiculos_do_motorista", "{}")
            val loc = baixar(c, "GET", "/rest/v1/locais?ativo=eq.true&select=id,nome,lat,lon&order=nome", null)
            val prog = baixar(c, "GET", "/rest/v1/programacoes?status=eq.aberta&select=*,rotas(nome),veiculos(placa)&order=data,hora", null)
            val agora = System.currentTimeMillis()
            db.gravarCache(Db.CACHE_VEICULOS, vei, agora)
            db.gravarCache(Db.CACHE_LOCAIS, loc, agora)
            db.gravarCache(Db.CACHE_PROGRAMACOES, prog, agora)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun baixar(c: Context, metodo: String, caminho: String, corpo: String?): JSONArray {
        var r = chamar(metodo, caminho, corpo, Conta.token(c))
        if (r.codigo == 401) r = chamar(metodo, caminho, corpo, Conta.token(c, true))
        if (r.codigo !in 200..299) throw IOException("HTTP ${r.codigo}")
        return JSONArray(r.corpo)
    }

    fun executar(c: Context, forcarListas: Boolean = false): Boolean {
        if (!Conta.logado(c)) return false
        return synchronized(trava) {
            executando = true
            try {
                val db = Db.get(c)
                val uid = Conta.uid(c)
                for (rodada in 1..200) {
                    val pend = db.pendentes(uid)
                    if (pend.isEmpty()) break
                    val v = pend.first()
                    val pts = db.pontosDesde(v.id, v.enviadoAte, MAX_PONTOS)
                    val ja = JSONArray()
                    for (p in pts) ja.put(JSONObject().put("t", p.t).put("lat", p.lat).put("lon", p.lon).put("acc", p.acc.toDouble()))
                    val corpo = JSONObject().put("v", v.json()).put("pts", ja).toString()
                    var r = chamar("POST", "/rest/v1/rpc/sincronizar_viagem", corpo, Conta.token(c))
                    if (r.codigo == 401) r = chamar("POST", "/rest/v1/rpc/sincronizar_viagem", corpo, Conta.token(c, true))
                    if (r.codigo == 401) throw ErroSessao("Entre de novo com seu usuário e PIN.")
                    if (r.codigo == 403) {
                        if (r.corpo.contains("outro motorista")) {
                            // viagem de outra pessoa (celular trocou de dono): não insiste
                            db.marcarEnviado(v.id, v.atualizadoEm, Long.MAX_VALUE)
                            continue
                        }
                        throw ErroAcesso("Seu acesso está desativado. Fale com o escritório.")
                    }
                    if (r.codigo !in 200..299) throw IOException("HTTP ${r.codigo}")
                    val resp = JSONObject(r.corpo)
                    if (!resp.optBoolean("ok", false)) throw IOException("o servidor não confirmou o recebimento")
                    val aviso = resp.optString("aviso", "")
                    if (aviso.isNotEmpty() && aviso != "null") Avisos.guardar(c, v.id, aviso)
                    db.marcarEnviado(v.id, v.atualizadoEm, pts.lastOrNull()?.t ?: v.enviadoAte)
                }
                Conta.registrar(c, true, "")
                atualizarListas(c, forcarListas)
                true
            } catch (e: ErroSessao) {
                Conta.registrar(c, false, e.message ?: "Entre de novo.")
                false
            } catch (e: ErroAcesso) {
                Conta.registrar(c, false, e.message ?: "Acesso desativado.")
                false
            } catch (e: Exception) {
                Conta.registrar(c, false, "Sem conexão com o servidor.")
                false
            } finally {
                executando = false
            }
        }
    }
}

/** Envio em segundo plano, mesmo com o app fechado, quando houver internet. */
class SyncWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        Sync.executar(applicationContext)
        return Result.success()
    }

    companion object {
        private fun rede() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun agendar(c: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(rede()).build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        /** Envia assim que houver conexão (ex.: logo depois de encerrar a viagem). */
        fun quandoHouverRede(c: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(rede()).build()
            WorkManager.getInstance(c).enqueueUniqueWork("sync-agora", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
