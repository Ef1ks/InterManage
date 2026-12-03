-- Makra sklepu idą równolegle na różnych komputerach (każdy ma swój Mercalys), najwyżej jedno na komputer.
-- Zakończenie dostaw, zamknięcie faktur i pliki nowych artykułów dalej idą same: pilnuje tego AgentMacroService.
drop index agent_macro_jobs_active_uq;
create unique index agent_macro_jobs_active_agent_uq on agent_macro_jobs (agent_id)
    where status in ('OFFERED', 'RUNNING');
