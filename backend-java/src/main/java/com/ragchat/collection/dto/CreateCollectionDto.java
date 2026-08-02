package com.ragchat.collection.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateCollectionDto(
        @NotBlank @Size(max = 200) String name
) {
}
