package com.dugoutsanddragons.service;

import com.dugoutsanddragons.dto.CardDtos.*;
import com.dugoutsanddragons.engine.CardGenerator;
import com.dugoutsanddragons.exception.InvalidLoadoutException;
import com.dugoutsanddragons.exception.UnauthorizedException;
import com.dugoutsanddragons.model.*;
import com.dugoutsanddragons.repository.CardRepository;
import com.dugoutsanddragons.repository.LoadoutRepository;
import com.dugoutsanddragons.repository.LoadoutRepository.DeckRow;
import com.dugoutsanddragons.repository.LoadoutRepository.SlotRow;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Service
public class LoadoutService {
    private static final int MAX_COST = 40;
    private static final int MAX_SLOTS = 42;
    private static final int MAX_DECK_NAME_LENGTH = 64;
    private static final String DEFAULT_DECK_NAME = "Starter Roster";
    private final CardRepository cards;
    private final LoadoutRepository loadouts;
    private final CardGenerator generator = new CardGenerator();

    public LoadoutService(CardRepository cards, LoadoutRepository loadouts) {
        this.cards = cards;
        this.loadouts = loadouts;
    }

    public List<OwnedCard> getCards(long userId) {
        return cards.findOwned(userId).stream().map(OwnedCard::from).toList();
    }

    @Transactional(readOnly = true)
    public LoadoutResponse getLoadout(long userId) {
        var slots = readSlots(userId);
        var owned = ownedById(userId);
        int cost = slots.stream().mapToInt(slot -> owned.get(slot.cardId()).loadoutCost()).sum();
        return new LoadoutResponse(cost, MAX_COST, slots);
    }

    @Transactional
    public LoadoutResponse updateLoadout(long userId, LoadoutRequest request) {
        lockUser(userId);
        if (request == null || request.slots() == null || request.slots().size() > MAX_SLOTS) {
            throw invalid("Provide a slots array with at most " + MAX_SLOTS + " assignments.");
        }
        int cost = validate(request.slots(), ownedById(userId));
        replaceSlots(userId, request.slots());
        loadouts.findActiveDeck(userId)
                .ifPresent(deck -> loadouts.replaceDeckSlots(deck.id(), toRows(request.slots())));
        return new LoadoutResponse(cost, MAX_COST, readSlots(userId));
    }

    @Transactional
    public DeckListResponse getDecks(long userId) {
        lockUser(userId);
        provisionStarterIfEmpty(userId);
        ensureDefaultDeck(userId);
        return buildDeckList(userId);
    }

    @Transactional
    public DeckResponse createDeck(long userId, DeckRequest request) {
        lockUser(userId);
        ensureDefaultDeck(userId);
        if (loadouts.findDecks(userId).size() >= 32) {
            throw invalid("You may save up to 32 decks. Delete an inactive deck first.");
        }
        String name = normalizeDeckName(request == null ? null : request.name());
        List<Slot> slots = requireValidSlotsPayload(request == null ? null : request.slots());
        var owned = ownedById(userId);
        int cost = validate(slots, owned);
        boolean activate =
                Boolean.TRUE.equals(request.activate())
                        || loadouts.findActiveDeck(userId).isEmpty();
        long deckId = loadouts.insertDeck(userId, name, false);
        loadouts.replaceDeckSlots(deckId, toRows(slots));
        if (activate) {
            loadouts.setActiveDeck(userId, deckId);
            replaceSlots(userId, slots);
        }
        return new DeckResponse(
                deckId, name, activate, cost, MAX_COST, toSlots(loadouts.findDeckSlots(deckId)));
    }

    @Transactional
    public DeckResponse updateDeck(long userId, long deckId, DeckRequest request) {
        lockUser(userId);
        DeckRow deck =
                loadouts.findDeck(userId, deckId).orElseThrow(() -> invalid("Deck not found."));
        String name = normalizeDeckName(request == null ? null : request.name());
        List<Slot> slots = requireValidSlotsPayload(request == null ? null : request.slots());
        int cost = validate(slots, ownedById(userId));
        loadouts.updateDeckName(deckId, name);
        loadouts.replaceDeckSlots(deckId, toRows(slots));
        boolean activate = deck.active() || Boolean.TRUE.equals(request.activate());
        if (activate) {
            loadouts.setActiveDeck(userId, deckId);
            replaceSlots(userId, slots);
        }
        return new DeckResponse(
                deckId, name, activate, cost, MAX_COST, toSlots(loadouts.findDeckSlots(deckId)));
    }

    @Transactional
    public DeckListResponse selectDeck(long userId, long deckId) {
        lockUser(userId);
        loadouts.findDeck(userId, deckId).orElseThrow(() -> invalid("Deck not found."));
        var slots = toSlots(loadouts.findDeckSlots(deckId));
        validate(slots, ownedById(userId));
        loadouts.setActiveDeck(userId, deckId);
        replaceSlots(userId, slots);
        return buildDeckList(userId);
    }

