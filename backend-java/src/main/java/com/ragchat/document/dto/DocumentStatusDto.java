package com.ragchat.document.dto;

import java.time.Instant;
import java.util.UUID;

public record DocumentStatusDto(
        UUID id,
        String filename,
        String status,
        Integer pageCount,
        String errorReason,
        Instant uploadedAt,
        String sourceType,
        String sourceUrl
) {
}
