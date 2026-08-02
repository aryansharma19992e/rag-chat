package com.ragchat.retrieval;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

// Structured output schema for the LLM reranking call. Spring AI's
// BeanOutputConverter turns this into a JSON schema the model is constrained
// to fill in, so we get back well-typed indices/scores instead of having to
// parse them out of free text.
public record RerankResult(
        @JsonPropertyDescription("Every candidate's index and relevance score, one entry per candidate, each index appearing exactly once.")
        List<RankedCandidate> ranked
) {
    public record RankedCandidate(
            @JsonPropertyDescription("0-based index of the candidate in the original candidate list")
            int index,

            @JsonPropertyDescription("Relevance of this candidate to the question, from 0 (irrelevant) to 10 (directly and completely answers the question)")
            int score
    ) {
    }
}
