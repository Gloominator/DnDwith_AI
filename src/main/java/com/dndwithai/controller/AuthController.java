package com.dndwithai.controller;

import com.dndwithai.model.User;
import com.dndwithai.model.auth.*;
import com.dndwithai.repository.UserRepository;
import com.dndwithai.security.JwtUtil;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.Optional;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
@Slf4j
public class AuthController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;

    @PostMapping("/register")
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest request) {
        log.info("Registration attempt for username: {}", request.getUsername());

        if (userRepository.existsByUsername(request.getUsername())) {
            return ResponseEntity.badRequest()
                .body("Error: Username is already taken!");
        }

        User user = new User();
        user.setUsername(request.getUsername());
        user.setPassword(passwordEncoder.encode(request.getPassword()));

        User savedUser = userRepository.save(user);
        log.info("User registered successfully: {}", savedUser.getUsername());

        String accessToken = jwtUtil.generateAccessToken(savedUser.getUsername(), savedUser.getId());
        String refreshToken = jwtUtil.generateRefreshToken(savedUser.getUsername(), savedUser.getId());

        return ResponseEntity.ok(new AuthResponse(
            accessToken,
            refreshToken,
            savedUser.getUsername(),
            savedUser.getId()
        ));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request) {
        log.info("Login attempt for username: {}", request.getUsername());

        Optional<User> userOptional = userRepository.findByUsername(request.getUsername());

        if (userOptional.isEmpty()) {
            log.warn("Login failed: user not found - {}", request.getUsername());
            return ResponseEntity.badRequest()
                .body("Error: Invalid username or password!");
        }

        User user = userOptional.get();

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            log.warn("Login failed: wrong password for user - {}", request.getUsername());
            return ResponseEntity.badRequest()
                .body("Error: Invalid username or password!");
        }

        log.info("User logged in successfully: {}", user.getUsername());

        String accessToken = jwtUtil.generateAccessToken(user.getUsername(), user.getId());
        String refreshToken = jwtUtil.generateRefreshToken(user.getUsername(), user.getId());

        return ResponseEntity.ok(new AuthResponse(
            accessToken,
            refreshToken,
            user.getUsername(),
            user.getId()
        ));
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(@Valid @RequestBody RefreshRequest request) {
        String refreshToken = request.getRefreshToken();

        if (!jwtUtil.validateToken(refreshToken)) {
            return ResponseEntity.badRequest()
                .body("Error: Invalid refresh token!");
        }

        String tokenType = jwtUtil.getTokenType(refreshToken);
        if (!"refresh".equals(tokenType)) {
            return ResponseEntity.badRequest()
                .body("Error: Invalid token type!");
        }

        String username = jwtUtil.getUsernameFromToken(refreshToken);
        Long userId = jwtUtil.getUserIdFromToken(refreshToken);

        Optional<User> userOptional = userRepository.findByUsername(username);
        if (userOptional.isEmpty()) {
            return ResponseEntity.badRequest()
                .body("Error: User not found!");
        }

        User user = userOptional.get();

        String newAccessToken = jwtUtil.generateAccessToken(user.getUsername(), user.getId());
        String newRefreshToken = jwtUtil.generateRefreshToken(user.getUsername(), user.getId());

        log.info("Tokens refreshed for user: {}", username);

        return ResponseEntity.ok(new AuthResponse(
            newAccessToken,
            newRefreshToken,
            user.getUsername(),
            user.getId()
        ));
    }
}