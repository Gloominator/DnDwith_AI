package com.dndwithai.model;

import jakarta.persistence.*;

@Entity
@Table(name = "user_usage", indexes = {
        @Index(name = "ux_user_usage_period_agent", columnList = "user_id,period_key,agent", unique = true),
        @Index(name = "ix_user_usage_user", columnList = "user_id")
})
public class UserUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "period_key", nullable = false, length = 7)
    private String periodKey; // YYYY-MM

    @Column(name = "agent", nullable = false, length = 32)
    private String agent; // NARRATIVE, EDITOR, SUMMARY, ITEMCREATOR, OTHER

    @Column(name = "input_tokens", nullable = false)
    private long inputTokens;

    @Column(name = "output_tokens", nullable = false)
    private long outputTokens;

    @Column(name = "implicit_cache_tokens", nullable = false)
    private long implicitCacheTokens;

    @Column(name = "explicit_cache_tokens", nullable = false)
    private long explicitCacheTokens;

    // token-hours = explicitCacheTokens * ttl_hours, to compute storage cost
    @Column(name = "explicit_cache_token_hours", nullable = false)
    private long explicitCacheTokenHours;

    // number of tokens served from explicit cache (reads), informational only
    @Column(name = "explicit_cache_read_tokens", nullable = false)
    private long explicitCacheReadTokens;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    public String getPeriodKey() { return periodKey; }
    public void setPeriodKey(String periodKey) { this.periodKey = periodKey; }

    public String getAgent() { return agent; }
    public void setAgent(String agent) { this.agent = agent; }

    public long getInputTokens() { return inputTokens; }
    public void setInputTokens(long inputTokens) { this.inputTokens = inputTokens; }

    public long getOutputTokens() { return outputTokens; }
    public void setOutputTokens(long outputTokens) { this.outputTokens = outputTokens; }

    public long getImplicitCacheTokens() { return implicitCacheTokens; }
    public void setImplicitCacheTokens(long implicitCacheTokens) { this.implicitCacheTokens = implicitCacheTokens; }

    public long getExplicitCacheTokens() { return explicitCacheTokens; }
    public void setExplicitCacheTokens(long explicitCacheTokens) { this.explicitCacheTokens = explicitCacheTokens; }

    public long getExplicitCacheTokenHours() { return explicitCacheTokenHours; }
    public void setExplicitCacheTokenHours(long explicitCacheTokenHours) { this.explicitCacheTokenHours = explicitCacheTokenHours; }

    public long getExplicitCacheReadTokens() { return explicitCacheReadTokens; }
    public void setExplicitCacheReadTokens(long explicitCacheReadTokens) { this.explicitCacheReadTokens = explicitCacheReadTokens; }
}


