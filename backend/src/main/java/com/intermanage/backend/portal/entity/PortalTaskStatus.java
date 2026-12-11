package com.intermanage.backend.portal.entity;

/** Stan sprawdzenia portalu. Nazwa stałej trafia do bazy. */
public enum PortalTaskStatus {
    /** Czeka na swoją godzinę i na głównego agenta sklepu. */
    WAITING,
    /** Agent wziął je i pobiera strony. */
    RUNNING,
    DONE,
    FAILED
}
