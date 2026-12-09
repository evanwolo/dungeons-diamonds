package com.dugoutsanddragons.engine;

import com.dugoutsanddragons.model.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class MatchupResolverTest {
    @Test
    void naturalOneWinsOverHighModifiedCommandAndUsesCorner() {
        var dice = new FixedDiceRoller().uniforms(.5, .5).integers(0, 3);
        var fixture = GameEngineTest.fixture();
        var result = new MatchupResolver(dice).resolvePitch(fixture.home().pitcher(),
                fixture.home().arsenal().getFirst(), fixture.basicPlays().getFirst(),
                (StadiumPayload) fixture.stadium().payload(), 100);
        assertThat(result.pitch().zone()).isEqualTo(PendingPitch.Zone.WILD_PITCH);
        assertThat(result.pitch().row()).isEqualTo(4);
        assertThat(result.pitch().column()).isEqualTo(4);
        assertThat(result.remainingStamina()).isEqualTo(96);
    }

    @Test
    void naturalTwentyGuaranteesContactAgainstHighStuff() {
        var fixture = GameEngineTest.fixture();
        var stadium = (StadiumPayload) fixture.stadium().payload();
        var take = (PlayPayload) fixture.basicPlays().get(1).payload();
        var attack = (PlayPayload) fixture.basicPlays().getFirst().payload();
        var pitcher = fixture.home().pitcher();
        var pitch = fixture.home().arsenal().getFirst();
        var batter = fixture.away().lineup().getFirst();
        var pending = new PendingPitch(pitch.id(), 30, PitchPayload.PitchClass.FASTBALL, 95, 2300,
                10, PendingPitch.Zone.BALL, 0, 0, 5, 3, 12, 0);
        var offense = new PlayPayload(take.side(), take.tier(), "CONTACT_SWING", 0, 0, 13, 0, 0, null);
        var result = new MatchupResolver(new FixedDiceRoller().integers(19,19)).resolveSwing(batter,
                pitcher, pitch, offense, attack, pending, stadium,
                new MatchupResolver.SwingContext(0, 0, false, false, null, null, false));
        assertThat(result.result()).isEqualTo(MatchupResolver.PlateResult.CONTACT);
        assertThat(result.contact().margin()).isEqualTo(8);
    }

    @Test
    void resolvePitchPlacesDottedOutcomeOnRequestedShadowCell() {
        var dice = new FixedDiceRoller().uniforms(.5, .5).integers(19);
        var fixture = GameEngineTest.fixture();
        var result = new MatchupResolver(dice).resolvePitch(fixture.home().pitcher(),
                fixture.home().arsenal().getFirst(), fixture.basicPlays().getFirst(),
                (StadiumPayload) fixture.stadium().payload(), 100, 1, 3);
        assertThat(result.pitch().zone()).isEqualTo(PendingPitch.Zone.DOTTED);
        assertThat(result.pitch().row()).isEqualTo(1);
        assertThat(result.pitch().column()).isEqualTo(3);
    }
}
