package com.ragchat.collection;

import com.ragchat.collection.dto.CollectionDetailDto;
import com.ragchat.collection.dto.CollectionSummaryDto;
import com.ragchat.document.Document;
import com.ragchat.document.DocumentRepository;
import com.ragchat.document.DocumentStatus;
import com.ragchat.document.dto.DocumentSummaryDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CollectionsService {

    private final CollectionRepository collectionRepository;
    private final DocumentRepository documentRepository;

    public Collection create(String name) {
        return collectionRepository.save(new Collection(name));
    }

    public List<CollectionSummaryDto> list() {
        return collectionRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(c -> new CollectionSummaryDto(c.getId(), c.getName(), c.getCreatedAt(),
                        documentRepository.countByCollectionId(c.getId())))
                .toList();
    }

    public Optional<CollectionDetailDto> findById(UUID id) {
        return collectionRepository.findById(id).map(c -> {
            List<DocumentSummaryDto> documents = documentRepository.findByCollectionId(id).stream()
                    .map(d -> new DocumentSummaryDto(d.getId(), d.getFilename(), d.getStatus(), d.getPageCount(),
                            d.getUploadedAt(), d.getCollectionId(), d.getSourceType(), d.getSourceUrl()))
                    .toList();
            return new CollectionDetailDto(c.getId(), c.getName(), c.getCreatedAt(), documents);
        });
    }

    public boolean exists(UUID id) {
        return collectionRepository.existsById(id);
    }

    // Only documents that finished ingesting are safe to retrieve against -
    // a "processing" document has no chunks yet, and scanning it would just
    // waste a query.
    public List<UUID> getReadyDocumentIds(UUID collectionId) {
        return documentRepository.findByCollectionIdAndStatus(collectionId, DocumentStatus.READY.value())
                .stream().map(Document::getId).toList();
    }
}
