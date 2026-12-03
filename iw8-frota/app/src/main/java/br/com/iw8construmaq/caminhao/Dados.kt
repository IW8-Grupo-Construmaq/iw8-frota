package br.com.iw8construmaq.caminhao

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Location
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Ponto(val t: Long, val lat: Double, val lon: Double, val acc: Float)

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
) {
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
    }
}

/**
 * Banco local do celular: guarda viagens e pontos até o envio ao escritório.
 * Versão 2: cada viagem guarda o "dono" (o motorista logado quando ela foi criada).
 * Ao mudar a estrutura no futuro, suba a versão e acrescente um passo em onUpgrade,
 * sem apagar dados: o celular pode ter viagens ainda não enviadas.
 */
class Db private constructor(c: Context) : SQLiteOpenHelper(c, "caminhao.db", null, 2) {

    companion object {
        @Volatile
        private var inst: Db? = null
        fun get(c: Context): Db = inst ?: synchronized(this) {
            inst ?: Db(c.applicationContext).also { inst = it }
        }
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
    }

    override fun onUpgrade(db: SQLiteDatabase, antiga: Int, nova: Int) {
        if (antiga < 2) db.execSQL("ALTER TABLE viagens ADD COLUMN dono TEXT DEFAULT ''")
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
        writableDatabase.delete("pontos", "viagem_id=?", arrayOf(id))
        writableDatabase.delete("viagens", "id=?", arrayOf(id))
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