    @Transactional
    public DeckListResponse deleteDeck(long userId, long deckId) {
        lockUser(userId);
        DeckRow deck =
                loadouts.findDeck(userId, deckId).orElseThrow(() -> invalid("Deck not found."));
        if (deck.active()) {
            throw invalid("Cannot delete the active deck. Select another deck first.");
        }
        loadouts.deleteDeck(userId, deckId);
        return buildDeckList(userId);
    }

    @Transactional
    public void provisionStarterIfEmpty(long userId) {
        lockUser(userId);
        if (cards.hasOwned(userId)) {
            backfillLegacyStarterBatters(userId);
            return;
        }

        var seeds = new SplittableRandom(userId);
        var basic = cards.findSeedCards("BASIC_CORE", CardOrigin.CURATED);
        var basicPlays =
                basic.stream()
                        .filter(
                                card ->
                                        card.payload() instanceof PlayPayload play
                                                && play.tier() == PlayPayload.Tier.BASIC)
                        .toList();
        if (basicPlays.size() != 6)
            throw new IllegalStateException("Six basic seed plays are required.");
        basicPlays.forEach(
                card -> cards.grant(userId, card.id(), CardRepository.Source.BASIC_GRANT));
        Card stadium =
                basic.stream()
                        .filter(
                                card ->
                                        card.cardType() == CardType.STADIUM
                                                && "Ironworks Field".equals(card.name()))
                        .findFirst()
                        .orElseThrow();

        var slots = new ArrayList<Slot>();
        cards.grant(userId, stadium.id(), CardRepository.Source.STARTER);
        slots.add(new Slot(SlotType.STADIUM, 0, stadium.id(), null));
        for (int index = 0; index < 8; index++) {
            var rarity = index == 7 ? CardRarity.UNCOMMON : CardRarity.COMMON;
            slots.add(
                    generateSlot(
                            userId, seeds, SlotType.BATTER, index, rarity, null, card -> true));
        }
        long batterId = slots.get(1).cardId();
        Slot pitcher =
                generateSlot(
                        userId,
                        seeds,
                        SlotType.PITCHER,
                        0,
                        CardRarity.UNCOMMON,
                        null,
                        card -> true);
        slots.add(pitcher);
        var pitchClasses = PitchPayload.PitchClass.values();
        for (int index = 0; index < 3; index++) {
            var pitchClass = pitchClasses[index];
            var rarity = index == 2 ? CardRarity.RARE : CardRarity.COMMON;
            slots.add(
                    generateSlot(
                            userId,
                            seeds,
                            SlotType.PITCH,
                            index,
                            rarity,
                            null,
                            card -> ((PitchPayload) card.payload()).pitchClass() == pitchClass));
        }
        slots.add(
                generateSlot(
                        userId,
                        seeds,
                        SlotType.EQUIPMENT,
                        0,
                        CardRarity.COMMON,
                        batterId,
                        card -> accepts((EquipmentPayload) card.payload(), CardType.BATTER)));
        slots.add(
                generateSlot(
                        userId,
                        seeds,
                        SlotType.EQUIPMENT,
                        1,
                        CardRarity.COMMON,
                        pitcher.cardId(),
                        card -> accepts((EquipmentPayload) card.payload(), CardType.PITCHER)));
        for (int index = 0; index < 6; index++) {
            slots.add(
                    generateSlot(
                            userId,
                            seeds,
                            SlotType.TACTICAL_DECK,
                            index,
                            CardRarity.COMMON,
                            null,
                            card -> true));
        }
        validate(slots, ownedById(userId));
        replaceSlots(userId, slots);
        long deckId = loadouts.insertDeck(userId, DEFAULT_DECK_NAME, true);
        loadouts.replaceDeckSlots(deckId, toRows(slots));
    }

    private List<Slot> readSlots(long userId) {
        return toSlots(loadouts.find(userId));
    }

    private void ensureDefaultDeck(long userId) {
        if (!loadouts.findDecks(userId).isEmpty()) return;
        var current = loadouts.find(userId);
        if (current.isEmpty()) return;
        long deckId = loadouts.insertDeck(userId, DEFAULT_DECK_NAME, true);
        loadouts.replaceDeckSlots(deckId, current);
    }

