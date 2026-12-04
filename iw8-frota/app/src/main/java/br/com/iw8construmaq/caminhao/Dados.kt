package br.com.iw8construmaq.caminhao

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Location
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Ponto(val t: Long, val lat: Double, val lon: Double, val acc: Float)

/** Um ponto do roteiro: um Local cadastrado (localId) ou um nome digitado (localId nulo). */
data class Parada(val localId: String?, val nome: String) {
    fun json(): JSONObject = JSONObject().apply {
        if (!localId.isNullOrEmpty()) put("localId", localId)
        put("nome", nome)
    }

    companion object {
        fun lista(txt: String?): List<Parada> = try {
            val a = JSONArray(if (txt.isNullOrBlank()) "[]" else txt)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val lid = o.optString("localId", o.optString("local_id", ""))
                Parada(lid.ifEmpty { null }.takeIf { it != "null" }, o.optString("nome"))
            }
        } catch (e: Exception) {
            emptyList()
        }

        fun texto(l: List<Parada>): String = JSONArray().apply { l.forEach { put(it.json()) } }.toString()
    }
}

fun textosJson(l: List<String>): String = JSONArray().apply { l.forEach { put(it) } }.toString()
fun lerTextos(txt: String?): List<String> = try {
    val a = JSONArray(if (txt.isNullOrBlank()) "[]" else txt)
    (0 until a.length()).map { a.getString(it) }
} catch (e: Exception) {
    emptyList()
}

class Viagem(
    val id: String,
    var motorista: String = "",
    var origem: String = "",
    var destino: String = "",
    var carga: String = "",
    var notas: String = "",
    var kmInicial: Double? = null,
    var kmFinal: Double? = null,
    val inicio: Long = 0L,
    var fim: Long = 0L,
    var status: String = "em_andamento",
    var atualizadoEm: Long = 0L,
    var sincronizadoEm: Long = 0L,
    var enviadoAte: Long = 0L,
    var dono: String = "",
    // versão 3 (plano v4)
    var veiculoId: String = "",
    var programacaoId: String = "",
    var itinerario: List<Parada> = emptyList(),
    var idaVolta: Boolean = false,
    var nfs: List<String> = emptyList(),
    var salvarRota: String = "",
    var revisada: Boolean = false,
) {
    /** Viagem no formato novo (com roteiro ou programada). As antigas não enviam roteiro, ida e volta nem NFs. */
    val formatoNovo: Boolean get() = itinerario.isNotEmpty() || programacaoId.isNotEmpty()

    fun json(): JSONObject = JSONObject().apply {
        put("id", id)
        put("motorista", motorista)
        put("origem", origem)
        put("destino", destino)
        put("carga", carga)
        put("notas", notas)
        put("kmInicial", kmInicial ?: JSONObject.NULL)
        put("kmFinal", kmFinal ?: JSONObject.NULL)
        put("inicio", inicio)
        put("fim", fim)
        put("status", status)
        put("atualizadoEm", atualizadoEm)
        // campos novos (contrato v4): só acrescentados, nenhum campo antigo saiu
        if (veiculoId.isNotEmpty()) put("veiculoId", veiculoId)
        if (programacaoId.isNotEmpty()) put("programacaoId", programacaoId)
        if (itinerario.isNotEmpty()) put("itinerario", JSONArray().apply { itinerario.forEach { put(it.json()) } })
        if (formatoNovo) {
            put("idaVolta", idaVolta && itinerario.size == 2)
            put("nfs", JSONArray().apply { nfs.forEach { put(it) } })
        }
        if (salvarRota.isNotBlank()) put("salvarRota", salvarRota.trim())
    }
}

/**
 * Banco local do celular: guarda viagens e pontos até o envio ao escritório.
 * Versão 2: cada viagem guarda o "dono" (o motorista logado quando ela foi criada).
 * Versão 3: veículo, programação, roteiro, ida e volta, NFs, "salvar como rota", revisada;
 * e as listas guardadas para usar sem internet (veículos, locais, programações).
 * Ao mudar a estrutura no futuro, suba a versão e acrescente um passo em onUpgrade,
 * sem apagar dados: o celular pode ter viagens ainda não enviadas.
 */
class Db private constructor(c: Context) : SQLiteOpenHelper(c, "caminhao.db", null, 3) {

