// Edge Function: vita
//
// Intermediaria entre la app y OpenAI, para el chatbot Vita.
//
// Por qué existe en vez de que la app hable directo con OpenAI:
//   - La clave de OpenAI es una credencial de pago. Si viaja dentro del
//     APK queda compilada como texto, y cualquiera que tenga el archivo
//     instalado puede extraerla y gastar con ella. Inyectarla al compilar
//     protege al repositorio, no a la aplicación.
//   - Acá la clave vive en el servidor y nunca sale de él. La app manda
//     la consulta con el JWT de su sesión; sin sesión válida no hay
//     respuesta, así que tampoco sirve de proxy abierto para cualquiera.
//
// Esto es lo que pide el requerimiento no funcional de la tesis: no
// exponer credenciales de servicios externos en el código cliente.
//
// Dos rutas, por el final de la URL:
//   POST /vita/chat   → cuerpo JSON, se reenvía a chat/completions
//   POST /vita/audio  → cuerpo multipart, se reenvía a transcriptions
//
// La respuesta de OpenAI se devuelve TAL CUAL, sin tocarla: así la app
// la sigue leyendo igual que cuando llamaba directo, y esta función no
// tiene que saber nada del formato.
//
// Deploy:
//   supabase functions deploy vita
//
// Único secret que hay que cargar a mano:
//   OPENAI_API_KEY → la misma clave que hoy está en local.properties
// (SUPABASE_URL y SUPABASE_SERVICE_ROLE_KEY los inyecta Supabase solo).

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const OPENAI_API_KEY = Deno.env.get("OPENAI_API_KEY")!;

const OPENAI_CHAT  = "https://api.openai.com/v1/chat/completions";
const OPENAI_AUDIO = "https://api.openai.com/v1/audio/transcriptions";

Deno.serve(async (req) => {
  if (req.method !== "POST") {
    return json({ error: "Solo POST" }, 405);
  }

  try {
    // ── 1. Quién llama ────────────────────────────────────────
    // Sin sesión no se responde. Si no, esto sería un proxy gratuito
    // a OpenAI para cualquiera que descubra la URL.
    const jwt = (req.headers.get("Authorization") ?? "").replace("Bearer ", "").trim();
    if (!jwt) return json({ error: "Falta el token" }, 401);

    const admin = createClient(SUPABASE_URL, SERVICE_ROLE_KEY);
    const { data: userData, error: userErr } = await admin.auth.getUser(jwt);
    if (userErr || !userData?.user) {
      return json({ error: "Token inválido" }, 401);
    }

    // ── 2. Qué ruta ───────────────────────────────────────────
    const ruta = new URL(req.url).pathname.split("/").filter(Boolean).pop();

    if (ruta === "chat")  return await reenviarChat(req);
    if (ruta === "audio") return await reenviarAudio(req);

    return json({ error: "Ruta desconocida: usá /vita/chat o /vita/audio" }, 404);

  } catch (e) {
    console.error("vita:", e);
    return json({ error: String(e) }, 500);
  }
});

/**
 * Chat. El cuerpo lo arma la app —modelo, mensajes, límites— y acá solo
 * se le agrega la credencial. Dejar que la app elija el modelo permite
 * cambiarlo sin volver a publicar esta función.
 */
async function reenviarChat(req: Request): Promise<Response> {
  const cuerpo = await req.text();

  const r = await fetch(OPENAI_CHAT, {
    method: "POST",
    headers: {
      "Authorization": `Bearer ${OPENAI_API_KEY}`,
      "Content-Type": "application/json",
    },
    body: cuerpo,
  });

  return espejo(r);
}

/**
 * Transcripción. El multipart ya viene armado por la app, con el audio
 * adentro, así que se reenvía el cuerpo entero sin desarmarlo: hay que
 * conservar el boundary original del Content-Type o OpenAI no lo puede
 * leer.
 */
async function reenviarAudio(req: Request): Promise<Response> {
  const tipo = req.headers.get("Content-Type") ?? "";
  if (!tipo.startsWith("multipart/form-data")) {
    return json({ error: "Se esperaba multipart/form-data" }, 400);
  }

  const r = await fetch(OPENAI_AUDIO, {
    method: "POST",
    headers: {
      "Authorization": `Bearer ${OPENAI_API_KEY}`,
      "Content-Type": tipo,
    },
    body: await req.arrayBuffer(),
  });

  return espejo(r);
}

/** Devuelve la respuesta de OpenAI tal cual, con su código de estado. */
async function espejo(r: Response): Promise<Response> {
  return new Response(await r.text(), {
    status: r.status,
    headers: { "Content-Type": "application/json" },
  });
}

function json(cuerpo: unknown, status = 200) {
  return new Response(JSON.stringify(cuerpo), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}
