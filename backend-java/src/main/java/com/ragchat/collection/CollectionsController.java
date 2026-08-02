package com.ragchat.collection;

import com.ragchat.chat.AskResult;
import com.ragchat.chat.ChatResult;
import com.ragchat.chat.ChatService;
import com.ragchat.collection.dto.CollectionDetailDto;
import com.ragchat.collection.dto.CollectionSummaryDto;
import com.ragchat.collection.dto.CreateCollectionDto;
import com.ragchat.common.BadRequestException;
import com.ragchat.common.NotFoundException;
import com.ragchat.document.Document;
import com.ragchat.document.DocumentsService;
import com.ragchat.document.dto.AskQuestionDto;
import com.ragchat.document.dto.ChatMessageDto;
import com.ragchat.document.dto.UploadUrlDto;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/collections")
@RequiredArgsConstructor
public class CollectionsController {

    private static final long MAX_FILE_SIZE_BYTES = 25L * 1024 * 1024;

    private final CollectionsService collectionsService;
    private final DocumentsService documentsService;
    private final ChatService chatService;

    @PostMapping
    public Collection create(@Valid @RequestBody CreateCollectionDto dto) {
        return collectionsService.create(dto.name());
    }

    @GetMapping
    public List<CollectionSummaryDto> list() {
        return collectionsService.list();
    }

    @GetMapping("/{id}")
    public CollectionDetailDto get(@PathVariable UUID id) {
        return collectionsService.findById(id)
                .orElseThrow(() -> new NotFoundException("Collection " + id + " not found"));
    }

    @PostMapping("/{id}/upload")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> upload(@PathVariable UUID id, @RequestParam("file") MultipartFile file) {
        if (!collectionsService.exists(id)) {
            throw new NotFoundException("Collection " + id + " not found");
        }
        validatePdf(file);

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception e) {
            throw new BadRequestException("Failed to read uploaded file");
        }

        Document document = documentsService.createAndProcess(bytes, file.getOriginalFilename(), id);
        return Map.of(
                "id", document.getId(),
                "filename", document.getFilename(),
                "status", document.getStatus(),
                "uploadedAt", document.getUploadedAt()
        );
    }

    @PostMapping("/{id}/upload-url")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> uploadUrl(@PathVariable UUID id, @Valid @RequestBody UploadUrlDto dto) {
        if (!collectionsService.exists(id)) {
            throw new NotFoundException("Collection " + id + " not found");
        }

        Document document = documentsService.createAndProcessUrl(dto.url(), id);
        return Map.of(
                "id", document.getId(),
                "filename", document.getFilename(),
                "status", document.getStatus(),
                "uploadedAt", document.getUploadedAt()
        );
    }

    @PostMapping("/{id}/ask")
    public AskResult ask(@PathVariable UUID id, @Valid @RequestBody AskQuestionDto dto) {
        List<UUID> documentIds = assertReadyDocuments(id);
        return chatService.ask(documentIds, dto.question());
    }

    @PostMapping("/{id}/chat")
    public ChatResult chat(@PathVariable UUID id, @Valid @RequestBody ChatMessageDto dto) {
        List<UUID> documentIds = assertReadyDocuments(id);
        return chatService.chat(dto.sessionId(), documentIds, dto.question());
    }

    private List<UUID> assertReadyDocuments(UUID collectionId) {
        if (!collectionsService.exists(collectionId)) {
            throw new NotFoundException("Collection " + collectionId + " not found");
        }
        List<UUID> documentIds = collectionsService.getReadyDocumentIds(collectionId);
        if (documentIds.isEmpty()) {
            throw new BadRequestException("Collection has no ready documents yet");
        }
        return documentIds;
    }

    private void validatePdf(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("A PDF file is required");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new BadRequestException("Uploaded file exceeds the maximum allowed size");
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.equals(MediaType.APPLICATION_PDF_VALUE)) {
            throw new BadRequestException("Only PDF files are accepted");
        }
    }
}
