package com.ragchat.retrieval;

import com.ragchat.common.VectorUtil;
import com.ragchat.embedding.EmbeddingService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class RetrievalService {

    // How many candidates each individual signal (vector, keyword)
    // contributes to the fusion pool before re-ranking. Wider than the final
    // top-K so a chunk that's mediocre on one signal but excellent on the
    // other still gets a chance to be pulled in by fusion.
    private static final int CANDIDATE_POOL_SIZE = 15;

    // Standard constant from the Reciprocal Rank Fusion literature (Cormack
    // et al., 2009). It dampens how much rank-1-vs-rank-2 differences
    // dominate the fused score - without it, being 1st instead of 2nd in one
    // list would swing the result far more than is warranted when combining
    // two different kinds of relevance signal.
    private static final int RRF_K = 60;

    private final NamedParameterJdbcTemplate jdbc;
    private final EmbeddingService embeddingService;
    private final RerankingService rerankingService;
    private final int defaultTopK;

    public RetrievalService(NamedParameterJdbcTemplate jdbc, EmbeddingService embeddingService,
                             RerankingService rerankingService,
                             @Value("${app.retrieval.top-k:5}") int defaultTopK) {
        this.jdbc = jdbc;
        this.embeddingService = embeddingService;
        this.rerankingService = rerankingService;
        this.defaultTopK = defaultTopK;
    }

    private static final String VECTOR_SQL = """
            SELECT c.id, c.document_id, d.filename, c.page_number, c.content,
                   1 - (c.embedding <=> CAST(:vector AS vector)) AS similarity
            FROM chunks c
            JOIN documents d ON d.id = c.document_id
            WHERE c.document_id IN (:documentIds)
            ORDER BY c.embedding <=> CAST(:vector AS vector)
            LIMIT :limit
            """;

    private static final String KEYWORD_SQL = """
            SELECT c.id, c.document_id, d.filename, c.page_number, c.content,
                   1 - (c.embedding <=> CAST(:vector AS vector)) AS similarity
            FROM chunks c
            JOIN documents d ON d.id = c.document_id
            WHERE c.document_id IN (:documentIds)
              AND c.content_search @@ websearch_to_tsquery('english', :question)
            ORDER BY ts_rank(c.content_search, websearch_to_tsquery('english', :question)) DESC
            LIMIT :limit
            """;

    // Hybrid search: combines pgvector cosine similarity (semantic/topical
    // matches) with Postgres full-text keyword search (exact-term matches),
    // then fuses the two rankings with Reciprocal Rank Fusion.
    //
    // Why: pure vector search under-ranks short factual/named-entity lookups
    // when the answer sits in a chunk whose embedding is diluted by
    // unrelated surrounding text - e.g. "who is amrita dahiya" scored only
    // 0.229 cosine similarity against a title-page chunk that names her,
    // because the rest of that chunk is roll numbers and degree titles
    // pulling the embedding elsewhere. A keyword search for "amrita dahiya"
    // finds that exact chunk instantly regardless of what else is in it.
    public List<RetrievedChunk> retrieveTopK(List<UUID> documentIds, String question) {
        return retrieveTopK(documentIds, question, defaultTopK);
    }

    public List<RetrievedChunk> retrieveTopK(List<UUID> documentIds, String question, int limit) {
        if (documentIds.isEmpty()) {
            return List.of();
        }

        float[] queryEmbedding = embeddingService.embedQuery(question);
        String vectorLiteral = VectorUtil.toLiteral(queryEmbedding);

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("vector", vectorLiteral)
                .addValue("documentIds", documentIds)
                .addValue("question", question)
                .addValue("limit", CANDIDATE_POOL_SIZE);

        List<RetrievedChunk> vectorResults = jdbc.query(VECTOR_SQL, params, this::mapRow);
        List<RetrievedChunk> keywordResults = jdbc.query(KEYWORD_SQL, params, this::mapRow);

        List<RetrievedChunk> fused = fuseRankings(vectorResults, keywordResults);
        return rerankingService.rerank(question, fused, limit);
    }

    private List<RetrievedChunk> fuseRankings(List<RetrievedChunk> vectorResults, List<RetrievedChunk> keywordResults) {
        Map<UUID, Double> rrfScore = new HashMap<>();
        Map<UUID, RetrievedChunk> chunkById = new HashMap<>();

        addRanking(vectorResults, rrfScore, chunkById);
        addRanking(keywordResults, rrfScore, chunkById);

        return rrfScore.entrySet().stream()
                .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed())
                .map(e -> chunkById.get(e.getKey()))
                .toList();
    }

    private void addRanking(List<RetrievedChunk> results, Map<UUID, Double> rrfScore, Map<UUID, RetrievedChunk> chunkById) {
        for (int i = 0; i < results.size(); i++) {
            RetrievedChunk chunk = results.get(i);
            int rank = i + 1;
            chunkById.put(chunk.id(), chunk);
            rrfScore.merge(chunk.id(), 1.0 / (RRF_K + rank), Double::sum);
        }
    }

    private RetrievedChunk mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new RetrievedChunk(
                (UUID) rs.getObject("id"),
                (UUID) rs.getObject("document_id"),
                rs.getString("filename"),
                rs.getInt("page_number"),
                rs.getString("content"),
                rs.getDouble("similarity")
        );
    }
}
