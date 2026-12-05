package com.intermanage.backend.admin.repository;

/** Wynik zliczania po kluczu (adres IP, login): ile wpisów. */
public interface KeyCount {

    String getKey();

    long getCount();
}
