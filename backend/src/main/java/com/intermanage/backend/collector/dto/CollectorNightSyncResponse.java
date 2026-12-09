package com.intermanage.backend.collector.dto;

import java.time.LocalDate;

/** Noce z łączeniem kolektorów (daty wieczorów, od których zaczyna się noc); obie puste = kolektory w nocy śpią. */
public record CollectorNightSyncResponse(LocalDate firstNight, LocalDate lastNight) {
}
