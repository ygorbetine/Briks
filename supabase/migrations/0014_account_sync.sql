-- Briks: sincronização de conta entre aparelhos (PC e celular): grupos, histórico de conversas e marcadores de leitura.
-- NÃO aplicada ainda. Puramente aditiva (tabela, sequência e 3 funções novas); idempotente.
--
-- O servidor guarda só ENVELOPES CIFRADOS NO APARELHO (XChaCha20-Poly1305, chave derivada da identidade P2P da conta, que nunca
-- sai do aparelho; a identidade chega ao segundo aparelho pela frase de recuperação, migração 0005). O servidor NÃO vê: texto,
-- ids de grupo ou de mensagem (são "cegos": hash com a chave), papel, membros. Vê só: tipo do item, revisão, tamanho, hora e quantidade.
--
--   kind = 'group'   um item por grupo; revisão sobe a cada alteração (maior vence); remoção = deleted true (lápide)
--   kind = 'message' um item por mensagem já assinada (imutável: revisão 1; reenviar é inofensivo)
--   kind = 'state'   chave/valor por conversa (marcador de leitura, entregue...); maior revisão vence
--
-- Sincronização incremental: toda gravação ganha um `seq` novo; o aparelho guarda o último `seq` visto e pede `seq > cursor`.
-- Cada conta é serializada por um advisory lock na gravação, então `seq` só aparece em ordem de commit (sem buracos que façam
-- um aparelho pular itens).

create sequence if not exists public.account_sync_seq;

create table if not exists public.account_sync_items (
  user_id uuid not null references auth.users(id) on delete cascade,
  kind text not null check (kind in ('group', 'message', 'state')),
  item_id text not null check (item_id ~ '^[0-9a-f]{32}$'),
  rev bigint not null check (rev >= 1),
  deleted boolean not null default false,
  blob jsonb not null,
  seq bigint not null default nextval('public.account_sync_seq'),
  updated_at timestamptz not null default now(),
  primary key (user_id, kind, item_id),
  -- envelope: nonce de 24 bytes (32 caracteres base64url) e texto cifrado ("c"); nenhum outro campo
  constraint account_sync_blob_shape check (
    jsonb_typeof(blob) = 'object'
    and (blob->>'n') ~ '^[A-Za-z0-9_-]{32}$'
    and jsonb_typeof(blob->'c') = 'string'
    and length(blob->>'c') between 22 and 90000
    and blob - 'n' - 'c' = '{}'::jsonb)
);

create index if not exists account_sync_items_cursor on public.account_sync_items (user_id, seq);

alter table public.account_sync_items enable row level security;
revoke all on public.account_sync_items from anon, authenticated;

-- defesa em profundidade: mesmo com acesso direto à tabela, cada pessoa só alcança as próprias linhas
drop policy if exists account_sync_own_select on public.account_sync_items;
create policy account_sync_own_select on public.account_sync_items for select to authenticated using (user_id = auth.uid());
drop policy if exists account_sync_own_write on public.account_sync_items;
create policy account_sync_own_write on public.account_sync_items for all to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());

-- Limites por conta (contra abuso de espaço): grupos, mensagens e marcadores.
create or replace function public.account_sync_limit(p_kind text) returns int language sql immutable as $$
  select case p_kind when 'group' then 300 when 'message' then 50000 else 2000 end $$;

