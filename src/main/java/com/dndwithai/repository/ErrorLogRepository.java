package com.dndwithai.repository;

import com.dndwithai.model.ErrorLog;
import com.dndwithai.model.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface ErrorLogRepository extends JpaRepository<ErrorLog, Long> {

    // Find errors by user
    List<ErrorLog> findByUserOrderByCreatedAtDesc(User user);

    // Find errors by session
    List<ErrorLog> findBySessionIdOrderByCreatedAtDesc(String sessionId);

    // Find recent errors (for monitoring)
    @Query("SELECT e FROM ErrorLog e ORDER BY e.createdAt DESC")
    Page<ErrorLog> findRecentErrors(Pageable pageable);

    // Find errors by time range
    @Query("SELECT e FROM ErrorLog e WHERE e.createdAt BETWEEN :startTime AND :endTime ORDER BY e.createdAt DESC")
    List<ErrorLog> findErrorsByTimeRange(@Param("startTime") LocalDateTime startTime,
                                       @Param("endTime") LocalDateTime endTime);

    // Find errors by type
    List<ErrorLog> findByErrorTypeOrderByCreatedAtDesc(String errorType);

    // Find errors by endpoint
    List<ErrorLog> findByEndpointOrderByCreatedAtDesc(String endpoint);

    // Count errors in last N hours
    @Query("SELECT COUNT(e) FROM ErrorLog e WHERE e.createdAt >= :since")
    long countErrorsSince(@Param("since") LocalDateTime since);

    // Find errors by HTTP status
    List<ErrorLog> findByHttpStatusOrderByCreatedAtDesc(Integer httpStatus);

    // Clean up old logs
    @Query("DELETE FROM ErrorLog e WHERE e.createdAt < :cutoffDate")
    void deleteOldLogs(@Param("cutoffDate") LocalDateTime cutoffDate);
}