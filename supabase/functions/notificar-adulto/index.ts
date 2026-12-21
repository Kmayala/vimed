// Edge Function: notificar-adulto
//
// El camino inverso de notificar-cuidador.
//
// La app del CUIDADOR la llama cuando carga algo en nombre del adulto
// mayor: un medicamento nuevo, un horario, una cita. El teléfono del
// adulto recibe un aviso silencioso y se pone al día en el momento.
//
// Por qué hace falta:
//   AlarmManager es local a un teléfono. Nadie puede agendar una alarma
//   en el celular de otra persona. Sin esto, el teléfono del adulto solo
//   se entera al abrir la app, al reiniciar, o en la puesta al día que
//   corre cada hora. Si la hora de la toma cae en el medio, esa alarma
//   nunca llega a programarse y no suena.
//
// Es SILENCIOSO a propósito: no muestra nada en pantalla. Solo despierta
// a la app para que relea sus medicamentos y agende lo que falte. Que el
// adulto mayor reciba un aviso cada vez que su familia le carga algo
// sería ruido, y la página 30 no lo pide.
//
// Los destinatarios los decide el servidor a partir del JWT de quien
// llama, igual que en notificar-cuidador: un cuidador solo puede
// despertar a los adultos que lo ACEPTARON. No se puede pedir que se
// avise a un tercero.
//
// Deploy:
//   supabase functions deploy notificar-adulto
//
// Usa el mismo secret que notificar-cuidador:
//   FIREBASE_SERVICE_ACCOUNT

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { JWT } from "https://esm.sh/google-auth-library@9";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const FIREBASE_SERVICE_ACCOUNT = Deno.env.get("FIREBASE_SERVICE_ACCOUNT")!;

