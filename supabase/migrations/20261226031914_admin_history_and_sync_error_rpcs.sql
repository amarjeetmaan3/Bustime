alter table public.data_change_log add column if not exists history_hidden boolean not null default false;

create or replace function public.admin_require_owner() returns void language plpgsql set search_path=public as $$
begin
  if auth.uid() is distinct from 'b0787029-45dc-4f37-8568-6a09a4fe2ad9'::uuid then
    raise exception 'not_allowed' using errcode = '42501';
  end if;
end $$;

create or replace function public.admin_history_list(p jsonb default '{}'::jsonb) returns jsonb
language plpgsql security definer set search_path=public as $$
declare
  v_limit int := greatest(1, least(coalesce((p->>'limit')::int, 100), 500));
  v_op text := nullif(p->>'filter_operation','');
  v_type text := nullif(p->>'filter_entity_type','');
  v_source text := nullif(p->>'filter_source','');
  v_search text := nullif(btrim(left(coalesce(p->>'filter_search',''),100)),'');
  v_from timestamptz := case when nullif(p->>'filter_from','') is null then null else ((p->>'filter_from')::date)::timestamp at time zone 'Asia/Kolkata' end;
  v_to timestamptz := case when nullif(p->>'filter_to','') is null then null else ((p->>'filter_to')::date + 1)::timestamp at time zone 'Asia/Kolkata' end;
  v_brev bigint := (p->>'before_revision')::bigint;
  v_btype text := coalesce(p->>'before_entity_type','');
  v_bid text := coalesce(p->>'before_entity_id','');
  v_items jsonb; v_count int;
begin
  perform admin_require_owner();
  with page as (
    select c.* from data_change_log c
    where not c.history_hidden
      and (v_op is null or c.operation = v_op)
      and (v_type is null or c.entity_type = v_type)
      and (v_source is null or c.source = v_source)
      and (v_search is null or strpos(lower(c.entity_id || ' ' || coalesce(c.payload::text,'')), lower(v_search)) > 0)
      and (v_from is null or c.created_at >= v_from)
      and (v_to is null or c.created_at < v_to)
      and (v_brev is null or c.revision < v_brev
           or (c.revision = v_brev and (c.entity_type, c.entity_id) > (v_btype, v_bid)))
    order by c.revision desc, c.entity_type, c.entity_id
    limit v_limit + 1
  ), numbered as (
    select page.*, row_number() over (order by revision desc, entity_type, entity_id) as rn from page
  )
  select coalesce(jsonb_agg(jsonb_build_object(
      'revision', n.revision, 'entity_type', n.entity_type, 'entity_id', n.entity_id,
      'operation', n.operation, 'source', n.source, 'payload', n.payload, 'created_at', n.created_at,
      'before', (select o.payload from data_change_log o
                 where o.entity_type = n.entity_type and o.entity_id = n.entity_id
                   and o.revision < n.revision and o.operation = 'upsert'
                 order by o.revision desc limit 1)
    ) order by n.rn) filter (where n.rn <= v_limit), '[]'::jsonb), count(*)
  into v_items, v_count from numbered n;
  return jsonb_build_object('ok', true, 'items', v_items, 'has_more', v_count > v_limit,
    'state', (select to_jsonb(s) from (select revision, snapshot_version, published_at from data_sync_state where id = 1) s));
end $$;

