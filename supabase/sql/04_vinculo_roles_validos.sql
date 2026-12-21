-- ═══════════════════════════════════════════════════════════════
--  Un vínculo es SIEMPRE entre un adulto mayor y un familiar
--
--  Corré esto en Supabase ▸ SQL Editor ▸ New query ▸ Run.
--  Es idempotente: se puede correr más de una vez sin romper nada.
--
--  EL PROBLEMA QUE ARREGLA
--
--  La app miraba el rol de QUIEN PIDE el vínculo para saber de qué lado
--  de la fila ponerlo, pero nunca miraba el rol del otro. Entonces dos
--  cuentas de adulto mayor podían vincularse entre sí, y una quedaba
--  guardada en id_familiar sin ser familiar de nadie.
--
--  Eso no es solo un dato raro: el que queda del lado de id_familiar
--  pasa a ver la medicación del otro, que es justamente el permiso que
--  el vínculo otorga.
--
--  Se valida ACÁ y no solo en la app porque la app se puede modificar.
--  La base es la única que puede garantizarlo de verdad.
--
--  NOTA SOBRE LAS FILAS QUE YA ESTÁN
--
--  El disparador salta al insertar, y al cambiar id_adulto o
--  id_familiar. Aceptar o rechazar un vínculo solo toca estado, así que
--  las filas existentes siguen funcionando aunque sean inválidas.
--  Para encontrarlas está la consulta del final.
-- ═══════════════════════════════════════════════════════════════

create or replace function public.validar_roles_vinculo()
returns trigger
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    rol_adulto   text;
    rol_familiar text;
begin
    if new.id_adulto = new.id_familiar then
        raise exception 'Una cuenta no puede vincularse consigo misma';
    end if;

    -- SECURITY DEFINER para poder leer las dos filas: el RLS de usuarios
    -- no deja ver a alguien con quien todavía no estás vinculado, que es
    -- exactamente la situación en la que corre esto.
    select rol into rol_adulto
      from public.usuarios where id_usuario = new.id_adulto;
    select rol into rol_familiar
      from public.usuarios where id_usuario = new.id_familiar;

    if rol_adulto is distinct from 'adulto_mayor' then
        raise exception
            'El vínculo necesita una cuenta de adulto mayor de este lado (es: %)',
            coalesce(rol_adulto, 'cuenta inexistente');
    end if;

    if rol_familiar is distinct from 'familiar' then
        raise exception
            'Solo una cuenta de familiar puede cuidar a alguien (es: %)',
            coalesce(rol_familiar, 'cuenta inexistente');
    end if;

    return new;
end;
$$;

drop trigger if exists vinculo_roles_validos on public.vinculacion_familiar;
create trigger vinculo_roles_validos
    before insert or update of id_adulto, id_familiar
    on public.vinculacion_familiar
    for each row
    execute function public.validar_roles_vinculo();


-- ── Para ver si quedó algún vínculo inválido de antes ──────────
-- select v.id_vinculo, v.estado,
--        a.nombre as adulto,   a.rol as rol_adulto,
--        f.nombre as familiar, f.rol as rol_familiar
-- from   public.vinculacion_familiar v
-- join   public.usuarios a on a.id_usuario = v.id_adulto
-- join   public.usuarios f on f.id_usuario = v.id_familiar
-- where  a.rol is distinct from 'adulto_mayor'
--     or f.rol is distinct from 'familiar';
