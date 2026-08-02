package com.ragchat.document.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AskQuestionDto(
        @NotBlank @Size(max = 2000) String question
) {
}
