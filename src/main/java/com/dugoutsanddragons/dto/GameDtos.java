package com.dugoutsanddragons.dto;

import com.dugoutsanddragons.dto.CardDtos.OwnedCard;
import com.dugoutsanddragons.model.BattedBallTelemetry;
import com.dugoutsanddragons.model.Card;
import com.dugoutsanddragons.model.CardRarity;
import com.dugoutsanddragons.model.DiceLog;
import com.dugoutsanddragons.model.GameState;
import com.dugoutsanddragons.model.PitchPrediction;
import com.dugoutsanddragons.model.SignatureTrait;

import java.util.List;

public final class GameDtos {
    private GameDtos() {}

    public enum ViewerSide {
        HOME,
        AWAY
    }

    public enum ActionType {
        PITCH,
        BATTER_ACTION
    }

    public record MoveRequest(
            ActionType actionType,
            Long pitchCardId,
            Long playCardId,
            Integer targetRow,
            Integer targetCol,
            PitchPrediction predictedPitch) {
        public MoveRequest(ActionType actionType, Long pitchCardId, Long playCardId) {
            this(actionType, pitchCardId, playCardId, null, null, null);
        }

        public MoveRequest(
                ActionType actionType,
                Long pitchCardId,
                Long playCardId,
                Integer targetRow,
                Integer targetCol) {
            this(actionType, pitchCardId, playCardId, targetRow, targetCol, null);
        }
    }

    public record MoveResponse(boolean accepted, int turnNumber, GameState.Status gameStatus) {}

    public record ConcedeResponse(long gameId, GameState.Status status, long winnerUserId) {}

    public record ArsenalCard(
            long id,
            String name,
            CardRarity rarity,
            SignatureTrait traitCode,
            Card.Payload payload) {}

    public record EffectiveStats(int str, int dex, int con, int intStat, int wis, int cha) {}

    public record ActiveCard(OwnedCard card, EffectiveStats effectiveStats) {}

    public record Stamina(int current, int max) {}

    public record EventSummary(
            int turnNumber,
            int inning,
            GameState.Half half,
            String outcomeCode,
            String outcomeText) {}

    public record LatestEvent(
            int turnNumber,
            int inning,
            GameState.Half half,
            String outcomeCode,
            String outcomeText,
            DiceLog diceLog,
            BattedBallTelemetry telemetry) {}

    public record BaseRunners(ActiveCard first, ActiveCard second, ActiveCard third) {}

    public record StateView(
            long gameId,
            GameState.Status status,
            Long winnerUserId,
            long homeUserId,
            long awayUserId,
            int totalInnings,
            int turnNumber,
            int inning,
            GameState.Half half,
            long currentTurnUserId,
            GameState.Phase turnPhase,
            int outs,
            int balls,
            int strikes,
            int homeScore,
            int awayScore,
            GameState.Bases bases,
            BaseRunners baseRunners,
            OwnedCard stadium,
            ActiveCard activeBatter,
            ActiveCard activePitcher,
            List<ActiveCard> fielders,
            List<ActiveCard> battingLineup,
            int activeBatterIndex,
            Stamina pitcherStamina,
            ViewerSide viewerSide,
            boolean isViewerTurn,
            List<ArsenalCard> pitcherArsenal,
            List<OwnedCard> basicPlays,
            List<OwnedCard> tacticalHand,
            String scoutingHint,
            LatestEvent latestEvent,
            List<EventSummary> recentEvents,
            List<OwnedCard> postMatchRewards) {}

    public record StateUpdated(long gameId, int turnNumber) {}

    public record GameOver(long gameId, GameState.Status status, long winnerUserId) {}
}
