package com.dndwithai.model;

import com.dndwithai.model.game.PlayerCard;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.util.List;

@Entity
@Table(name = "users")
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"playerCards", "campaigns"}) // Исключаем из toString чтобы избежать LazyInitializationException
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String username;

    @Column(nullable = false)
    private String password;

    @Column(name = "is_admin", nullable = false)
    private boolean admin;

    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<PlayerCard> playerCards;

    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<Campaign> campaigns;

    // Tariff/billing controls
    // tariff: one of [test, basic, luxury, none]; null means not set
    @Column(name = "tariff", length = 20)
    private String tariff;

    // Start timestamp of the current tariff cycle (UTC)
    @Column(name = "tariff_start_at")
    private java.time.Instant tariffStartAt;

    // Accumulated USD cost within the current tariff cycle
    @Column(name = "tariff_cycle_cost_usd")
    private Double tariffCycleCostUsd;
}
