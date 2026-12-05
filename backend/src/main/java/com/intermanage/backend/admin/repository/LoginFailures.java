package com.intermanage.backend.admin.repository;

/** Nieudane logowania na jeden login: ile i z ilu różnych adresów IP. */
public interface LoginFailures extends KeyCount {

    long getAddresses();
}
