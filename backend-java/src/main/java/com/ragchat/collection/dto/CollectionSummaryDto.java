package com.ragchat.collection.dto;

import java.time.Instant;
import java.util.UUID;

public record CollectionSummaryDto(UUID id, String name, Instant createdAt, long documentCount) {
}
