package com.ragchat.document;

import com.ragchat.chunking.ChunkRow;
import com.ragchat.chunking.ChunkingService;
import com.ragchat.common.TokenizerUtil;
import com.ragchat.common.VectorUtil;
import com.ragchat.document.dto.DocumentStatusDto;
import com.ragchat.document.dto.DocumentSummaryDto;
import com.ragchat.embedding.EmbeddingService;
import com.ragchat.pdf.ParsedPdf;
import com.ragchat.pdf.PdfParsingService;
import com.ragchat.storage.StorageService;
import com.ragchat.usage.UsageLogService;
import com.ragchat.web.ParsedWebPage;
import com.ragchat.web.UrlParsingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentsService {

    // Rows per multi-row INSERT. Keeps parameter counts well under
    // Postgres's limit and bounds how much a single failed batch has to redo.
    private static final int INSERT_BATCH_SIZE = 200;

    private final DocumentRepository documentRepository;
    private final StorageService storageService;
    private final PdfParsingService pdfParsingService;
    private final UrlParsingService urlParsingService;
    private final ChunkingService chunkingService;
    private final EmbeddingService embeddingService;
    private final UsageLogService usageLogService;
    private final NamedParameterJdbcTemplate jdbc;

    @Value("${spring.ai.openai.embedding.options.model}")
    private String embeddingModel;

    public Document createAndProcess(byte[] fileBytes, String originalFilename, UUID collectionId) {
        String storagePath = storageService.save(fileBytes, originalFilename);

        Document document = new Document(originalFilename, storagePath, collectionId);
        document = documentRepository.save(document);

        // Deliberately not awaited: the HTTP response returns immediately
        // with status "processing", and the client polls GET
        // /documents/:id/status. Failures are caught and persisted onto the
        // row (not thrown) since there's no request left to throw into by
        // the time they occur.
        processDocumentAsync(document.getId(), fileBytes);

        return document;
    }

    @Async("ingestionExecutor")
    public void processDocumentAsync(UUID documentId, byte[] fileBytes) {
        try {
            ParsedPdf parsed = pdfParsingService.parse(fileBytes);
            List<ChunkRow> chunks = chunkingService.chunkPages(parsed.pages());

            if (chunks.isEmpty()) {
                markFailed(documentId, parsed.pageCount(),
                        "No extractable text found (pages may be scanned images with no text layer)");
                return;
            }

            embedAndStoreChunks(documentId, chunks);

            Document doc = documentRepository.findById(documentId).orElseThrow();
            doc.setStatus(DocumentStatus.READY.value());
            doc.setPageCount(parsed.pageCount());
            documentRepository.save(doc);
        } catch (Exception e) {
            log.error("Failed to process document {}", documentId, e);
            markFailed(documentId, e);
        }
    }

    public Document createAndProcessUrl(String url, UUID collectionId) {
        Document document = new Document(url, collectionId);
        document = documentRepository.save(document);

        processUrlDocumentAsync(document.getId(), url);

        return document;
    }

    @Async("ingestionExecutor")
    public void processUrlDocumentAsync(UUID documentId, String url) {
        try {
            ParsedWebPage parsed = urlParsingService.parse(url);
            List<ChunkRow> chunks = chunkingService.chunkPages(parsed.pages());

            if (chunks.isEmpty()) {
                markFailed(documentId, 1, "No extractable text found at this URL");
                return;
            }

            embedAndStoreChunks(documentId, chunks);

            Document doc = documentRepository.findById(documentId).orElseThrow();
            doc.setStatus(DocumentStatus.READY.value());
            doc.setPageCount(1);
            doc.setFilename(parsed.title());
            documentRepository.save(doc);
        } catch (Exception e) {
            log.error("Failed to process URL document {}", documentId, e);
            markFailed(documentId, e);
        }
    }

    private void embedAndStoreChunks(UUID documentId, List<ChunkRow> chunks) {
        int totalTokens = chunks.stream().mapToInt(c -> TokenizerUtil.countTokens(c.content())).sum();
        usageLogService.logEmbedding(documentId.toString(), embeddingModel, totalTokens);

        List<float[]> vectors = embeddingService.embedTexts(chunks.stream().map(ChunkRow::content).toList());
        insertChunks(documentId, chunks, vectors);
    }

    private void markFailed(UUID documentId, Integer pageCount, String reason) {
        documentRepository.findById(documentId).ifPresent(doc -> {
            doc.setStatus(DocumentStatus.FAILED.value());
            doc.setPageCount(pageCount);
            doc.setErrorReason(reason);
            documentRepository.save(doc);
        });
    }

    private void markFailed(UUID documentId, Exception e) {
        String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        documentRepository.findById(documentId).ifPresent(doc -> {
            doc.setStatus(DocumentStatus.FAILED.value());
            doc.setErrorReason(message.length() > 500 ? message.substring(0, 500) : message);
            documentRepository.save(doc);
        });
    }

    // Raw SQL because the embedding column has no native Hibernate type -
    // same reasoning as the Node backend's Prisma.$executeRaw usage.
    @Transactional
    protected void insertChunks(UUID documentId, List<ChunkRow> chunks, List<float[]> vectors) {
        for (int start = 0; start < chunks.size(); start += INSERT_BATCH_SIZE) {
            int end = Math.min(start + INSERT_BATCH_SIZE, chunks.size());
            List<ChunkRow> batch = chunks.subList(start, end);
            List<float[]> batchVectors = vectors.subList(start, end);

            MapSqlParameterSource[] params = new MapSqlParameterSource[batch.size()];
            for (int i = 0; i < batch.size(); i++) {
                ChunkRow chunk = batch.get(i);
                params[i] = new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID())
                        .addValue("documentId", documentId)
                        .addValue("pageNumber", chunk.pageNumber())
                        .addValue("chunkIndex", chunk.chunkIndex())
                        .addValue("content", chunk.content())
                        .addValue("embedding", VectorUtil.toLiteral(batchVectors.get(i)));
            }

            jdbc.batchUpdate("""
                    INSERT INTO chunks (id, document_id, page_number, chunk_index, content, embedding)
                    VALUES (:id, :documentId, :pageNumber, :chunkIndex, :content, CAST(:embedding AS vector))
                    """, params);
        }
    }

    public Optional<DocumentStatusDto> getStatus(UUID id) {
        return documentRepository.findById(id).map(d -> new DocumentStatusDto(
                d.getId(), d.getFilename(), d.getStatus(), d.getPageCount(), d.getErrorReason(), d.getUploadedAt(),
                d.getSourceType(), d.getSourceUrl()));
    }

    public List<DocumentSummaryDto> list() {
        return documentRepository.findAllByOrderByUploadedAtDesc().stream()
                .map(d -> new DocumentSummaryDto(
                        d.getId(), d.getFilename(), d.getStatus(), d.getPageCount(), d.getUploadedAt(),
                        d.getCollectionId(), d.getSourceType(), d.getSourceUrl()))
                .toList();
    }

    public Optional<Document> findById(UUID id) {
        return documentRepository.findById(id);
    }
}
