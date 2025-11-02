package com.dndwithai.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * Lightweight, idempotent schema adjustments executed on startup.
 * We are not using Flyway/Liquibase yet, so this ensures the enum-like
 * check constraint on log_files.category allows the new value BUG_REPORT.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DbSchemaFixes implements ApplicationRunner {

    private final DataSource dataSource;

    @Override
    public void run(ApplicationArguments args) {
        ensureBugReportCategoryAllowed();
    }

    private void ensureBugReportCategoryAllowed() {
        String lookupSql = "select conname, pg_get_constraintdef(oid) as def " +
                "from pg_constraint where conrelid = 'log_files'::regclass and contype = 'c'";
        try (Connection cn = dataSource.getConnection();
             PreparedStatement ps = cn.prepareStatement(lookupSql)) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString("conname");
                    String def = rs.getString("def");
                    if (name != null && name.startsWith("log_files_category_check")) {
                        boolean hasBug = def != null && def.contains("BUG_REPORT");
                        log.info("[DB] Found constraint {} => has BUG_REPORT: {}", name, hasBug);
                        if (!hasBug) {
                            try (Statement st = cn.createStatement()) {
                                log.info("[DB] Updating {} to include BUG_REPORT", name);
                                st.executeUpdate("ALTER TABLE log_files DROP CONSTRAINT " + name);
                                st.executeUpdate("ALTER TABLE log_files ADD CONSTRAINT log_files_category_check " +
                                        "CHECK (category in ('AGENT_PROMPTS','GEMINI_REQUEST','GEMINI_RESPONSE','SANITIZED_RESPONSE','SAVE','BUG_REPORT'))");
                                log.info("[DB] log_files_category_check updated successfully");
                            }
                        }
                        return; // done after handling the category check
                    }
                }
            }
            // If we did not find the constraint by name, try creating it safely (will fail if exists)
            try (Statement st = cn.createStatement()) {
                log.info("[DB] log_files_category_check not found; attempting to create");
                try {
                    st.executeUpdate("ALTER TABLE log_files ADD CONSTRAINT log_files_category_check " +
                            "CHECK (category in ('AGENT_PROMPTS','GEMINI_REQUEST','GEMINI_RESPONSE','SANITIZED_RESPONSE','SAVE','BUG_REPORT'))");
                    log.info("[DB] log_files_category_check created successfully");
                } catch (Exception e) {
                    log.warn("[DB] Could not create log_files_category_check (may already exist): {}", e.toString());
                }
            }
        } catch (Exception e) {
            log.warn("[DB] ensureBugReportCategoryAllowed failed: {}", e.toString());
        }
    }
}


