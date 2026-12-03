package br.com.iw8construmaq.caminhao

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.util.concurrent.Executors
import kotlin.math.roundToLong

/**
 * Grava o GPS durante a viagem, mesmo com a tela desligada ou o app fechado.
 * Fica como "serviço em primeiro plano", com a notificação "Viagem em andamento".
 */
class ServicoGps : Service() {

    companion object {
        private const val CANAL = "viagem"
        private const val NOTIF_ID = 1
        private const val INTERVALO_MIN = 20_000L   // grava no máximo um ponto a cada 20 s…
        private const val DIST_MIN = 40f            // …ou quando andou 40 m
        private const val PRECISAO_MAX = 150f       // ignora leituras piores que 150 m
        private const val INTERVALO_ENVIO = 120_000L

        @Volatile var rodando = false
            private set
        @Volatile var ultimaLeitura: Location? = null
            private set
        @Volatile var ultimaLeituraEm = 0L
            private set
        @Volatile var erro: String? = null

        fun iniciar(c: Context) {
            try {
                ContextCompat.startForegroundService(c, Intent(c, ServicoGps::class.java))
            } catch (e: Exception) {
                erro = "Não foi possível ligar o GPS: ${e.message}"
            }
        }

        fun parar(c: Context) {
            c.stopService(Intent(c, ServicoGps::class.java))
        }
    }

    private lateinit var fused: FusedLocationProviderClient
    private val exec = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var viagemId: String? = null
    private var ultimoGravado: Ponto? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val callback = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            for (l in r.locations) receber(l)
        }
    }

    private val tarefaEnvio = object : Runnable {
        override fun run() {
            exec.execute { Sync.executar(applicationContext) }
            handler.postDelayed(this, INTERVALO_ENVIO)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CANAL, "Viagem em andamento", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Aparece enquanto o GPS grava a viagem"
                setShowBadge(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val v = Db.get(this).emAndamento()
        // O Android exige startForeground logo no início, mesmo que a gente vá parar em seguida.
        try {
            val tipo = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
            ServiceCompat.startForeground(this, NOTIF_ID, notificacao(v), tipo)
        } catch (e: Exception) {
            erro = "O Android não deixou ligar o GPS em segundo plano. Abra o app para continuar a gravação."
            stopSelf()
            return START_NOT_STICKY
        }
        if (v == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!rodando || viagemId != v.id) {
            viagemId = v.id
            ultimoGravado = Db.get(this).ultimoPonto(v.id)
            comecar()
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission", "WakelockTimeout")
    private fun comecar() {
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 15_000L)
            .setMinUpdateIntervalMillis(10_000L)
            .build()
        try {
            fused.removeLocationUpdates(callback)
            fused.requestLocationUpdates(req, callback, Looper.getMainLooper())
            rodando = true
            erro = null
        } catch (e: SecurityException) {
            erro = "Permissão de localização negada."
            return
        }
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "iw8caminhao:gps").apply {
                setReferenceCounted(false)
                acquire(16 * 3600 * 1000L)
            }
        }
        handler.removeCallbacks(tarefaEnvio)
        handler.postDelayed(tarefaEnvio, 30_000L)
    }

    private fun receber(l: Location) {
        ultimaLeitura = l
        ultimaLeituraEm = System.currentTimeMillis()
        val id = viagemId ?: return
        if (!l.hasAccuracy() || l.accuracy > PRECISAO_MAX) return
        val p = Ponto(
            System.currentTimeMillis(),
            (l.latitude * 1e6).roundToLong() / 1e6,
            (l.longitude * 1e6).roundToLong() / 1e6,
            l.accuracy
        )
        val u = ultimoGravado
        if (u == null || (p.t > u.t && (p.t - u.t >= INTERVALO_MIN || Fmt.dist(u, p) >= DIST_MIN))) {
            ultimoGravado = p
            exec.execute { Db.get(applicationContext).addPonto(id, p) }
        }
    }

    private fun notificacao(v: Viagem?): Notification {
        val abrir = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val texto = if (v != null) "${v.origem} → ${v.destino} · GPS gravando" else "Preparando…"
        return NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(Color.parseColor("#F25C05"))
            .setContentTitle("Viagem em andamento")
            .setContentText(texto)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(abrir)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        try {
            fused.removeLocationUpdates(callback)
        } catch (_: Exception) {
        }
        handler.removeCallbacksAndMessages(null)
        rodando = false
        try {
            wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        val ctx = applicationContext
        exec.execute { Sync.executar(ctx) }
        exec.shutdown()
        super.onDestroy()
    }
}
