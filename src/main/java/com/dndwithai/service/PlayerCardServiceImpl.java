package com.dndwithai.service;

import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.repository.PlayerCardRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class PlayerCardServiceImpl implements PlayerCardService {

    private final PlayerCardRepository playerCardRepository;

    @Override
    @Transactional(readOnly = true)
    public List<PlayerCard> getUserPlayerCards(User user) {
        log.debug("Getting all player cards for user: {}", user.getUsername());
        return playerCardRepository.findByUser(user);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlayerCard> getUserPlayerCards(Long userId) {
        log.debug("Getting all player cards for user ID: {}", userId);
        return playerCardRepository.findByUserId(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PlayerCard> getPlayerCardById(Long id) {
        log.debug("Getting player card by ID: {}", id);
        return playerCardRepository.findById(id);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PlayerCard> getUserPlayerCardByName(User user, String name) {
        log.debug("Getting player card by name '{}' for user: {}", name, user.getUsername());
        return playerCardRepository.findByUserAndName(user, name);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PlayerCard> getUserPlayerCardByName(Long userId, String name) {
        log.debug("Getting player card by name '{}' for user ID: {}", name, userId);
        return playerCardRepository.findByUserIdAndName(userId, name);
    }

    @Override
    public PlayerCard createPlayerCard(User user, PlayerCard playerCard) {
        log.info("Creating new player card '{}' for user: {}", playerCard.getName(), user.getUsername());

        // Проверить, что персонаж с таким именем не существует
        if (existsPlayerCardWithName(user, playerCard.getName())) {
            throw new IllegalArgumentException("Player card with name '" + playerCard.getName() + "' already exists");
        }

        playerCard.setUser(user);
        PlayerCard saved = playerCardRepository.save(playerCard);
        log.info("Successfully created player card with ID: {}", saved.getId());
        return saved;
    }

    @Override
    public PlayerCard updatePlayerCard(User user, Long id, PlayerCard playerCard) {
        log.info("Updating player card ID: {} for user: {}", id, user.getUsername());

        Optional<PlayerCard> existingOpt = playerCardRepository.findById(id);
        if (existingOpt.isEmpty()) {
            throw new IllegalArgumentException("Player card with ID " + id + " not found");
        }

        PlayerCard existing = existingOpt.get();

        // Проверить, что персонаж принадлежит пользователю
        if (!existing.getUser().getId().equals(user.getId())) {
            throw new IllegalArgumentException("Player card does not belong to user");
        }

        // Проверить уникальность имени (если имя изменилось)
        if (!existing.getName().equals(playerCard.getName()) &&
            existsPlayerCardWithName(user, playerCard.getName())) {
            throw new IllegalArgumentException("Player card with name '" + playerCard.getName() + "' already exists");
        }

        // Обновить поля
        existing.setName(playerCard.getName());
        existing.setRace(playerCard.getRace());
        existing.setPlayerClass(playerCard.getPlayerClass());
        existing.setBackground(playerCard.getBackground());
        existing.setLevel(playerCard.getLevel());
        existing.setExp(playerCard.getExp());
        existing.setHp(playerCard.getHp());
        existing.setAbilities(playerCard.getAbilities());
        existing.setCurrency(playerCard.getCurrency());
        existing.setLoot(playerCard.getLoot());
        existing.setSpells(playerCard.getSpells());
        existing.setSkills(playerCard.getSkills());
        existing.setDefensesManual(playerCard.getDefensesManual());
        existing.setIsUpdated(playerCard.getIsUpdated());

        PlayerCard updated = playerCardRepository.save(existing);
        log.info("Successfully updated player card ID: {}", updated.getId());
        return updated;
    }

    @Override
    public void deletePlayerCard(User user, Long id) {
        log.info("Deleting player card ID: {} for user: {}", id, user.getUsername());

        Optional<PlayerCard> existingOpt = playerCardRepository.findById(id);
        if (existingOpt.isEmpty()) {
            throw new IllegalArgumentException("Player card with ID " + id + " not found");
        }

        PlayerCard existing = existingOpt.get();

        // Проверить, что персонаж принадлежит пользователю
        if (!existing.getUser().getId().equals(user.getId())) {
            throw new IllegalArgumentException("Player card does not belong to user");
        }

        playerCardRepository.delete(existing);
        log.info("Successfully deleted player card ID: {}", id);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsPlayerCardWithName(User user, String name) {
        return playerCardRepository.existsByUserAndName(user, name);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isPlayerCardOwnedByUser(Long playerCardId, Long userId) {
        log.debug("Checking if player card {} belongs to user {}", playerCardId, userId);
        Optional<PlayerCard> playerCardOpt = playerCardRepository.findById(playerCardId);
        return playerCardOpt.isPresent() && playerCardOpt.get().getUser().getId().equals(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlayerCard> getUserRecentPlayerCards(User user, int limit) {
        log.debug("Getting {} recent player cards for user: {}", limit, user.getUsername());
        List<PlayerCard> allCards = playerCardRepository.findByUserOrderByIdDesc(user);
        return allCards.size() > limit ? allCards.subList(0, limit) : allCards;
    }
}