    companion object {
        @Volatile
        private var inst: Db? = null
        fun get(c: Context): Db = inst ?: synchronized(this) {
            inst ?: Db(c.applicationContext).also { inst = it }
        }

        const val CACHE_VEICULOS = "cache_veiculos"
        const val CACHE_LOCAIS = "cache_locais"
        const val CACHE_PROGRAMACOES = "cache_programacoes"
        private val CACHES = listOf(CACHE_VEICULOS, CACHE_LOCAIS, CACHE_PROGRAMACOES)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE viagens(
                id TEXT PRIMARY KEY, motorista TEXT, origem TEXT, destino TEXT, carga TEXT, notas TEXT,
                km_inicial REAL, km_final REAL, inicio INTEGER, fim INTEGER, status TEXT,
                atualizado_em INTEGER, sincronizado_em INTEGER DEFAULT 0, enviado_ate INTEGER DEFAULT 0,
                dono TEXT DEFAULT '')"""
        )
        db.execSQL("CREATE TABLE pontos(viagem_id TEXT, t INTEGER, lat REAL, lon REAL, acc REAL, PRIMARY KEY(viagem_id, t))")
        versao3(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, antiga: Int, nova: Int) {
        if (antiga < 2) db.execSQL("ALTER TABLE viagens ADD COLUMN dono TEXT DEFAULT ''")
        if (antiga < 3) versao3(db)
    }

    /** Só acrescenta colunas e tabelas: as viagens já guardadas continuam intactas. */
    private fun versao3(db: SQLiteDatabase) {
        listOf(
            "veiculo_id TEXT DEFAULT ''", "programacao_id TEXT DEFAULT ''", "itinerario TEXT DEFAULT '[]'",
            "ida_volta INTEGER DEFAULT 0", "nfs TEXT DEFAULT '[]'", "salvar_rota TEXT DEFAULT ''", "revisada INTEGER DEFAULT 0",
        ).forEach { db.execSQL("ALTER TABLE viagens ADD COLUMN $it") }
        for (t in CACHES) db.execSQL("CREATE TABLE $t(id TEXT PRIMARY KEY, ordem INTEGER, json TEXT)")
        db.execSQL("CREATE TABLE cache_info(tabela TEXT PRIMARY KEY, atualizado_em INTEGER)")
    }

    private fun Cursor.dbl(col: String): Double? {
        val i = getColumnIndexOrThrow(col)
        return if (isNull(i)) null else getDouble(i)
    }

    private fun Cursor.str(col: String): String = getString(getColumnIndexOrThrow(col)) ?: ""
    private fun Cursor.lng(col: String): Long = getLong(getColumnIndexOrThrow(col))

    private fun Cursor.viagem() = Viagem(
        id = str("id"), motorista = str("motorista"), origem = str("origem"), destino = str("destino"),
        carga = str("carga"), notas = str("notas"), kmInicial = dbl("km_inicial"), kmFinal = dbl("km_final"),
        inicio = lng("inicio"), fim = lng("fim"), status = str("status"), atualizadoEm = lng("atualizado_em"),
        sincronizadoEm = lng("sincronizado_em"), enviadoAte = lng("enviado_ate"), dono = str("dono"),
        veiculoId = str("veiculo_id"), programacaoId = str("programacao_id"), itinerario = Parada.lista(str("itinerario")),
        idaVolta = lng("ida_volta") != 0L, nfs = lerTextos(str("nfs")), salvarRota = str("salvar_rota"),
        revisada = lng("revisada") != 0L,
    )

    private fun lista(sql: String, vararg args: String): List<Viagem> =
        readableDatabase.rawQuery(sql, args).use { c ->
            val l = mutableListOf<Viagem>()
            while (c.moveToNext()) l += c.viagem()
            l
        }

    private fun pontos(sql: String, vararg args: String): List<Ponto> =
        readableDatabase.rawQuery(sql, args).use { c ->
            val l = mutableListOf<Ponto>()
            while (c.moveToNext()) l += Ponto(c.getLong(0), c.getDouble(1), c.getDouble(2), c.getFloat(3))
            l
        }

    /** Grava os campos editáveis. Não mexe no controle de envio (feito por marcarEnviado). */
    @Synchronized
    fun salvar(v: Viagem) {
        val cv = ContentValues().apply {
            put("motorista", v.motorista); put("origem", v.origem); put("destino", v.destino)
            put("carga", v.carga); put("notas", v.notas)
            v.kmInicial.let { if (it == null) putNull("km_inicial") else put("km_inicial", it) }
            v.kmFinal.let { if (it == null) putNull("km_final") else put("km_final", it) }
            put("fim", v.fim); put("status", v.status); put("atualizado_em", v.atualizadoEm)
            put("veiculo_id", v.veiculoId); put("programacao_id", v.programacaoId)
            put("itinerario", Parada.texto(v.itinerario)); put("ida_volta", if (v.idaVolta) 1 else 0)
            put("nfs", textosJson(v.nfs)); put("salvar_rota", v.salvarRota); put("revisada", if (v.revisada) 1 else 0)
        }
        val db = writableDatabase
        if (db.update("viagens", cv, "id=?", arrayOf(v.id)) == 0) {
            cv.put("id", v.id); cv.put("inicio", v.inicio); cv.put("dono", v.dono)
            cv.put("sincronizado_em", 0L); cv.put("enviado_ate", 0L)
            db.insertOrThrow("viagens", null, cv)
        }
    }

    fun viagem(id: String) = lista("SELECT * FROM viagens WHERE id=?", id).firstOrNull()
    fun emAndamento() = lista("SELECT * FROM viagens WHERE status='em_andamento' ORDER BY inicio DESC LIMIT 1").firstOrNull()
    /** Programações já iniciadas neste celular (somem da lista mesmo antes de a lista ser atualizada). */
    fun programacoesUsadas(): Set<String> =
        readableDatabase.rawQuery("SELECT DISTINCT programacao_id FROM viagens WHERE programacao_id <> ''", null).use { c ->
            val s = HashSet<String>()
            while (c.moveToNext()) s += c.getString(0)
            s
        }

    fun recentes(n: Int) = lista("SELECT * FROM viagens WHERE status='concluida' ORDER BY inicio DESC LIMIT $n")

    /** Viagens com dados ou pontos ainda não enviados (de todos os motoristas). */
    fun pendentes() = lista(
        """SELECT * FROM viagens v WHERE atualizado_em > sincronizado_em
           OR EXISTS (SELECT 1 FROM pontos p WHERE p.viagem_id = v.id AND p.t > v.enviado_ate) ORDER BY inicio"""
    )

    /** Pendentes que o motorista logado pode enviar (as dele, ou antigas sem dono). */
    fun pendentes(uid: String) = pendentes().filter { it.dono.isEmpty() || it.dono == uid }

    fun pendente(v: Viagem): Boolean =
        v.atualizadoEm > v.sincronizadoEm ||
            DatabaseUtils.queryNumEntries(readableDatabase, "pontos", "viagem_id=? AND t>?", arrayOf(v.id, v.enviadoAte.toString())) > 0

    @Synchronized
    fun addPonto(id: String, p: Ponto) {
        val cv = ContentValues().apply {
            put("viagem_id", id); put("t", p.t); put("lat", p.lat); put("lon", p.lon); put("acc", p.acc)
        }
        writableDatabase.insertWithOnConflict("pontos", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun pontosDesde(id: String, t: Long, limite: Int) =
        pontos("SELECT t,lat,lon,acc FROM pontos WHERE viagem_id=? AND t>? ORDER BY t LIMIT $limite", id, t.toString())

    fun ultimoPonto(id: String) =
        pontos("SELECT t,lat,lon,acc FROM pontos WHERE viagem_id=? ORDER BY t DESC LIMIT 1", id).firstOrNull()

    fun contarPontos(id: String): Long =
        DatabaseUtils.queryNumEntries(readableDatabase, "pontos", "viagem_id=?", arrayOf(id))

    @Synchronized
    fun marcarEnviado(id: String, atualizado: Long, ate: Long) {
        writableDatabase.execSQL(
            "UPDATE viagens SET sincronizado_em = MAX(sincronizado_em, ?), enviado_ate = MAX(enviado_ate, ?) WHERE id=?",
            arrayOf<Any>(atualizado, ate, id)
        )
    }

    @Synchronized
    fun apagar(id: String) {
        kmGpsMemo.remove(id)
        writableDatabase.delete("pontos", "viagem_id=?", arrayOf(id))
        writableDatabase.delete("viagens", "id=?", arrayOf(id))
    }

    // ---------- KM pelo GPS ----------
    private class Acumulado(var ateT: Long = 0L, var ultimo: Ponto? = null, var metros: Double = 0.0)
    private val kmGpsMemo = HashMap<String, Acumulado>()

    /**
     * KM pelo GPS calculado no celular: soma das distâncias entre pontos com precisão de até 100 m,
     * ignorando saltos impossíveis (mais de 160 km/h entre dois pontos). Lê só os pontos novos a cada chamada.
     */
    @Synchronized
    fun kmGps(id: String): Double {
        val a = kmGpsMemo.getOrPut(id) { Acumulado() }
        while (true) {
            val novos = pontosDesde(id, a.ateT, 5000)
            if (novos.isEmpty()) break
            for (p in novos) {
                a.ateT = p.t
                if (p.acc > Fmt.GPS_PRECISAO_MAX) continue
                val u = a.ultimo
                a.ultimo = p
                if (u == null || p.t <= u.t) continue
                val d = Fmt.dist(u, p).toDouble()
                val kmh = d / ((p.t - u.t) / 1000.0) * 3.6
                if (kmh <= Fmt.GPS_VELOCIDADE_MAX) a.metros += d
            }
            if (novos.size < 5000) break
        }
        return a.metros / 1000.0
    }

    // ---------- listas guardadas (para usar sem internet) ----------

    /** Troca todo o conteúdo de uma lista guardada pelo que veio do servidor (JSON cru de cada item). */
    @Synchronized
    fun gravarCache(tabela: String, itens: JSONArray, quando: Long = System.currentTimeMillis()) {
        require(tabela in CACHES)
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(tabela, null, null)
            for (i in 0 until itens.length()) {
                val o = itens.getJSONObject(i)
                val cv = ContentValues().apply {
                    put("id", o.optString("id").ifEmpty { "i$i" }); put("ordem", i); put("json", o.toString())
                }
                db.insertWithOnConflict(tabela, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.insertWithOnConflict("cache_info", null,
                ContentValues().apply { put("tabela", tabela); put("atualizado_em", quando) }, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Itens da lista guardada, na ordem em que vieram do servidor. */
    fun lerCache(tabela: String): List<JSONObject> {
        require(tabela in CACHES)
        return readableDatabase.rawQuery("SELECT json FROM $tabela ORDER BY ordem", null).use { c ->
            val l = mutableListOf<JSONObject>()
            while (c.moveToNext()) {
                try {
                    l += JSONObject(c.getString(0))
                } catch (_: Exception) {
                }
            }
            l
        }
    }

    /** Quando a lista foi atualizada pela última vez (0 = nunca). */
    fun cacheAtualizadoEm(tabela: String): Long =
        readableDatabase.rawQuery("SELECT atualizado_em FROM cache_info WHERE tabela=?", arrayOf(tabela)).use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }

    /** Ao sair da conta: as listas são do motorista logado. */
    @Synchronized
    fun limparCache() {
        for (t in CACHES) writableDatabase.delete(t, null, null)
        writableDatabase.delete("cache_info", null, null)
    }

    /** Apaga do celular viagens encerradas há mais de 30 dias e já enviadas. */
    fun limparAntigas() {
        val limite = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        lista("SELECT * FROM viagens WHERE status='concluida' AND fim > 0 AND fim < ?", limite.toString())
            .filter { !pendente(it) }
            .forEach { apagar(it.id) }
    }
}

object Fmt {
    private val br = Locale("pt", "BR")
    const val GPS_PRECISAO_MAX = 100f       // m: pontos piores não entram no KM pelo GPS
    const val GPS_VELOCIDADE_MAX = 160.0    // km/h: acima disso é salto do GPS, não deslocamento
    fun hora(ms: Long): String = SimpleDateFormat("HH:mm", br).format(Date(ms))
    fun dataHora(ms: Long): String = SimpleDateFormat("dd/MM HH:mm", br).format(Date(ms))

    fun duracao(ms: Long): String {
        val m = (ms / 60000).coerceAtLeast(0)
        return if (m < 60) "$m min" else "${m / 60}h" + String.format(br, "%02d", m % 60)
    }

    fun relogio(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return String.format(br, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    }

    fun km(v: Double?): String = when {
        v == null -> ""
        v == Math.floor(v) -> v.toLong().toString()
        else -> String.format(br, "%.1f", v)
    }

    /** null = vazio; NaN = inválido. Aceita 152340, 152.340 e 152340,5. */
    fun lerKm(txt: String): Double? {
        var s = txt.trim().replace(" ", "")
        if (s.isEmpty()) return null
        if (s.contains(',')) s = s.replace(".", "").replace(',', '.')
        else if (Regex("""^\d{1,3}(\.\d{3})+$""").matches(s)) s = s.replace(".", "")
        val n = s.toDoubleOrNull() ?: return Double.NaN
        return if (n < 0) Double.NaN else n
    }

    fun dist(a: Ponto, b: Ponto): Float {
        val r = FloatArray(1)
        Location.distanceBetween(a.lat, a.lon, b.lat, b.lon, r)
        return r[0]
    }
}
