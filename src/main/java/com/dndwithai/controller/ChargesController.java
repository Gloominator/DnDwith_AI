package com.dndwithai.controller;

import com.dndwithai.model.charges.ChargesComputeRequest;
import com.dndwithai.model.charges.ChargesComputeResponse;
import com.dndwithai.service.ChargesCalculator;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class ChargesController {

    private final ChargesCalculator chargesCalculator;

    @PostMapping("/charges/compute")
    public ResponseEntity<ChargesComputeResponse> compute(@RequestBody ChargesComputeRequest request) {
        Object max = chargesCalculator.computeMax(
            request.getProperties(),
            request.getAbilityModifiers(),
            request.getProficiencyBonus(),
            request.getLevel()
        );
        return ResponseEntity.ok(new ChargesComputeResponse(String.valueOf(max)));
    }
}


