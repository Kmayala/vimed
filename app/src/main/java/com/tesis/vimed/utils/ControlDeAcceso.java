package com.tesis.vimed.utils;

import android.app.Activity;
import android.content.Intent;

import androidx.appcompat.app.AlertDialog;

import com.tesis.vimed.SessionManager;
import com.tesis.vimed.WelcomeActivity;
import com.tesis.vimed.api.SupabaseClient;
import com.tesis.vimed.models.EstadoCuenta;

import java.util.HashMap;
import java.util.List;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * Corta el paso a las cuentas bloqueadas.
 *
 * El bloqueo de verdad está en la base: current_id_usuario() devuelve
 * NULL para una cuenta bloqueada, así que las políticas de filas no se
 * cumplen y no puede leer ni escribir nada. Esto NO es la seguridad —
 * es la explicación.
 *
 * Sin esto la persona vería todas las pantallas vacías, sin ningún
 * motivo, y pensaría que la app se rompió. Un bloqueo que no se dice es
 * peor que uno declarado.
 */
public final class ControlDeAcceso {

    private ControlDeAcceso() {}

    /** Si la cuenta está bloqueada, lo explica y cierra la sesión. */
    public static void verificar(Activity actividad) {
        if (actividad == null) return;
        if (!new SessionManager(actividad).isLoggedIn()) return;

        SupabaseClient.getService()
            .estadoDeMiCuenta(new HashMap<>())
            .enqueue(new Callback<List<EstadoCuenta>>() {
                @Override
                public void onResponse(Call<List<EstadoCuenta>> c,
                                       Response<List<EstadoCuenta>> r) {
                    // Ante la duda, no se bloquea: un error de red no puede
                    // dejar a alguien afuera de su propia medicación.
                    if (!r.isSuccessful() || r.body() == null || r.body().isEmpty()) return;

                    EstadoCuenta estado = r.body().get(0);
                    if (estado != null && estado.estaBloqueado()) {
                        mostrarYSalir(actividad, estado.getMotivo());
                    }
                }

                @Override
                public void onFailure(Call<List<EstadoCuenta>> c, Throwable t) {
                    // Igual que arriba: sin red, se sigue como siempre.
                }
            });
    }

    private static void mostrarYSalir(Activity actividad, String motivo) {
        if (actividad.isFinishing() || actividad.isDestroyed()) return;

        actividad.runOnUiThread(() -> {
            String texto = motivo != null && !motivo.trim().isEmpty()
                ? motivo.trim()
                : "Tu cuenta fue bloqueada. Si creés que es un error,"
                    + " comunicate con el equipo de Vimed.";

            new AlertDialog.Builder(actividad)
                .setTitle("Cuenta bloqueada")
                .setMessage(texto)
                // Sin botón de cancelar y sin poder tocar afuera: no hay
                // nada que la persona pueda hacer dentro de la app.
                .setCancelable(false)
                .setPositiveButton("Entendido", (d, w) -> {
                    new SessionManager(actividad).logout();
                    Intent i = new Intent(actividad, WelcomeActivity.class);
                    i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                             | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    actividad.startActivity(i);
                })
                .show();
        });
    }
}
