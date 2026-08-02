package com.ragchat.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragchat.conversation.ConversationService;
import com.ragchat.conversation.ConversationTurn;
import com.ragchat.retrieval.RetrievalService;
import com.ragchat.retrieval.RetrievedChunk;
import com.ragchat.usage.UsageLogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
public class ChatService {

    static final String NOT_FOUND_ANSWER = "I couldn't find this in the document.";

    // Below this cosine similarity, none of the retrieved chunks are
    // actually relevant to the question - calling the LLM anyway just
    // invites it to pattern-match on irrelevant context and hallucinate an
    // answer.
    //
    // Tuned down from 0.3 after real testing showed it was too strict for
    // short factual/named-entity lookups: "who is amrita dahiya" only
    // scored 0.229 against the title-page chunk that actually names her as
    // Faculty Mentor, because that chunk's embedding also carries a lot of
    // unrelated boilerplate (roll number, degree title, company name)
    // diluting the match. Meanwhile genuinely off-topic questions on the
    // same corpus ("what is the capital of France?") scored ~0.03-0.15. 0.2
    // sits above that off-topic ceiling with real margin, while still
    // admitting the diluted-but-correct case above. Hybrid search
    // (RetrievalService) attacks this same weakness from the retrieval side.
    private static final double SIMILARITY_THRESHOLD = 0.2;
    private static final Duration CACHE_TTL = Duration.ofHours(1);
    private static final Pattern PAGE_MENTION = Pattern.compile("page\\s+(\\d+)", Pattern.CASE_INSENSITIVE);

    private final RetrievalService retrievalService;
    private final ChatClient chatClient;
    private final StringRedisTemplate redisTemplate;
    private final UsageLogService usageLogService;
    private final ConversationService conversationService;
    private final ObjectMapper objectMapper;
    private final String chatModel;

    public ChatService(RetrievalService retrievalService, ChatClient.Builder chatClientBuilder,
                        StringRedisTemplate redisTemplate, UsageLogService usageLogService,
                        ConversationService conversationService,
                        @Value("${spring.ai.openai.chat.options.model}") String chatModel) {
        this.retrievalService = retrievalService;
        this.chatClient = chatClientBuilder.build();
        this.redisTemplate = redisTemplate;
        this.usageLogService = usageLogService;
        this.conversationService = conversationService;
        // Constructed directly rather than injected - a default ObjectMapper
        // bean isn't guaranteed to be registered depending on which Boot
        // starters are on the classpath, and this service doesn't need any
        // custom (de)serialization behavior beyond the defaults anyway.
        this.objectMapper = new ObjectMapper();
        this.chatModel = chatModel;
    }

    // Stateless single-question path (Phase 2's /ask). documentIds is a
    // single ID for a per-document question, or every ready document in a
    // collection for Phase 4's cross-document question.
    public AskResult ask(List<UUID> documentIds, String question) {
        String cacheKey = buildCacheKey(documentIds, question);
        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null) {
            try {
                return objectMapper.readValue(cached, AskResult.class);
            } catch (Exception e) {
                log.warn("Failed to deserialize cached answer for {}, recomputing", cacheKey, e);
            }
        }

        AskResult result = answerQuestion(documentIds, question);

