package com.dndwithai.service;

import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;

import java.util.List;
import java.util.Optional;

public interface PlayerCardService {

    /**
     * Получить все персонажи пользователя
     */
    List<PlayerCard> getUserPlayerCards(User user);

    /**
     * Получить все персонажи пользователя по ID
     */
    List<PlayerCard> getUserPlayerCards(Long userId);

    /**
     * Найти персонажа по ID
     */
    Optional<PlayerCard> getPlayerCardById(Long id);

    /**
     * Найти персонажа пользователя по имени
     */
    Optional<PlayerCard> getUserPlayerCardByName(User user, String name);

    /**
     * Найти персонажа пользователя по имени и ID пользователя
     */
    Optional<PlayerCard> getUserPlayerCardByName(Long userId, String name);

    /**
     * Создать нового персонажа
     */
    PlayerCard createPlayerCard(User user, PlayerCard playerCard);

    /**
     * Обновить существующего персонажа
     */
    PlayerCard updatePlayerCard(User user, Long id, PlayerCard playerCard);

    /**
     * Удалить персонажа
     */
    void deletePlayerCard(User user, Long id);

    /**
     * Проверить, принадлежит ли персонаж пользователю
     */
    boolean isPlayerCardOwnedByUser(Long playerCardId, Long userId);

    /**
     * Проверить, существует ли персонаж с таким именем у пользователя
     */
    boolean existsPlayerCardWithName(User user, String name);

    /**
     * Получить последние персонажи пользователя (отсортированные по дате создания)
     */
    List<PlayerCard> getUserRecentPlayerCards(User user, int limit);
}