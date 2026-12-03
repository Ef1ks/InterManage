-- Makra z krokami (#STEP, AutoJob od 0.89): ile kroków ma makro, ile skończyło się przed błędem i kiedy ktoś je
-- wznowił od następnego kroku (wznawia się raz).
alter table agent_macro_jobs
    add column steps_total integer not null default 0,
    add column steps_done integer,
    add column resumed_at timestamptz;
