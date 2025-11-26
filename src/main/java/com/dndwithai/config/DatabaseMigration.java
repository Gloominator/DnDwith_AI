package com.dndwithai.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * One-time database migrations that run on startup.
 * These are idempotent - safe to run multiple times.
 */
@Configuration
public class DatabaseMigration {

    private static final Logger log = LoggerFactory.getLogger(DatabaseMigration.class);

    @Bean
    public ApplicationRunner migratePlayerCardColumns(JdbcTemplate jdbcTemplate) {
        return args -> {
            log.info("Checking player_cards column types...");
            
            String[] columnsToMigrate = {"hp_log", "currency_log", "charges_log", "consumables_log", "exp_log"};
            
            for (String column : columnsToMigrate) {
                try {
                    // Check current column type
                    String sql = """
                        SELECT data_type 
                        FROM information_schema.columns 
                        WHERE table_name = 'player_cards' AND column_name = ?
                        """;
                    
                    String dataType = jdbcTemplate.queryForObject(sql, String.class, column);
                    
                    if (dataType != null && !"text".equalsIgnoreCase(dataType)) {
                        log.info("Migrating column {} from {} to TEXT", column, dataType);
                        jdbcTemplate.execute("ALTER TABLE player_cards ALTER COLUMN " + column + " TYPE TEXT");
                        log.info("Successfully migrated column {}", column);
                    } else {
                        log.debug("Column {} is already TEXT, skipping", column);
                    }
                } catch (Exception e) {
                    log.warn("Could not migrate column {}: {}", column, e.getMessage());
                }
            }
            
            log.info("Database migration check complete");
        };
    }
}

