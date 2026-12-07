create or replace function public.admin_analytics_summary(
  p_start timestamptz,
  p_end timestamptz,
  p_timezone text default 'UTC'
)
returns jsonb
language plpgsql
stable
security invoker
set search_path = ''
as $function$
declare
  v_timezone text := coalesce(nullif(trim(p_timezone), ''), 'UTC');
  v_result jsonb;
begin
  if auth.uid() is distinct from 'b0787029-45dc-4f37-8568-6a09a4fe2ad9'::uuid then
    raise exception 'Not authorized to view admin analytics' using errcode = '42501';
  end if;
  if p_start is null or p_end is null or p_start > p_end then
    raise exception 'Invalid analytics date range' using errcode = '22023';
  end if;
  perform now() at time zone v_timezone;

  select jsonb_build_object(
    'events_total', (
      select count(*) from public.analytics_events e
      where e.created_at >= p_start and e.created_at <= p_end
    ),
    'installations_total', (
      select count(distinct e.session_id) from public.analytics_events e
      where e.event_name = 'app_install' and e.session_id is not null
    ),
    'sessions_total', (
      select count(distinct e.session_id) from public.analytics_events e
      where e.created_at >= p_start and e.created_at <= p_end
        and e.session_id is not null
    ),
    'bus_searches', (
      select count(*) from public.analytics_events e
      where e.created_at >= p_start and e.created_at <= p_end
        and e.section = 'bus' and e.event_name ~ 'search'
    ),
    'contact_actions', (
      select count(*) from public.analytics_events e
      where e.created_at >= p_start and e.created_at <= p_end
        and e.event_name ~* '(contact|call|whatsapp)'
    ),
    'daily', (
      select coalesce(
        jsonb_agg(
          jsonb_build_object('day', to_char(d.day, 'YYYY-MM-DD'), 'total', coalesce(x.total, 0))
          order by d.day
        ),
        '[]'::jsonb
      )
      from generate_series(
        (p_start at time zone v_timezone)::date,
        (p_end at time zone v_timezone)::date,
        interval '1 day'
      ) as d(day)
      left join (
        select (e.created_at at time zone v_timezone)::date as day, count(*) as total
        from public.analytics_events e
        where e.created_at >= p_start and e.created_at <= p_end
        group by (e.created_at at time zone v_timezone)::date
      ) x on x.day = d.day::date
    ),
    'sections', coalesce((
      select jsonb_object_agg(q.section, q.total)
      from (
        select coalesce(nullif(e.section, ''), 'other') as section, count(*) as total
        from public.analytics_events e
        where e.created_at >= p_start and e.created_at <= p_end
        group by coalesce(nullif(e.section, ''), 'other')
      ) q
    ), '{}'::jsonb)
  ) into v_result;

  return v_result;
end;
$function$;

revoke all on function public.admin_analytics_summary(timestamptz, timestamptz, text) from public;
revoke all on function public.admin_analytics_summary(timestamptz, timestamptz, text) from anon;
grant execute on function public.admin_analytics_summary(timestamptz, timestamptz, text) to authenticated;
