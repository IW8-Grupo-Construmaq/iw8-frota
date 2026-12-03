package br.com.iw8construmaq.caminhao

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import androidx.core.app.NotificationCompat

/**
 * Quando o celular liga de novo (ou o app é atualizado) e havia uma viagem em andamento,
 * mostra um aviso para o motorista tocar e retomar a gravação do GPS.
 * (O Android não deixa o app religar o GPS em segundo plano sozinho depois de reiniciar.)
 */
class AvisoReinicio : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val acao = intent.action ?: return
        if (acao != Intent.ACTION_BOOT_COMPLETED && acao != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pendente = goAsync()
        Thread {
            try {
                val v = Db.get(c).emAndamento()
                if (v != null && !ServicoGps.rodando) avisar(c, v)
            } catch (_: Exception) {
            } finally {
                pendente.finish()
            }
        }.start()
    }

    private fun avisar(c: Context, v: Viagem) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("avisos", "Avisos da viagem", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Avisa quando a gravação do GPS precisa ser retomada"
            }
        )
        val abrir = PendingIntent.getActivity(
            c, 1,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(c, "avisos")
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(Color.parseColor("#F25C05"))
            .setContentTitle("GPS parado: toque para retomar")
            .setContentText("${v.origem} → ${v.destino}. O celular reiniciou durante a viagem.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(abrir)
            .build()
        try {
            nm.notify(2, n)
        } catch (_: SecurityException) {
            // sem permissão de notificação: o aviso aparece quando o motorista abrir o app
        }
    }
}
