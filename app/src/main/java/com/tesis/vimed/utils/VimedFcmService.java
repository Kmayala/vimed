package com.tesis.vimed.utils;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import com.tesis.vimed.CuidadorActivity;
import com.tesis.vimed.R;
import com.tesis.vimed.api.PushManager;
import com.tesis.vimed.models.Horario;
import com.tesis.vimed.models.Medicamento;

import java.util.Map;

/**
 * Recibe los push de Firebase en el celular del CUIDADOR.
 *
 * La Edge Function manda solo el bloque "data" (sin "notification"), así
 * el push nos llega también con la app en primer plano y somos nosotros
 * los que armamos la notificación — si viniera como "notification", Android
 * la dibujaría solo con la app cerrada y en primer plano no se vería nada.
 */
public class VimedFcmService extends FirebaseMessagingService {

    /** Notificaciones del panel de cuidador (distintas de la alarma del adulto). */
    private static final String TAG = "VimedFcm";
    private static final int ID_BASE = 900_000;

    /**
     * Firebase rota el token (reinstalación, limpieza de datos, restore).
     * Cuando pasa, hay que volver a subirlo o los push dejan de llegar.
     */
    @Override
    public void onNewToken(String token) {
        super.onNewToken(token);
        PushManager.guardarToken(this, token);
    }

    @Override
    public void onMessageReceived(RemoteMessage message) {
        super.onMessageReceived(message);

        Map<String, String> datos = message.getData();

        // Aviso silencioso del cuidador: no se muestra NADA en pantalla.
        // Solo se vuelven a leer los medicamentos para agendar lo que haya
        // cargado desde su telefono. Mostrarle algo al adulto mayor cada
        // vez que su familia le carga un remedio seria ruido.
        //
        // Se hace en este mismo hilo —onMessageReceived ya corre fuera del
        // principal— para que el trabajo termine antes de que el sistema
        // pueda dar por cerrado el servicio.
        if ("sync".equals(datos.get("tipo"))) {
            // PRIMERO con lo que vino en el propio aviso. El telefono se
            // despierta dormido y Android le corta la red a las apps en
            // segundo plano: si dependieramos de preguntarle al servidor,
            // la consulta volveria vacia y no se agendaria nada. Esto no
            // necesita red.
            agendarConLoQueVino(datos);

            // Y despues, si hay red, la puesta al dia completa: levanta
            // tambien lo que no venia en el aviso.
            AlarmaSync.sincronizarAhora(this);
            return;
        }

        String titulo  = datos.get("titulo");
        String mensaje = datos.get("mensaje");

        // Si llegara como notification (por ejemplo, una prueba desde la
        // consola de Firebase), igual lo mostramos.
        if (titulo == null && message.getNotification() != null) {
            titulo  = message.getNotification().getTitle();
            mensaje = message.getNotification().getBody();
        }
        if (titulo == null && mensaje == null) return;

        mostrar(titulo != null ? titulo : "Vimed",
                mensaje != null ? mensaje : "");
    }

    /**
     * Agenda la alarma con los datos que viajaron dentro del push.
     *
     * El servidor los relee de la base antes de mandarlos, asi que no son
     * datos que el cuidador pueda inventar.
     */
    private void agendarConLoQueVino(Map<String, String> datos) {
        String medJson = datos.get("med");
        String horJson = datos.get("horarios");
        if (medJson == null || horJson == null) return;

        try {
            // Mismo criterio de nombres que usa el resto de la app:
            // hora_inicio en el JSON es horaInicio en el modelo.
            com.google.gson.Gson gson = new com.google.gson.GsonBuilder()
                .setFieldNamingPolicy(
                    com.google.gson.FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
                .create();

            Medicamento med = gson.fromJson(medJson, Medicamento.class);
            if (med == null || med.getId() <= 0) return;

            // La alarma lee de acá el nombre, la dosis y el stock cuando
            // suena sin conexión.
            MedCache.guardar(this, med);

            Horario[] horarios = gson.fromJson(horJson, Horario[].class);
            if (horarios == null) return;

            for (Horario h : horarios) {
                if (h == null || h.getHoraInicio() == null) continue;
                NotificationHelper.programarAlarmas(this,
                    med.getId(), h.getId(), h.getHoraInicio(),
                    h.getIntervaloHoras(), h.getDiasSemana());
            }
        } catch (Exception e) {
            // Un aviso mal formado no puede tumbar el servicio de push.
            Log.w(TAG, "No se pudo agendar con los datos del aviso: " + e.getMessage());
        }
    }

    private void mostrar(String titulo, String mensaje) {
        // El canal ya existe (VimedApp lo crea al arrancar), pero por las
        // dudas: si el proceso arrancó por el push, puede no haber pasado.
        NotificationHelper.crearCanal(this);

        Intent abrir = new Intent(this, CuidadorActivity.class);
        abrir.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, abrir,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b =
            new NotificationCompat.Builder(this, NotificationHelper.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notificacion)
                .setContentTitle(titulo)
                .setContentText(mensaje)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(mensaje))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(pi);

        NotificationManager nm =
            (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        // id distinto por aviso: si llegan dos seguidos, no se pisan.
        if (nm != null) nm.notify(ID_BASE + (int) (System.currentTimeMillis() % 10_000), b.build());
    }
}
