create index if not exists correction_submissions_status_created_idx
  on public.correction_submissions (status, created_at desc);

create index if not exists feedback_submissions_status_created_idx
  on public.feedback_submissions (status, created_at desc);
