-- Pusty staż = pierwsza praca w życiu (art. 153 § 1 KP). Wcześniejsze zatrudnienie wpisane w stażu ją wyłącza.
alter table staff_profiles alter column first_job set default true;

update staff_profiles profile
set first_job = true
where not profile.first_job
  and not exists (select 1
                  from staff_work_periods period
                  where period.employee_id = profile.employee_id
                    and period.deleted_at is null
                    and period.kind in ('EMPLOYMENT', 'ABROAD'));
