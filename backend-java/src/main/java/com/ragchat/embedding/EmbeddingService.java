package com.ragchat.embedding;

import lombok.RequiredArgsConstructor;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class EmbeddingService {

    private final EmbeddingModel embeddingModel;

    // EmbeddingModel.embed(List<String>) batches internally, so a
    // several-hundred-chunk document costs a handful of API calls instead of
    // one call per chunk.
    public List<float[]> embedTexts(List<String> texts) {
        return embeddingModel.embed(texts);
    }

    // Used at query time - must stay on the same model as embedTexts since
    // embeddings from different models/dimensions aren't comparable.
    public float[] embedQuery(String text) {
        return embeddingModel.embed(text);
    }
}
