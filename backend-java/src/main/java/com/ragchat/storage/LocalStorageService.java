package com.ragchat.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

@Service
public class LocalStorageService implements StorageService {

    private final Path uploadDir;

    public LocalStorageService(@Value("${app.upload-dir}") String uploadDir) {
        this.uploadDir = Path.of(uploadDir).toAbsolutePath().normalize();
    }

    @Override
    public String save(byte[] content, String originalFilename) {
        try {
            Files.createDirectories(uploadDir);
            String extension = originalFilename.contains(".")
                    ? originalFilename.substring(originalFilename.lastIndexOf('.'))
                    : "";
            // Random filename avoids collisions/overwrites when two uploads
            // share a name.
            String storedName = UUID.randomUUID() + extension;
            Files.write(uploadDir.resolve(storedName), content);
            return storedName;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public byte[] read(String storagePath) {
        try {
            return Files.readAllBytes(uploadDir.resolve(storagePath));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
