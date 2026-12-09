package com.dugoutsanddragons.model;

public record Card(
        Long id,
        CardType cardType,
        CardRarity rarity,
        CardOrigin origin,
        String setCode,
        Long generationSeed,
        String name,
        int loadoutCost,
        SignatureTrait traitCode,
        Payload payload) {
    public sealed interface Payload
            permits BatterPayload,
                    PitcherPayload,
                    PitchPayload,
                    EquipmentPayload,
                    PlayPayload,
                    StadiumPayload {}
}
