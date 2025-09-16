package com.dndwithai.controller;

import com.dndwithai.model.mechanics.MechanicsComputeRequest;
import com.dndwithai.model.mechanics.MechanicsComputeResponse;
import com.dndwithai.service.MechanicsCalculator;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class MechanicsController {

    private final MechanicsCalculator mechanicsCalculator;

    @PostMapping("/mechanics/compute")
    public ResponseEntity<MechanicsComputeResponse> compute(@RequestBody MechanicsComputeRequest request) {
        Map<String, Integer> mods = mechanicsCalculator.computeAbilityModifiers(request.getAbilities());
        int pb = mechanicsCalculator.computeProficiencyBonus(request.getLevel());
        int maxSlot = mechanicsCalculator.computeMaxSlotLevel(request.getLevel());
        int ac = mechanicsCalculator.computeBaselineArmorClass(mods);
        return ResponseEntity.ok(new MechanicsComputeResponse(mods, pb, maxSlot, ac));
    }
}


