create or replace function public.admin_review_counts()
returns jsonb
language sql
stable
security invoker
set search_path = ''
as $function$
  select jsonb_build_object(
    'route_submissions', (
      select jsonb_build_object(
        'pending', count(*) filter (where status = 'pending'),
        'reviewed', count(*) filter (where status = 'reviewed'),
        'approved', count(*) filter (where status = 'approved'),
        'rejected', count(*) filter (where status = 'rejected'),
        'deleted', count(*) filter (where status = 'deleted'),
        'publish_pending', count(*) filter (
          where status = 'approved'
            and coalesce(submission_type, '') <> 'edit_existing_route'
            and coalesce(reviewed_data ->> '_bustime_publish_pending', 'false') = 'true'
            and coalesce(reviewed_data ->> '_bustime_route_deleted', 'false') <> 'true'
        )
      ) from public.route_submissions
    ),
    'corrections', (
      select jsonb_build_object(
        'pending', count(*) filter (where status = 'pending'),
        'reviewed', count(*) filter (where status = 'reviewed'),
        'approved', count(*) filter (where status = 'approved'),
        'rejected', count(*) filter (where status = 'rejected'),
        'deleted', count(*) filter (where status = 'deleted'),
        'publish_pending', count(*) filter (
          where status = 'approved'
            and coalesce(reviewed_data ->> '_bustime_publish_pending', 'false') = 'true'
            and reviewed_data ->> '_bustime_published_version' is null
        )
      ) from public.correction_submissions
    ),
    'feedback', (
      select jsonb_build_object(
        'pending', count(*) filter (where status = 'pending'),
        'reviewed', count(*) filter (where status = 'reviewed'),
        'approved', count(*) filter (where status = 'approved'),
        'rejected', count(*) filter (where status = 'rejected'),
        'deleted', count(*) filter (where status = 'deleted')
      ) from public.feedback_submissions
    ),
    'bus_submissions', (
      select jsonb_build_object(
        'pending', count(*) filter (where status = 'pending'),
        'reviewed', count(*) filter (where status = 'reviewed'),
        'approved', count(*) filter (where status = 'approved'),
        'rejected', count(*) filter (where status = 'rejected'),
        'deleted', count(*) filter (where status = 'deleted')
      ) from public.bus_operator_submissions
    )
  );
$function$;

revoke all on function public.admin_review_counts() from public;
revoke all on function public.admin_review_counts() from anon;
grant execute on function public.admin_review_counts() to authenticated;
