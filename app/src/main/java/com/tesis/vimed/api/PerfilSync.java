package com.tesis.vimed.api;

import android.content.Context;

import com.tesis.vimed.SessionManager;
import com.tesis.vimed.models.UsuarioSupabase;

import java.util.List;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * Mantiene sincronizada la fila de public.usuarios en Supabase con
 * el usuario de auth.users.
 *
 * Por qué hace falta: Supabase Auth crea el usuario en auth.users,
 * pero las tablas de la app (medicamentos, notificaciones, etc.)
 * apuntan a public.usuarios.id_usuario. Este helper hace el puente.
 *
 * Todas las operaciones son "best effort": si fallan, la app sigue
 * funcionando con SQLite local — solo se pierde la sync a la nube.
 */
public final class PerfilSync {

    private PerfilSync() {}

    public interface Callback0 {
        /** @param idUsuarioSupabase id en public.usuarios, o -1 si no se pudo. */
        void onListo(int idUsuarioSupabase);
    }

    /**
     * Busca el perfil por auth_user_id. Si no existe, lo crea.
     * Guarda el id resultante en SessionManager.
     */
    public static void asegurarPerfil(Context ctx, String authUserId,
                                      String nombre, String correo,
                                      String rol, Callback0 cb) {
        if (authUserId == null || authUserId.isEmpty()) {
            if (cb != null) cb.onListo(-1);
            return;
        }

        SupabaseClient.getService()
            .getPerfilPorAuthId("eq." + authUserId)
            .enqueue(new Callback<List<UsuarioSupabase>>() {
                @Override
                public void onResponse(Call<List<UsuarioSupabase>> c,
                                       Response<List<UsuarioSupabase>> r) {
                    if (r.isSuccessful() && r.body() != null && !r.body().isEmpty()) {
                        // Ya existe
                        UsuarioSupabase perfil = r.body().get(0);
                        guardarId(ctx, perfil.getIdUsuario(), perfil, cb);
                    } else {
                        // No existe → crearlo
                        crearPerfil(ctx, authUserId, nombre, correo, rol, cb);
                    }
                }

                @Override
                public void onFailure(Call<List<UsuarioSupabase>> c, Throwable t) {
                    if (cb != null) cb.onListo(-1);
                }
            });
    }

    private static void crearPerfil(Context ctx, String authUserId,
                                    String nombre, String correo,
                                    String rol, Callback0 cb) {
        UsuarioSupabase nuevo = new UsuarioSupabase(authUserId, nombre, correo, rol);

        SupabaseClient.getService()
            .crearPerfil(nuevo)
            .enqueue(new Callback<List<UsuarioSupabase>>() {
                @Override
                public void onResponse(Call<List<UsuarioSupabase>> c,
                                       Response<List<UsuarioSupabase>> r) {
                    if (r.isSuccessful() && r.body() != null && !r.body().isEmpty()) {
                        guardarId(ctx, r.body().get(0).getIdUsuario(),
                            r.body().get(0), cb);
                    } else {
                        if (cb != null) cb.onListo(-1);
                    }
                }

                @Override
                public void onFailure(Call<List<UsuarioSupabase>> c, Throwable t) {
                    if (cb != null) cb.onListo(-1);
                }
            });
    }

    /** Actualiza el rol en la nube cuando la persona lo elige. */
    public static void actualizarRol(Context ctx, String rol) {
        SessionManager ses = new SessionManager(ctx);
        int idSupabase = ses.getSupabaseIdUsuario();
        if (idSupabase == -1) return;

        UsuarioSupabase cambios = new UsuarioSupabase();
        cambios.setRol(rol);

        SupabaseClient.getService()
            .actualizarPerfil("eq." + idSupabase, cambios)
            .enqueue(new Callback<List<UsuarioSupabase>>() {
                @Override public void onResponse(Call<List<UsuarioSupabase>> c,
                                                 Response<List<UsuarioSupabase>> r) {}
                @Override public void onFailure(Call<List<UsuarioSupabase>> c, Throwable t) {}
            });
    }

    /**
     * Guarda el id y, de paso, el NOMBRE y el ROL de verdad.
     *
     * Cuando el celular no tiene la fila local —reinstalación, teléfono
     * nuevo, o cualquiera que se loguee por primera vez acá— el login arma
     * un nombre cortando el correo por la arroba, porque es lo único que
     * tiene antes de hablar con el servidor. Así aparecía "Buenas tardes,
     * karenayala1711". El nombre que la persona escribió al registrarse
     * está en public.usuarios, y esta consulta ya lo trae: se aprovecha
     * para corregirlo en vez de dejar el inventado.
     *
     * Al rol le pasaba exactamente lo mismo y no se había visto. La fila
     * local nace con el rol vacío, así que al entrar en un celular donde esa
     * cuenta nunca eligió rol la app volvía a preguntarlo, aunque en
     * Supabase estuviera guardado desde el primer día. Y no era solo una
     * molestia: si el adulto mayor se equivocaba y marcaba "familiar", su
     * propio rol cambiaba en la nube y perdía el acceso a sus medicamentos.
     */
    private static void guardarId(Context ctx, Integer id,
                                  UsuarioSupabase perfil, Callback0 cb) {
        int resuelto = id != null ? id : -1;
        SessionManager ses = new SessionManager(ctx);

        if (resuelto != -1) ses.saveSupabaseIdUsuario(resuelto);
        if (perfil != null) {
            ses.actualizarNombre(perfil.getNombre());
            conciliarRol(ctx, ses, perfil.getRol());
        }

        if (cb != null) cb.onListo(resuelto);
    }

    /**
     * Pone de acuerdo el rol del celular con el de la nube.
     *
     * Gana el de la nube, que es la fuente de verdad, pero SOLO si tiene
     * algo. Si está vacío es al revés: significa que la persona eligió el
     * rol en este celular y el aviso a Supabase no llegó —se manda sin
     * esperar respuesta—, así que se reintenta ahora en vez de borrar lo
     * único que había. Con cualquiera de los dos pisando al otro a ciegas
     * se perdería un rol en algún camino.
     */
    private static void conciliarRol(Context ctx, SessionManager ses, String rolNube) {
        String rolLocal = ses.getRol();
        boolean hayNube  = rolNube  != null && !rolNube.isEmpty();
        boolean hayLocal = rolLocal != null && !rolLocal.isEmpty();

        if (hayNube) {
            if (!rolNube.equals(rolLocal)) {
                ses.saveRol(rolNube);
                // También en SQLite: de ahí lo lee el próximo login, y sin
                // esto volvía a arrancar vacío en cada entrada.
                int idLocal = ses.getIdUsuario();
                if (idLocal != -1) {
                    new com.tesis.vimed.database.UsuarioDAO(
                        com.tesis.vimed.database.DatabaseHelper.getInstance(ctx))
                        .actualizarRol(idLocal, rolNube);
                }
            }
        } else if (hayLocal) {
            actualizarRol(ctx, rolLocal);
        }
    }
}
