package br.com.iw8construmaq.caminhao

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val laranja = Color.parseColor("#F25C05")
    private val grafite = Color.parseColor("#2B2F33")
    private val grafiteEsc = Color.parseColor("#1F2326")
    private val grafiteClaro = Color.parseColor("#3A3F44")
    private val texto = Color.parseColor("#ECEFF1")
    private val textoSec = Color.parseColor("#A7AFB6")
    private val verde = Color.parseColor("#3FB950")
    private val amarelo = Color.parseColor("#F2B705")
    private val vermelho = Color.parseColor("#FF6B5A")

    private val db by lazy { Db.get(this) }
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private var atual: Viagem? = null
    private var pendente: Viagem? = null
    private var tick = 0
    private var numPendentes = 0
    private val versao by lazy {
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Exception) { "" }
    }

    private lateinit var chip: TextView
    private lateinit var cardLogin: LinearLayout
    private lateinit var lUsuario: EditText
    private lateinit var lPin: EditText
    private lateinit var lErro: TextView
    private lateinit var lBotao: Button
    private lateinit var vQuem: TextView
    private lateinit var cardNova: LinearLayout
    private lateinit var cardViagem: LinearLayout
    private lateinit var cardDados: LinearLayout
    private lateinit var cardEncerrar: LinearLayout
    private lateinit var listaRecentes: LinearLayout
    private lateinit var rodape: TextView
    private lateinit var avisoBateriaNova: View
    private lateinit var avisoBateriaViagem: View
    private lateinit var avisoGps: TextView

    private lateinit var nOrigem: EditText
    private lateinit var nDestino: EditText
    private lateinit var nKm: EditText
    private lateinit var nCarga: EditText
    private lateinit var nNotas: EditText

    private lateinit var eOrigem: EditText
    private lateinit var eDestino: EditText
    private lateinit var eKmIni: EditText
    private lateinit var eCarga: EditText
    private lateinit var eNotas: EditText
    private lateinit var eKmFim: EditText

    private lateinit var vDesde: TextView
    private lateinit var vTempo: TextView
    private lateinit var vRota: TextView
    private lateinit var vGps: TextView
    private lateinit var vSituacao: TextView
    private lateinit var vPontos: TextView
    private lateinit var vUltimo: TextView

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
            if (tick % 5 == 0) renderSync()
            ui.postDelayed(this, 1000)
        }
    }

    // ---------- ciclo de vida ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        montarTela()
        SyncWorker.agendar(this)
        io.execute { db.limparAntigas() }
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

    // ---------- ações ----------

    private fun aoIniciar() {
        if (!Conta.logado(this)) return toast("Entre com seu usuário e PIN primeiro.")
        val mot = Conta.nome(this)
        val origem = nOrigem.valor()
        val destino = nDestino.valor()
        val km = Fmt.lerKm(nKm.valor())
        if (origem.isEmpty() || destino.isEmpty()) return toast("Informe a origem e o destino.")
        if (km == null || km.isNaN()) return toast("Informe o KM inicial do painel.")
        val agora = System.currentTimeMillis()
        pendente = Viagem(
            id = "a" + UUID.randomUUID().toString().replace("-", ""),
            motorista = mot, origem = origem, destino = destino, carga = nCarga.valor(), notas = nNotas.valor(),
            kmInicial = km, inicio = agora, atualizadoEm = agora, dono = Conta.uid(this),
        )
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
        ServicoGps.iniciar(this)
        listOf(nOrigem, nDestino, nKm, nCarga, nNotas).forEach { it.setText("") }
        render()
        toast("Viagem iniciada. Pode bloquear o celular: o GPS continua gravando.")
        if (!bateriaLiberada()) pedirBateria()
    }

    private fun copiarEdicao(v: Viagem): Boolean {
        val km = Fmt.lerKm(eKmIni.valor())
        if (km != null && km.isNaN()) {
            toast("KM inicial inválido.")
            return false
        }
        v.origem = eOrigem.valor()
        v.destino = eDestino.valor()
        v.carga = eCarga.valor()
        v.notas = eNotas.valor()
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

    private fun aoEncerrar() {
        val v = atual ?: return
        val kmFim = Fmt.lerKm(eKmFim.valor())
        if (kmFim == null || kmFim.isNaN()) return toast("Informe o KM final do painel.")
        val kmIni = Fmt.lerKm(eKmIni.valor())
        if (kmIni != null && kmIni.isNaN()) return toast("KM inicial inválido.")
        if (kmIni != null && kmFim < kmIni) return toast("O KM final é menor que o inicial. Confira.")
        val rodou = if (kmIni != null) " (${Fmt.km(kmFim - kmIni)} km rodados)" else ""
        confirmar("Encerrar viagem?", "KM final: ${Fmt.km(kmFim)}$rodou\nO GPS deixa de gravar.", "Encerrar") {
            if (copiarEdicao(v)) {
                v.kmFinal = kmFim
                v.fim = System.currentTimeMillis()
                v.status = "concluida"
                db.salvar(v)
                ServicoGps.parar(this)
                eKmFim.setText("")
                render()
                SyncWorker.quandoHouverRede(this)
                toast("Viagem encerrada. Ela vai para o escritório assim que houver internet.")
            }
        }
    }

    private fun aoDescartar() {
        val v = atual ?: return
        val msg = "A viagem e o trajeto gravado serão apagados deste celular." +
            if (v.sincronizadoEm > 0) "\n\nEla já foi enviada ao escritório: peça para excluírem lá também." else ""
        confirmar("Descartar viagem?", msg, "Descartar") {
            ServicoGps.parar(this)
            db.apagar(v.id)
            render()
        }
    }

    private fun enviarAgora(avisar: Boolean) {
        if (!Conta.logado(this)) return
        renderSync()
        io.execute {
            val ok = Sync.executar(applicationContext)
            ui.post {
                renderSync()
                renderRecentes()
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
                    render()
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
            render()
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

    private fun render() {
        atual = db.emAndamento()
        val v = atual
        val logado = Conta.logado(this)
        cardLogin.visibility = if (logado) View.GONE else View.VISIBLE
        if (!logado && lUsuario.valor().isEmpty()) lUsuario.setText(Conta.usuario(this))
        cardNova.visibility = if (v == null && logado) View.VISIBLE else View.GONE
        vQuem.text = if (logado) "Motorista: ${Conta.nome(this)}" else ""
        listOf(cardViagem, cardDados, cardEncerrar).forEach { it.visibility = if (v != null) View.VISIBLE else View.GONE }
        val bat = if (bateriaLiberada()) View.GONE else View.VISIBLE
        avisoBateriaNova.visibility = bat
        avisoBateriaViagem.visibility = bat
        if (v != null) {
            eOrigem.setText(v.origem)
            eDestino.setText(v.destino)
            eKmIni.setText(Fmt.km(v.kmInicial))
            eCarga.setText(v.carga)
            eNotas.setText(v.notas)
            vDesde.text = "Em viagem desde ${Fmt.dataHora(v.inicio)}"
            vRota.text = SpannableStringBuilder().apply {
                append(v.origem)
                val i = length
                append("  →  ")
                setSpan(ForegroundColorSpan(laranja), i, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(v.destino)
            }
        }
        tick = 0
        renderStatus()
        renderSync()
        renderRecentes()
    }

    private fun renderStatus() {
        val v = atual ?: return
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
            vPontos.text = db.contarPontos(v.id).toString()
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
            pinta(chip, if (numPendentes > 0) "⟳ $numPendentes pendente${if (numPendentes > 1) "s" else ""} · entre" else "Não conectado", amarelo)
            rodape.text = "Entre com seu usuário e PIN. As viagens ficam guardadas no celular e são enviadas depois.\nVersão $versao"
            return
        }
        numPendentes = db.pendentes(Conta.uid(this)).size
        val erro = Conta.erro(this)
        val ult = Conta.ultimaSync(this)
        when {
            Sync.executando -> pinta(chip, "⟳ Enviando…", textoSec)
            numPendentes > 0 && erro.isNotEmpty() -> pinta(chip, "⟳ $numPendentes pendente${if (numPendentes > 1) "s" else ""} · sem conexão", amarelo)
            numPendentes > 0 -> pinta(chip, "⟳ $numPendentes pendente${if (numPendentes > 1) "s" else ""}", amarelo)
            erro.isNotEmpty() -> pinta(chip, "Sem conexão", amarelo)
            else -> pinta(chip, "✓ Enviado ${if (ult > 0) Fmt.hora(ult) else ""}", verde)
        }
        rodape.text = buildString {
            append("Conectado como ").append(Conta.usuario(this@MainActivity))
            if (ult > 0) append("\nÚltimo envio: ").append(Fmt.dataHora(ult))
            if (erro.isNotEmpty()) append("\n").append(erro)
            append("\nVersão ").append(versao)
        }
    }

    private fun renderRecentes() {
        listaRecentes.removeAllViews()
        val lista = db.recentes(10)
        if (lista.isEmpty()) {
            listaRecentes.addView(rotulo("Nenhuma viagem encerrada ainda.", 14f))
            return
        }
        for (v in lista) {
            val linha = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(10))
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(txt("${v.origem} → ${v.destino}", 15f, texto).apply { maxLines = 1 })
            val km = if (v.kmFinal != null && v.kmInicial != null) " · ${Fmt.km((v.kmFinal ?: 0.0) - (v.kmInicial ?: 0.0))} km" else ""
            info.addView(txt("${Fmt.dataHora(v.inicio)} · ${Fmt.duracao(v.fim - v.inicio)}$km", 13f, textoSec))
            linha.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val ok = !db.pendente(v)
            linha.addView(txt(if (ok) "✓ enviada" else "⟳ pendente", 13f, if (ok) verde else amarelo))
            listaRecentes.addView(linha)
        }
    }

    // ---------- montagem da tela (sem XML) ----------

    private fun montarTela() {
        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(grafite) }

        // topo: marca + situação do envio
        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val idLogo = resources.getIdentifier("logo", "drawable", packageName)
        if (idLogo != 0) {
            topo.addView(ImageView(this).apply { setImageResource(idLogo); adjustViewBounds = true },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)))
        } else {
            topo.addView(TextView(this).apply {
                text = SpannableStringBuilder("IW8\nCONSTRUMAQ").apply {
                    setSpan(ForegroundColorSpan(laranja), 4, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                setTextColor(texto); textSize = 15f; setTypeface(typeface, Typeface.BOLD); setLineSpacing(0f, 0.9f)
            })
        }
        topo.addView(txt("Controle do\nCaminhão", 12f, textoSec).apply { setPadding(dp(12), 0, 0, 0) })
        topo.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        chip = txt("…", 12f, textoSec).apply {
            background = fundo(grafiteClaro, 999)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { enviarAgora(true) }
        }
        topo.addView(chip)
        raiz.addView(topo)
        raiz.addView(View(this).apply { setBackgroundColor(laranja) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))

        val scroll = ScrollView(this).apply { setBackgroundColor(grafiteEsc); isFillViewport = true }
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(40)) }
        scroll.addView(c)
        raiz.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // entrar (usuário + PIN)
        cardLogin = card(c)
        titulo(cardLogin, "Entrar")
        cardLogin.addView(rotulo("Use o usuário e o PIN que o escritório te entregou.", 14f))
        lUsuario = campo(cardLogin, "Usuário", "Ex.: joao.silva").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        lPin = campo(cardLogin, "PIN (6 números)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(android.text.InputFilter.LengthFilter(6))
        }
        lErro = txt("", 14f, vermelho).apply { setPadding(0, dp(8), 0, 0) }
        cardLogin.addView(lErro)
        lBotao = botao("Entrar", true) { aoEntrar() }
        cardLogin.addView(lBotao)

        // nova viagem
        cardNova = card(c)
        titulo(cardNova, "Nova viagem")
        vQuem = txt("", 15f, textoSec)
        cardNova.addView(vQuem)
        nOrigem = campo(cardNova, "Origem")
        nDestino = campo(cardNova, "Destino")
        nKm = campo(cardNova, "KM inicial (painel do caminhão)", "Ex.: 152340", numero = true)
        nCarga = campo(cardNova, "Carga", "O que está levando")
        nNotas = campo(cardNova, "Notas", "Observações (opcional)", multi = true)
        cardNova.addView(botao("▶  Iniciar viagem", true) { aoIniciar() })
        avisoBateriaNova = avisoBateria(cardNova)

        // viagem em andamento
        cardViagem = card(c)
        vDesde = txt("", 15f, textoSec)
        cardViagem.addView(vDesde)
        vTempo = txt("00:00:00", 46f, texto).apply { setTypeface(Typeface.MONOSPACE, Typeface.BOLD) }
        cardViagem.addView(vTempo)
        vRota = txt("", 17f, texto)
        cardViagem.addView(vRota)
        val l1 = linha(cardViagem)
        vGps = caixa(l1, "GPS")
        vSituacao = caixa(l1, "Situação")
        val l2 = linha(cardViagem)
        vPontos = caixa(l2, "Pontos gravados")
        vUltimo = caixa(l2, "Último registro")
        avisoGps = txt("", 14f, Color.parseColor("#FFC9C2")).apply {
            background = fundo(Color.parseColor("#3A2522"), 8, vermelho)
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
        cardViagem.addView(rotulo("Pode bloquear o celular: o GPS continua gravando enquanto aparecer a notificação “Viagem em andamento”.", 13f))
        avisoBateriaViagem = avisoBateria(cardViagem)

        cardEncerrar = card(c)
        titulo(cardEncerrar, "Chegou? Encerrar a viagem")
        eKmFim = campo(cardEncerrar, "KM final (painel do caminhão)", numero = true)
        cardEncerrar.addView(botao("■  Encerrar viagem", true) { aoEncerrar() })
        cardEncerrar.addView(link("Iniciou por engano? Descartar esta viagem") { aoDescartar() })

        cardDados = card(c)
        titulo(cardDados, "Dados da viagem")
        eOrigem = campo(cardDados, "Origem")
        eDestino = campo(cardDados, "Destino")
        eKmIni = campo(cardDados, "KM inicial", numero = true)
        eCarga = campo(cardDados, "Carga")
        eNotas = campo(cardDados, "Notas", multi = true)
        cardDados.addView(botao("Salvar alterações", false) { aoSalvar() })

        // últimas viagens
        val cardLista = card(c)
        titulo(cardLista, "Últimas viagens neste celular")
        listaRecentes = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cardLista.addView(listaRecentes)

        rodape = txt("", 12f, textoSec)
        c.addView(rodape)
        c.addView(link("Sair / trocar de motorista") { aoSair() })

        setContentView(raiz)
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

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

    private fun rotulo(t: String, tam: Float = 13f) = txt(t, tam, textoSec).apply { setPadding(0, dp(10), 0, dp(4)) }

    private fun pinta(v: TextView, t: String, cor: Int) {
        v.text = t
        v.setTextColor(cor)
    }

    private fun card(pai: LinearLayout): LinearLayout {
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = fundo(grafite, 12, grafiteClaro)
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        pai.addView(l, margem(bottom = 14))
        return l
    }

    private fun titulo(pai: LinearLayout, t: String) {
        pai.addView(txt(t, 18f, texto).apply { setTypeface(typeface, Typeface.BOLD); setPadding(0, 0, 0, dp(4)) })
    }

    private fun campo(pai: LinearLayout, rot: String, dica: String = "", numero: Boolean = false, multi: Boolean = false): EditText {
        pai.addView(rotulo(rot))
        val e = EditText(this).apply {
            id = View.generateViewId()
            hint = dica
            setHintTextColor(Color.parseColor("#6B737A"))
            setTextColor(texto)
            textSize = 17f
            background = fundo(grafiteEsc, 8, grafiteClaro)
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
        isAllCaps = false
        textSize = if (principal) 18f else 16f
        setTextColor(if (principal) Color.WHITE else texto)
        setTypeface(typeface, Typeface.BOLD)
        background = fundo(if (principal) laranja else grafiteClaro, 10)
        stateListAnimator = null
        minHeight = dp(56)
        setOnClickListener { acao() }
    }.also { it.layoutParams = margem(top = 16) }

    private fun link(t: String, acao: () -> Unit) = txt(t, 14f, textoSec).apply {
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
            background = fundo(grafiteEsc, 8)
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        b.addView(txt(tit, 12f, textoSec))
        val v = txt("—", 16f, texto).apply { setTypeface(typeface, Typeface.BOLD) }
        b.addView(v)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
        pai.addView(b, lp)
        return v
    }

    private fun avisoBateria(pai: LinearLayout): View {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = fundo(Color.parseColor("#3B2A1F"), 8, laranja)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        b.addView(txt("O celular pode desligar o GPS para economizar bateria. Toque em “Liberar” e escolha Permitir.", 14f, Color.parseColor("#FFD2B5")))
        b.addView(botao("Liberar uso em segundo plano", false) { pedirBateria() })
        pai.addView(b, margem(top = 14))
        return b
    }

    private fun EditText.valor() = text.toString().trim()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun alerta(titulo: String, msg: String) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(titulo).setMessage(msg).setPositiveButton("OK", null).show()
    }

    private fun confirmar(titulo: String, msg: String, rotuloSim: String, acao: () -> Unit) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(titulo).setMessage(msg)
            .setPositiveButton(rotuloSim) { _, _ -> acao() }
            .setNegativeButton("Voltar", null)
            .show()
    }
}
