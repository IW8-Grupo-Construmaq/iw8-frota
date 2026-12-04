package br.com.iw8construmaq.caminhao

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    // Cores do design system IW8 (tema claro). Paleta fechada: sem verde nem amarelo.
    private val laranja = Color.parseColor("#F25C05")
    private val chumbo = Color.parseColor("#2E3134")
    private val cinza = Color.parseColor("#6E7377")
    private val base = Color.parseColor("#F2F1EE")      // fundo da tela
    private val painel = Color.parseColor("#FAF9F7")    // card
    private val elevado = Color.parseColor("#EFEDE7")   // bloco dentro do card
    private val borda = Color.parseColor("#D3D1C8")
    private val bordaEscura = Color.parseColor("#383D43")
    private val texto = Color.parseColor("#141516")     // preto técnico
    private val textoSec = Color.parseColor("#5B6064")
    private val textoFraco = Color.parseColor("#7E8388")
    private val claro = Color.parseColor("#ECEAE4")     // texto sobre chumbo
    private val claroSec = Color.parseColor("#8B9198")
    private val erroTxt = Color.parseColor("#B4282D")
    private val erroBorda = Color.parseColor("#E5484D")

    // Estados: ok = preto com ✓; atenção = marcador laranja; erro = vermelho semântico.
    private val verde = texto
    private val amarelo = laranja
    private val vermelho = erroTxt

    // Fontes do design system: Archivo (voz) e JetBrains Mono (dado). Arquivos em assets/fonts.
    private val fTitulo by lazy { fonte("Archivo.ttf", "'wght' 700, 'wdth' 82") }
    private val fCorpo by lazy { fonte("Archivo.ttf", "'wght' 500, 'wdth' 100") }
    private val fMono by lazy { fonte("JetBrainsMono.ttf", "'wght' 500") }
    private val fMonoForte by lazy { fonte("JetBrainsMono.ttf", "'wght' 700") }

    private fun fonte(arquivo: String, eixos: String): Typeface = try {
        Typeface.Builder(assets, "fonts/$arquivo").setFontVariationSettings(eixos).build()
    } catch (_: Exception) {
        if (arquivo.startsWith("Jet")) Typeface.MONOSPACE else Typeface.DEFAULT
    }

    private val db by lazy { Db.get(this) }
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val br = Locale("pt", "BR")
    private var atual: Viagem? = null
    private var pendente: Viagem? = null
    private var tick = 0
    private var numPendentes = 0
    private val versao by lazy {
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Exception) { "" }
    }

    // Telas quando não há viagem em andamento
    private enum class Modo { INICIO, INSERIR, PROGRAMADAS, PROGRAMADA }

    private var modo = Modo.INICIO
    private var opcoesAbertas = false
    private var progSel: Prog? = null

    // Encerramento: KM final digitado e hora de chegada, aguardando a revisão
    private var revisando = false
    private var kmFimPend: Double? = null
    private var fimPend = 0L

    private val avisosNaTela = mutableListOf<String>()

    private lateinit var scroll: ScrollView
    private lateinit var chip: TextView
    private lateinit var cardAvisos: LinearLayout
    private lateinit var aTexto: TextView
    private lateinit var cardLogin: LinearLayout
    private lateinit var lUsuario: EditText
    private lateinit var lPin: EditText
    private lateinit var lErro: TextView
    private lateinit var lBotao: Button
    private lateinit var vQuem: TextView
    private lateinit var cardInicio: LinearLayout
    private lateinit var opcoes: LinearLayout
    private lateinit var btProgramadas: Button
    private lateinit var iListas: TextView
    private lateinit var iOffline: TextView
    private lateinit var cardInserir: LinearLayout
    private lateinit var cardProgramadas: LinearLayout
    private lateinit var pListas: TextView
    private lateinit var pLista: LinearLayout
    private lateinit var cardProgramada: LinearLayout
    private lateinit var pResumo: LinearLayout
    private lateinit var pVeiculoFixo: TextView
    private lateinit var cardViagem: LinearLayout
    private lateinit var cardDados: LinearLayout
    private lateinit var cardEncerrar: LinearLayout
    private lateinit var cardRevisao: LinearLayout
    private lateinit var rTabela: LinearLayout
    private lateinit var rAviso: TextView
    private lateinit var listaRecentes: LinearLayout
    private lateinit var rodape: TextView
    private lateinit var avisoBateriaNova: View
    private lateinit var avisoBateriaViagem: View
    private lateinit var avisoGps: TextView

    // Inserir viagem
    private lateinit var iVeiculo: SeletorVeiculo
    private lateinit var iRoteiro: EditorRoteiro
    private lateinit var iNfs: EditText
    private lateinit var iNotas: EditText
    private lateinit var iKm: BlocoKm
    private lateinit var iSalvarRota: CheckBox
    private lateinit var iNomeRota: EditText
    private lateinit var iSalvarInfo: TextView

    // Viagem programada
    private lateinit var pVeiculo: SeletorVeiculo
    private lateinit var pKm: BlocoKm

    // Dados da viagem em andamento
    private lateinit var dVeiculo: SeletorVeiculo
    private lateinit var dRoteiro: EditorRoteiro
    private lateinit var dRoteiroFixo: TextView
    private lateinit var dNfsRotulo: View
    private lateinit var dNfs: EditText
    private lateinit var dKmIni: EditText
    private lateinit var dNotas: EditText
    private lateinit var eKmFim: EditText

    private lateinit var vDesde: TextView
    private lateinit var vTempo: TextView
    private lateinit var vRota: TextView
    private lateinit var vVeiculo: TextView
    private lateinit var vGps: TextView
    private lateinit var vSituacao: TextView
    private lateinit var vKmGps: TextView
    private lateinit var vUltimo: TextView

    // ---------- dados das listas guardadas ----------

    private fun JSONObject.txt(k: String): String = if (isNull(k)) "" else optString(k)

    data class Vei(val id: String, val placa: String, val descricao: String, val km: Double?, val associado: Boolean) {
        val nome: String get() = if (descricao.isBlank()) placa else "$placa · $descricao"
    }

    data class Prog(
        val id: String, val data: String, val hora: String, val veiculoId: String, val placa: String,
        val rotaNome: String, val itinerario: List<Parada>, val idaVolta: Boolean, val nfs: List<String>, val obs: String,
    )

    private fun veiculos(): List<Vei> = db.lerCache(Db.CACHE_VEICULOS).map {
        Vei(it.txt("id"), it.txt("placa"), it.txt("descricao"), if (it.isNull("km_atual")) null else it.optDouble("km_atual"),
            it.optBoolean("associado"))
    }.filter { it.id.isNotEmpty() }

    private fun nomeVeiculo(id: String): String =
        if (id.isEmpty()) "" else veiculos().firstOrNull { it.id == id }?.nome ?: ""

    private fun locais(): List<Parada> = db.lerCache(Db.CACHE_LOCAIS)
        .map { Parada(it.txt("id"), it.txt("nome")) }
        .filter { !it.localId.isNullOrEmpty() && it.nome.isNotBlank() }

    private fun hoje(): String = SimpleDateFormat("yyyy-MM-dd", br).format(Date())

    private fun grupo(p: Prog): Int = when {
        p.data == hoje() -> 0
        p.data < hoje() -> 1
        else -> 2
    }

    /** Programações abertas do cache, sem as já iniciadas aqui: HOJE, ATRASADAS, depois as futuras. */
    private fun programacoes(): List<Prog> {
        val usadas = db.programacoesUsadas()
        return db.lerCache(Db.CACHE_PROGRAMACOES).map { o ->
            val nfs = o.optJSONArray("nfs")
            Prog(
                id = o.txt("id"), data = o.txt("data"), hora = o.txt("hora").take(5),
                veiculoId = o.txt("veiculo_id"), placa = o.optJSONObject("veiculos")?.txt("placa") ?: "",
                rotaNome = o.optJSONObject("rotas")?.txt("nome") ?: "",
                itinerario = Parada.lista(o.optJSONArray("itinerario")?.toString()),
                idaVolta = o.optBoolean("ida_volta"),
                nfs = if (nfs == null) emptyList() else (0 until nfs.length()).map { nfs.optString(it) }.filter { it.isNotBlank() },
                obs = o.txt("observacoes"),
            )
        }.filter { it.id.isNotEmpty() && it.id !in usadas }
            .sortedWith(compareBy({ grupo(it) }, { it.data }, { it.hora }))
    }

    private fun rotuloData(p: Prog): String {
        val h = if (p.hora.isNotEmpty()) " · ${p.hora}" else ""
        return when (grupo(p)) {
            0 -> "HOJE$h"
            1 -> "● ATRASADA · ${dataCurta(p.data)}$h"
            else -> "${dataCurta(p.data, comDia = true)}$h"
        }
    }

    private fun dataCurta(iso: String, comDia: Boolean = false): String = try {
        val d = SimpleDateFormat("yyyy-MM-dd", br).parse(iso)!!
        SimpleDateFormat(if (comDia) "EEE dd/MM" else "dd/MM", br).format(d).uppercase(br).replace(".", "")
    } catch (_: Exception) {
        iso
    }

    private fun textoRoteiro(l: List<Parada>, idaVolta: Boolean): String =
        l.joinToString(" → ") { it.nome } + if (idaVolta) " + volta" else ""

    private fun textoRoteiro(v: Viagem): String =
        if (v.itinerario.isNotEmpty()) textoRoteiro(v.itinerario, v.idaVolta) else "${v.origem} → ${v.destino}"

    private fun lerNfs(t: String): List<String> =
        t.split(Regex("[,;\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(50)

    private fun kmTxt(v: Double?): String = if (v == null) "—" else Fmt.km(Math.round(v * 10) / 10.0) + " km"

    private fun ultimoVeiculo(): String =
        getSharedPreferences("app", Context.MODE_PRIVATE).getString("ultimoVeiculo:" + Conta.uid(this), "") ?: ""

    private fun guardarUltimoVeiculo(id: String) {
        if (id.isNotEmpty()) getSharedPreferences("app", Context.MODE_PRIVATE).edit()
            .putString("ultimoVeiculo:" + Conta.uid(this), id).apply()
    }

    // ---------- permissões ----------

    private val pedirLocal = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            passoNotificacao()
        } else {
            pendente = null
            alerta(
                "Localização negada",
                "Sem a localização precisa, o app não grava o trajeto.\n\nAbra Configurações → Apps → Caminhão IW8 → Permissões → Localização, escolha “Permitir durante o uso do app” e ative “Usar local preciso”."
            )
        }
    }

    private val pedirNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        criarViagem()
    }

    private val relogio = object : Runnable {
        override fun run() {
            tick++
            renderStatus()
            if (tick % 5 == 0) {
                renderSync()
                renderAvisos()
            }
            ui.postDelayed(this, 1000)
        }
    }

    // ---------- ciclo de vida ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        montarTela()
        SyncWorker.agendar(this)
        io.execute { db.limparAntigas() }
        onBackPressedDispatcher.addCallback(this) {
            when {
                revisando -> aoEditarRevisao()
                atual == null && modo == Modo.PROGRAMADA -> irPara(Modo.PROGRAMADAS)
                atual == null && modo != Modo.INICIO -> irPara(Modo.INICIO)
                else -> {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        render()
        val v = atual
        if (v != null && !ServicoGps.rodando && temLocalizacao()) ServicoGps.iniciar(this)
        enviarAgora(false)
        ui.removeCallbacks(relogio)
        ui.post(relogio)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(relogio)
    }

    private fun irPara(m: Modo) {
        modo = m
        if (m == Modo.INICIO) opcoesAbertas = false
        render()
        scroll.post { scroll.scrollTo(0, 0) }
    }

    // ---------- iniciar viagem ----------

    private fun novoId() = "a" + UUID.randomUUID().toString().replace("-", "")

    private fun aoAbrirInserir() {
        iRoteiro.definir(emptyList(), false)
        iNfs.setText("")
        iNotas.setText("")
        iSalvarRota.isChecked = false
        iNomeRota.setText("")
        val vs = veiculos()
        val ult = ultimoVeiculo()
        iVeiculo.definir(vs.firstOrNull { it.id == ult } ?: vs.firstOrNull { it.associado } ?: vs.singleOrNull())
        irPara(Modo.INSERIR)
    }

    private fun aoIniciarInserida() {
        if (!Conta.logado(this)) return toast("Entre com seu usuário e PIN primeiro.")
        val vei = iVeiculo.escolhido
        if (vei == null && veiculos().isNotEmpty()) return toast("Escolha o veículo.")
        val pts = iRoteiro.lista()
        if (iRoteiro.pontos.first() == null || iRoteiro.pontos.last() == null) return toast("Escolha a origem e o destino.")
        if (pts.size != iRoteiro.pontos.size) return toast("Escolha o local de cada parada ou remova a parada vazia.")
        val km = Fmt.lerKm(iKm.campo.valor())
        if (km == null || km.isNaN()) return toast("Informe o KM inicial do painel.")
        val salvar = if (iSalvarRota.isChecked && iSalvarRota.isEnabled) iNomeRota.valor() else ""
        if (iSalvarRota.isChecked && iSalvarRota.isEnabled && salvar.isEmpty()) return toast("Informe o nome da rota.")
        val agora = System.currentTimeMillis()
        iniciar(Viagem(
            id = novoId(), motorista = Conta.nome(this), origem = pts.first().nome, destino = pts.last().nome,
            notas = iNotas.valor(), kmInicial = km, inicio = agora, atualizadoEm = agora, dono = Conta.uid(this),
            veiculoId = vei?.id ?: "", itinerario = pts, idaVolta = iRoteiro.idaVolta && pts.size == 2,
            nfs = lerNfs(iNfs.valor()), salvarRota = salvar,
        ))
    }

    private fun abrirProgramada(p: Prog) {
        progSel = p
        pResumo.removeAllViews()
        blocoProgramada(pResumo, p, false)
        val vs = veiculos()
        if (p.veiculoId.isNotEmpty()) {
            val v = vs.firstOrNull { it.id == p.veiculoId }
            pVeiculoFixo.text = v?.nome ?: p.placa.ifEmpty { "Definido pelo escritório" }
            pVeiculoFixo.visibility = View.VISIBLE
            pVeiculo.visivel(false)
            pKm.definirRef(v?.km, true)
        } else {
            pVeiculoFixo.visibility = View.GONE
            pVeiculo.visivel(true)
            val ult = ultimoVeiculo()
            pVeiculo.definir(vs.firstOrNull { it.id == ult } ?: vs.firstOrNull { it.associado } ?: vs.singleOrNull())
        }
        irPara(Modo.PROGRAMADA)
    }

    private fun aoIniciarProgramada() {
        if (!Conta.logado(this)) return toast("Entre com seu usuário e PIN primeiro.")
        val p = progSel ?: return
        val veiId = if (p.veiculoId.isNotEmpty()) p.veiculoId else pVeiculo.escolhido?.id ?: ""
        if (veiId.isEmpty() && veiculos().isNotEmpty()) return toast("Escolha o veículo.")
        val km = Fmt.lerKm(pKm.campo.valor())
        if (km == null || km.isNaN()) return toast("Informe o KM inicial do painel.")
        val comecar = {
            val agora = System.currentTimeMillis()
            iniciar(Viagem(
                id = novoId(), motorista = Conta.nome(this),
                origem = p.itinerario.firstOrNull()?.nome ?: "", destino = p.itinerario.lastOrNull()?.nome ?: "",
                kmInicial = km, inicio = agora, atualizadoEm = agora, dono = Conta.uid(this),
                veiculoId = veiId, programacaoId = p.id, itinerario = p.itinerario, idaVolta = p.idaVolta, nfs = p.nfs,
            ))
        }
        if (grupo(p) == 2) {
            confirmar("Viagem de outra data", "Esta viagem está programada para ${dataCurta(p.data)}. Iniciar agora mesmo assim?", "Iniciar") { comecar() }
        } else {
            comecar()
        }
    }

    private fun iniciar(v: Viagem) {
        pendente = v
        if (!temLocalizacao()) {
            pedirLocal.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        } else {
            passoNotificacao()
        }
    }

    private fun passoNotificacao() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pedirNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            criarViagem()
        }
    }

    private fun criarViagem() {
        val v = pendente ?: return
        pendente = null
        db.salvar(v)
        guardarUltimoVeiculo(v.veiculoId)
        ServicoGps.iniciar(this)
        progSel = null
        revisando = false
        kmFimPend = null
        fimPend = 0L
        eKmFim.setText("")
        irPara(Modo.INICIO)
        enviarAgora(false)
        toast("Viagem iniciada. Pode bloquear o celular: o GPS continua gravando.")
        if (!bateriaLiberada()) pedirBateria()
    }

    // ---------- viagem em andamento ----------

    /** Copia os campos de "Dados da viagem" para a viagem. Devolve false (e avisa) se algo estiver errado. */
    private fun copiarEdicao(v: Viagem): Boolean {
        val km = Fmt.lerKm(dKmIni.valor())
        if (km == null || km.isNaN()) {
            toast("Informe o KM inicial em Dados da viagem.")
            return false
        }
        if (v.programacaoId.isEmpty()) {
            if (dRoteiro.pontos.first() == null || dRoteiro.pontos.last() == null) {
                toast("Escolha a origem e o destino em Dados da viagem.")
                return false
            }
            val pts = dRoteiro.lista()
            if (pts.size != dRoteiro.pontos.size) {
                toast("Escolha o local de cada parada ou remova a parada vazia.")
                return false
            }
            v.itinerario = pts
            v.idaVolta = dRoteiro.idaVolta && pts.size == 2
            v.origem = pts.first().nome
            v.destino = pts.last().nome
            v.nfs = lerNfs(dNfs.valor())
        }
        dVeiculo.escolhido?.let { v.veiculoId = it.id }
        v.notas = dNotas.valor()
        v.kmInicial = km
        v.atualizadoEm = System.currentTimeMillis()
        return true
    }

    private fun aoSalvar() {
        val v = atual ?: return
        if (!copiarEdicao(v)) return
        db.salvar(v)
        render()
        toast("Alterações salvas.")
    }

    /** ENCERRAR: pede o KM final e abre a revisão (a viagem só é concluída no CONFIRMAR). */
    private fun aoEncerrar() {
        val v = atual ?: return
        val kmFim = Fmt.lerKm(eKmFim.valor())
        if (kmFim == null || kmFim.isNaN()) return toast("Informe o KM final do painel.")
        if (!copiarEdicao(v)) return
        val kmIni = v.kmInicial ?: return toast("Informe o KM inicial em Dados da viagem.")
        if (kmFim < kmIni) return toast("O KM final não pode ser menor que o KM inicial (${Fmt.km(kmIni)}).")
        db.salvar(v)
        kmFimPend = kmFim
        if (fimPend == 0L) fimPend = System.currentTimeMillis()
        revisando = true
        render()
        scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun aoEditarRevisao() {
        revisando = false
        render()
        scroll.post { scroll.scrollTo(0, cardEncerrar.top) }
    }

    private fun aoConfirmar() {
        val v = atual ?: return
        val kmFim = kmFimPend ?: return aoEditarRevisao()
        v.kmFinal = kmFim
        v.fim = if (fimPend > 0) fimPend else System.currentTimeMillis()
        v.status = "concluida"
        v.revisada = true
        v.atualizadoEm = System.currentTimeMillis()
        db.salvar(v)
        ServicoGps.parar(this)
        eKmFim.setText("")
        revisando = false
        kmFimPend = null
        fimPend = 0L
        irPara(Modo.INICIO)
        SyncWorker.quandoHouverRede(this)
        enviarAgora(false)
        toast("Viagem concluída. Ela vai para o escritório assim que houver internet.")
    }

    private fun aoDescartar() {
        val v = atual ?: return
        val msg = "A viagem e o trajeto gravado serão apagados deste celular." +
            if (v.sincronizadoEm > 0) "\n\nEla já foi enviada ao escritório: peça para excluírem lá também." else ""
        confirmar("Descartar viagem?", msg, "Descartar") {
            ServicoGps.parar(this)
            db.apagar(v.id)
            revisando = false
            kmFimPend = null
            fimPend = 0L
            eKmFim.setText("")
            irPara(Modo.INICIO)
        }
    }

    private fun enviarAgora(avisar: Boolean) {
        if (!Conta.logado(this)) return
        renderSync()
        io.execute {
            val ok = Sync.executar(applicationContext, forcarListas = true)
            ui.post {
                renderSync()
                renderRecentes()
                renderListas()
                renderAvisos()
                if (avisar) toast(if (ok) "Tudo enviado ao escritório." else Conta.erro(this))
            }
        }
        ui.postDelayed({ renderSync() }, 300)
    }

    private fun aoEntrar() {
        val u = lUsuario.valor()
        val pin = lPin.valor()
        lErro.text = ""
        lBotao.isEnabled = false
        lBotao.text = "Entrando…"
        io.execute {
            val erro = try { Conta.entrar(applicationContext, u, pin) } catch (e: Exception) { "Não foi possível entrar: ${e.message}" }
            ui.post {
                lBotao.isEnabled = true
                lBotao.text = "Entrar"
                if (erro != null) {
                    lErro.text = erro
                } else {
                    lPin.setText("")
                    irPara(Modo.INICIO)
                    toast("Olá, ${Conta.nome(this)}!")
                    enviarAgora(false)
                }
            }
        }
    }

    private fun aoSair() {
        if (atual != null) return alerta("Viagem em andamento", "Encerre a viagem antes de trocar de motorista.")
        val pend = db.pendentes(Conta.uid(this)).size
        if (pend > 0) return alerta("Viagens não enviadas", "Há $pend viagem(ns) ainda não enviada(s). Conecte-se à internet e toque no aviso de envio, no topo, antes de sair.")
        confirmar("Sair do app?", "Para entrar de novo será preciso o usuário e o PIN.", "Sair") {
            Conta.sair(this)
            avisosNaTela.clear()
            irPara(Modo.INICIO)
        }
    }

    // ---------- verificações ----------

    private fun temLocalizacao() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun localizacaoLigada(): Boolean {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return LocationManagerCompat.isLocationEnabled(lm)
    }

    private fun bateriaLiberada(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    @SuppressLint("BatteryLife")
    private fun pedirBateria() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                toast("Abra Configurações → Bateria e libere o app Caminhão IW8.")
            }
        }
    }

    // ---------- tela ----------

    private fun mostrar(v: View, sim: Boolean) {
        v.visibility = if (sim) View.VISIBLE else View.GONE
    }

    private fun render() {
        atual = db.emAndamento()
        val v = atual
        val logado = Conta.logado(this)
        if (v == null) {
            revisando = false
            kmFimPend = null
            fimPend = 0L
        }
        mostrar(cardLogin, !logado)
        if (!logado && lUsuario.valor().isEmpty()) lUsuario.setText(Conta.usuario(this))
        val livre = logado && v == null
        mostrar(cardInicio, livre && modo == Modo.INICIO)
        mostrar(cardInserir, livre && modo == Modo.INSERIR)
        mostrar(cardProgramadas, livre && modo == Modo.PROGRAMADAS)
        mostrar(cardProgramada, livre && modo == Modo.PROGRAMADA && progSel != null)
        listOf(cardViagem, cardEncerrar, cardDados).forEach { mostrar(it, v != null && !revisando) }
        mostrar(cardRevisao, v != null && revisando)
        vQuem.text = if (logado) "Motorista: ${Conta.nome(this)}" else ""
        val bat = if (bateriaLiberada()) View.GONE else View.VISIBLE
        avisoBateriaNova.visibility = bat
        avisoBateriaViagem.visibility = bat
        if (v != null) {
            vDesde.text = "Em viagem desde ${Fmt.dataHora(v.inicio)}"
            vRota.text = SpannableStringBuilder().apply {
                val nomes = if (v.itinerario.isNotEmpty()) v.itinerario.map { it.nome } else listOf(v.origem, v.destino)
                nomes.forEachIndexed { i, n ->
                    if (i > 0) {
                        val a = length
                        append("  →  ")
                        setSpan(ForegroundColorSpan(laranja), a, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    append(n.uppercase(br))
                }
                if (v.idaVolta) {
                    val a = length
                    append("  + VOLTA")
                    setSpan(ForegroundColorSpan(laranja), a, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            val nv = nomeVeiculo(v.veiculoId)
            vVeiculo.text = when {
                nv.isNotEmpty() -> "Veículo: $nv"
                v.veiculoId.isNotEmpty() -> "Veículo escolhido"
                else -> "Sem veículo: escolha em Dados da viagem"
            }
            if (revisando) renderRevisao(v) else preencherDados(v)
        }
        tick = 0
        renderStatus()
        renderSync()
        renderRecentes()
        renderListas()
        renderAvisos()
    }

    private fun preencherDados(v: Viagem) {
        val vs = veiculos()
        dVeiculo.definir(vs.firstOrNull { it.id == v.veiculoId })
        if (v.veiculoId.isNotEmpty() && dVeiculo.escolhido == null) dVeiculo.mostrarTexto("Veículo escolhido (lista sem internet)")
        val prog = v.programacaoId.isNotEmpty()
        dRoteiro.visivel(!prog)
        mostrar(dRoteiroFixo, prog)
        mostrar(dNfsRotulo, !prog)
        mostrar(dNfs, !prog)
        if (prog) {
            dRoteiroFixo.text = buildString {
                append("Roteiro do escritório: ").append(textoRoteiro(v))
                if (v.nfs.isNotEmpty()) append("\nNFs: ").append(v.nfs.joinToString(", "))
            }
        } else {
            val pts = if (v.itinerario.isNotEmpty()) v.itinerario
            else listOf(v.origem, v.destino).filter { it.isNotBlank() }.map { Parada(null, it) }
            dRoteiro.definir(pts, v.idaVolta)
            dNfs.setText(v.nfs.joinToString(", "))
        }
        dKmIni.setText(Fmt.km(v.kmInicial))
        dNotas.setText(v.notas)
    }

    private fun renderRevisao(v: Viagem) {
        rTabela.removeAllViews()
        val kmIni = v.kmInicial
        val kmFim = kmFimPend
        val rodados = if (kmIni != null && kmFim != null) kmFim - kmIni else null
        val gps = db.kmGps(v.id)
        val nv = nomeVeiculo(v.veiculoId)
        infoLinha(rTabela, "Veículo", nv.ifEmpty { if (v.veiculoId.isEmpty()) "Não informado" else "Escolhido" })
        infoLinha(rTabela, "Roteiro", textoRoteiro(v))
        infoLinha(rTabela, "NFs", if (v.nfs.isEmpty()) "—" else v.nfs.joinToString(", "))
        infoLinha(rTabela, "Observações", v.notas.ifEmpty { "—" })
        infoLinha(rTabela, "KM inicial", Fmt.km(kmIni).ifEmpty { "—" })
        infoLinha(rTabela, "KM final", Fmt.km(kmFim).ifEmpty { "—" })
        infoLinha(rTabela, "KM rodados", kmTxt(rodados), forte = true)
        infoLinha(rTabela, "KM pelo GPS", if (gps > 0) kmTxt(gps) else "—")
        infoLinha(rTabela, "Duração", Fmt.duracao((if (fimPend > 0) fimPend else System.currentTimeMillis()) - v.inicio))
        val diverge = rodados != null && gps > 0 &&
            (if (rodados <= 0.0) gps >= 1.0 else Math.abs(rodados - gps) / rodados > 0.3)
        mostrar(rAviso, diverge)
        if (diverge) {
            pinta(rAviso, "● Confira: KM rodados (${kmTxt(rodados)}) e KM pelo GPS (${kmTxt(gps)}) estão muito diferentes. Se o KM final estiver certo, pode confirmar.", laranja)
        }
    }

    private fun renderStatus() {
        val v = atual ?: return
        if (revisando) return
        val agora = System.currentTimeMillis()
        vTempo.text = Fmt.relogio(agora - v.inicio)

        val loc = ServicoGps.ultimaLeitura
        val idade = agora - ServicoGps.ultimaLeituraEm
        when {
            !ServicoGps.rodando -> pinta(vGps, "● Desligado", vermelho)
            loc == null -> pinta(vGps, "● Procurando…", amarelo)
            idade > 90_000 -> pinta(vGps, "● Sem sinal", amarelo)
            loc.accuracy <= 50 -> pinta(vGps, "● ±${loc.accuracy.toInt()} m", verde)
            else -> pinta(vGps, "● Fraco (±${loc.accuracy.toInt()} m)", amarelo)
        }

        val problema = when {
            !temLocalizacao() -> "O app está sem permissão de localização. Toque aqui para abrir as configurações."
            !localizacaoLigada() -> "A localização do celular está desligada. Toque aqui para ligar."
            ServicoGps.erro != null -> ServicoGps.erro
            else -> null
        }
        avisoGps.visibility = if (problema != null) View.VISIBLE else View.GONE
        avisoGps.text = problema ?: ""

        if (tick % 5 == 0) {
            vKmGps.text = kmTxt(db.kmGps(v.id))
            val recentes = db.pontosDesde(v.id, agora - 6 * 3600_000L, 5000)
            val u = recentes.lastOrNull()
            vUltimo.text = if (u != null) Fmt.hora(u.t) else "—"
            if (recentes.size < 2 || u == null) {
                vSituacao.text = "—"
            } else {
                var i = recentes.size - 1
                while (i > 0 && Fmt.dist(recentes[i - 1], u) <= 150f) i--
                val parado = agora - recentes[i].t
                vSituacao.text = if (parado >= 2 * 60_000) "Parado há ${Fmt.duracao(parado)}" else "Em movimento"
            }
        }
    }

    private fun renderSync() {
        if (!Conta.logado(this)) {
            numPendentes = db.pendentes().size
            pinta(chip, if (numPendentes > 0) "⟳ $numPendentes PENDENTE${if (numPendentes > 1) "S" else ""} · ENTRE" else "● NÃO CONECTADO", amarelo, claro)
            rodape.text = "Entre com seu usuário e PIN. As viagens ficam guardadas no celular e são enviadas depois.\nVersão $versao"
            return
        }
        numPendentes = db.pendentes(Conta.uid(this)).size
        val erro = Conta.erro(this)
        val ult = Conta.ultimaSync(this)
        when {
            Sync.executando -> pinta(chip, "⟳ ENVIANDO…", claroSec, claro)
            numPendentes > 0 && erro.isNotEmpty() -> pinta(chip, "⟳ $numPendentes PENDENTE${if (numPendentes > 1) "S" else ""} · SEM CONEXÃO", amarelo, claro)
            numPendentes > 0 -> pinta(chip, "⟳ $numPendentes PENDENTE${if (numPendentes > 1) "S" else ""}", amarelo, claro)
            erro.isNotEmpty() -> pinta(chip, "● SEM CONEXÃO", amarelo, claro)
            else -> pinta(chip, "✓ ENVIADO ${if (ult > 0) Fmt.hora(ult) else ""}", verde, claro)
        }
        rodape.text = buildString {
            append("Conectado como ").append(Conta.usuario(this@MainActivity))
            if (ult > 0) append("\nÚltimo envio: ").append(Fmt.dataHora(ult))
            if (erro.isNotEmpty()) append("\n").append(erro)
            append("\nVersão ").append(versao)
        }
    }

    /** Situação das listas guardadas: quando foram atualizadas e se o celular está sem internet. */
    private fun estadoListas(info: TextView, off: TextView) {
        val t = listOf(Db.CACHE_VEICULOS, Db.CACHE_LOCAIS, Db.CACHE_PROGRAMACOES).minOf { db.cacheAtualizadoEm(it) }
        val semNet = Conta.erro(this).isNotEmpty()
        info.text = when {
            t == 0L -> "Listas ainda não baixadas."
            SimpleDateFormat("yyyy-MM-dd", br).format(Date(t)) == hoje() -> "Listas atualizadas às ${Fmt.hora(t)}"
            else -> "Listas atualizadas em ${Fmt.dataHora(t)}"
        }
        mostrar(off, semNet || t == 0L)
        pinta(off, if (t == 0L) "● Conecte-se à internet para baixar veículos, locais e viagens programadas."
        else "● Sem internet: usando as listas guardadas no celular.", laranja)
    }

    private fun renderListas() {
        if (!Conta.logado(this) || atual != null) return
        if (modo == Modo.INICIO) {
            btProgramadas.text = "Viagens programadas (${programacoes().size})"
            mostrar(opcoes, opcoesAbertas)
            estadoListas(iListas, iOffline)
        }
        if (modo == Modo.PROGRAMADAS) renderProgramadas()
    }

    private fun renderProgramadas() {
        val t = listOf(Db.CACHE_VEICULOS, Db.CACHE_LOCAIS, Db.CACHE_PROGRAMACOES).minOf { db.cacheAtualizadoEm(it) }
        val semNet = Conta.erro(this).isNotEmpty()
        val sit = if (t == 0L) "Listas ainda não baixadas" else "Atualizado às ${Fmt.hora(t)}"
        if (semNet || t == 0L) pinta(pListas, "● $sit · sem internet", laranja, textoSec) else pListas.text = sit
        pLista.removeAllViews()
        val l = programacoes()
        if (l.isEmpty()) {
            pLista.addView(paragrafo("Nenhuma viagem programada para você."))
            return
        }
        for (p in l) {
            val b = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = fundo(base, 0, borda)
                setPadding(dp(14), dp(12), dp(14), dp(14))
                isClickable = true
                setOnClickListener { abrirProgramada(p) }
            }
            blocoProgramada(b, p, true)
            pLista.addView(b, margem(top = 10))
        }
    }

    /** Resumo de uma programação: data, roteiro, veículo, NFs e observações. */
    private fun blocoProgramada(pai: LinearLayout, p: Prog, comToque: Boolean) {
        val r = rotuloData(p)
        pai.addView(txt("", 11f, texto).apply {
            typeface = fMonoForte; letterSpacing = 0.08f
            pinta(this, r, if (grupo(p) == 1) laranja else texto)
        })
        pai.addView(txt(textoRoteiro(p.itinerario, p.idaVolta).ifEmpty { "Roteiro não informado" }, 18f, texto).apply {
            typeface = fTitulo; setPadding(0, dp(4), 0, dp(2))
        })
        if (p.rotaNome.isNotEmpty()) pai.addView(txt("Rota: ${p.rotaNome}", 12f, textoSec).apply { typeface = fMono })
        val vei = if (p.veiculoId.isEmpty()) "a escolher" else nomeVeiculo(p.veiculoId).ifEmpty { p.placa.ifEmpty { "definido" } }
        pai.addView(txt("Veículo: $vei", 12f, textoSec).apply { typeface = fMono })
        if (p.nfs.isNotEmpty()) pai.addView(txt("NFs: ${p.nfs.joinToString(", ")}", 12f, textoSec).apply { typeface = fMono })
        if (p.obs.isNotBlank()) pai.addView(paragrafo(p.obs).apply { setTextColor(texto) })
        if (comToque) pai.addView(txt("Tocar para iniciar  →", 11f, textoSec).apply {
            typeface = fMono; letterSpacing = 0.08f; isAllCaps = true; setPadding(0, dp(8), 0, 0)
        })
    }

    private fun renderAvisos() {
        if (Conta.logado(this)) avisosNaTela += Avisos.pegar(this)
        mostrar(cardAvisos, avisosNaTela.isNotEmpty())
        aTexto.text = avisosNaTela.joinToString("\n\n")
    }

    private fun renderRecentes() {
        listaRecentes.removeAllViews()
        val lista = db.recentes(10)
        if (lista.isEmpty()) {
            listaRecentes.addView(paragrafo("Nenhuma viagem encerrada ainda."))
            return
        }
        for (v in lista) {
            val linha = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(10))
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(txt(textoRoteiro(v), 15f, texto).apply { maxLines = 2; typeface = fCorpo })
            val km = if (v.kmFinal != null && v.kmInicial != null) " · ${Fmt.km((v.kmFinal ?: 0.0) - (v.kmInicial ?: 0.0))} km" else ""
            info.addView(txt("${Fmt.dataHora(v.inicio)} · ${Fmt.duracao(v.fim - v.inicio)}$km", 12f, textoSec).apply { typeface = fMono })
            linha.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val ok = !db.pendente(v)
            linha.addView(txt("", 11f, texto).apply {
                typeface = fMono; letterSpacing = 0.08f
                pinta(this, if (ok) "✓ ENVIADA" else "⟳ PENDENTE", if (ok) verde else amarelo)
            })
            listaRecentes.addView(linha)
            listaRecentes.addView(View(this).apply { setBackgroundColor(borda) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        }
    }

    // ---------- montagem da tela (sem XML) ----------

    private fun montarTela() {
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(chumbo) }

        // topo: marca + situação do envio
        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        // Logotipo oficial em versão negativa sobre chumbo (P-07: não recolorir nem distorcer).
        topo.addView(ImageView(this).apply { setImageResource(R.drawable.logotipo); adjustViewBounds = true },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(22)))
        topo.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        chip = txt("…", 11f, claro).apply {
            typeface = fMono; letterSpacing = 0.06f
            background = fundo(chumbo, 0, bordaEscura)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setOnClickListener { enviarAgora(true) }
        }
        topo.addView(chip)
        raiz.addView(topo)
        raiz.addView(View(this).apply { setBackgroundColor(laranja) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))

        scroll = ScrollView(this).apply { setBackgroundColor(base); isFillViewport = true }
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(40)) }
        scroll.addView(c)
        raiz.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // avisos do servidor: bloco laranja, texto preto, mostrado uma vez
        cardAvisos = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = fundo(laranja, 0)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            visibility = View.GONE
        }
        cardAvisos.addView(txt("Aviso do escritório", 11f, texto).apply { typeface = fMonoForte; letterSpacing = 0.08f; isAllCaps = true })
        aTexto = txt("", 15f, texto).apply { typeface = fCorpo; setLineSpacing(0f, 1.25f); setPadding(0, dp(6), 0, 0) }
        cardAvisos.addView(aTexto)
        cardAvisos.addView(botao("Entendi", false) {
            avisosNaTela.clear()
            renderAvisos()
        }.apply { background = fundo(Color.TRANSPARENT, 0, texto) })
        c.addView(cardAvisos, margem(bottom = 14))

        // entrar (usuário + PIN) — sem mudanças
        cardLogin = card(c)
        titulo(cardLogin, "Entrar")
        cardLogin.addView(paragrafo("Use o usuário e o PIN que o escritório te entregou."))
        lUsuario = campo(cardLogin, "Usuário", "Ex.: joao.silva").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        lPin = campo(cardLogin, "PIN (6 números)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(android.text.InputFilter.LengthFilter(6))
        }
        lErro = txt("", 14f, vermelho).apply { typeface = fCorpo; setPadding(0, dp(8), 0, 0) }
        cardLogin.addView(lErro)
        lBotao = botao("Entrar", true) { aoEntrar() }
        cardLogin.addView(lBotao)

        // início: + NOVA VIAGEM
        cardInicio = card(c)
        vQuem = txt("", 11f, textoSec).apply { typeface = fMono; letterSpacing = 0.08f; isAllCaps = true }
        cardInicio.addView(vQuem)
        cardInicio.addView(botao("+ Nova viagem", true) {
            opcoesAbertas = !opcoesAbertas
            renderListas()
        }.apply { textSize = 19f; minHeight = dp(76) })
        opcoes = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        cardInicio.addView(opcoes, margem())
        opcoes.addView(botao("Inserir viagem", false) { aoAbrirInserir() })
        btProgramadas = botao("Viagens programadas", false) { irPara(Modo.PROGRAMADAS) }
        opcoes.addView(btProgramadas)
        iListas = txt("", 11f, textoSec).apply { typeface = fMono; setPadding(0, dp(12), 0, 0) }
        opcoes.addView(iListas)
        iOffline = txt("", 13f, texto).apply { typeface = fCorpo; setPadding(0, dp(6), 0, 0) }
        opcoes.addView(iOffline)
        avisoBateriaNova = avisoBateria(cardInicio)

        // inserir viagem
        cardInserir = card(c)
        titulo(cardInserir, "Inserir viagem")
        iVeiculo = SeletorVeiculo(cardInserir) { v -> iKm.definirRef(v?.km, true) }
        cardInserir.addView(rotulo("Roteiro"))
        iRoteiro = EditorRoteiro(cardInserir) { atualizarSalvarRota() }
        iNfs = campo(cardInserir, "NFs (opcional)", "Ex.: 12345, 12346").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        iNotas = campo(cardInserir, "Observações", "Opcional", multi = true)
        iKm = BlocoKm(cardInserir, "KM inicial (painel do caminhão)")
        iSalvarRota = caixaMarcar(cardInserir, "Salvar como rota") { atualizarSalvarRota() }
        iNomeRota = campo(cardInserir, "Nome da rota", "Ex.: Pátio → Obra Centro").apply { visibility = View.GONE }
        (iNomeRota.tag as? View)?.visibility = View.GONE
        iSalvarInfo = txt("Só para roteiros com locais cadastrados (sem local digitado).", 12f, textoSec).apply { typeface = fCorpo }
        cardInserir.addView(iSalvarInfo)
        cardInserir.addView(botao("▶  Iniciar", true) { aoIniciarInserida() })
        cardInserir.addView(link("Voltar") { irPara(Modo.INICIO) })

        // viagens programadas
        cardProgramadas = card(c)
        titulo(cardProgramadas, "Viagens programadas")
        pListas = txt("", 11f, textoSec).apply { typeface = fMono; setPadding(0, dp(4), 0, 0) }
        cardProgramadas.addView(pListas)
        pLista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cardProgramadas.addView(pLista, margem())
        cardProgramadas.addView(link("Voltar") { irPara(Modo.INICIO) })

        // uma viagem programada
        cardProgramada = card(c)
        titulo(cardProgramada, "Viagem programada")
        pResumo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = fundo(elevado, 0)
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        cardProgramada.addView(pResumo, margem(top = 10))
        pVeiculo = SeletorVeiculo(cardProgramada) { v -> pKm.definirRef(v?.km, true) }
        pVeiculoFixo = txt("", 16f, texto).apply {
            typeface = fMonoForte; setPadding(0, dp(14), 0, 0); visibility = View.GONE
        }
        cardProgramada.addView(pVeiculoFixo)
        pKm = BlocoKm(cardProgramada, "KM inicial (painel do caminhão)")
        cardProgramada.addView(botao("▶  Iniciar", true) { aoIniciarProgramada() })
        cardProgramada.addView(link("Voltar") { irPara(Modo.PROGRAMADAS) })

        // viagem em andamento
        cardViagem = card(c)
        vDesde = txt("", 11f, textoSec).apply { typeface = fMono; letterSpacing = 0.08f; isAllCaps = true }
        cardViagem.addView(vDesde)
        vTempo = txt("00:00:00", 48f, texto).apply { typeface = fMonoForte; setPadding(0, dp(4), 0, dp(2)) }
        cardViagem.addView(vTempo)
        vRota = txt("", 20f, texto).apply { typeface = fTitulo }
        cardViagem.addView(vRota)
        vVeiculo = txt("", 12f, textoSec).apply { typeface = fMono; setPadding(0, dp(6), 0, 0) }
        cardViagem.addView(vVeiculo)
        val l1 = linha(cardViagem)
        vGps = caixa(l1, "GPS")
        vSituacao = caixa(l1, "Situação")
        val l2 = linha(cardViagem)
        vKmGps = caixa(l2, "KM pelo GPS")
        vUltimo = caixa(l2, "Último registro")
        avisoGps = txt("", 14f, erroTxt).apply {
            typeface = fCorpo
            background = fundo(painel, 0, erroBorda)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            visibility = View.GONE
            setOnClickListener {
                try {
                    if (!temLocalizacao()) {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    } else {
                        startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    }
                } catch (_: Exception) {
                }
            }
        }
        cardViagem.addView(avisoGps, margem(top = 12))
        cardViagem.addView(paragrafo("Pode bloquear o celular: o GPS continua gravando enquanto aparecer a notificação “Viagem em andamento”."))
        avisoBateriaViagem = avisoBateria(cardViagem)

        cardEncerrar = card(c)
        titulo(cardEncerrar, "Chegou? Encerrar a viagem")
        eKmFim = campo(cardEncerrar, "KM final (painel do caminhão)", numero = true)
        cardEncerrar.addView(botao("■  Encerrar", true) { aoEncerrar() })
        cardEncerrar.addView(link("Iniciou por engano? Descartar esta viagem") { aoDescartar() })

        cardDados = card(c)
        titulo(cardDados, "Dados da viagem")
        dVeiculo = SeletorVeiculo(cardDados) { }
        cardDados.addView(rotulo("Roteiro"))
        dRoteiro = EditorRoteiro(cardDados) { }
        dRoteiroFixo = txt("", 15f, texto).apply { typeface = fCorpo; setLineSpacing(0f, 1.25f) }
        cardDados.addView(dRoteiroFixo)
        dNfs = campo(cardDados, "NFs", "Ex.: 12345, 12346").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        dNfsRotulo = dNfs.tag as View
        dKmIni = campo(cardDados, "KM inicial", numero = true)
        dNotas = campo(cardDados, "Observações", multi = true)
        cardDados.addView(botao("Salvar alterações", false) { aoSalvar() })

        // revisão antes de concluir
        cardRevisao = card(c)
        titulo(cardRevisao, "Conferir e confirmar")
        cardRevisao.addView(paragrafo("Confira os dados. CONFIRMAR conclui a viagem e envia ao escritório."))
        rTabela = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cardRevisao.addView(rTabela, margem(top = 6))
        rAviso = txt("", 14f, texto).apply {
            typeface = fCorpo
            background = fundo(painel, 0, laranja)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            visibility = View.GONE
        }
        cardRevisao.addView(rAviso, margem(top = 12))
        cardRevisao.addView(botao("✓  Confirmar", true) { aoConfirmar() })
        cardRevisao.addView(botao("Editar", false) { aoEditarRevisao() })

        // últimas viagens
        val cardLista = card(c)
        titulo(cardLista, "Últimas viagens neste celular")
        listaRecentes = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cardLista.addView(listaRecentes)

        rodape = txt("", 11f, textoFraco).apply { typeface = fMono; setLineSpacing(0f, 1.3f); setPadding(dp(2), dp(4), 0, 0) }
        c.addView(rodape)
        c.addView(link("Sair / trocar de motorista") { aoSair() })

        atualizarSalvarRota()
        setContentView(raiz)
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun atualizarSalvarRota() {
        if (!::iRoteiro.isInitialized || !::iSalvarRota.isInitialized || !::iNomeRota.isInitialized) return
        val ok = iRoteiro.completo() && iRoteiro.todosLocais()
        iSalvarRota.isEnabled = ok
        iSalvarRota.alpha = if (ok) 1f else 0.45f
        if (!ok) iSalvarRota.isChecked = false
        mostrar(iSalvarInfo, !ok)
        val marcado = iSalvarRota.isChecked
        mostrar(iNomeRota, marcado)
        (iNomeRota.tag as? View)?.let { mostrar(it, marcado) }
        if (marcado && iNomeRota.valor().isEmpty()) iNomeRota.setText(textoRoteiro(iRoteiro.lista(), false))
    }

    // ---------- componentes ----------

    /** Escolha do veículo: associados primeiro, último usado marcado; "Outro veículo" mostra os demais. */
    inner class SeletorVeiculo(pai: LinearLayout, private val aoMudar: (Vei?) -> Unit) {
        var escolhido: Vei? = null
            private set
        private val rot = rotulo("Veículo")
        private val sel = seletor("Escolher veículo")

        init {
            pai.addView(rot)
            pai.addView(sel, margem())
            sel.setOnClickListener { abrir() }
        }

        fun visivel(sim: Boolean) {
            mostrar(rot, sim)
            mostrar(sel, sim)
        }

        fun definir(v: Vei?) {
            escolhido = v
            sel.text = v?.nome ?: "Escolher veículo"
            sel.setTextColor(if (v == null) textoFraco else texto)
            aoMudar(v)
        }

        fun mostrarTexto(t: String) {
            sel.text = t
            sel.setTextColor(textoSec)
        }

        private fun abrir() {
            val todos = veiculos()
            if (todos.isEmpty()) {
                return alerta("Lista de veículos vazia", "A lista ainda não foi baixada. Conecte-se à internet e abra o app de novo.\n\nSe precisar sair agora, inicie sem veículo e escolha depois em Dados da viagem.")
            }
            val assoc = todos.filter { it.associado }
            val outros = todos.filter { !it.associado }
            if (assoc.isEmpty()) lista("Veículo", outros, null)
            else lista("Seus veículos", assoc, if (outros.isEmpty()) null else ({ lista("Outro veículo", outros, null) }))
        }

        private fun lista(tit: String, itens: List<Vei>, outro: (() -> Unit)?) {
            val ult = ultimoVeiculo()
            val nomes = itens.map {
                (if (it.id == escolhido?.id) "✓ " else "") + it.nome + (if (it.id == ult) "  · último usado" else "")
            }.toMutableList()
            if (outro != null) nomes += "Outro veículo…"
            AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(tit)
                .setItems(nomes.toTypedArray()) { _, i -> if (i < itens.size) definir(itens[i]) else outro?.invoke() }
                .setNegativeButton("Voltar", null)
                .show()
        }
    }

    /** Campo de KM com a referência do último KM registrado do veículo. */
    inner class BlocoKm(pai: LinearLayout, rot: String) {
        val campo: EditText = this@MainActivity.campo(pai, rot, "Ex.: 152340", numero = true)
        private val info = txt("", 12f, textoSec).apply { typeface = fMono; setPadding(0, dp(6), 0, 0); visibility = View.GONE }
        private var ref: Double? = null

        init {
            pai.addView(info)
            campo.doAfterTextChanged { atualizar() }
        }

        fun definirRef(km: Double?, preencher: Boolean) {
            ref = km
            if (preencher) campo.setText(Fmt.km(km))
            atualizar()
        }

        private fun atualizar() {
            val r = ref
            val v = Fmt.lerKm(campo.valor())
            val dif = r != null && (v == null || v.isNaN() || Math.abs(v - r) > 0.01)
            mostrar(info, dif)
            if (dif) info.text = "Último KM registrado: ${Fmt.km(r)}"
        }
    }

    /** Origem, paradas e destino. Cada ponto é um Local cadastrado ou um nome digitado. */
    inner class EditorRoteiro(private val pai: LinearLayout, private val aoMudar: () -> Unit) {
        val pontos = mutableListOf<Parada?>(null, null)
        var idaVolta = false
            private set
        private val caixaPontos = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        private val adicionar = link("+ Adicionar parada") {
            if (pontos.size >= 25) return@link toast("Limite de paradas atingido.")
            pontos.add(pontos.size - 1, null)
            desenhar()
        }.apply { gravity = Gravity.START; setTextColor(texto); typeface = fMonoForte; textSize = 13f }
        private val cbIdaVolta = caixaMarcar(null, "Ida e volta (volta para a origem)") {
            idaVolta = it
            aoMudar()
        }

        init {
            pai.addView(caixaPontos, margem())
            pai.addView(adicionar)
            pai.addView(cbIdaVolta)
            // Sem avisar quem usa o editor: durante a montagem da tela ele ainda não existe
            // (avisar aqui derrubava o app na abertura).
            desenhar(avisar = false)
        }

        fun visivel(sim: Boolean) {
            listOf<View>(caixaPontos, adicionar).forEach { mostrar(it, sim) }
            mostrar(cbIdaVolta, sim && pontos.size == 2)
        }

        fun definir(l: List<Parada>, iv: Boolean) {
            pontos.clear()
            pontos.addAll(l)
            while (pontos.size < 2) pontos.add(null)
            idaVolta = iv && pontos.size == 2
            desenhar()
        }

        fun lista(): List<Parada> = pontos.filterNotNull()
        fun completo(): Boolean = pontos.all { it != null }
        fun todosLocais(): Boolean = pontos.all { !it?.localId.isNullOrEmpty() }

        private fun desenhar(avisar: Boolean = true) {
            caixaPontos.removeAllViews()
            val n = pontos.size
            for (i in 0 until n) {
                val p = pontos[i]
                val nome = when (i) {
                    0 -> "Origem"
                    n - 1 -> "Destino"
                    else -> "Parada $i"
                }
                caixaPontos.addView(rotulo(nome))
                val linha = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                val sel = seletor(p?.nome ?: "Escolher local").apply {
                    setTextColor(if (p == null) textoFraco else texto)
                    setOnClickListener {
                        escolherLocal(nome) { np ->
                            pontos[i] = np
                            desenhar()
                        }
                    }
                }
                linha.addView(sel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (i in 1 until n - 1) {
                    if (i > 1) linha.addView(miniBotao("↑") { trocar(i, i - 1) })
                    if (i < n - 2) linha.addView(miniBotao("↓") { trocar(i, i + 1) })
                    linha.addView(miniBotao("✕") {
                        pontos.removeAt(i)
                        desenhar()
                    })
                }
                caixaPontos.addView(linha, margem())
                if (p != null && p.localId.isNullOrEmpty()) {
                    caixaPontos.addView(txt("Local digitado", 11f, textoSec).apply { typeface = fMono; setPadding(0, dp(4), 0, 0) })
                }
            }
            if (n != 2) idaVolta = false
            cbIdaVolta.setOnCheckedChangeListener(null)
            cbIdaVolta.isChecked = idaVolta
            cbIdaVolta.setOnCheckedChangeListener { _, b ->
                idaVolta = b
                aoMudar()
            }
            mostrar(cbIdaVolta, n == 2 && caixaPontos.visibility == View.VISIBLE)
            if (avisar) aoMudar()
        }

        private fun trocar(a: Int, b: Int) {
            val t = pontos[a]
            pontos[a] = pontos[b]
            pontos[b] = t
            desenhar()
        }
    }

    /** Lista de locais com busca; "Outro local" para digitar um nome. */
    private fun escolherLocal(titulo: String, aoEscolher: (Parada) -> Unit) {
        val todos = locais()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val busca = EditText(this).apply {
            hint = "Buscar local"
            setHintTextColor(textoFraco); setTextColor(texto); textSize = 16f; typeface = fCorpo
            background = fundo(base, 0, borda)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT
        }
        box.addView(busca, margem())
        val itens = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rolar = ScrollView(this).apply { addView(itens) }
        box.addView(rolar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320)))
        var dlg: AlertDialog? = null
        fun item(t: String, forte: Boolean, acao: () -> Unit) {
            itens.addView(txt(t, 16f, texto).apply {
                typeface = if (forte) fMonoForte else fCorpo
                if (forte) { textSize = 13f; letterSpacing = 0.06f; isAllCaps = true }
                setPadding(dp(4), dp(14), dp(4), dp(14))
                setOnClickListener { acao() }
            })
            itens.addView(View(this).apply { setBackgroundColor(borda) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        }
        fun preencher() {
            itens.removeAllViews()
            item("+ Outro local (digitar)", true) {
                dlg?.dismiss()
                digitarLocal(titulo, busca.valor(), aoEscolher)
            }
            val q = semAcento(busca.valor())
            val achados = todos.filter { q.isEmpty() || semAcento(it.nome).contains(q) }
            if (todos.isEmpty()) itens.addView(paragrafo("Nenhum local na lista do celular. Conecte-se à internet ou use “Outro local”."))
            else if (achados.isEmpty()) itens.addView(paragrafo("Nenhum local encontrado. Use “Outro local” para digitar."))
            for (l in achados) item(l.nome, false) {
                dlg?.dismiss()
                aoEscolher(l)
            }
        }
        busca.doAfterTextChanged { preencher() }
        preencher()
        dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle(titulo).setView(box).setNegativeButton("Voltar", null).show()
    }

    private fun digitarLocal(titulo: String, inicial: String, aoEscolher: (Parada) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val e = EditText(this).apply {
            setText(inicial)
            hint = "Nome do local"
            setHintTextColor(textoFraco); setTextColor(texto); textSize = 16f; typeface = fCorpo
            background = fundo(base, 0, borda)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        box.addView(e, margem())
        box.addView(paragrafo("Local digitado não tem posição no mapa. Se for usado sempre, peça ao escritório para cadastrá-lo."))
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle(titulo).setView(box)
            .setPositiveButton("Usar") { _, _ ->
                val n = e.valor().take(120)
                if (n.isNotEmpty()) aoEscolher(Parada(null, n)) else toast("Digite o nome do local.")
            }
            .setNegativeButton("Voltar", null)
            .show()
    }

    private fun semAcento(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(br).trim()

    // ---------- pequenos ajudantes de interface ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun fundo(cor: Int, raio: Int, borda: Int? = null) = GradientDrawable().apply {
        setColor(cor)
        cornerRadius = dp(raio).toFloat()
        if (borda != null) setStroke(dp(1), borda)
    }

    private fun margem(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top); bottomMargin = dp(bottom)
        }

    private fun txt(t: String, tam: Float, cor: Int) = TextView(this).apply {
        text = t; textSize = tam; setTextColor(cor)
    }

    /** Rótulo de campo: N5 — mono, caixa alta, espaçado. */
    private fun rotulo(t: String) = txt(t, 11f, textoSec).apply {
        typeface = fMono; letterSpacing = 0.08f; isAllCaps = true
        setPadding(0, dp(14), 0, dp(6))
    }

    /** Texto corrido: N3 — Archivo, caixa normal. */
    private fun paragrafo(t: String) = txt(t, 14f, textoSec).apply {
        typeface = fCorpo; setLineSpacing(0f, 1.25f); setPadding(0, dp(8), 0, dp(4))
    }

    /** Escreve um estado. Atenção (laranja) pinta só o marcador (●, ⟳); o texto fica legível. */
    private fun pinta(v: TextView, t: String, cor: Int, tinta: Int = texto) {
        if (cor == laranja && t.isNotEmpty()) {
            v.text = SpannableStringBuilder(t).apply {
                setSpan(ForegroundColorSpan(laranja), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            v.setTextColor(tinta)
        } else {
            v.text = t
            v.setTextColor(if (cor == texto) tinta else cor)
        }
    }

    private fun card(pai: LinearLayout): LinearLayout {
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = fundo(painel, 0, borda)
            setPadding(dp(18), dp(16), dp(18), dp(18))
        }
        pai.addView(l, margem(bottom = 14))
        return l
    }

    private fun titulo(pai: LinearLayout, t: String) {
        pai.addView(txt(t, 22f, texto).apply { typeface = fTitulo; isAllCaps = true; letterSpacing = 0.02f; setPadding(0, 0, 0, dp(2)) })
    }

    private fun campo(pai: LinearLayout, rot: String, dica: String = "", numero: Boolean = false, multi: Boolean = false): EditText {
        val r = rotulo(rot)
        pai.addView(r)
        val e = EditText(this).apply {
            tag = r
            id = View.generateViewId()
            hint = dica
            setHintTextColor(textoFraco)
            setTextColor(texto)
            textSize = 17f
            typeface = fCorpo
            background = fundo(base, 0, borda)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            inputType = when {
                numero -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                multi -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            }
            if (multi) {
                minLines = 2
                gravity = Gravity.TOP or Gravity.START
            }
        }
        pai.addView(e, margem())
        return e
    }

    private fun botao(t: String, principal: Boolean, acao: () -> Unit) = Button(this).apply {
        text = t
        // Botão do DS: mono, caixa alta, canto vivo. Sobre laranja o texto é SEMPRE preto (C-02).
        isAllCaps = true
        textSize = if (principal) 15f else 13f
        letterSpacing = 0.08f
        typeface = fMonoForte
        setTextColor(texto)
        background = if (principal) fundo(laranja, 0) else fundo(Color.TRANSPARENT, 0, cinza)
        stateListAnimator = null
        minHeight = dp(56)
        setOnClickListener { acao() }
    }.also { it.layoutParams = margem(top = 16) }

    private fun link(t: String, acao: () -> Unit) = txt(t, 12f, textoSec).apply {
        typeface = fMono
        paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        gravity = Gravity.CENTER
        setPadding(0, dp(14), 0, dp(6))
        setOnClickListener { acao() }
    }

    private fun linha(pai: LinearLayout): LinearLayout {
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pai.addView(l, margem(top = 8))
        return l
    }

    private fun caixa(pai: LinearLayout, tit: String): TextView {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = fundo(elevado, 0)
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        b.addView(txt(tit, 10f, textoFraco).apply { typeface = fMono; letterSpacing = 0.08f; isAllCaps = true })
        val v = txt("—", 15f, texto).apply { typeface = fMonoForte }
        b.addView(v)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
        pai.addView(b, lp)
        return v
    }

    private fun avisoBateria(pai: LinearLayout): View {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Destaque máximo (ETQ-A): bloco laranja com texto preto.
            background = fundo(laranja, 0)
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        b.addView(txt("O celular pode desligar o GPS para economizar bateria. Toque em “Liberar” e escolha Permitir.", 14f, texto).apply { typeface = fCorpo })
        b.addView(botao("Liberar uso em segundo plano", false) { pedirBateria() }.apply { background = fundo(Color.TRANSPARENT, 0, texto) })
        pai.addView(b, margem(top = 14))
        return b
    }

    /** Caixa com aparência de campo, que abre uma lista ao tocar. */
    private fun seletor(t: String) = txt(t, 17f, texto).apply {
        typeface = fCorpo
        background = fundo(base, 0, borda)
        setPadding(dp(12), dp(13), dp(12), dp(13))
        minHeight = dp(52)
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
    }

    private fun miniBotao(t: String, acao: () -> Unit) = txt(t, 16f, texto).apply {
        typeface = fMonoForte
        gravity = Gravity.CENTER
        background = fundo(Color.TRANSPARENT, 0, cinza)
        setOnClickListener { acao() }
    }.also { it.layoutParams = LinearLayout.LayoutParams(dp(48), dp(52)).apply { leftMargin = dp(6) } }

    private fun caixaMarcar(pai: LinearLayout?, t: String, aoMudar: (Boolean) -> Unit) = CheckBox(this).apply {
        text = t
        textSize = 16f
        typeface = fCorpo
        setTextColor(texto)
        buttonTintList = ColorStateList.valueOf(texto)
        setPadding(dp(4), dp(10), 0, dp(10))
        setOnCheckedChangeListener { _, b -> aoMudar(b) }
    }.also { pai?.addView(it, margem(top = 10)) }

    /** Linha da revisão: rótulo à esquerda, valor à direita. */
    private fun infoLinha(pai: LinearLayout, rot: String, valor: String, forte: Boolean = false) {
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(9), 0, dp(9)) }
        l.addView(txt(rot, 11f, textoSec).apply { typeface = fMono; letterSpacing = 0.08f; isAllCaps = true },
            LinearLayout.LayoutParams(dp(112), ViewGroup.LayoutParams.WRAP_CONTENT))
        l.addView(txt(valor, if (forte) 17f else 15f, texto).apply { typeface = if (forte) fMonoForte else fCorpo },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        pai.addView(l)
        pai.addView(View(this).apply { setBackgroundColor(borda) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
    }

    private fun EditText.valor() = text.toString().trim()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun alerta(titulo: String, msg: String) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle(titulo).setMessage(msg).setPositiveButton("OK", null).show()
    }

    private fun confirmar(titulo: String, msg: String, rotuloSim: String, acao: () -> Unit) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle(titulo).setMessage(msg)
            .setPositiveButton(rotuloSim) { _, _ -> acao() }
            .setNegativeButton("Voltar", null)
            .show()
    }
}
