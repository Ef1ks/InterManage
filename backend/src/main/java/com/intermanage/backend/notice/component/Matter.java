package com.intermanage.backend.notice.component;

import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.chat.entity.ChatNoticeKind;

/**
 * Sprawa, która czeka w sklepie na osobę. {@code subject}: czego dotyczy, w obrębie rodzaju zawsze to samo dla tej samej
 * sprawy; {@code label}: co to jest („Maspex, WZ 123”), {@code detail}: co się stało, {@code url}: strona ze sprawą,
 * {@code since}: od kiedy czeka.
 */
public record Matter(UUID storeId, ChatNoticeKind kind, String subject, String label, String detail, String url,
        Instant since) {
}
