package com.dndwithai.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Service
@Slf4j
@RequiredArgsConstructor
public class PromptLoader {

    private static final String EDITOR_DOCS_PATH = "docs/agents/promptsforeditoragent.md";
    private static final String CREATOR_DOCS_PATH = "docs/agents/promptsforcreatoragent.md";
    private static final String EDITOR_ZERO_PATH = "docs/agents/promptsforeditoragent_zerotemp.md";
    private static final String CREATOR_ZERO_PATH = "docs/agents/promptsforcreatoragent_zerotemp.md";

    public String loadEditorSystemPrompt() {
        return loadFirstAvailable(
                "agents/promptsforeditoragent.md",
                EDITOR_DOCS_PATH
        );
    }

    public String loadCreatorSystemPrompt() {
        return loadFirstAvailable(
                "agents/promptsforcreatoragent.md",
                CREATOR_DOCS_PATH
        );
    }

    public String loadEditorZeroTempPromptOrDefault(String fallback) {
        String s = loadFirstAvailable("agents/promptsforeditoragent_zerotemp.md", EDITOR_ZERO_PATH);
        return s == null || s.isBlank() ? fallback : s;
    }

    public String loadCreatorZeroTempPromptOrDefault(String fallback) {
        String s = loadFirstAvailable("agents/promptsforcreatoragent_zerotemp.md", CREATOR_ZERO_PATH);
        return s == null || s.isBlank() ? fallback : s;
    }

    private String loadFirstAvailable(String classpath, String filesystem) {
        String cp = readClasspath(classpath);
        if (cp != null && !cp.isBlank()) return cp;
        String fs = readFilesystem(filesystem);
        if (fs != null && !fs.isBlank()) return fs;
        log.warn("Prompt not found in classpath '{}' nor filesystem '{}'", classpath, filesystem);
        return "";
    }

    private String readClasspath(String path) {
        try {
            ClassPathResource res = new ClassPathResource(path);
            if (!res.exists()) return null;
            try (var is = res.getInputStream()) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            return null;
        }
    }

    private String readFilesystem(String path) {
        try {
            Path p = Paths.get(path);
            if (!Files.exists(p)) return null;
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }
}


