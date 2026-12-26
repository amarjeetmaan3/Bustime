create or replace function public.admin_analytics_report(p_start timestamptz default null, p_end timestamptz default null, p_timezone text default 'Asia/Kolkata')
returns jsonb language plpgsql stable security definer set search_path=public as $$
declare
  v_end timestamptz := coalesce(p_end, now());
  v_start timestamptz := p_start;
  v_hourly boolean;
  v_result jsonb;
begin
  perform admin_require_owner();
  if v_start is null then select coalesce(min(created_at), v_end) into v_start from analytics_events; end if;
  if v_start > v_end then raise exception 'Invalid analytics date range'; end if;
  v_hourly := v_end - v_start <= interval '25 hours';

  with e as (
    select * from analytics_events where created_at >= v_start and created_at <= v_end
  ), buckets as (
    select b from generate_series(
      date_trunc(case when v_hourly then 'hour' else 'day' end, v_start at time zone p_timezone),
      date_trunc(case when v_hourly then 'hour' else 'day' end, v_end at time zone p_timezone),
      case when v_hourly then interval '1 hour' else interval '1 day' end) as g(b)
  ), counts as (
    select date_trunc(case when v_hourly then 'hour' else 'day' end, created_at at time zone p_timezone) as b, count(*) as n from e group by 1
  )
  select jsonb_build_object(
    'ok', true,
    'hourly', v_hourly,
    'events_total', (select count(*) from e),
    'installations_total', (select count(distinct session_id) from analytics_events where event_name = 'app_install' and session_id is not null),
    'sessions_total', (select count(distinct session_id) from e where session_id is not null),
    'app_opens', (select count(*) from e where event_name = 'app_open'),
    'route_searches', (select count(*) from e where event_name = 'bus_route_search'),
    'stand_searches', (select count(*) from e where event_name = 'bus_stand_search'),
    'route_views', (select count(*) from e where event_name = 'route_detail_view'),
    'bus_searches', (select count(*) from e where section = 'bus' and event_name ~ 'search'),
    'contact_actions', (select count(*) from e where event_name ~* '(contact|call|whatsapp)'),
    'buckets', coalesce((select jsonb_agg(jsonb_build_object('key', to_char(buckets.b, case when v_hourly then 'YYYY-MM-DD HH24' else 'YYYY-MM-DD' end), 'total', coalesce(counts.n,0)) order by buckets.b)
                 from buckets left join counts using (b)), '[]'::jsonb),
    'sections', coalesce((select jsonb_object_agg(s, n) from (select coalesce(nullif(section,''),'other') s, count(*) n from e group by 1) q), '{}'::jsonb),
    'top_routes', coalesce((select jsonb_agg(jsonb_build_object('id', id, 'total', n) order by n desc, id) from
       (select coalesce(nullif(properties->>'route_id',''),'Unknown') id, count(*) n from e where event_name='route_detail_view' group by 1 order by 2 desc, 1 limit 8) q), '[]'::jsonb),
    'top_stands', coalesce((select jsonb_agg(jsonb_build_object('id', id, 'total', n) order by n desc, id) from
       (select coalesce(nullif(properties->>'stand_id',''),'Unknown') id, count(*) n from e where event_name='bus_stand_search' group by 1 order by 2 desc, 1 limit 8) q), '[]'::jsonb)
  ) into v_result;
  return v_result;
end $$;
revoke all on function public.admin_analytics_report(timestamptz,timestamptz,text) from public, anon;
grant execute on function public.admin_analytics_report(timestamptz,timestamptz,text) to authenticated;
