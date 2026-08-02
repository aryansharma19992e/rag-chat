package com.ragchat.retrieval;

import java.util.UUID;

public record RetrievedChunk(UUID id, UUID documentId, String filename, int pageNumber, String content,
                              double similarity, Double rerankScore) {

    // Convenience constructor for the RRF fusion stage, which doesn't know
    // a rerank score yet - reranking happens as a later, optional pass.
    public RetrievedChunk(UUID id, UUID documentId, String filename, int pageNumber, String content, double similarity) {
        this(id, documentId, filename, pageNumber, content, similarity, null);
    }

    public RetrievedChunk withRerankScore(int rerankScore) {
        return new RetrievedChunk(id, documentId, filename, pageNumber, content, similarity, (double) rerankScore);
    }
}
