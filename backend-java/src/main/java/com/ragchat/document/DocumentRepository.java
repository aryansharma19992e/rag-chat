package com.ragchat.document;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface DocumentRepository extends JpaRepository<Document, UUID> {
    List<Document> findAllByOrderByUploadedAtDesc();

    List<Document> findByCollectionId(UUID collectionId);

    List<Document> findByCollectionIdAndStatus(UUID collectionId, String status);

    long countByCollectionId(UUID collectionId);
}
