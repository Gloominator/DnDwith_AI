package com.dndwithai.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@Slf4j
public class DiceService {

    private final SecureRandom secureRandom = new SecureRandom();

    private static final Pattern NOTATION = Pattern.compile("^(\\d+)d(\\d+)([+-]\\d+)?$");

    public Result roll(String notation, String mode) {
        if (notation == null || notation.isBlank()) {
            throw new IllegalArgumentException("notation is required");
        }
        String trimmed = notation.trim().toLowerCase(Locale.ROOT);
        Matcher m = NOTATION.matcher(trimmed);
        if (!m.matches()) {
            throw new IllegalArgumentException("Invalid dice notation: " + notation);
        }

        int count = Integer.parseInt(m.group(1));
        int sides = Integer.parseInt(m.group(2));
        int modifier = 0;
        if (m.group(3) != null) {
            modifier = Integer.parseInt(m.group(3));
        }

        if (count <= 0 || sides <= 0 || count > 1000 || sides > 1000000) {
            throw new IllegalArgumentException("Unreasonable dice parameters");
        }

        String normalizedMode = (mode == null) ? "normal" : mode.trim().toLowerCase(Locale.ROOT);

        List<Integer> rolls = new ArrayList<>();
        int total = 0;
        String requestId = UUID.randomUUID().toString();

        if (("adv".equals(normalizedMode) || "dis".equals(normalizedMode)) && count == 1 && sides == 20) {
            int r1 = rollDie(sides);
            int r2 = rollDie(sides);
            int chosen = "adv".equals(normalizedMode) ? Math.max(r1, r2) : Math.min(r1, r2);
            rolls.add(r1);
            rolls.add(r2);
            total = chosen + modifier;
            String breakdown = String.format(Locale.ROOT, "%s: (%d,%d)%+d => %d", notation, r1, r2, modifier, total);
            return new Result(total, rolls, breakdown, requestId);
        }

        for (int i = 0; i < count; i++) {
            int r = rollDie(sides);
            rolls.add(r);
            total += r;
        }
        total += modifier;
        String breakdown = String.format(Locale.ROOT, "%s: %s%+d => %d", notation, rolls, modifier, total);
        return new Result(total, rolls, breakdown, requestId);
    }

    private int rollDie(int sides) {
        // SecureRandom nextInt bound is exclusive; add 1 to make [1..sides]
        return secureRandom.nextInt(sides) + 1;
    }

    public record Result(int total, List<Integer> rolls, String breakdown, String requestId) {}
}


