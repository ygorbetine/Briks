-- Briks: "Ligar celular" por QR / código de 6 dígitos. NÃO aplicada ainda. Aditiva (2 tabelas, 7 funções) e idempotente.
--
-- O servidor só repassa TEXTO CIFRADO entre dois aparelhos da MESMA conta (RLS: nada é lido fora de auth.uid()).
--   QR:      o desktop cifra o segredo da identidade com uma chave K de 256 bits que só vai dentro do QR; a oferta fica em `offer`.
--   Código:  o código de 6 dígitos só LOCALIZA o pareamento (nunca é chave). O celular manda a chave pública efêmera em `request`; o desktop
--            mostra "Aprovar celular?" e só depois responde cifrado (ECDH) em `reply`. Erros de código: máx. 5 em 10 min por conta.
-- Tudo vale 5 minutos e some ao ser resgatado (uso único).

create table if not exists public.device_pairings (
  user_id uuid not null references auth.users(id) on delete cascade,
  id text not null check (char_length(id) between 8 and 64),
  code text not null check (code ~ '^[0-9]{6}$'),
  offer jsonb,
  request jsonb,
  reply jsonb,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default now() + interval '5 minutes',
  primary key (user_id, id)
);
create index if not exists device_pairings_code on public.device_pairings (user_id, code);
alter table public.device_pairings enable row level security;
revoke all on public.device_pairings from anon, authenticated;

create table if not exists public.device_pairing_guard (
  user_id uuid primary key references auth.users(id) on delete cascade,
  fails int not null default 0,
  since timestamptz not null default now()
);
alter table public.device_pairing_guard enable row level security;
revoke all on public.device_pairing_guard from anon, authenticated;

create or replace function public.pairing_create(p_id text, p_code text, p_offer jsonb default null)
returns jsonb language plpgsql security definer set search_path = public, pg_temp as $$
declare uid uuid := auth.uid(); n int;
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  if p_offer is not null and pg_column_size(p_offer) > 4096 then raise exception 'pairing_too_big'; end if;
  delete from public.device_pairings where user_id = uid and expires_at < now();
  select count(*) into n from public.device_pairings where user_id = uid;
  if n >= 3 then raise exception 'pairing_busy'; end if;
  insert into public.device_pairings(user_id, id, code, offer) values (uid, p_id, p_code, p_offer);
  return jsonb_build_object('expires_in', 300);
end $$;

-- QR: devolve a oferta uma única vez e apaga.
create or replace function public.pairing_take(p_id text)
returns jsonb language plpgsql security definer set search_path = public, pg_temp as $$
declare uid uuid := auth.uid(); r public.device_pairings;
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  select * into r from public.device_pairings where user_id = uid and id = p_id and expires_at >= now() for update;
  if not found or r.offer is null then raise exception 'pairing_not_found'; end if;
  delete from public.device_pairings where user_id = uid and id = p_id;
  return r.offer;
end $$;

-- Código: o celular acha o pareamento pelo código e deixa o pedido. Erros contam; 5 erros em 10 min travam a conta por esse tempo.
create or replace function public.pairing_request(p_code text, p_req jsonb)
returns jsonb language plpgsql security definer set search_path = public, pg_temp as $$
declare uid uuid := auth.uid(); r public.device_pairings; g public.device_pairing_guard;
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  if pg_column_size(p_req) > 2048 then raise exception 'pairing_too_big'; end if;
  insert into public.device_pairing_guard(user_id) values (uid) on conflict (user_id) do nothing;
  select * into g from public.device_pairing_guard where user_id = uid for update;
  if g.since < now() - interval '10 minutes' then update public.device_pairing_guard set fails = 0, since = now() where user_id = uid; g.fails := 0; end if;
  if g.fails >= 5 then return jsonb_build_object('error', 'locked'); end if;
  select * into r from public.device_pairings where user_id = uid and code = p_code and expires_at >= now() and request is null order by created_at desc limit 1 for update;
  if not found then
    -- Não levantar exceção aqui: o raise desfaria este update e a trava nunca valeria.
    update public.device_pairing_guard set fails = fails + 1 where user_id = uid;
    return jsonb_build_object('error', 'not_found');
  end if;
  update public.device_pairings set request = p_req where user_id = uid and id = r.id;
  update public.device_pairing_guard set fails = 0, since = now() where user_id = uid;
  return jsonb_build_object('id', r.id, 'offer', r.offer);
end $$;

-- Desktop: vê se chegou um pedido.
create or replace function public.pairing_poll(p_id text)
returns jsonb language plpgsql stable security definer set search_path = public, pg_temp as $$
declare uid uuid := auth.uid(); r public.device_pairings;
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  select * into r from public.device_pairings where user_id = uid and id = p_id and expires_at >= now();
  if not found then raise exception 'pairing_not_found'; end if;
  return jsonb_build_object('request', r.request, 'replied', r.reply is not null);
end $$;

create or replace function public.pairing_reply(p_id text, p_reply jsonb)
returns void language plpgsql security definer set search_path = public, pg_temp as $$
declare uid uuid := auth.uid();
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  if pg_column_size(p_reply) > 4096 then raise exception 'pairing_too_big'; end if;
  update public.device_pairings set reply = p_reply where user_id = uid and id = p_id and expires_at >= now() and request is not null and reply is null;
  if not found then raise exception 'pairing_not_found'; end if;
end $$;

-- Celular: busca a resposta (uso único). `null` = o desktop ainda não aprovou.
create or replace function public.pairing_fetch(p_id text)
returns jsonb language plpgsql security definer set search_path = public, pg_temp as $$
declare uid uuid := auth.uid(); r public.device_pairings;
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  select * into r from public.device_pairings where user_id = uid and id = p_id and expires_at >= now() for update;
  if not found then raise exception 'pairing_not_found'; end if;
  if r.reply is null then return null; end if;
  delete from public.device_pairings where user_id = uid and id = p_id;
  return r.reply;
end $$;

create or replace function public.pairing_cancel(p_id text)
returns void language plpgsql security definer set search_path = public, pg_temp as $$
declare uid uuid := auth.uid();
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  delete from public.device_pairings where user_id = uid and id = p_id;
end $$;

revoke all on function public.pairing_create(text, text, jsonb) from public, anon;
revoke all on function public.pairing_take(text) from public, anon;
revoke all on function public.pairing_request(text, jsonb) from public, anon;
revoke all on function public.pairing_poll(text) from public, anon;
revoke all on function public.pairing_reply(text, jsonb) from public, anon;
revoke all on function public.pairing_fetch(text) from public, anon;
revoke all on function public.pairing_cancel(text) from public, anon;
grant execute on function public.pairing_create(text, text, jsonb) to authenticated;
grant execute on function public.pairing_take(text) to authenticated;
grant execute on function public.pairing_request(text, jsonb) to authenticated;
grant execute on function public.pairing_poll(text) to authenticated;
grant execute on function public.pairing_reply(text, jsonb) to authenticated;
grant execute on function public.pairing_fetch(text) to authenticated;
grant execute on function public.pairing_cancel(text) to authenticated;
