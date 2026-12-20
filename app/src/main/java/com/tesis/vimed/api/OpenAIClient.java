package com.tesis.vimed.api;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.tesis.vimed.BuildConfig;
import com.tesis.vimed.models.MensajeChat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Las dos llamadas que Vita le hace a OpenAI: transcribir un audio y
 * responder un mensaje.
 *
 * UN SOLO PROVEEDOR. Antes el cerebro era de Anthropic y no había forma
 * de transcribir, así que sumar voz obligaba a un segundo servicio.
 * Acá las dos cosas salen de la misma clave y la misma factura. La voz de
 * SALIDA no está: la pone Android, que lo hace gratis, sin conexión y sin
 * ser un servicio más que pueda fallar.
 */
public class OpenAIClient {

    // La app NO habla con OpenAI: habla con la Edge Function "vita", que
    // guarda la clave del lado del servidor. Si la clave viajara acá
    // quedaria compilada dentro del APK y cualquiera podria extraerla.
    private static final String URL_CHAT  = base() + "/functions/v1/vita/chat";
    private static final String URL_AUDIO = base() + "/functions/v1/vita/audio";

    /** Los endpoints de OpenAI, solo para el banco de pruebas. */
    private static final String OPENAI_CHAT = "https://api.openai.com/v1/chat/completions";

    private static String base() {
        String b = BuildConfig.SUPABASE_URL;
        return b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    /**
     * El modelo sale de BuildConfig y no de una constante para poder
     * cambiarlo sin tocar el código: durante las pruebas hay que correr
     * las mismas preguntas contra varios y comparar.
     */
    private static final String MODELO_CHAT = BuildConfig.OPENAI_MODELO;

    /** El más barato de los de transcripción; el que sigue es whisper-1. */
    private static final String MODELO_AUDIO = "gpt-4o-mini-transcribe";

    /**
     * Los GPT-5 son modelos de razonamiento: los tokens que "piensan"
     * cuentan como salida y se gastan ANTES de escribir. 1200 alcanza de
     * sobra para una respuesta de 120 palabras más el razonamiento
     * acotado que se pide abajo.
     */
    private static final int MAX_TOKENS = 1200;

    /**
     * Cuánto puede pensar antes de contestar.
     *
     * SIN ESTO LA APP NO FUNCIONA. Por omisión nano razona en "medium", y
     * con eso un simple "Hola" gastó los 1200 tokens íntegros pensando: la
     * API devolvió 200, finish_reason "length" y el contenido VACÍO. En
     * pantalla se veía "el asistente no devolvió respuesta", que no dice
     * nada de la causa real.
     *
     * "low" y no "minimal": el prompt le pide clasificar la pregunta antes
     * de responder —general, sobre su caso, o emergencia— y esa
     * clasificación es toda la seguridad del chat. Con "minimal" el modelo
     * no piensa nada y la frontera queda librada al reflejo. Sesenta y
     * pico de tokens de razonamiento cuestan una centésima de centavo.
     */
    private static final String ESFUERZO = "low";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    /** Para pedirle el JWT al TokenManager en cada consulta. */
    private final Context contexto;

    public OpenAIClient(Context ctx) {
        this.contexto = ctx.getApplicationContext();
    }

    /**
     * Perezoso a propósito: construir un Handler necesita el Looper del
     * hilo principal de Android, que en una JVM común no existe. Así el
     * banco de pruebas puede usar responderSync sin arrastrar Android.
     */
    private Handler mainHandler;

    private Handler handler() {
        if (mainHandler == null) mainHandler = new Handler(Looper.getMainLooper());
        return mainHandler;
    }

    public interface Callback {
        void onRespuesta(String respuesta);
        void onError(String error);
    }

    /**
     * Si el asistente puede usarse en esta instalacion.
     *
     * Antes esto preguntaba por la clave de OpenAI compilada en la app.
     * Ya no hay clave acá: lo que hace falta es una sesion valida, porque
     * es el JWT lo que la Edge Function exige para responder.
     */
    public static boolean estaConfigurado(Context ctx) {
        return com.tesis.vimed.api.auth.TokenManager.tokenValido(
            ctx.getApplicationContext()) != null;
    }

    /** La clave suelta del entorno. SOLO para el banco de pruebas. */
    private static String claveDePruebas() {
        String k = System.getenv("OPENAI_API_KEY");
        if (k == null || k.trim().isEmpty()) {
            k = System.getProperty("vimed.openai.key", "");
        }
        return k.trim();
    }

    public static boolean hayClaveDePruebas() {
        return !claveDePruebas().isEmpty();
    }

    // ═══ Chat ══════════════════════════════════════════════════

    /**
     * @param systemPrompt las reglas de Vita más los medicamentos cargados.
     * @param historial    ya recortado por quien llama; acá no se recorta.
     */
    public void enviarMensaje(String systemPrompt, List<MensajeChat> historial,
                              Callback callback) {
        executor.execute(() -> {
            try {
                String texto = extraerTexto(postJson(URL_CHAT,
                    cuerpoChat(systemPrompt, historial, MODELO_CHAT), jwtOFallar()));
                if (texto.isEmpty()) {
                    fallar(callback, "El asistente no devolvió respuesta. Probá de nuevo.");
                    return;
                }
                handler().post(() -> callback.onRespuesta(texto));
            } catch (Exception e) {
                fallar(callback, mensajeDeError(e));
            }
        });
    }

    /**
     * La llamada en crudo, sin hilos ni callbacks.
     *
     * Existe aparte para que el banco de pruebas pueda usarla: ese corre en
     * una JVM común, donde el Handler del hilo principal de Android no
     * existe. De paso deja el transporte separado de cómo se despacha, que
     * es lo que corresponde igual.
     *
     * @param modelo se pasa suelto para poder correr las mismas preguntas
     *               contra varios modelos y comparar.
     */
    private static String cuerpoChat(String systemPrompt, List<MensajeChat> historial,
                                     String modelo) throws Exception {
        // OpenAI lleva el prompt del sistema como PRIMER MENSAJE del array,
        // no en un campo aparte como hacía Anthropic.
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject()
            .put("role", "system")
            .put("content", systemPrompt));

        for (MensajeChat msg : historial) {
            if (msg.getContenido() == null || msg.getContenido().isEmpty()) continue;
            messages.put(new JSONObject()
                .put("role", msg.esDelBot() ? "assistant" : "user")
                .put("content", msg.getContenido()));
        }

        JSONObject body = new JSONObject()
            .put("model", modelo)
            // max_completion_tokens y NO max_tokens: la familia GPT-5
            // rechaza el parámetro viejo con un 400.
            .put("max_completion_tokens", MAX_TOKENS)
            .put("reasoning_effort", ESFUERZO)
            .put("messages", messages);

        return body.toString();
    }

