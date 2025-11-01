package com.dndwithai.repository;

import com.dndwithai.model.LogFile;
import com.dndwithai.model.LogFile.LogCategory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.List;

public interface LogFileRepository extends JpaRepository<LogFile, Long> {

    Page<LogFile> findByUsernameOrderByCreatedAtDesc(String username, Pageable pageable);

    Page<LogFile> findByUsernameAndCategoryOrderByCreatedAtDesc(String username, LogCategory category, Pageable pageable);

    @Query("select lf.username as username, count(lf) as cnt, max(lf.createdAt) as lastAt from LogFile lf group by lf.username order by lastAt desc")
    List<Object[]> aggregateByUser();

    List<LogFile> findByCreatedAtBefore(LocalDateTime cutoff);

    long deleteByCreatedAtBefore(LocalDateTime cutoff);
}


