package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Column;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Embeddable
@JsonIgnoreProperties(ignoreUnknown = true)
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Abilities {
    @Column(name = "ability_str")
    private Integer str;

    @Column(name = "ability_dex")
    private Integer dex;

    @Column(name = "ability_con")
    private Integer con;

    @JsonProperty("int")
    @Column(name = "ability_int")
    private Integer intelligence;

    @Column(name = "ability_wis")
    private Integer wis;

    @Column(name = "ability_cha")
    private Integer cha;
}