package com.ragchat.common;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingType;

// Shared single encoder instance - cl100k_base matches the model family used
// throughout this stack (embeddings + chat), and constructing it is not
// free, so ChunkingService and usage logging both reuse this one.
public final class TokenizerUtil {

    private static final Encoding ENCODING = Encodings.newDefaultEncodingRegistry().getEncoding(EncodingType.CL100K_BASE);

    private TokenizerUtil() {
    }

    public static int countTokens(String text) {
        return ENCODING.countTokens(text);
    }
}
