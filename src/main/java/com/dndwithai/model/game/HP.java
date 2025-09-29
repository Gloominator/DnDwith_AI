package com.dndwithai.model.game;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Embeddable
@Data
@NoArgsConstructor
@AllArgsConstructor
public class HP {
    @Column(name = "hp_current")
    private Integer current;

    @Column(name = "hp_maximum")
    private Integer maximum;
}