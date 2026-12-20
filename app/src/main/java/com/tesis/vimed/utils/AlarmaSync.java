package com.tesis.vimed.utils;

import android.content.Context;

import com.tesis.vimed.api.VimedRepo;
import com.tesis.vimed.models.CitaMedica;
import com.tesis.vimed.models.Horario;
import com.tesis.vimed.models.Medicamento;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Re-programa en este celular las alarmas de TODOS los medicamentos y las
 * citas del usuario logueado, leyéndolos de Supabase.
 *
 * Hace falta porque AlarmManager es local: si el CUIDADOR carga un
 * medicamento desde su teléfono, el del adulto mayor no se entera solo.
 * Sin esto, la alarma recién aparecería después de un reinicio.
 *
 * MainActivity lo llama en onResume. Reprogramar una alarma ya existente
 * es inofensivo: los PendingIntent usan el mismo request code, así que
 * FLAG_UPDATE_CURRENT la pisa en vez de duplicarla.
 */
public final class AlarmaSync {

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();

    private AlarmaSync() {}

    /** Corre en segundo plano; no bloquea la pantalla. */
    public static void sincronizar(Context context) {
        final Context appCtx = context.getApplicationContext();
        POOL.execute(() -> sincronizarAhora(appCtx));
    }

    /**
     * El mismo trabajo, pero en el hilo que llama.
     *
     * La usa AlarmaReceiver, que ya corre en un hilo de fondo dentro de
     * goAsync(). Si ahi delegaramos al POOL, el receiver daria por
     * terminado su trabajo enseguida y Android podria matar el proceso
     * antes de que la sincronizacion llegue a programar nada.
     */
    public static void sincronizarAhora(Context context) {
        final Context appCtx = context.getApplicationContext();
        {
            try {
                List<Medicamento> meds = VimedRepo.listarMedicamentosSync(appCtx);

                // Aprovechamos que ya están todos cargados. Es el momento
                // natural para mirar los vencimientos: un vencimiento no
                // tiene hora, así que no merece una alarma propia.
                VencimientoChecker.revisar(appCtx, meds);

                for (Medicamento m : meds) {
                    // Deja el nombre, la dosis y el STOCK al día: la alarma
                    // los lee de acá cuando dispara sin conexión, y el stock
                    // es lo que decide si suena o si solo avisa que se acabó.
                    MedCache.guardar(appCtx, m);

                    for (Horario h : VimedRepo.listarHorariosSync(m.getId())) {
                        NotificationHelper.programarAlarmas(appCtx,
                            m.getId(), h.getId(), h.getHoraInicio(),
                            h.getIntervaloHoras(), h.getDiasSemana());
                    }
                }

                // Mismo problema con las citas: si el cuidador agenda una
                // desde su teléfono, el del adulto mayor se entera acá.
                for (CitaMedica c : VimedRepo.listarCitasSync(appCtx)) {
                    RecordatorioCita.programar(appCtx, c);
                }
            } catch (Exception ignored) {
                // Sin red o sesión vencida: lo reintenta la próxima pasada.
            }
        }
    }
}
