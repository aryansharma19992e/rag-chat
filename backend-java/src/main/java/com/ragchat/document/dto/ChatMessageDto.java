package com.ragchat.document.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChatMessageDto(
        @NotBlank @Size(max = 100) String sessionId,
        @NotBlank @Size(max = 2000) String question
) {
}
