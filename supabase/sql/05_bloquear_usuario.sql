-- ═══════════════════════════════════════════════════════════════
--  Bloquear una cuenta
--
--  Corré esto en Supabase ▸ SQL Editor ▸ New query ▸ Run.
--  Es idempotente: se puede correr más de una vez sin romper nada.
--
--  CÓMO SE BLOQUEA (y se desbloquea) — ver el final del archivo.
--
--  POR QUÉ ASÍ
--
--  El bloqueo no puede ser solo un cartel en la app: alguien con la
--  sesión abierta seguiría leyendo y escribiendo datos igual. Acá se
--  corta en la raíz.
--
--  current_id_usuario() es la función de la que dependen casi todas las
--  políticas de filas de la base. Si devuelve NULL, ninguna política se
--  cumple y la cuenta deja de poder leer o escribir cualquier cosa. Con
--  agregarle una condición alcanza para cerrar todo de una vez, sin
--  tocar una por una las políticas de cada tabla.
--
--  Aparte queda estado_de_mi_cuenta(), que la app consulta para poder
--  EXPLICAR lo que pasa. Sin eso la persona vería todas las pantallas
--  vacías sin ningún motivo, que es peor que un bloqueo declarado.
-- ═══════════════════════════════════════════════════════════════

-- ── 1. La marca ────────────────────────────────────────────────
alter table public.usuarios
    add column if not exists bloqueado      boolean not null default false,
    add column if not exists motivo_bloqueo text;

comment on column public.usuarios.motivo_bloqueo is
    'Se le muestra TAL CUAL a la persona en la pantalla de bloqueo. '
    'Escribirlo pensando en que lo va a leer ella.';


-- ── 2. El corte real ───────────────────────────────────────────
-- Misma función de siempre, con la condición agregada al final.
create or replace function public.current_id_usuario()
returns bigint
language sql stable security definer
set search_path = public, auth
as $$
    select id_usuario
    from   public.usuarios
    where  auth_user_id = auth.uid()
      and  bloqueado = false
    limit  1;
$$;

grant execute on function public.current_id_usuario() to anon, authenticated;


-- ── 3. Para que la app pueda explicarlo ────────────────────────
-- No pasa por current_id_usuario() a propósito: si pasara, una cuenta
-- bloqueada no podría ni averiguar que lo está.
create or replace function public.estado_de_mi_cuenta()
returns table (bloqueado boolean, motivo text)
language sql stable security definer
set search_path = public, auth
as $$
    select u.bloqueado, u.motivo_bloqueo
    from   public.usuarios u
    where  u.auth_user_id = auth.uid()
    limit  1;
$$;

revoke all     on function public.estado_de_mi_cuenta() from public, anon;
grant  execute on function public.estado_de_mi_cuenta() to authenticated;


-- ═══════════════════════════════════════════════════════════════
--  CÓMO USARLO
--
--  Bloquear:
--    update public.usuarios
--       set bloqueado = true,
--           motivo_bloqueo = 'Tu cuenta fue suspendida. Escribinos a
--                             soporte@vimed.py para resolverlo.'
--     where correo = 'alguien@ejemplo.com';
--
--  Desbloquear:
--    update public.usuarios
--       set bloqueado = false, motivo_bloqueo = null
--     where correo = 'alguien@ejemplo.com';
--
--  Ver las bloqueadas:
--    select id_usuario, nombre, correo, motivo_bloqueo
--      from public.usuarios where bloqueado;
--
--  LÍMITE CONOCIDO
--
--  Las Edge Functions usan la service_role key, que por diseño se saltea
--  las políticas de filas. Una cuenta bloqueada no puede usar la app,
--  pero los avisos que ya estaban programados del lado del servidor
--  podrían seguir saliendo. Para una cuenta suspendida no hace daño;
--  queda anotado por si alguna vez importa.
-- ═══════════════════════════════════════════════════════════════