    /**
     * La llamada en crudo, sin hilos ni callbacks y SIN pasar por el
     * servidor: va directo a OpenAI con una clave suelta del entorno.
     *
     * Existe solo para el banco de pruebas, que corre en una JVM comun
     * donde no hay sesion de Supabase a la cual pedirle un JWT. La app
     * instalada nunca usa este camino: si lo usara, volveria a necesitar
     * la clave adentro del APK, que es justo lo que se saco.
     *
     * @param modelo se pasa suelto para poder correr las mismas preguntas
     *               contra varios modelos y comparar.
     */
    public static String responderSync(String systemPrompt, List<MensajeChat> historial,
                                String modelo) throws Exception {
        return extraerTexto(postJson(OPENAI_CHAT,
            cuerpoChat(systemPrompt, historial, modelo), claveDePruebas()));
    }

    /** Saca el texto de la respuesta, venga del proxy o de OpenAI directo. */
    private static String extraerTexto(String respuesta) throws Exception {
        JSONObject json = new JSONObject(respuesta);
        JSONObject eleccion = json.getJSONArray("choices").getJSONObject(0);

        // Si el razonamiento agotó el presupuesto, la respuesta viene vacía
        // con un 200 y sin campo de error. Se distingue acá para que el
        // problema se lea, en vez de aparecer como "no devolvió respuesta".
        String texto = eleccion.getJSONObject("message").optString("content", "").trim();
        if (texto.isEmpty() && "length".equals(eleccion.optString("finish_reason"))) {
            throw new Exception("RESPUESTA_CORTADA: el modelo gastó el presupuesto "
                + "de tokens razonando y no llegó a escribir. Subir MAX_TOKENS o "
                + "bajar ESFUERZO.");
        }
        return texto;
    }

    // ═══ Transcripción ═════════════════════════════════════════

    /**
     * Convierte un audio grabado en texto.
     *
     * Se le pasa el idioma fijo en español: sin eso el transcriptor tiene
     * que adivinarlo, y en una frase corta —"me duele la cabeza"— a veces
     * la toma por portugués o italiano y devuelve cualquier cosa.
     */
    public void transcribir(File audio, Callback callback) {
        executor.execute(() -> {
            try {
                String limite = "----vimed" + System.nanoTime();
                HttpURLConnection conn = abrir(URL_AUDIO, jwtOFallar());
                conn.setRequestProperty("Content-Type",
                    "multipart/form-data; boundary=" + limite);

                DataOutputStream out = new DataOutputStream(conn.getOutputStream());
                campo(out, limite, "model", MODELO_AUDIO);
                campo(out, limite, "language", "es");
                archivo(out, limite, audio);
                out.writeBytes("--" + limite + "--\r\n");
                out.flush();
                out.close();

                String cuerpo = leer(conn);
                if (conn.getResponseCode() != 200) {
                    fallar(callback, "No se pudo transcribir el audio ("
                        + conn.getResponseCode() + ")");
                    return;
                }

                String texto = new JSONObject(cuerpo).optString("text", "").trim();
                if (texto.isEmpty()) {
                    fallar(callback, "No se entendió lo que dijiste. Probá de nuevo,"
                        + " más cerca del micrófono.");
                    return;
                }
                handler().post(() -> callback.onRespuesta(texto));

            } catch (Exception e) {
                fallar(callback, mensajeDeError(e));
            }
        });
    }

