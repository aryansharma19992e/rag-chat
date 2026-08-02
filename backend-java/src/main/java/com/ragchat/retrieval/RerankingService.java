package com.ragchat.retrieval;

import com.ragchat.usage.UsageLogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// Listwise LLM reranking (RankGPT-style): after hybrid RRF fusion produces a
// candidate pool, this asks the chat model itself to score every candidate's
// relevance to the question and re-orders the pool by that score before the
// top-K is cut down for the prompt.
//
// Why on top of RRF: RRF only reasons about *rank position* in two lexically
// different signals (cosine distance, ts_rank) - it has no notion of what
// the question is actually asking. A chunk can rank well on both signals
// while only tangentially mentioning the topic, and out-rank a chunk that
// directly answers the question but scored slightly lower on one signal.
// An LLM reading the actual candidate text against the actual question
// catches that; a rank-fusion formula structurally cannot.
@Slf4j
@Service
public class RerankingService {

    // Passages are truncated for the ranking prompt - the model needs
    // enough text to judge relevance, not the full chunk verbatim, and this
    // step runs on every question, so keeping it cheap matters.
    private static final int SNIPPET_CHARS = 400;

    private final ChatClient chatClient;
    private final UsageLogService usageLogService;
    private final String chatModel;
    private final boolean enabled;

    public RerankingService(ChatClient.Builder chatClientBuilder, UsageLogService usageLogService,
                             @Value("${spring.ai.openai.chat.options.model}") String chatModel,
                             @Value("${app.retrieval.rerank.enabled:true}") boolean enabled) {
        this.chatClient = chatClientBuilder.build();
        this.usageLogService = usageLogService;
        this.chatModel = chatModel;
        this.enabled = enabled;
    }

    public List<RetrievedChunk> rerank(String question, List<RetrievedChunk> candidates, int topK) {
        if (!enabled || candidates.size() <= topK) {
            return candidates.stream().limit(topK).toList();
        }

        try {
            RerankResult result = callModel(question, candidates);
            return applyRanking(candidates, result, topK);
        } catch (Exception e) {
            log.warn("Reranking failed, falling back to RRF order for question '{}'", question, e);
            return candidates.stream().limit(topK).toList();
        }
    }

    private RerankResult callModel(String question, List<RetrievedChunk> candidates) {
        String listing = IntStream.range(0, candidates.size())
                .mapToObj(i -> "[%d] %s".formatted(i, truncate(candidates.get(i).content())))
                .collect(Collectors.joining("\n\n"));

        String prompt = """
                Score how relevant each candidate passage below is to answering the question, from 0 (irrelevant) to 10 (directly and completely answers it). Every candidate must appear exactly once in your response, referenced by its index.

                Question: %s

                Candidates:
                %s""".formatted(question, listing);

        ResponseEntity<ChatResponse, RerankResult> responseEntity = chatClient.prompt(prompt)
                .call()
                .responseEntity(RerankResult.class);
        logUsage(responseEntity.response());
        return responseEntity.entity();
    }

    // Package-private + static (no dependency on instance state) so the
    // reordering/dedup/bounds-checking logic can be unit tested directly,
    // without needing a live ChatClient to produce a RerankResult.
    static List<RetrievedChunk> applyRanking(List<RetrievedChunk> candidates, RerankResult result, int topK) {
        if (result == null || result.ranked() == null || result.ranked().isEmpty()) {
            return candidates.stream().limit(topK).toList();
        }

        Map<UUID, RetrievedChunk> ranked = new LinkedHashMap<>();
        result.ranked().stream()
                .sorted(Comparator.comparingInt(RerankResult.RankedCandidate::score).reversed())
                .forEach(rc -> {
                    if (rc.index() < 0 || rc.index() >= candidates.size()) return;
                    RetrievedChunk chunk = candidates.get(rc.index());
                    ranked.putIfAbsent(chunk.id(), chunk.withRerankScore(rc.score()));
                });

        List<RetrievedChunk> reranked = ranked.values().stream().limit(topK).toList();
        return reranked.isEmpty() ? candidates.stream().limit(topK).toList() : reranked;
    }

    private String truncate(String content) {
        return content.length() > SNIPPET_CHARS ? content.substring(0, SNIPPET_CHARS) + "..." : content;
    }

    private void logUsage(ChatResponse response) {
        if (response == null || response.getMetadata() == null) return;
        Usage usage = response.getMetadata().getUsage();
        if (usage == null) return;
        int prompt = usage.getPromptTokens() != null ? usage.getPromptTokens() : 0;
        int completion = usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0;
        usageLogService.logChat("rerank", chatModel, prompt, completion);
    }
}
