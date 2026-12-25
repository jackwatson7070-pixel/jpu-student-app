-- JPU Student permanent data table.
-- Supabase (01trader wala account) > SQL Editor me ye ek baar chalayen.
-- Phir Render env me SUPABASE_URL + SUPABASE_SERVICE_KEY (service_role) dalen.
create table if not exists public.jpu_state (
  id text primary key,
  data jsonb not null,
  updated_at timestamptz not null default now()
);
alter table public.jpu_state enable row level security;
-- Koi policy nahi: sirf server ki service key padh/likh sakti hai,
-- app/browser se koi seedha nahi pahunch sakta.