    private void backfillLegacyStarterBatters(long userId) {
        var currentSlots = readSlots(userId);
        var decks = loadouts.findDecks(userId);
        boolean loadoutNeedsBatters = needsBatterBackfill(currentSlots);
        var deckSlotsToFix = new HashMap<Long, List<Slot>>();
        for (DeckRow deck : decks) {
            var deckSlots = toSlots(loadouts.findDeckSlots(deck.id()));
            if (needsBatterBackfill(deckSlots)) {
                deckSlotsToFix.put(deck.id(), deckSlots);
            }
        }
        if (!loadoutNeedsBatters && deckSlotsToFix.isEmpty()) return;

        var owned =
                new ArrayList<>(
                        cards.findOwned(userId).stream()
                                .filter(card -> card.cardType() == CardType.BATTER)
                                .toList());
        var seeds = new SplittableRandom(userId ^ 0x9E3779B97F4A7C15L);
        while (owned.size() < 8) {
            Card generated =
                    generator.generate(CardType.BATTER, CardRarity.COMMON, seeds.nextLong());
            long cardId = cards.insert(generated);
            cards.grant(userId, cardId, CardRepository.Source.STARTER);
            owned.add(
                    new Card(
                            cardId,
                            generated.cardType(),
                            generated.rarity(),
                            generated.origin(),
                            generated.setCode(),
                            generated.generationSeed(),
                            generated.name(),
                            generated.loadoutCost(),
                            generated.traitCode(),
                            generated.payload()));
        }

        if (loadoutNeedsBatters) {
            replaceSlots(userId, fillMissingBatterSlots(currentSlots, owned));
        }
        for (var entry : deckSlotsToFix.entrySet()) {
            loadouts.replaceDeckSlots(
                    entry.getKey(), toRows(fillMissingBatterSlots(entry.getValue(), owned)));
        }
    }

    private static boolean needsBatterBackfill(List<Slot> slots) {
        long count = slots.stream().filter(s -> s.slotType() == SlotType.BATTER).count();
        return count > 0 && count < 8;
    }

    private static List<Slot> fillMissingBatterSlots(List<Slot> slots, List<Card> ownedBatters) {
        var usedIndexes = new HashSet<Integer>();
        var usedCards = new HashSet<Long>();
        for (Slot slot : slots) {
            if (slot.slotType() == SlotType.BATTER) {
                usedIndexes.add(slot.slotIndex());
                usedCards.add(slot.cardId());
            }
        }
        var updated = new ArrayList<>(slots);
        var available =
                ownedBatters.stream()
                        .map(Card::id)
                        .filter(id -> !usedCards.contains(id))
                        .iterator();
        for (int index = 0; index < 8 && available.hasNext(); index++) {
            if (!usedIndexes.contains(index)) {
                updated.add(new Slot(SlotType.BATTER, index, available.next(), null));
            }
        }
        return updated;
    }

    private DeckListResponse buildDeckList(long userId) {
        var owned = ownedById(userId);
        var decks =
                loadouts.findDecks(userId).stream()
                        .map(
                                deck -> {
                                    var slots = toSlots(loadouts.findDeckSlots(deck.id()));
                                    int cost =
                                            slots.stream()
                                                    .mapToInt(
                                                            slot -> {
                                                                Card card =
                                                                        owned.get(slot.cardId());
                                                                return card == null
                                                                        ? 0
                                                                        : card.loadoutCost();
                                                            })
                                                    .sum();
                                    return new DeckResponse(
                                            deck.id(),
                                            deck.name(),
                                            deck.active(),
                                            cost,
                                            MAX_COST,
                                            slots);
                                })
                        .toList();
        Long activeId =
                decks.stream()
                        .filter(DeckResponse::active)
                        .map(DeckResponse::id)
                        .findFirst()
                        .orElse(null);
        return new DeckListResponse(activeId, MAX_COST, decks);
    }

