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
class ChargesControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void compute_fixed_returnsClampedNonNegative() throws Exception {
        String req = "{\n" +
            "  \"properties\": { \"mode\": \"fixed\", \"max\": -5 },\n" +
            "  \"level\": 5\n" +
            "}";
        String body = mockMvc.perform(post("/charges/compute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(req))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(body);
        assertThat(node.get("max").asText()).isEqualTo("0");
    }

    @Test
    void compute_table_supportsUnlimited() throws Exception {
        String req = "{\n" +
            "  \"properties\": { \"mode\": \"table\", \"steps\": [ { \"level\": 1, \"max\": 1 }, { \"level\": 10, \"max\": \"unlimited\" } ] },\n" +
            "  \"level\": 12\n" +
            "}";
        String body = mockMvc.perform(post("/charges/compute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(req))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(body);
        assertThat(node.get("max").asText()).isEqualTo("unlimited");
    }

    @Test
    void compute_abilityMod_appliesMinAndCap() throws Exception {
        String req = "{\n" +
            "  \"properties\": { \"mode\": \"ability_mod\", \"ability\": \"dex\", \"min\": 1, \"cap\": 3 },\n" +
            "  \"abilityModifiers\": { \"dex\": 5 },\n" +
            "  \"level\": 5\n" +
            "}";
        String body = mockMvc.perform(post("/charges/compute")
                .contentType(MediaType.APPLICATION_JSON)
                .content(req))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(body);
        assertThat(node.get("max").asText()).isEqualTo("3");
    }
}


