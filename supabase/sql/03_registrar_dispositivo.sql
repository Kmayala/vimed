-- ═══════════════════════════════════════════════════════════════
--  Registrar el celular para los push, aunque antes fuera de otra persona
--
--  Corré esto en Supabase ▸ SQL Editor ▸ New query ▸ Run.
--  Es idempotente: se puede correr más de una vez sin romper nada.
--
--  EL PROBLEMA QUE ARREGLA
--
--  La tabla dispositivos tiene el token como UNIQUE: identifica al
--  aparato, no a la persona. La idea era que si en el mismo celular
--  inicia sesión otra persona, la fila se reasigne en vez de duplicarse,
--  y por eso la app hace un upsert.
--
--  Pero la política de UPDATE evalúa la fila QUE YA ESTÁ. Si el token
--  figuraba a nombre de otra persona —el caso normal cuando se prueba
--  con dos cuentas en el mismo teléfono—, la condición da falso y el
--  upsert se rechaza. El token nunca se reasigna y esa persona queda
--  con cero aparatos registrados, así que no le llega ningún push.
--
--  Se notaba en los datos: TODOS los usuarios con rol familiar tenían
--  cero dispositivos, salvo uno que además figuraba como adulto.
--
--  LA SOLUCIÓN
--
--  Una función SECURITY DEFINER que hace el upsert saltéandose RLS. No
--  abre ningún agujero: el id de usuario NO se recibe como parámetro,
--  se calcula de la sesión. Quien la llama solo puede quedarse el token
--  para sí mismo, nunca asignárselo a un tercero.
-- ═══════════════════════════════════════════════════════════════

create or replace function public.registrar_dispositivo(p_token text)
returns void
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_id bigint;
begin
    if p_token is null or length(trim(p_token)) = 0 then
        raise exception 'token vacío';
    end if;

    -- De la sesión, no del parámetro: acá está la seguridad.
    v_id := public.current_id_usuario();
    if v_id is null then
        raise exception 'sin sesión';
    end if;

    insert into public.dispositivos (id_usuario, token)
    values (v_id, trim(p_token))
    on conflict (token) do update
        set id_usuario  = v_id,
            actualizado = now();
end;
$$;

revoke all     on function public.registrar_dispositivo(text) from public, anon;
grant  execute on function public.registrar_dispositivo(text) to authenticated;
