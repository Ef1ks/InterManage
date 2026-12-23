-- Formularze odczytane przed V315 nie mają korekty ceny bazowej ani uwag, a PDF czytamy tylko raz. false = przy
-- następnym sprawdzeniu SOWA zapisany PDF jest sprawdzany pod kątem korekt (ProduceLeafletService.addCorrections).
alter table produce_leaflet_forms
    add column corrections_checked boolean not null default false;
