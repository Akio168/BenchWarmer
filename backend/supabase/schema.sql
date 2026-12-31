-- BenchWarmer backup tables. Run once in the Supabase SQL editor.
create table sessions (
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  started_at bigint not null,
  duration_sec real not null default 0,
  makes int not null default 0,
  attempts int not null default 0,
  best_streak int not null default 0,
  camera text not null default '',
  court text not null default '',
  spots jsonb not null default '[]',
  updated_at bigint not null default 0,
  deleted_at bigint,
  primary key (user_id, started_at)
);
create table dribble_rounds (
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  id uuid not null,
  played_at bigint not null default 0,
  mode text not null,
  seconds int not null,
  count int not null,
  primary key (user_id, id)
);
create table player (
  user_id uuid primary key default auth.uid() references auth.users on delete cascade,
  name text not null default '', number int not null default -1,
  position text not null default '', height_cm int not null default 0,
  best_stars int not null default 0, best_30 int not null default 0,
  best_60 int not null default 0, best_contest int not null default 0,
  updated_at bigint not null default 0
);

alter table sessions enable row level security;
alter table dribble_rounds enable row level security;
alter table player enable row level security;

create policy "own sessions" on sessions for all to authenticated
  using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
create policy "own rounds" on dribble_rounds for all to authenticated
  using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
create policy "own player" on player for all to authenticated
  using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

revoke all on sessions, dribble_rounds, player from anon;
grant select, insert, update, delete on sessions, dribble_rounds, player to authenticated;
