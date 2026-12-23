-- Gratisy jednym przesunięciem stanu: jeden artykuł na minus, kilka na plus. Pierwszy artykuł na plusie zostaje w
-- stock_transfer_lines (to_*), kolejne są tutaj. Linia to dalej jedna operacja w Mercalys z jednym stanem (done_at).
create table stock_transfer_targets (
    line_id  uuid           not null references stock_transfer_lines (id),
    position integer        not null,
    itm8     varchar(13)    not null,
    ean      varchar(13)    not null,
    name     varchar(255),
    quantity numeric(12, 3) not null,
    primary key (line_id, position)
);
