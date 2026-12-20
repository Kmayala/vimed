package com.tesis.vimed;

import android.app.Application;

import com.tesis.vimed.api.SupabaseClient;

/**
 * Punto único de inicialización de la app.
 * Registrada en AndroidManifest.xml como android:name=".VimedApp".
 */
public class VimedApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        // El cliente Supabase necesita un context para leer el access_token
        // del SessionManager en cada request.
        // Antes que cualquier pantalla: el modo claro/oscuro que la persona
        // eligió. Si se aplicara más tarde, la primera Activity nacería con
        // el tema anterior y se vería el cambio de golpe.
        com.tesis.vimed.utils.TemaManager.aplicarGuardado(this);

        SupabaseClient.init(this);

        // Los canales se crean acá y no solo en MainActivity: cuando llega la
        // hora de una toma con la app cerrada, el proceso arranca por la
        // alarma y nunca pasa por ninguna pantalla. Sin canal, Android
        // descarta la notificación en silencio.
        com.tesis.vimed.utils.NotificationHelper.crearCanal(this);

        // Refresca el token de push. Firebase lo rota cada tanto, así que
        // no alcanza con guardarlo una sola vez al registrarse.
        if (new SessionManager(this).isLoggedIn()) {
            com.tesis.vimed.api.PushManager.registrarToken(this);

            // Puesta al dia periodica de las alarmas. Sin esto, lo que el
            // cuidador carga desde su telefono recien se agenda cuando el
            // adulto mayor abre la app.
            com.tesis.vimed.utils.NotificationHelper.programarSyncPeriodico(this);
        }
    }
}
