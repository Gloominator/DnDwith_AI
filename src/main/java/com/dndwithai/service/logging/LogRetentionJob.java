package com.dndwithai.service.logging;

import com.dndwithai.model.LogFile;
import com.dndwithai.repository.LogFileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class LogRetentionJob {

    private final LogFileRepository logFileRepository;
    private final LogStorage logStorage;

    // Run daily at 03:30 server time
    @Scheduled(cron = "0 30 3 * * *")
    public void purgeOldLogs() {
        try {
            // 30 days retention
            ZonedDateTime cutoffZ = ZonedDateTime.now(ZoneId.systemDefault()).minusDays(30);
            LocalDateTime cutoff = cutoffZ.toLocalDateTime();
            List<LogFile> old = logFileRepository.findByCreatedAtBefore(cutoff);
            int deletedFiles = 0;
            for (LogFile lf : old) {
                try { logStorage.delete(lf.getPathOrKey()); deletedFiles++; } catch (Exception ignored) {}
            }
            long deletedRows = logFileRepository.deleteByCreatedAtBefore(cutoff);
            if (deletedRows > 0 || deletedFiles > 0) {
                log.info("Log retention: deleted {} files, {} rows before {}", deletedFiles, deletedRows, cutoff);
            }
        } catch (Exception e) {
            log.warn("Log retention job failed: {}", e.toString());
        }
    }
}


