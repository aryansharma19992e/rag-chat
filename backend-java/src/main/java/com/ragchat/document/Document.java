package com.ragchat.document;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "documents")
@Getter
@Setter
@NoArgsConstructor
public class Document {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String filename;

    // Null for URL-sourced documents - there's no file on disk for them.
    @Column(name = "storage_path")
    private String storagePath;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt = Instant.now();

    @Column(nullable = false)
    private String status = DocumentStatus.PROCESSING.value();

    @Column(name = "page_count")
    private Integer pageCount;

    @Column(name = "error_reason")
    private String errorReason;

    @Column(name = "collection_id")
    private UUID collectionId;

    @Column(name = "source_type", nullable = false)
    private String sourceType = DocumentSourceType.PDF.value();

    // Only set for URL-sourced documents.
    @Column(name = "source_url")
    private String sourceUrl;

    public Document(String filename, String storagePath, UUID collectionId) {
        this.filename = filename;
        this.storagePath = storagePath;
        this.collectionId = collectionId;
        this.sourceType = DocumentSourceType.PDF.value();
        this.status = DocumentStatus.PROCESSING.value();
    }

    // filename starts out as the URL itself and is overwritten with the
    // page's actual title once ingestion successfully fetches it.
    public Document(String url, UUID collectionId) {
        this.filename = url;
        this.sourceUrl = url;
        this.collectionId = collectionId;
        this.sourceType = DocumentSourceType.URL.value();
        this.status = DocumentStatus.PROCESSING.value();
    }
}
