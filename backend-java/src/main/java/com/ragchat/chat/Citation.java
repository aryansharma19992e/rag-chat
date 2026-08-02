package com.ragchat.chat;

import java.util.UUID;

public record Citation(UUID documentId, String filename, int pageNumber, String snippet) {
}
