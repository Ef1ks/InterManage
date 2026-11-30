-- Kolektor prowadzi kilka list naraz: każda ma nazwę (własną albo z rejonów i ilości), żeby dało się je rozróżnić.
alter table collector_lists add column name varchar(60);
