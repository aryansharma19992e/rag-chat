package com.ragchat.document.dto;

import java.time.Instant;
import java.util.UUID;

public record DocumentSummaryDto(
        UUID id,
        String filename,
        String status,
        Integer pageCount,
        Instant uploadedAt,
        UUID collectionId,
        String sourceType,
        String sourceUrl
) {
}
