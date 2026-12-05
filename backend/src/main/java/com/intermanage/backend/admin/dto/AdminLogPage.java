package com.intermanage.backend.admin.dto;

import java.util.List;

/** Porcja logów od najnowszych; {@code hasMore}: są starsze (następna porcja od ostatniego wpisu). */
public record AdminLogPage<T>(List<T> items, boolean hasMore) {
}
