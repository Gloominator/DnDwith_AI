package com.dndwithai.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class MechanicsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void compute_returnsModsPbSlotsAndAc() throws Exception {
        String req = "{\n" +
            "  \"level\": 7,\n" +
            "  \"abilities\": { \"str\": 8, \"dex\": 16, \"con\": 14, \"int\": 10, \"wis\": 12, \"cha\": 18 }\n" +
            "}";

        String body = mockMvc.perform(post("/mechanics/compute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(req))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();

        JsonNode node = objectMapper.readTree(body);
        assertThat(node.get("proficiencyBonus").asInt()).isGreaterThanOrEqualTo(2);
        assertThat(node.get("maxSlotLevel").asInt()).isBetween(1, 9);
        assertThat(node.get("armorClass").asInt()).isEqualTo(10 + 3); // Dex 16 => +3
        assertThat(node.get("abilityModifiers").get("str").asInt()).isEqualTo(-1);
        assertThat(node.get("abilityModifiers").get("dex").asInt()).isEqualTo(3);
        assertThat(node.get("abilityModifiers").get("cha").asInt()).isEqualTo(4);
    }
}


