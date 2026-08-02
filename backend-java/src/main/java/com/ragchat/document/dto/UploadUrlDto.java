package com.ragchat.document.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

// @URL only checks shape (well-formed http/https/ftp URL) - the scheme
// restriction to http/https and the SSRF guard against private/internal
// addresses both live in UrlParsingService, where they belong next to the
// actual fetch.
public record UploadUrlDto(
        @NotBlank @Size(max = 2000) @URL String url
) {
}
