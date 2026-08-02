package com.ragchat.common;

// Hibernate has no native pgvector type, so - same as the embedding column
// itself - vectors are only ever handled as this bracketed literal string,
// cast with ::vector in raw SQL (see ChunkRepository).
public final class VectorUtil {

    private VectorUtil() {
    }

    public static String toLiteral(float[] embedding) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(embedding[i]);
        }
        return sb.append(']').toString();
    }
}
