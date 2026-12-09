package com.dugoutsanddragons.dto;

import com.dugoutsanddragons.model.Card;
import com.dugoutsanddragons.model.CardOrigin;
import com.dugoutsanddragons.model.CardRarity;
import com.dugoutsanddragons.model.CardType;
import com.dugoutsanddragons.model.SignatureTrait;

import java.util.List;

public final class CardDtos {
    private CardDtos() {}

    public record OwnedCard(
            long id,
            CardType cardType,
            CardRarity rarity,
            CardOrigin origin,
            String name,
            int loadoutCost,
            SignatureTrait traitCode,
            Card.Payload payload) {
        public static OwnedCard from(Card card) {
            return new OwnedCard(
                    card.id(),
                    card.cardType(),
                    card.rarity(),
                    card.origin(),
                    card.name(),
                    card.loadoutCost(),
                    card.traitCode(),
                    card.payload());
        }
    }

    public enum SlotType {
        BATTER(CardType.BATTER, 8),
        PITCHER(CardType.PITCHER, 1),
        PITCH(CardType.PITCH, 4),
        EQUIPMENT(CardType.EQUIPMENT, 18),
        STADIUM(CardType.STADIUM, 1),
        TACTICAL_DECK(CardType.PLAY, 10);

        private final CardType cardType;
        private final int capacity;

        SlotType(CardType cardType, int capacity) {
            this.cardType = cardType;
            this.capacity = capacity;
        }

        public CardType cardType() {
            return cardType;
        }

        public int capacity() {
            return capacity;
        }
    }

    public record Slot(SlotType slotType, Integer slotIndex, Long cardId, Long attachedToCardId) {}

    public record LoadoutRequest(List<Slot> slots) {}

    public record LoadoutResponse(int totalCost, int maxCost, List<Slot> slots) {}

    public record DeckRequest(String name, List<Slot> slots, Boolean activate) {}

    public record DeckResponse(
            long id, String name, boolean active, int totalCost, int maxCost, List<Slot> slots) {}

    public record DeckListResponse(Long activeDeckId, int maxCost, List<DeckResponse> decks) {}
}