        try {
            // Cache "not found" answers too - a repeated out-of-scope
            // question shouldn't re-run retrieval + embedding every time.
            redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(result), CACHE_TTL);
        } catch (Exception e) {
            log.warn("Failed to cache answer for {}", cacheKey, e);
        }
        return result;
    }

    // Stateful multi-turn path (Phase 3's /chat). Rewrites the incoming
    // question into a standalone one using prior turns in this session
    // before running the same retrieval + answer logic as `ask`, so a vague
    // follow-up ("what about that?") still retrieves the right chunks.
    public ChatResult chat(String sessionId, List<UUID> documentIds, String question) {
        List<ConversationTurn> history = conversationService.getHistory(sessionId);
        String standaloneQuestion = history.isEmpty() ? question : rewriteStandaloneQuestion(history, question);

        AskResult result = ask(documentIds, standaloneQuestion);
        conversationService.appendTurn(sessionId, new ConversationTurn(question, result.answer()));

        return ChatResult.from(result, standaloneQuestion);
    }

    private String rewriteStandaloneQuestion(List<ConversationTurn> history, String followUp) {
        String transcript = history.stream()
                .map(t -> "User: " + t.question() + "\nAssistant: " + t.answer())
                .collect(Collectors.joining("\n\n"));

        String prompt = """
                Given the conversation history and a follow-up question, rewrite the follow-up into a standalone question that includes all context needed to understand it without the history. If it is already standalone, return it unchanged. Respond with ONLY the rewritten question - no explanation, no quotes.

                Conversation history:
                %s

                Follow-up question: %s

                Standalone question:""".formatted(transcript, followUp);

        ChatClient.CallResponseSpec callSpec = chatClient.prompt(prompt).call();
        String rewritten = callSpec.content();
        logUsage("rewrite", callSpec.chatResponse());
        String trimmed = rewritten != null ? rewritten.trim() : "";
        return trimmed.isEmpty() ? followUp : trimmed;
    }

    private String buildCacheKey(List<UUID> documentIds, String question) {
        // Hash the question (and the sorted scope) so cache keys stay a
        // fixed, safe length regardless of question length/formatting or
        // how many documents a collection query spans.
        String scope = documentIds.stream().map(UUID::toString).sorted().collect(Collectors.joining(","));
        String raw = scope + "::" + question.trim().toLowerCase();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format("%02x", b));
            return "ask:" + hex;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private AskResult answerQuestion(List<UUID> documentIds, String question) {
        List<RetrievedChunk> chunks = retrievalService.retrieveTopK(documentIds, question);

        double topSimilarity = chunks.stream().mapToDouble(RetrievedChunk::similarity).max().orElse(0);
        if (topSimilarity < SIMILARITY_THRESHOLD) {
            log.info("No-answer guardrail triggered for {} (top similarity {} < {})", documentIds, topSimilarity, SIMILARITY_THRESHOLD);
            return new AskResult(NOT_FOUND_ANSWER, List.of(), List.of());
        }

        // Multiple distinct source documents (collection queries) means the
        // model needs the filename to tell sources apart, not just a page
        // number that could collide across files.
        boolean multipleSources = chunks.stream().map(RetrievedChunk::documentId).distinct().count() > 1;

        String context = chunks.stream()
                .map(c -> "[" + (multipleSources ? c.filename() + ", " : "") + "Page " + c.pageNumber() + "]\n" + c.content())
                .collect(Collectors.joining("\n\n---\n\n"));

        String sourceHint = multipleSources ? " document and" : "";
        String prompt = """
                You are answering a question using ONLY the document excerpts below. Each excerpt is labeled with its source%s page number. You will also suggest a few relevant follow-up questions.

                Rules:
                - Answer strictly from the excerpts. Do not use outside knowledge and do not guess.
                - If the excerpts do not contain enough information to answer, use the exact not-found message and return no follow-up questions.
                - When you do answer, mention the%s page number(s) your answer draws from, e.g. "(page 3)".
                - If the answer draws on more than one source, synthesize them into one coherent answer rather than answering from only one and ignoring the rest.
                - Follow-up questions must be answerable from this same document - do not suggest questions that stray outside what the excerpts cover.

                Excerpts:
                %s

                Question: %s""".formatted(sourceHint, sourceHint, context, question);

        ResponseEntity<ChatResponse, StructuredAnswer> responseEntity = chatClient.prompt(prompt)
                .call()
                .responseEntity(StructuredAnswer.class);
        logUsage(documentIds.stream().map(UUID::toString).collect(Collectors.joining(",")), responseEntity.response());

        String answer = responseEntity.entity().answer();

        // The similarity guardrail only rules out obviously off-topic
        // questions - a question can still clear it (some chunk is
        // topically close) while genuinely not being answerable, in which
        // case the model correctly returns NOT_FOUND_ANSWER itself. That
        // must never carry citations or follow-ups, regardless of what the
        // model put in those fields.
        if (NOT_FOUND_ANSWER.equals(answer.trim())) {
            return new AskResult(answer, List.of(), List.of());
        }

        // The model was fed every retrieved chunk as context, but usually
        // only draws on a couple of them - showing all as "citations"
        // implies the answer used context it never actually referenced.
        // Narrow citations down to the page numbers the answer's own prose
        // mentions, and only fall back to the full retrieved set if it
        // didn't mention any (e.g. it ignored the "(page N)" instruction).
        Set<Integer> citedPages = new HashSet<>();
        Matcher matcher = PAGE_MENTION.matcher(answer);
        while (matcher.find()) {
            citedPages.add(Integer.parseInt(matcher.group(1)));
        }
        List<RetrievedChunk> citedChunks = citedPages.isEmpty()
                ? chunks
                : chunks.stream().filter(c -> citedPages.contains(c.pageNumber())).toList();

        List<Citation> citations = citedChunks.stream()
                .map(c -> new Citation(c.documentId(), c.filename(), c.pageNumber(),
                        c.content().length() > 200 ? c.content().substring(0, 200) + "..." : c.content()))
                .toList();

        List<String> followUps = responseEntity.entity().followUpQuestions();
        return new AskResult(answer, citations, followUps != null ? followUps : List.of());
    }

    private void logUsage(String context, ChatResponse response) {
        if (response == null || response.getMetadata() == null) return;
        Usage usage = response.getMetadata().getUsage();
        if (usage == null) return;
        int prompt = usage.getPromptTokens() != null ? usage.getPromptTokens() : 0;
        int completion = usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0;
        usageLogService.logChat(context, chatModel, prompt, completion);
    }
}