Deno.serve(async (req) => {
  if (req.method !== "POST") {
    return json({ error: "Solo POST" }, 405);
  }

  try {
    // ── 1. Quién llama ────────────────────────────────────────
    const authHeader = req.headers.get("Authorization") ?? "";
    const jwt = authHeader.replace("Bearer ", "").trim();
    if (!jwt) return json({ error: "Falta el token" }, 401);

    const admin = createClient(SUPABASE_URL, SERVICE_ROLE_KEY);

    const { data: userData, error: userErr } = await admin.auth.getUser(jwt);
    if (userErr || !userData?.user) {
      return json({ error: "Token inválido" }, 401);
    }

    // ── 2. Su fila en public.usuarios ─────────────────────────
    const { data: perfil } = await admin
      .from("usuarios")
      .select("id_usuario, nombre")
      .eq("auth_user_id", userData.user.id)
      .maybeSingle();

    if (!perfil) return json({ error: "Perfil no encontrado" }, 404);

    // ── 3. Los adultos que lo aceptaron ───────────────────────
    // Solo los ACEPTADOS: sin este filtro, alguien que mandó una
    // solicitud y todavía no fue aceptado podría despertar la app de
    // una persona que nunca dijo que sí.
    const { data: vinculos } = await admin
      .from("vinculacion_familiar")
      .select("id_adulto")
      .eq("id_familiar", perfil.id_usuario)
      .eq("estado", "aceptado");

    let idsAdultos = (vinculos ?? []).map((v) => v.id_adulto);
    if (idsAdultos.length === 0) {
      return json({ ok: true, enviados: 0, motivo: "sin adultos vinculados" });
    }

    // Si el cuerpo pide uno en concreto, se respeta, pero SOLO si está
    // en la lista que acabamos de calcular. El pedido acota; nunca amplía.
    const body = await req.json().catch(() => ({}));
    if (body.id_adulto != null) {
      const pedido = Number(body.id_adulto);
      if (!idsAdultos.includes(pedido)) {
        return json({ error: "Ese adulto no te aceptó como cuidador" }, 403);
      }
      idsAdultos = [pedido];
    }

    // ── 3bis. El medicamento viaja CON el aviso ───────────────
    //
    // Sin esto, el telefono despertaba y le preguntaba al servidor que
    // tenia que agendar. Pero despierta dormido: Android le corta la red
    // a las apps en segundo plano, la consulta volvia vacia y no agendaba
    // nada. El aviso llega, y no sirve de nada.
    //
    // Mandandole los datos adentro, el telefono agenda la alarma sin
    // tocar la red. Es la misma idea de la cache local que ya usa la app
    // para que la alarma suene sin conexion.
    //
    // Se releen de la base y no se toman del cuerpo del pedido: asi el
    // cuidador no puede inventar un medicamento ajeno.
    const extra: Record<string, string> = {};
    if (body.id_medicamento != null) {
      const { data: med } = await admin
        .from("medicamentos")
        .select("*")
        .eq("id_medicamento", Number(body.id_medicamento))
        .maybeSingle();

      // Solo si es de uno de los adultos que lo aceptaron.
      if (med && idsAdultos.includes(med.id_usuario)) {
        const { data: horarios } = await admin
          .from("horarios")
          .select("*")
          .eq("id_medicamento", med.id_medicamento);

        extra.med = JSON.stringify(med);
        extra.horarios = JSON.stringify(horarios ?? []);
      }
    }

    // ── 4. Sus celulares ──────────────────────────────────────
    const { data: dispositivos } = await admin
      .from("dispositivos")
      .select("token")
      .in("id_usuario", idsAdultos);

    const tokens = (dispositivos ?? []).map((d) => d.token).filter(Boolean);
    if (tokens.length === 0) {
      return json({ ok: true, enviados: 0, motivo: "sin dispositivos registrados" });
    }

    // ── 5. Despertar ──────────────────────────────────────────
    const cuenta = JSON.parse(FIREBASE_SERVICE_ACCOUNT);
    const accessToken = await obtenerAccessToken(cuenta);

    const resultados = await Promise.all(
      tokens.map((token) =>
        enviarSync(cuenta.project_id, accessToken, token, extra)
      ),
    );

    const enviados = resultados.filter((r) => r.ok).length;

    const muertos = resultados.filter((r) => r.invalido).map((r) => r.token);
    if (muertos.length > 0) {
      await admin.from("dispositivos").delete().in("token", muertos);
    }

    return json({ ok: true, enviados, limpiados: muertos.length });
  } catch (e) {
    console.error("notificar-adulto:", e);
    return json({ error: String(e) }, 500);
  }
});

// ═══ FCM HTTP v1 ═══════════════════════════════════════════════

async function obtenerAccessToken(cuenta: Record<string, string>) {
  const client = new JWT({
    email: cuenta.client_email,
    key: cuenta.private_key,
    scopes: ["https://www.googleapis.com/auth/firebase.messaging"],
  });
  const { access_token } = await client.authorize();
  return access_token as string;
}

/**
 * Push de datos sin título ni mensaje: la app lo reconoce por tipo="sync"
 * y vuelve a leer sus medicamentos en vez de mostrar algo en pantalla.
 */
async function enviarSync(
  projectId: string,
  accessToken: string,
  token: string,
  extra: Record<string, string> = {},
) {
  const url =
    `https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`;

  const payload = {
    message: {
      token,
      data: { tipo: "sync", ...extra },
      android: { priority: "HIGH" },
    },
  };

  const res = await fetch(url, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${accessToken}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(payload),
  });

  if (res.ok) return { ok: true, invalido: false, token };

  const detalle = await res.text();
  const invalido = res.status === 404 ||
    detalle.includes("UNREGISTERED") ||
    detalle.includes("INVALID_ARGUMENT");

  console.warn(`FCM ${res.status} para ${token.slice(0, 12)}…: ${detalle}`);
  return { ok: false, invalido, token };
}

function json(cuerpo: unknown, status = 200) {
  return new Response(JSON.stringify(cuerpo), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}
