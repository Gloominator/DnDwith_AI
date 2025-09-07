package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class Abilities {
    private Integer str;
    private Integer dex;
    private Integer con;
    
    @JsonProperty("int") // Map to 'int' in JSON while using 'intelligence' in Java
    private Integer intelligence;
    
    private Integer wis;
    private Integer cha;
}