    // ═══ Plomería HTTP ═════════════════════════════════════════

    /**
     * @param credencial el JWT de la sesion cuando se va contra la Edge
     *                   Function, o la clave de OpenAI en el banco de
     *                   pruebas. La app instalada solo usa el primero.
     */
    private static HttpURLConnection abrir(String url, String credencial) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Authorization", "Bearer " + credencial);
        // Supabase pide ademas la clave anonima para dejar pasar la
        // llamada a una funcion. Es publica por diseno, no es un secreto.
        if (url.contains("/functions/v1/")) {
            conn.setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY);
        }
        conn.setDoOutput(true);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(45000);
        return conn;
    }

    /** El JWT de la sesion, o un error que se entienda si no hay. */
    private String jwtOFallar() throws Exception {
        String jwt = com.tesis.vimed.api.auth.TokenManager.tokenValido(contexto);
        if (jwt == null) {
            throw new Exception("SIN_SESION: hay que volver a iniciar sesion "
                + "para usar el asistente.");
        }
        return jwt;
    }

    private static String postJson(String url, String body, String credencial)
            throws Exception {
        HttpURLConnection conn = abrir(url, credencial);
        conn.setRequestProperty("Content-Type", "application/json");

        OutputStream os = conn.getOutputStream();
        os.write(body.getBytes("UTF-8"));
        os.close();

        String cuerpo = leer(conn);
        if (conn.getResponseCode() != 200) {
            throw new Exception("HTTP " + conn.getResponseCode() + ": " + recorte(cuerpo));
        }
        return cuerpo;
    }

    private static String leer(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        InputStream is = code == 200 ? conn.getInputStream() : conn.getErrorStream();
        if (is == null) return "";
        BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String linea;
        while ((linea = br.readLine()) != null) sb.append(linea);
        br.close();
        return sb.toString();
    }

    private void campo(DataOutputStream out, String limite, String nombre, String valor)
            throws Exception {
        out.writeBytes("--" + limite + "\r\n");
        out.writeBytes("Content-Disposition: form-data; name=\"" + nombre + "\"\r\n\r\n");
        out.write(valor.getBytes("UTF-8"));
        out.writeBytes("\r\n");
    }

    private void archivo(DataOutputStream out, String limite, File f) throws Exception {
        out.writeBytes("--" + limite + "\r\n");
        out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\""
            + f.getName() + "\"\r\n");
        out.writeBytes("Content-Type: audio/m4a\r\n\r\n");

        FileInputStream in = new FileInputStream(f);
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
        in.close();
        out.writeBytes("\r\n");
    }

    private void fallar(Callback cb, String msg) {
        handler().post(() -> cb.onError(msg));
    }

    /** El error, dicho de forma que se pueda actuar. */
    private String mensajeDeError(Exception e) {
        if (e instanceof java.net.SocketTimeoutException) {
            return "El asistente tardó demasiado en responder. Probá de nuevo.";
        }
        if (e instanceof java.net.UnknownHostException) {
            return "No hay conexión a internet.";
        }
        String m = e.getMessage() != null ? e.getMessage() : "";
        if (m.contains("HTTP 401")) return "La clave del asistente no es válida.";
        if (m.contains("HTTP 429")) {
            // 429 es tanto "muchas consultas juntas" como "se acabó el
            // saldo", y son cosas distintas: una se destraba esperando y la
            // otra no. El cuerpo del error trae cuál de las dos es.
            return m.contains("insufficient_quota")
                ? "El asistente se quedó sin crédito. Avisale a quien administra la app."
                : "El asistente está saturado. Esperá un momento.";
        }
        if (m.contains("RESPUESTA_CORTADA")) {
            return "El asistente se quedó sin espacio para responder. Probá de nuevo.";
        }
        // Un modelo se da de baja con aviso previo y fecha, pero el aviso le
        // llega por correo a quien administra la cuenta, no a la app. El día
        // que vence, Vita deja de contestar de un momento a otro sin que haya
        // cambiado nada acá. Pasó con gpt-5-nano. Dicho con el nombre del
        // modelo, se arregla cambiando una línea; dicho como "no se pudo
        // conectar", se buscan horas en el lugar equivocado.
        if (m.contains("model_not_found") || m.contains("has been deprecated")) {
            return "El modelo del asistente ya no está disponible. Hay que actualizarlo en la app.";
        }
        if (m.contains("HTTP 403")) {
            return "La clave del asistente no tiene permiso para este modelo.";
        }
        // El resto son errores que no sabemos nombrar. Se muestra el código
        // igual: con un número se puede buscar, sin nada no se puede.
        java.util.regex.Matcher httpM =
            java.util.regex.Pattern.compile("HTTP (\\d{3})").matcher(m);
        if (httpM.find()) {
            return "El asistente respondió con un error (" + httpM.group(1) + ").";
        }
        return "No se pudo conectar con el asistente.";
    }

    private static String recorte(String s) {
        return s.length() > 200 ? s.substring(0, 200) : s;
    }
}