-- Permanently removes history rows. The newest row of a record (and the first row of a place, which
-- routes depend on during delta sync) is what user phones sync from, so it is only hidden from History.
create or replace function public.admin_history_delete(
  p_revision bigint default null, p_entity_type text default null, p_entity_id text default null, p_all boolean default false
) returns jsonb language plpgsql security definer set search_path=public as $$
declare v_deleted int := 0; v_hidden int := 0;
begin
  perform admin_require_owner();
  if not coalesce(p_all,false) and (p_revision is null or p_entity_type is null or p_entity_id is null) then
    raise exception 'invalid_history_target';
  end if;
  with target as (
    select c.revision, c.entity_type, c.entity_id from data_change_log c
    where (coalesce(p_all,false) or (c.revision = p_revision and c.entity_type = p_entity_type and c.entity_id = p_entity_id))
      and exists (select 1 from data_change_log n where n.entity_type = c.entity_type and n.entity_id = c.entity_id and n.revision > c.revision)
      and (c.entity_type <> 'place' or exists (select 1 from data_change_log o where o.entity_type = c.entity_type and o.entity_id = c.entity_id and o.revision < c.revision))
  )
  delete from data_change_log d using target t
  where d.revision = t.revision and d.entity_type = t.entity_type and d.entity_id = t.entity_id;
  get diagnostics v_deleted = row_count;

  update data_change_log set history_hidden = true
  where not history_hidden
    and (coalesce(p_all,false) or (revision = p_revision and entity_type = p_entity_type and entity_id = p_entity_id));
  get diagnostics v_hidden = row_count;

  if v_deleted + v_hidden = 0 then raise exception 'history_entry_not_found'; end if;
  return jsonb_build_object('ok', true, 'deleted', v_deleted, 'hidden', v_hidden);
end $$;

create or replace function public.admin_sync_errors(p_action text, p_device_id uuid default null) returns jsonb
language plpgsql security definer set search_path=public as $$
declare v_count int := 0;
begin
  perform admin_require_owner();
  if p_action in ('clear-device','delete-device') and p_device_id is null then raise exception 'invalid_device_id'; end if;
  if p_action = 'clear-device' then
    insert into sync_error_recycle_bin(snapshot) select to_jsonb(e) from sync_error_logs e where e.device_id = p_device_id;
    delete from sync_error_logs where device_id = p_device_id;
    get diagnostics v_count = row_count;
    update sync_device_state set last_error = null, last_error_at = null where device_id = p_device_id;
  elsif p_action = 'delete-device' then
    delete from sync_error_logs where device_id = p_device_id;
    get diagnostics v_count = row_count;
    delete from sync_error_recycle_bin where snapshot->>'device_id' = p_device_id::text;
    update sync_device_state set last_error = null, last_error_at = null where device_id = p_device_id;
  elsif p_action = 'clear-all' then
    insert into sync_error_recycle_bin(snapshot) select to_jsonb(e) from sync_error_logs e;
    delete from sync_error_logs where true;
    get diagnostics v_count = row_count;
    update sync_device_state set last_error = null, last_error_at = null where last_error is not null or last_error_at is not null;
  elsif p_action = 'delete-all' then
    delete from sync_error_logs where true;
    get diagnostics v_count = row_count;
    delete from sync_error_recycle_bin where true;
    update sync_device_state set last_error = null, last_error_at = null where last_error is not null or last_error_at is not null;
  else
    raise exception 'invalid_sync_error_action';
  end if;
  return jsonb_build_object('ok', true, 'affected', v_count);
end $$;

create or replace function public.sync_error_logs_clear_device_flag() returns trigger
language plpgsql set search_path=public as $$
begin
  update sync_device_state d set last_error = null, last_error_at = null
  where d.device_id = old.device_id
    and not exists (select 1 from sync_error_logs e where e.device_id = old.device_id and e.status = 'pending');
  return null;
end $$;
drop trigger if exists sync_error_logs_after_delete on public.sync_error_logs;
create trigger sync_error_logs_after_delete after delete on public.sync_error_logs
  for each row execute function public.sync_error_logs_clear_device_flag();

revoke all on function public.admin_history_list(jsonb), public.admin_history_delete(bigint,text,text,boolean), public.admin_sync_errors(text,uuid), public.admin_require_owner() from public, anon;
grant execute on function public.admin_history_list(jsonb), public.admin_history_delete(bigint,text,text,boolean), public.admin_sync_errors(text,uuid) to authenticated;