    private String normalizeDeckName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            throw invalid("Enter a deck name.");
        }
        String trimmed = rawName.trim();
        if (trimmed.length() > MAX_DECK_NAME_LENGTH) {
            throw invalid("Deck name must be at most " + MAX_DECK_NAME_LENGTH + " characters.");
        }
        return trimmed;
    }

    private List<Slot> requireValidSlotsPayload(List<Slot> slots) {
        if (slots == null || slots.size() > MAX_SLOTS) {
            throw invalid("Provide a slots array with at most " + MAX_SLOTS + " assignments.");
        }
        return slots;
    }

    private static List<Slot> toSlots(List<SlotRow> rows) {
        return rows.stream()
                .map(
                        row ->
                                new Slot(
                                        SlotType.valueOf(row.slotType()),
                                        row.slotIndex(),
                                        row.cardId(),
                                        row.attachedToCardId()))
                .toList();
    }

    private static List<SlotRow> toRows(List<Slot> slots) {
        return slots.stream()
                .map(
                        slot ->
                                new SlotRow(
                                        slot.slotType().name(),
                                        slot.slotIndex(),
                                        slot.cardId(),
                                        slot.attachedToCardId()))
                .toList();
    }

    record LockedLoadout(List<Slot> slots, Map<Long, Card> cards) {}

    boolean lockPlayer(long userId) {
        return loadouts.lockUser(userId);
    }

    LockedLoadout validatedLoadout(long userId) {
        var slots = readSlots(userId);
        var owned = ownedById(userId);
        validate(slots, owned);
        return new LockedLoadout(slots, Map.copyOf(owned));
    }

    private void replaceSlots(long userId, List<Slot> slots) {
        loadouts.replace(
                userId,
                slots.stream()
                        .map(
                                slot ->
                                        new SlotRow(
                                                slot.slotType().name(),
                                                slot.slotIndex(),
                                                slot.cardId(),
                                                slot.attachedToCardId()))
                        .toList());
    }

    private Slot generateSlot(
            long userId,
            SplittableRandom seeds,
            SlotType type,
            int index,
            CardRarity rarity,
            Long attachment,
            Predicate<Card> eligible) {
        for (int attempt = 0; attempt < 128; attempt++) {
            Card card = generator.generate(type.cardType(), rarity, seeds.nextLong());
            if (eligible.test(card)) {
                long cardId = cards.insert(card);
                cards.grant(userId, cardId, CardRepository.Source.STARTER);
                return new Slot(type, index, cardId, attachment);
            }
        }
        throw new IllegalStateException("Unable to generate an eligible starter " + type + ".");
    }

    private int validate(List<Slot> slots, Map<Long, Card> owned) {
        var counts = new EnumMap<SlotType, Integer>(SlotType.class);
        var indexes = new EnumMap<SlotType, HashSet<Integer>>(SlotType.class);
        var equippedIds = new HashSet<Long>();
        var players = new HashMap<Long, CardType>();
        int cost = 0;

        for (Slot slot : slots) {
            if (slot == null
                    || slot.slotType() == null
                    || slot.slotIndex() == null
                    || slot.cardId() == null) {
                throw invalid("Each slot needs a type, index, and card ID.");
            }
            SlotType type = slot.slotType();
            if (slot.slotIndex() < 0
                    || slot.slotIndex() >= type.capacity()
                    || !indexes.computeIfAbsent(type, unused -> new HashSet<>())
                            .add(slot.slotIndex())) {
                throw invalid("Slot indexes must be valid and unique within each slot type.");
            }
            Card card = owned.get(slot.cardId());
            if (card == null || card.cardType() != type.cardType() || !equippedIds.add(card.id())) {
                throw invalid(
                        "Every slotted card must be owned, distinct, and match its slot type.");
            }
            if (type == SlotType.TACTICAL_DECK
                    && ((PlayPayload) card.payload()).tier() != PlayPayload.Tier.TACTICAL) {
                throw invalid("Only tactical plays can be slotted in the tactical deck.");
            }
            if (type != SlotType.EQUIPMENT && slot.attachedToCardId() != null) {
                throw invalid("Only equipment may have an attachment.");
            }
            if (type == SlotType.BATTER || type == SlotType.PITCHER)
                players.put(card.id(), card.cardType());
            counts.merge(type, 1, Integer::sum);
            cost += card.loadoutCost();
        }
        if (counts.getOrDefault(SlotType.BATTER, 0) != 8
                || counts.getOrDefault(SlotType.PITCHER, 0) != 1
                || counts.getOrDefault(SlotType.STADIUM, 0) != 1
                || counts.getOrDefault(SlotType.PITCH, 0) < 2
                || counts.getOrDefault(SlotType.TACTICAL_DECK, 0) < 6) {
            throw invalid(
                    "Equip eight batters, one pitcher, one stadium, two to four pitches, and six to ten tactical plays.");
        }
        var equipmentCounts = new HashMap<Long, Integer>();
        for (Slot slot : slots) {
            if (slot.slotType() != SlotType.EQUIPMENT) continue;
            CardType player = players.get(slot.attachedToCardId());
            var item = (EquipmentPayload) owned.get(slot.cardId()).payload();
            if (player == null
                    || !accepts(item, player)
                    || equipmentCounts.merge(slot.attachedToCardId(), 1, Integer::sum) > 2) {
                throw invalid(
                        "Attach compatible equipment to an equipped player, at most two per player.");
            }
        }
        if (cost > MAX_COST) throw invalid("Loadouts may cost at most " + MAX_COST + " points.");
        return cost;
    }

    private static boolean accepts(EquipmentPayload item, CardType player) {
        return item.slotTarget() == EquipmentPayload.SlotTarget.ANY
                || item.slotTarget().name().equals(player.name());
    }

    private Map<Long, Card> ownedById(long userId) {
        return cards.findOwned(userId).stream().collect(Collectors.toMap(Card::id, card -> card));
    }

    private void lockUser(long userId) {
        if (!loadouts.lockUser(userId)) throw new UnauthorizedException();
    }

    private InvalidLoadoutException invalid(String message) {
        return new InvalidLoadoutException(message);
    }
}
