package com.ragchat.collection.dto;

import com.ragchat.document.dto.DocumentSummaryDto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CollectionDetailDto(UUID id, String name, Instant createdAt, List<DocumentSummaryDto> documents) {
}
