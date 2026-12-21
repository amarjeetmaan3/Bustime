-- Separate recycle bin for device sync errors. Existing sync_error_logs are preserved.
create table if not exists public.sync_error_recycle_bin (
  id bigint generated always as identity primary key,
  snapshot jsonb not null,
  archived_at timestamptz not null default now()
);
create index if not exists sync_error_recycle_bin_archived_at_idx
  on public.sync_error_recycle_bin (archived_at desc);
alter table public.sync_error_recycle_bin enable row level security;
revoke all on public.sync_error_recycle_bin from anon, authenticated;
grant all on public.sync_error_recycle_bin to service_role;

drop function if exists public.manage_sync_error_recycle(text,uuid,bigint,text,text,bigint);

create or replace function public.manage_sync_error_recycle(
  p_action text,
  p_device_id uuid default null,
  p_revision bigint default null,
  p_entity_type text default null,
  p_entity_id text default null,
  p_bin_id bigint default null,
  p_status text default 'all'
)
returns jsonb
language plpgsql
security invoker
set search_path = public
as $$
declare
  v_row public.sync_error_logs%rowtype;
  v_snapshot jsonb;
  v_count integer := 0;
begin
  if p_action = 'clear' then
    select * into v_row from public.sync_error_logs
    where device_id=p_device_id and revision=p_revision and entity_type=p_entity_type and entity_id=p_entity_id
    for update;
    if not found then raise exception 'sync_error_not_found'; end if;
    insert into public.sync_error_recycle_bin(snapshot) values (to_jsonb(v_row));
    delete from public.sync_error_logs where device_id=p_device_id and revision=p_revision and entity_type=p_entity_type and entity_id=p_entity_id;
    v_count := 1;
  elsif p_action = 'clear-all' then
    if p_status not in ('pending', 'resolved', 'superseded', 'all') then raise exception 'invalid_sync_status'; end if;
    insert into public.sync_error_recycle_bin(snapshot)
      select to_jsonb(e) from public.sync_error_logs e where p_status = 'all' or e.status = p_status;
    get diagnostics v_count = row_count;
    delete from public.sync_error_logs where p_status = 'all' or status = p_status;
  elsif p_action = 'delete' then
    delete from public.sync_error_logs
    where device_id=p_device_id and revision=p_revision and entity_type=p_entity_type and entity_id=p_entity_id;
    get diagnostics v_count = row_count;
    if v_count = 0 then raise exception 'sync_error_not_found'; end if;
  elsif p_action = 'delete-all' then
    if p_status not in ('pending', 'resolved', 'superseded', 'all') then raise exception 'invalid_sync_status'; end if;
    delete from public.sync_error_logs where p_status = 'all' or status = p_status;
    get diagnostics v_count = row_count;
  elsif p_action = 'restore' then
    select snapshot into v_snapshot from public.sync_error_recycle_bin where id=p_bin_id for update;
    if not found then raise exception 'sync_error_recycle_item_not_found'; end if;
    insert into public.sync_error_logs (
      device_id, revision, entity_type, entity_id, error_code, error_message, attempts,
      status, first_failed_at, last_failed_at, next_retry_at, resolved_at
    ) values (
      (v_snapshot->>'device_id')::uuid, (v_snapshot->>'revision')::bigint,
      v_snapshot->>'entity_type', v_snapshot->>'entity_id', v_snapshot->>'error_code',
      coalesce(v_snapshot->>'error_message',''), coalesce((v_snapshot->>'attempts')::integer,1),
      coalesce(v_snapshot->>'status','pending'), (v_snapshot->>'first_failed_at')::timestamptz,
      (v_snapshot->>'last_failed_at')::timestamptz, (v_snapshot->>'next_retry_at')::timestamptz,
      nullif(v_snapshot->>'resolved_at','')::timestamptz
    )
    on conflict (device_id, revision, entity_type, entity_id) do update set
      error_code=excluded.error_code, error_message=excluded.error_message, attempts=excluded.attempts,
      status=excluded.status, first_failed_at=excluded.first_failed_at, last_failed_at=excluded.last_failed_at,
      next_retry_at=excluded.next_retry_at, resolved_at=excluded.resolved_at;
    delete from public.sync_error_recycle_bin where id=p_bin_id;
    v_count := 1;
  elsif p_action = 'purge' then
    delete from public.sync_error_recycle_bin where id=p_bin_id;
    get diagnostics v_count = row_count;
    if v_count = 0 then raise exception 'sync_error_recycle_item_not_found'; end if;
  else
    raise exception 'invalid_sync_error_recycle_action';
  end if;
  return jsonb_build_object('ok',true,'affected',v_count);
end;
$$;
revoke all on function public.manage_sync_error_recycle(text,uuid,bigint,text,text,bigint,text) from public, anon, authenticated;
grant execute on function public.manage_sync_error_recycle(text,uuid,bigint,text,text,bigint,text) to service_role;
