package com.dndwithai.service.logging;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Service
@Slf4j
@RequiredArgsConstructor
public class FileSystemLogStorage implements LogStorage {

    @Value("${logging.dir:logs}")
    private String baseDir;

    @Override
    public String write(String username, String relativeSubdir, String fileName, String content) throws Exception {
        String safeUser = (username == null || username.isBlank()) ? "_unknown_user" : username;
        Path root = Paths.get(baseDir);
        if (!Files.exists(root)) {
            Files.createDirectories(root);
        }
        Path userDir = root.resolve(safeUser);
        if (!Files.exists(userDir)) {
            Files.createDirectories(userDir);
        }
        Path sub = (relativeSubdir == null || relativeSubdir.isBlank()) ? userDir : userDir.resolve(relativeSubdir);
        if (!Files.exists(sub)) {
            Files.createDirectories(sub);
        }
        Path out = sub.resolve(fileName);
        Files.writeString(out, content == null ? "" : content);
        return root.relativize(out).toString().replace('\\', '/');
    }

    @Override
    public InputStream open(String pathOrKey) throws Exception {
        Path path = Paths.get(baseDir).resolve(pathOrKey);
        return Files.newInputStream(path);
    }

    @Override
    public void delete(String pathOrKey) throws Exception {
        Path path = Paths.get(baseDir).resolve(pathOrKey);
        try {
            Files.deleteIfExists(path);
        } catch (Exception e) {
            log.warn("Failed to delete log file {}: {}", path, e.toString());
        }
    }
}


