package com.ragchat.storage;

// Interface so the rest of the app depends on a contract, not on "files live
// on local disk". Swapping to S3 later means adding an S3StorageService and
// changing one Spring bean wiring - no other code changes.
public interface StorageService {
    String save(byte[] content, String originalFilename);

    byte[] read(String storagePath);
}
