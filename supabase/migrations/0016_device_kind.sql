-- Briks: celular na lista "aparelhos ligados à conta" (0009 + tipo do aparelho). NÃO aplicada ainda (aditiva e idempotente).
--   * profile_keys ganha device_kind ('desktop' | 'mobile'); as linhas antigas valem 'desktop'.
--   * account_key_register aceita p_device_kind (padrão 'desktop'): clientes 1.6.19 continuam chamando só com os 3 parâmetros antigos.
--   * Reinstalação: ao ligar um aparelho NOVO com o mesmo nome e tipo de um já ativo da mesma conta, o antigo é revogado
--     (evita duas linhas iguais). Nomes genéricos ("Este computador", "Celular") não entram nessa regra.
--   * account_keys_list devolve também device_kind; campos extras são ignorados por quem não os conhece.
--   * Revogar continua sendo revoke_key(p_peer_id) da 0001: o livekit-token só aceita peerId sem revoked_at.

alter table public.profile_keys add column if not exists device_kind text not null default 'desktop';
do $$ begin
  if not exists (select 1 from pg_constraint where conname = 'profile_keys_device_kind_chk') then
    alter table public.profile_keys add constraint profile_keys_device_kind_chk check (device_kind in ('desktop', 'mobile'));
  end if;
end $$;

drop function if exists public.account_key_register(text, jsonb, text);

create or replace function public.account_key_register(p_peer_id text, p_public_key jsonb, p_device_name text default null, p_device_kind text default 'desktop')
returns void
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  uid uuid := auth.uid();
  existing public.profile_keys;
  clean_name text := nullif(left(btrim(coalesce(p_device_name, '')), 64), '');
  kind text := case when p_device_kind = 'mobile' then 'mobile' else 'desktop' end;
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  if not exists (select 1 from public.profiles where user_id = uid) then raise exception 'no_profile'; end if;
  if p_peer_id is null or p_peer_id !~ '^[A-Za-z0-9_-]{8,128}$' then raise exception 'invalid_peer'; end if;
  if p_public_key is null or jsonb_typeof(p_public_key) <> 'object' or p_public_key ? 'd' then raise exception 'invalid_public_key'; end if;
  select * into existing from public.profile_keys where peer_id = p_peer_id;
  if found then
    if existing.user_id <> uid then raise exception 'key_owned_by_other'; end if;
    if existing.revoked_at is not null then raise exception 'key_revoked'; end if;
    update public.profile_keys
       set last_used_at = now(), device_name = coalesce(clean_name, device_name), device_kind = kind
     where peer_id = p_peer_id;
    return;
  end if;
  if clean_name is not null and clean_name not in ('Este computador', 'Celular') then
    update public.profile_keys set revoked_at = now()
     where user_id = uid and revoked_at is null and device_name = clean_name and device_kind = kind;
  end if;
  insert into public.profile_keys(peer_id, user_id, public_key, device_name, last_used_at, device_kind)
  values (p_peer_id, uid, p_public_key, clean_name, now(), kind);
end $$;

create or replace function public.account_keys_list()
returns jsonb
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  uid uuid := auth.uid();
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  return coalesce((
    select jsonb_agg(jsonb_build_object(
             'peer_id', k.peer_id,
             'device_name', coalesce(k.device_name, ''),
             'device_kind', k.device_kind,
             'created_at', k.created_at,
             'last_used_at', coalesce(k.last_used_at, k.created_at))
           order by coalesce(k.last_used_at, k.created_at) desc)
      from public.profile_keys k
     where k.user_id = uid and k.revoked_at is null
  ), '[]'::jsonb);
end $$;

revoke all on function public.account_key_register(text, jsonb, text, text) from public, anon;
revoke all on function public.account_keys_list() from public, anon;
grant execute on function public.account_key_register(text, jsonb, text, text) to authenticated;
grant execute on function public.account_keys_list() to authenticated;
