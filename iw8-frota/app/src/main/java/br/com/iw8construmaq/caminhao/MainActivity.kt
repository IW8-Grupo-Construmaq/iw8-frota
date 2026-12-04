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
            val ok = Sync.executar(applicationContext, forcarListas = true)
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
                append(v.origem.uppercase())
                val i = length
                append("  →  ")
                setSpan(ForegroundColorSpan(laranja), i, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(v.destino.uppercase())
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
            info.addView(txt("${v.origem} → ${v.destino}", 15f, texto).apply { maxLines = 1; typeface = fCorpo })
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

        val scroll = ScrollView(this).apply { setBackgroundColor(base); isFillViewport = true }
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(40)) }
        scroll.addView(c)
        raiz.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // entrar (usuário + PIN)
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

        // nova viagem
        cardNova = card(c)
        titulo(cardNova, "Nova viagem")
        vQuem = txt("", 11f, textoSec).apply { typeface = fMono; letterSpacing = 0.08f; isAllCaps = true }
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
        vDesde = txt("", 11f, textoSec).apply { typeface = fMono; letterSpacing = 0.08f; isAllCaps = true }
        cardViagem.addView(vDesde)
        vTempo = txt("00:00:00", 48f, texto).apply { typeface = fMonoForte; setPadding(0, dp(4), 0, dp(2)) }
        cardViagem.addView(vTempo)
        vRota = txt("", 20f, texto).apply { typeface = fTitulo }
        cardViagem.addView(vRota)
        val l1 = linha(cardViagem)
        vGps = caixa(l1, "GPS")
        vSituacao = caixa(l1, "Situação")
        val l2 = linha(cardViagem)
        vPontos = caixa(l2, "Pontos gravados")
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

        rodape = txt("", 11f, textoFraco).apply { typeface = fMono; setLineSpacing(0f, 1.3f); setPadding(dp(2), dp(4), 0, 0) }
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
        pai.addView(rotulo(rot))
        val e = EditText(this).apply {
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
