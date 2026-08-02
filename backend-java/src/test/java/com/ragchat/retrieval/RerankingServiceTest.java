package com.ragchat.retrieval;

import com.ragchat.usage.UsageLogService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class RerankingServiceTest {

    private static RetrievedChunk chunk(String content) {
        return new RetrievedChunk(UUID.randomUUID(), UUID.randomUUID(), "doc.pdf", 1, content, 0.5);
    }

    @Test
    void skipsTheModelCallWhenDisabled() {
        RerankingService service = new RerankingService(mock(ChatClient.Builder.class), mock(UsageLogService.class),
                "gpt-4o-mini", false);
        List<RetrievedChunk> candidates = List.of(chunk("a"), chunk("b"), chunk("c"));

        List<RetrievedChunk> result = service.rerank("question", candidates, 2);

        assertThat(result).containsExactly(candidates.get(0), candidates.get(1));
    }

    @Test
    void skipsTheModelCallWhenPoolAlreadyFitsWithinTopK() {
        RerankingService service = new RerankingService(mock(ChatClient.Builder.class), mock(UsageLogService.class),
                "gpt-4o-mini", true);
        List<RetrievedChunk> candidates = List.of(chunk("a"), chunk("b"));

        List<RetrievedChunk> result = service.rerank("question", candidates, 5);

        assertThat(result).containsExactly(candidates.get(0), candidates.get(1));
    }

    @Test
    void reordersCandidatesByDescendingScore() {
        List<RetrievedChunk> candidates = List.of(chunk("low"), chunk("high"), chunk("mid"));
        RerankResult result = new RerankResult(List.of(
                new RerankResult.RankedCandidate(0, 1),
                new RerankResult.RankedCandidate(1, 9),
                new RerankResult.RankedCandidate(2, 5)
        ));

        List<RetrievedChunk> reranked = RerankingService.applyRanking(candidates, result, 3);

        assertThat(reranked).extracting(RetrievedChunk::content).containsExactly("high", "mid", "low");
        assertThat(reranked.get(0).rerankScore()).isEqualTo(9.0);
    }

    @Test
    void truncatesToTopKAfterReordering() {
        List<RetrievedChunk> candidates = List.of(chunk("low"), chunk("high"), chunk("mid"));
        RerankResult result = new RerankResult(List.of(
                new RerankResult.RankedCandidate(0, 1),
                new RerankResult.RankedCandidate(1, 9),
                new RerankResult.RankedCandidate(2, 5)
        ));

        List<RetrievedChunk> reranked = RerankingService.applyRanking(candidates, result, 2);

        assertThat(reranked).extracting(RetrievedChunk::content).containsExactly("high", "mid");
    }

    @Test
    void ignoresOutOfBoundsIndicesAndFallsBackIfNothingUsable() {
        List<RetrievedChunk> candidates = List.of(chunk("a"), chunk("b"));
        RerankResult result = new RerankResult(List.of(
                new RerankResult.RankedCandidate(7, 10),
                new RerankResult.RankedCandidate(-1, 8)
        ));

        List<RetrievedChunk> reranked = RerankingService.applyRanking(candidates, result, 2);

        assertThat(reranked).containsExactly(candidates.get(0), candidates.get(1));
    }

    @Test
    void dedupesRepeatedIndicesKeepingTheFirstScore() {
        List<RetrievedChunk> candidates = List.of(chunk("a"), chunk("b"));
        RerankResult result = new RerankResult(List.of(
                new RerankResult.RankedCandidate(0, 9),
                new RerankResult.RankedCandidate(0, 2),
                new RerankResult.RankedCandidate(1, 5)
        ));

        List<RetrievedChunk> reranked = RerankingService.applyRanking(candidates, result, 2);

        assertThat(reranked).hasSize(2);
        assertThat(reranked.get(0).content()).isEqualTo("a");
        assertThat(reranked.get(0).rerankScore()).isEqualTo(9.0);
    }
}
