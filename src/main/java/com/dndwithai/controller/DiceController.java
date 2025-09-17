package com.dndwithai.controller;

import com.dndwithai.model.roll.DiceRollRequest;
import com.dndwithai.model.roll.DiceRollResponse;
import com.dndwithai.service.DiceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequiredArgsConstructor
@Slf4j
public class DiceController {

    private final DiceService diceService;

    @PostMapping("/rolls")
    public ResponseEntity<DiceRollResponse> roll(@RequestBody DiceRollRequest request) {
        String notation = request.getNotation();
        String mode = request.getMode();
        String sessionId = request.getSessionId();
        log.info("Dice roll request: sessionId={}, notation={}, mode={}", sessionId, notation, mode);
        try {
            DiceService.Result result = diceService.roll(notation, mode);
            DiceRollResponse response = new DiceRollResponse(
                    result.total(),
                    result.rolls(),
                    result.breakdown(),
                    result.requestId(),
                    Instant.now().toString()
            );
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException ex) {
            log.warn("Invalid dice roll request: {}", ex.getMessage());
            return ResponseEntity.badRequest().build();
        } catch (Exception ex) {
            log.error("Error processing dice roll", ex);
            return ResponseEntity.internalServerError().build();
        }
    }
}


