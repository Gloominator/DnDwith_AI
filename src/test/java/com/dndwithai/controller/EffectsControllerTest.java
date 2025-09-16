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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class EffectsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void getDefinitions_returnsOkAndContainsDamage() throws Exception {
        String body = mockMvc.perform(get("/effects/definitions"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

        JsonNode node = objectMapper.readTree(body);
        assertThat(node.has("DAMAGE")).isTrue();
    }

    @Test
    void validate_damage_missingDice_returnsError() throws Exception {
        String req = "{\n" +
            "  \"type\": \"DAMAGE\",\n" +
            "  \"properties\": { \"damageType\": \"fire\" }\n" +
            "}";

        String body = mockMvc.perform(post("/effects/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(req))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

        JsonNode node = objectMapper.readTree(body);
        assertThat(node.get("valid").asBoolean()).isFalse();
        assertThat(node.get("errors").toString()).contains("dice is required");
    }

    @Test
    void validate_damage_normalizesDamageTypeLowercase() throws Exception {
        String req = "{\n" +
            "  \"type\": \"DAMAGE\",\n" +
            "  \"properties\": { \"dice\": \"1d6+2\", \"damageType\": \"Fire\" }\n" +
            "}";

        String body = mockMvc.perform(post("/effects/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(req))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

        JsonNode node = objectMapper.readTree(body);
        assertThat(node.get("valid").asBoolean()).isTrue();
        assertThat(node.get("normalized").get("damageType").asText()).isEqualTo("fire");
    }
}


