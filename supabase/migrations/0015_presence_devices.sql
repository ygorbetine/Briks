-- Briks: presença por APARELHO (desktop x celular). Aditiva e idempotente; rode no SQL Editor depois da 0007. NÃO aplicada ainda.
--   * Cada aparelho bate o seu próprio batimento (presence_devices); a pessoa está online se QUALQUER aparelho visível bateu há < 2 min.
--   * presence_friends() ganha o campo "device": "desktop" se algum desktop está online, senão "mobile". O desktop sobrepõe o celular.
--   * Um aparelho cair/sair (presence_clear do seu id, ou expirar) NÃO derruba o outro: offline só quando todos saírem.
--   * Compatível com clientes antigos: presence_beat(p_invisible) e presence_clear() continuam funcionando (aparelho "desktop"); eles ignoram o campo novo.
--   * Invisível vale por aparelho (invisível no celular e visível no PC = online como desktop).

create table if not exists public.presence_devices (
  user_id uuid not null references public.profiles(user_id) on delete cascade,
  device_id text not null check (char_length(device_id) between 1 and 64),
  device text not null check (device in ('desktop', 'mobile')),
  last_seen timestamptz not null default now(),
  invisible boolean not null default false,
  primary key (user_id, device_id)
);
alter table public.presence_devices enable row level security;
revoke all on public.presence_devices from anon, authenticated;

drop function if exists public.presence_beat(boolean);
create or replace function public.presence_beat(p_invisible boolean default false, p_device text default 'desktop', p_device_id text default null)
returns void
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  uid uuid := auth.uid();
  dev text := case when p_device = 'mobile' then 'mobile' else 'desktop' end;
  did text := left(coalesce(nullif(p_device_id, ''), dev), 64);
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  if not exists (select 1 from public.profiles where user_id = uid) then raise exception 'no_profile'; end if;
  insert into public.presence_devices(user_id, device_id, device, last_seen, invisible) values (uid, did, dev, now(), coalesce(p_invisible, false))
  on conflict (user_id, device_id) do update set device = dev, last_seen = now(), invisible = coalesce(p_invisible, false);
  delete from public.presence_devices where user_id = uid and last_seen < now() - interval '1 day';   -- aparelhos esquecidos
end $$;

drop function if exists public.presence_friends();
create or replace function public.presence_friends()
returns jsonb
language plpgsql stable security definer set search_path = public, pg_temp as $$
declare
  uid uuid := auth.uid();
  result jsonb;
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  select coalesce(jsonb_agg(jsonb_build_object(
           'user_id', g.user_id, 'last_seen', g.seen, 'online', g.fresh_any,
           'device', case when g.fresh_desktop or not g.fresh_any then 'desktop' else 'mobile' end)), '[]'::jsonb)
    into result
    from (
      select p.user_id, max(p.last_seen) as seen,
             bool_or((now() - p.last_seen) < interval '2 minutes') as fresh_any,
             bool_or((now() - p.last_seen) < interval '2 minutes' and p.device = 'desktop') as fresh_desktop
        from public.friendships f
        join public.presence_devices p on p.user_id = case when f.requester = uid then f.addressee else f.requester end
       where f.status = 'accepted' and (f.requester = uid or f.addressee = uid)
         and not p.invisible
         and not exists (select 1 from public.friend_blocks b
                          where (b.blocker = uid and b.blocked = p.user_id) or (b.blocker = p.user_id and b.blocked = uid))
       group by p.user_id
    ) g;
  return result;
end $$;

-- Sair: apaga só o aparelho informado (sem argumento = o "desktop" padrão, como os clientes antigos esperam).
drop function if exists public.presence_clear();
create or replace function public.presence_clear(p_device_id text default 'desktop')
returns void
language plpgsql security definer set search_path = public, pg_temp as $$
begin
  if auth.uid() is null then raise exception 'not_authenticated'; end if;
  delete from public.presence_devices where user_id = auth.uid() and device_id = coalesce(nullif(p_device_id, ''), 'desktop');
end $$;

revoke all on function public.presence_beat(boolean, text, text) from public, anon;
revoke all on function public.presence_friends() from public, anon;
revoke all on function public.presence_clear(text) from public, anon;
grant execute on function public.presence_beat(boolean, text, text) to authenticated;
grant execute on function public.presence_friends() to authenticated;
grant execute on function public.presence_clear(text) to authenticated;
