-- URL-sourced documents have no file on disk, and carry the source URL
-- instead of a storage_path.
ALTER TABLE documents
    ALTER COLUMN storage_path DROP NOT NULL,
    ADD COLUMN source_type TEXT NOT NULL DEFAULT 'pdf',
    ADD COLUMN source_url TEXT;
