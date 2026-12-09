package com.dugoutsanddragons.controller;

import com.dugoutsanddragons.dto.CardDtos.DeckListResponse;
import com.dugoutsanddragons.dto.CardDtos.DeckRequest;
import com.dugoutsanddragons.dto.CardDtos.DeckResponse;
import com.dugoutsanddragons.dto.CardDtos.LoadoutRequest;
import com.dugoutsanddragons.dto.CardDtos.LoadoutResponse;
import com.dugoutsanddragons.dto.CardDtos.OwnedCard;
import com.dugoutsanddragons.model.User;
import com.dugoutsanddragons.service.LoadoutService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
public class LoadoutController {
    private final LoadoutService loadouts;

    public LoadoutController(LoadoutService loadouts) {
        this.loadouts = loadouts;
    }

    @GetMapping("/api/cards")
    public List<OwnedCard> getCards(@RequestAttribute("authUser") User user) {
        return loadouts.getCards(user.id());
    }

    @GetMapping("/api/loadout")
    public LoadoutResponse getLoadout(@RequestAttribute("authUser") User user) {
        return loadouts.getLoadout(user.id());
    }

    @PutMapping("/api/loadout")
    public LoadoutResponse updateLoadout(
            @RequestAttribute("authUser") User user, @RequestBody LoadoutRequest request) {
        return loadouts.updateLoadout(user.id(), request);
    }

    @GetMapping("/api/decks")
    public DeckListResponse getDecks(@RequestAttribute("authUser") User user) {
        return loadouts.getDecks(user.id());
    }

    @PostMapping("/api/decks")
    @ResponseStatus(HttpStatus.CREATED)
    public DeckResponse createDeck(
            @RequestAttribute("authUser") User user, @RequestBody DeckRequest request) {
        return loadouts.createDeck(user.id(), request);
    }

    @PutMapping("/api/decks/{deckId}")
    public DeckResponse updateDeck(
            @RequestAttribute("authUser") User user,
            @PathVariable long deckId,
            @RequestBody DeckRequest request) {
        return loadouts.updateDeck(user.id(), deckId, request);
    }

    @PostMapping("/api/decks/{deckId}/select")
    public DeckListResponse selectDeck(
            @RequestAttribute("authUser") User user, @PathVariable long deckId) {
        return loadouts.selectDeck(user.id(), deckId);
    }

    @DeleteMapping("/api/decks/{deckId}")
    public DeckListResponse deleteDeck(
            @RequestAttribute("authUser") User user, @PathVariable long deckId) {
        return loadouts.deleteDeck(user.id(), deckId);
    }
}
