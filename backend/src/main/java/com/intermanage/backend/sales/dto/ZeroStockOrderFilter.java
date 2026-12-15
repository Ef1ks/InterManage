package com.intermanage.backend.sales.dto;

/** Zerówki według wgranych zamówień: wszystkie, tylko bez zamówienia albo tylko już zamówione. */
public enum ZeroStockOrderFilter {
    ALL,
    NOT_ORDERED,
    ORDERED
}
