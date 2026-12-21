package com.intermanage.backend.bakery.entity;

/**
 * Stan korekty przypiętej faktury: {@code NONE} błędów nie wysłano, {@code AWAITING} wysłano i czekamy,
 * {@code RECEIVED} przyszła korekta wystawiona w dniu wysłania albo później, {@code CLOSED} pracownik zamknął sprawę.
 */
public enum BakeryCorrectionStatus {
    NONE, AWAITING, RECEIVED, CLOSED
}
