package com.ragchat.document;

import com.ragchat.chat.AskResult;
import com.ragchat.chat.ChatResult;
import com.ragchat.chat.ChatService;
import com.ragchat.common.BadRequestException;
import com.ragchat.common.NotFoundException;
import com.ragchat.document.dto.*;
import com.ragchat.storage.StorageService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/documents")
@RequiredArgsConstructor
public class DocumentsController {

    private static final long MAX_FILE_SIZE_BYTES = 25L * 1024 * 1024; // 25MB - generous for a text-heavy PDF, not unbounded

    private final DocumentsService documentsService;
    private final ChatService chatService;
    private final StorageService storageService;

    @GetMapping
    public List<DocumentSummaryDto> list() {
        return documentsService.list();
    }

    @PostMapping("/upload")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file) {
        validatePdf(file);
        Document document = documentsService.createAndProcess(readBytes(file), file.getOriginalFilename(), null);
        return Map.of(
                "id", document.getId(),
                "filename", document.getFilename(),
                "status", document.getStatus(),
                "uploadedAt", document.getUploadedAt()
        );
    }

    @PostMapping("/upload-url")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> uploadUrl(@Valid @RequestBody UploadUrlDto dto) {
        Document document = documentsService.createAndProcessUrl(dto.url(), null);
        return Map.of(
                "id", document.getId(),
                "filename", document.getFilename(),
                "status", document.getStatus(),
                "uploadedAt", document.getUploadedAt()
        );
    }

    @GetMapping("/{id}/status")
    public DocumentStatusDto status(@PathVariable UUID id) {
        return documentsService.getStatus(id)
                .orElseThrow(() -> new NotFoundException("Document " + id + " not found"));
    }

    // Streams the original PDF bytes back so the frontend's react-pdf viewer
    // can render it directly from this URL.
    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable UUID id) {
        Document document = documentsService.findById(id)
                .orElseThrow(() -> new NotFoundException("Document " + id + " not found"));
        if (document.getStoragePath() == null) {
            throw new NotFoundException("Document " + id + " has no stored file (URL-sourced)");
        }
        byte[] bytes = storageService.read(document.getStoragePath());
        String encodedName = URLEncoder.encode(document.getFilename(), StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + encodedName + "\"")
                .body(bytes);
    }

    @PostMapping("/{id}/ask")
    public AskResult ask(@PathVariable UUID id, @Valid @RequestBody AskQuestionDto dto) {
        Document document = assertReady(id);
        return chatService.ask(List.of(document.getId()), dto.question());
    }

    @PostMapping("/{id}/chat")
    public ChatResult chat(@PathVariable UUID id, @Valid @RequestBody ChatMessageDto dto) {
        Document document = assertReady(id);
        return chatService.chat(dto.sessionId(), List.of(document.getId()), dto.question());
    }

    private Document assertReady(UUID id) {
        Document document = documentsService.findById(id)
                .orElseThrow(() -> new NotFoundException("Document " + id + " not found"));
        if (!DocumentStatus.READY.value().equals(document.getStatus())) {
            throw new BadRequestException("Document is not ready yet (status: " + document.getStatus() + ")");
        }
        return document;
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

    private byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (Exception e) {
            throw new BadRequestException("Failed to read uploaded file");
        }
    }
}
