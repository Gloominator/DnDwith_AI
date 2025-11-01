package com.dndwithai.service.logging;

import java.io.InputStream;

public interface LogStorage {

    /**
     * Writes content to a path under a per-user subdirectory and returns a path/key suitable for later retrieval.
     * relativeSubdir example: YYYY-MM-DD
     */
    String write(String username, String relativeSubdir, String fileName, String content) throws Exception;

    /**
     * Open stream for reading previously stored content by pathOrKey returned from write().
     */
    InputStream open(String pathOrKey) throws Exception;

    /** Delete previously stored content if exists. */
    void delete(String pathOrKey) throws Exception;
}


