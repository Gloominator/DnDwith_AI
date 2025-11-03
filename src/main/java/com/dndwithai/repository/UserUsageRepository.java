package com.dndwithai.repository;

import com.dndwithai.model.User;
import com.dndwithai.model.UserUsage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface UserUsageRepository extends JpaRepository<UserUsage, Long> {

    Optional<UserUsage> findByUserAndPeriodKeyAndAgent(User user, String periodKey, String agent);

    List<UserUsage> findByUserAndPeriodKey(User user, String periodKey);

    List<UserUsage> findByUserUsernameAndPeriodKey(String username, String periodKey);

    @Query("select coalesce(sum(u.inputTokens),0), coalesce(sum(u.outputTokens),0), coalesce(sum(u.implicitCacheTokens),0), coalesce(sum(u.explicitCacheTokens),0), coalesce(sum(u.explicitCacheTokenHours),0), coalesce(sum(u.explicitCacheReadTokens),0) " +
            "from UserUsage u where u.user.username = :username and u.periodKey = :periodKey")
    List<Object[]> aggregateByUsernameAndPeriod(@Param("username") String username, @Param("periodKey") String periodKey);

    @Transactional
    @Modifying
    @Query("update UserUsage u set " +
            "u.inputTokens = u.inputTokens + :incrInput, " +
            "u.outputTokens = u.outputTokens + :incrOutput, " +
            "u.implicitCacheTokens = u.implicitCacheTokens + :incrImplicit, " +
            "u.explicitCacheTokens = u.explicitCacheTokens + :incrExplicit, " +
            "u.explicitCacheTokenHours = u.explicitCacheTokenHours + :incrTokenHours, " +
            "u.explicitCacheReadTokens = u.explicitCacheReadTokens + :incrExplicitReads " +
            "where u.id = :id")
    void incrementById(@Param("id") Long id,
                       @Param("incrInput") long incrInput,
                       @Param("incrOutput") long incrOutput,
                       @Param("incrImplicit") long incrImplicit,
                       @Param("incrExplicit") long incrExplicit,
                       @Param("incrTokenHours") long incrTokenHours,
                       @Param("incrExplicitReads") long incrExplicitReads);
}