-- Grava um lote (até 50 itens): [{kind, id, rev, deleted, blob}]. Maior revisão vence; igual ou menor = "stale" (o aparelho
-- então baixa o que o servidor tem e reconcilia). Devolve {accepted:[ids], stale:[ids], cursor}.
create or replace function public.account_sync_push(p_items jsonb)
returns jsonb
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  uid uuid := auth.uid();
  it jsonb;
  k text; i text; r bigint; d boolean; b jsonb;
  cur public.account_sync_items;
  cnt int;
  accepted jsonb := '[]'::jsonb;
  stale jsonb := '[]'::jsonb;
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  if p_items is null or jsonb_typeof(p_items) <> 'array' or jsonb_array_length(p_items) > 50 then raise exception 'invalid_sync'; end if;
  if octet_length(p_items::text) > 1500000 then raise exception 'invalid_sync'; end if;
  perform pg_advisory_xact_lock(hashtextextended('account_sync:' || uid::text, 0));
  for it in select * from jsonb_array_elements(p_items) loop
    k := it->>'kind'; i := it->>'id'; b := it->'blob';
    if k is null or k not in ('group', 'message', 'state') or i is null or i !~ '^[0-9a-f]{32}$' or jsonb_typeof(it->'rev') <> 'number' or b is null then raise exception 'invalid_sync'; end if;
    r := (it->>'rev')::bigint;
    d := coalesce((it->>'deleted')::boolean, false);
    if r < 1 then raise exception 'invalid_sync'; end if;
    select * into cur from public.account_sync_items where user_id = uid and kind = k and item_id = i;
    if found then
      if r <= cur.rev then
        stale := stale || to_jsonb(i);
        continue;
      end if;
      begin
        update public.account_sync_items set rev = r, deleted = d, blob = b, seq = nextval('public.account_sync_seq'), updated_at = now()
         where user_id = uid and kind = k and item_id = i;
      exception when check_violation then raise exception 'invalid_sync'; end;
    else
      select count(*) into cnt from public.account_sync_items where user_id = uid and kind = k and not deleted;
      if cnt >= public.account_sync_limit(k) then raise exception 'sync_quota'; end if;
      begin
        insert into public.account_sync_items(user_id, kind, item_id, rev, deleted, blob) values (uid, k, i, r, d, b);
      exception when check_violation then raise exception 'invalid_sync'; end;
    end if;
    accepted := accepted || to_jsonb(i);
  end loop;
  return jsonb_build_object('accepted', accepted, 'stale', stale,
    'cursor', coalesce((select max(seq) from public.account_sync_items where user_id = uid), 0));
end $$;

-- Itens com seq > p_after, em ordem (até p_limit, no máximo 200). `more` = ainda há itens depois.
create or replace function public.account_sync_pull(p_after bigint default 0, p_limit int default 200)
returns jsonb
language plpgsql stable security definer set search_path = public, pg_temp as $$
declare
  uid uuid := auth.uid();
  lim int := least(greatest(coalesce(p_limit, 200), 1), 200);
  rows jsonb;
  last_seq bigint;
  total int;
begin
  if uid is null then raise exception 'not_authenticated'; end if;
  select coalesce(jsonb_agg(jsonb_build_object('kind', kind, 'id', item_id, 'rev', rev, 'deleted', deleted, 'blob', blob, 'seq', seq) order by seq), '[]'::jsonb),
         max(seq)
    into rows, last_seq
    from (select * from public.account_sync_items where user_id = uid and seq > coalesce(p_after, 0) order by seq limit lim) s;
  select count(*) into total from public.account_sync_items where user_id = uid and seq > coalesce(last_seq, p_after, 0);
  return jsonb_build_object('items', rows, 'cursor', coalesce(last_seq, coalesce(p_after, 0)), 'more', total > 0);
end $$;

-- Apaga tudo o que a conta sincronizou (desligar a sincronização).
create or replace function public.account_sync_wipe()
returns void
language plpgsql security definer set search_path = public, pg_temp as $$
begin
  if auth.uid() is null then raise exception 'not_authenticated'; end if;
  delete from public.account_sync_items where user_id = auth.uid();
end $$;

revoke all on function public.account_sync_push(jsonb) from public, anon;
revoke all on function public.account_sync_pull(bigint, int) from public, anon;
revoke all on function public.account_sync_wipe() from public, anon;
revoke all on function public.account_sync_limit(text) from public, anon;
grant execute on function public.account_sync_push(jsonb) to authenticated;
grant execute on function public.account_sync_pull(bigint, int) to authenticated;
grant execute on function public.account_sync_wipe() to authenticated;
