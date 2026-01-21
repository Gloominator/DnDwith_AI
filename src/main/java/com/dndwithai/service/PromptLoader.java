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
    private static final String NARRATIVE_DOCS_PATH = "docs/agents/promptsfornarrativeagent.md";
    private static final String NARRATIVE_MULTIPLAYER_DOCS_PATH = "docs/agents/promptsfornarrativeagent_multiplayer.md";
    private static final String NARRATIVE_SESSION0_MULTIPLAYER_DOCS_PATH = "docs/agents/promptsfornarrativeagent_session0_multiplayer.md";
    private static final String SCRIPT_WRITER_DOCS_PATH = "docs/agents/promptsforscriptwriteragent.md";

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

    public String loadNarrativeSystemPrompt() {
        String md = loadFirstAvailable(
                "agents/promptsfornarrativeagent.md",
                NARRATIVE_DOCS_PATH
        );
        String section = extractSection(md, "Narrative");
        return section == null || section.isBlank() ? md : section;
    }

    public String loadNarrativeMultiplayerSystemPrompt() {
        String md = loadFirstAvailable(
                "agents/promptsfornarrativeagent_multiplayer.md",
                NARRATIVE_MULTIPLAYER_DOCS_PATH
        );
        String section = extractSection(md, "Narrative");
        return section == null || section.isBlank() ? md : section;
    }

    public String loadNarrativeSessionZeroPrompt() {
        String md = loadFirstAvailable(
                "agents/promptsfornarrativeagent.md",
                NARRATIVE_DOCS_PATH
        );
        String section = extractSection(md, "Session0");
        return section == null || section.isBlank() ? md : section;
    }

    /**
     * Load the multiplayer Session 0 prompt for guests joining a game.
     * This prompt helps guests adapt their existing character to the host's adventure.
     */
    public String loadNarrativeSession0MultiplayerPrompt() {
        String md = loadFirstAvailable(
                "agents/promptsfornarrativeagent_session0_multiplayer.md",
                NARRATIVE_SESSION0_MULTIPLAYER_DOCS_PATH
        );
        String section = extractSection(md, "Session0Multiplayer");
        return section == null || section.isBlank() ? md : section;
    }

    public String loadNarrativeNewCampaignBlockOrDefault(String fallback) {
        String md = loadFirstAvailable(
                "agents/promptsfornarrativeagent.md",
                NARRATIVE_DOCS_PATH
        );
        String section = extractSection(md, "NewCampaignBlock");
        return section == null || section.isBlank() ? fallback : section;
    }

    public String loadScriptWriterSystemPrompt() {
        return loadFirstAvailable(
                "agents/promptsforscriptwriteragent.md",
                SCRIPT_WRITER_DOCS_PATH
        );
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

    private String extractSection(String markdown, String header) {
        if (markdown == null || markdown.isBlank()) return null;
        String[] lines = markdown.split("\r?\n");
        String target = "## " + header;
        boolean in = false;
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            if (!in) {
                if (line.trim().equalsIgnoreCase(target)) {
                    in = true;
                }
                continue;
            }
            if (line.startsWith("## ")) {
                break;
            }
            out.append(line).append("\n");
        }
        String s = out.toString().trim();
        return s.isEmpty() ? null : s;
    }
}


