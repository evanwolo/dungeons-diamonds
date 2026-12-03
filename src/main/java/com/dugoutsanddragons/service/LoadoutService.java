package com.dugoutsanddragons.service;

import com.dugoutsanddragons.dto.CardDtos.*;
import com.dugoutsanddragons.engine.CardGenerator;
import com.dugoutsanddragons.exception.InvalidLoadoutException;
import com.dugoutsanddragons.exception.UnauthorizedException;
import com.dugoutsanddragons.model.*;
import com.dugoutsanddragons.repository.CardRepository;
import com.dugoutsanddragons.repository.LoadoutRepository;
import com.dugoutsanddragons.repository.LoadoutRepository.SlotRow;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LoadoutService {
    private static final int MAX_COST = 30;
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
        if (request == null || request.slots() == null || request.slots().size() > 30) {
            throw invalid("Provide a slots array with at most 30 assignments.");
        }
        int cost = validate(request.slots(), ownedById(userId));
        replaceSlots(userId, request.slots());
        return new LoadoutResponse(cost, MAX_COST, readSlots(userId));
    }

    @Transactional
    public void provisionStarterIfEmpty(long userId) {
        lockUser(userId);
        if (cards.hasOwned(userId)) return;

        var seeds = new SplittableRandom(userId);
        var basic = cards.findSeedCards("BASIC_CORE", CardOrigin.CURATED);
        var basicPlays = basic.stream()
                .filter(card -> card.payload() instanceof PlayPayload play && play.tier() == PlayPayload.Tier.BASIC)
                .toList();
        if (basicPlays.size() != 6) throw new IllegalStateException("Six basic seed plays are required.");
        basicPlays.forEach(card -> cards.grant(userId, card.id(), CardRepository.Source.BASIC_GRANT));
        Card stadium = basic.stream().filter(card -> card.cardType() == CardType.STADIUM
                && "Ironworks Field".equals(card.name())).findFirst().orElseThrow();

        var slots = new ArrayList<Slot>();
        cards.grant(userId, stadium.id(), CardRepository.Source.STARTER);
        slots.add(new Slot(SlotType.STADIUM, 0, stadium.id(), null));
        for (int index = 0; index < 4; index++) {
            var rarity = index == 3 ? CardRarity.UNCOMMON : CardRarity.COMMON;
            slots.add(generateSlot(userId, seeds, SlotType.BATTER, index, rarity, null, card -> true));
        }
        long batterId = slots.get(1).cardId();
        Slot pitcher = generateSlot(userId, seeds, SlotType.PITCHER, 0, CardRarity.UNCOMMON, null, card -> true);
        slots.add(pitcher);
        var pitchClasses = PitchPayload.PitchClass.values();
        for (int index = 0; index < 3; index++) {
            var pitchClass = pitchClasses[index];
            var rarity = index == 2 ? CardRarity.RARE : CardRarity.COMMON;
            slots.add(generateSlot(userId, seeds, SlotType.PITCH, index, rarity, null,
                    card -> ((PitchPayload) card.payload()).pitchClass() == pitchClass));
        }
        slots.add(generateSlot(userId, seeds, SlotType.EQUIPMENT, 0, CardRarity.COMMON, batterId,
                card -> accepts((EquipmentPayload) card.payload(), CardType.BATTER)));
        slots.add(generateSlot(userId, seeds, SlotType.EQUIPMENT, 1, CardRarity.COMMON, pitcher.cardId(),
                card -> accepts((EquipmentPayload) card.payload(), CardType.PITCHER)));
        for (int index = 0; index < 6; index++) {
            slots.add(generateSlot(userId, seeds, SlotType.TACTICAL_DECK, index, CardRarity.COMMON, null, card -> true));
        }
        validate(slots, ownedById(userId));
        replaceSlots(userId, slots);
    }

    private List<Slot> readSlots(long userId) {
        return loadouts.find(userId).stream().map(row -> new Slot(SlotType.valueOf(row.slotType()),
                row.slotIndex(), row.cardId(), row.attachedToCardId())).toList();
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
        loadouts.replace(userId, slots.stream().map(slot -> new SlotRow(slot.slotType().name(),
                slot.slotIndex(), slot.cardId(), slot.attachedToCardId())).toList());
    }

    private Slot generateSlot(long userId, SplittableRandom seeds, SlotType type, int index,
                              CardRarity rarity, Long attachment, Predicate<Card> eligible) {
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
            if (slot == null || slot.slotType() == null || slot.slotIndex() == null || slot.cardId() == null) {
                throw invalid("Each slot needs a type, index, and card ID.");
            }
            SlotType type = slot.slotType();
            if (slot.slotIndex() < 0 || slot.slotIndex() >= type.capacity()
                    || !indexes.computeIfAbsent(type, unused -> new HashSet<>()).add(slot.slotIndex())) {
                throw invalid("Slot indexes must be valid and unique within each slot type.");
            }
            Card card = owned.get(slot.cardId());
            if (card == null || card.cardType() != type.cardType() || !equippedIds.add(card.id())) {
                throw invalid("Every slotted card must be owned, distinct, and match its slot type.");
            }
            if (type == SlotType.TACTICAL_DECK && ((PlayPayload) card.payload()).tier() != PlayPayload.Tier.TACTICAL) {
                throw invalid("Only tactical plays can be slotted in the tactical deck.");
            }
            if (type != SlotType.EQUIPMENT && slot.attachedToCardId() != null) {
                throw invalid("Only equipment may have an attachment.");
            }
            if (type == SlotType.BATTER || type == SlotType.PITCHER) players.put(card.id(), card.cardType());
            counts.merge(type, 1, Integer::sum);
            cost += card.loadoutCost();
        }
        if (counts.getOrDefault(SlotType.BATTER, 0) != 4 || counts.getOrDefault(SlotType.PITCHER, 0) != 1
                || counts.getOrDefault(SlotType.STADIUM, 0) != 1 || counts.getOrDefault(SlotType.PITCH, 0) < 2
                || counts.getOrDefault(SlotType.TACTICAL_DECK, 0) < 6) {
            throw invalid("Equip four batters, one pitcher, one stadium, two to four pitches, and six to ten tactical plays.");
        }
        var equipmentCounts = new HashMap<Long, Integer>();
        for (Slot slot : slots) {
            if (slot.slotType() != SlotType.EQUIPMENT) continue;
            CardType player = players.get(slot.attachedToCardId());
            var item = (EquipmentPayload) owned.get(slot.cardId()).payload();
            if (player == null || !accepts(item, player)
                    || equipmentCounts.merge(slot.attachedToCardId(), 1, Integer::sum) > 2) {
                throw invalid("Attach compatible equipment to an equipped player, at most two per player.");
            }
        }
        if (cost > MAX_COST) throw invalid("Loadouts may cost at most 30 points.");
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
