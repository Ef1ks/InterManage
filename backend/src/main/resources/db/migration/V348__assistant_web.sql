-- Asystent AI szuka w internecie: informacje z sieci przy odpowiedzi (JSON, znikają po 2 latach, bo tyle pozwalają
-- warunki Google) i liczba wyszukiwań Google przy zapytaniu do modelu (miesięczny limit wszystkich sklepów).
alter table assistant_messages add column web_results text;

alter table ai_usage add column web_searches integer not null default 0;

create index ai_usage_web_searches_idx on ai_usage (created_at) where web_searches > 0;
