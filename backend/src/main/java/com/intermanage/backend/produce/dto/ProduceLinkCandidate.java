package com.intermanage.backend.produce.dto;

/**
 * Warzywo (rejon 14) albo mięso (24, 46) innego sklepu do połączenia z artykułem z Kontroli cen zakupów świeżych;
 * {@code nomenclature}: podrodzina, po której okno łączenia poznaje mięso (tam najpierw marka).
 */
public record ProduceLinkCandidate(String itm8, String name, String brand, String nomenclature) {
}
