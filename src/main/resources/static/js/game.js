import { apiRequest, clearApiError } from './api.js';
import { connect } from './ws.js';
import { renderField } from './svg-board.js';

let currentGame;

export function stopGame() {
    currentGame?.stop();
    currentGame = undefined;
}

function addOption(select, card, label) {
    const option = document.createElement('option');
    option.value = String(card.id);
    option.textContent = label;
    select.append(option);
}

function activeCard(label, player) {
    const stats = player.effectiveStats;
    return label + ': ' + player.card.name + ' (' + player.card.rarity + ') — STR ' + stats.str
        + ', DEX ' + stats.dex + ', CON ' + stats.con + ', INT ' + stats.intStat
        + ', WIS ' + stats.wis + ', CHA ' + stats.cha;
}

function statsText(event) {
    if (!event) return '';
    const details = [];
    if (event.diceLog?.commandDie != null) {
        details.push('Command ' + event.diceLog.commandDie + ' → ' + event.diceLog.commandTotal);
    }
    if (event.diceLog?.swingDie != null && event.diceLog?.stuffDie != null) {
        details.push('Swing ' + event.diceLog.swingScore + ' vs. stuff ' + event.diceLog.stuffScore);
    }
    if (event.telemetry) {
        details.push(event.telemetry.exitVelocityMph.toFixed(1) + ' mph · '
            + event.telemetry.launchAngleDeg.toFixed(1) + '° launch');
    }
    return details.join(' · ');
}

export function startGame(id) {
    const gameId = Number(id);
    if (!Number.isSafeInteger(gameId) || gameId <= 0 || currentGame?.gameId === gameId) return;
    stopGame();

    const endpoint = '/api/games/' + gameId;
    const ui = Object.fromEntries(['status', 'refresh', 'score', 'batter', 'pitcher', 'hint', 'move',
        'move-fields', 'pitch-field', 'pitch', 'play', 'events', 'telemetry']
        .map(name => [name, document.querySelector('#game-' + name)]));
    const field = document.querySelector('#baseball-field');
    let state;
    let active = true;
    let submitting = false;
    let fetchPending = false;
    let hydration;
    let synchronized = false;
    ui.status.textContent = 'Loading game…';
    ui.move.hidden = true;

    function updateControls() {
        ui['move-fields'].disabled = submitting || !synchronized;
        ui.refresh.disabled = Boolean(hydration);
    }

    function render(view) {
        const ownTurn = view.status === 'ACTIVE' && view.isViewerTurn;
        const pitching = view.turnPhase === 'AWAITING_PITCH';
        ui.status.textContent = view.status !== 'ACTIVE' ? 'Game ended.'
            : ownTurn ? (pitching ? 'Your turn to pitch.' : 'Your turn to bat.') : 'Opponent’s turn.';
        ui.score.textContent = 'Away ' + view.awayScore + ' · Home ' + view.homeScore + ' — '
            + (view.half === 'TOP' ? 'Top' : 'Bottom') + ' of inning ' + view.inning;
        ui.batter.textContent = activeCard('Batter', view.activeBatter);
        ui.pitcher.textContent = activeCard('Pitcher', view.activePitcher)
            + ' · Stamina ' + view.pitcherStamina.current + '/' + view.pitcherStamina.max;
        ui.hint.hidden = view.scoutingHint == null;
        ui.hint.textContent = view.scoutingHint ?? '';
        ui.telemetry.textContent = statsText(view.latestEvent);
        ui.telemetry.hidden = !ui.telemetry.textContent;
        ui.events.replaceChildren(...view.recentEvents.map(event => {
            const row = document.createElement('li');
            row.textContent = event.outcomeText;
            return row;
        }));
        renderField(field, view);
        ui.move.hidden = !ownTurn;
        ui['pitch-field'].hidden = !pitching;
        ui.pitch.required = pitching;
        const previousPitch = ui.pitch.value;
        const previousPlay = ui.play.value;
        ui.pitch.replaceChildren();
        ui.play.replaceChildren();
        if (ownTurn) {
            const side = pitching ? 'DEFENSE' : 'OFFENSE';
            const plays = [...view.basicPlays, ...view.tacticalHand.filter(card => card.payload.side === side)];
            if (pitching) {
                for (const card of view.pitcherArsenal) addOption(ui.pitch, card, card.name);
                if (view.pitcherArsenal.some(card => String(card.id) === previousPitch)) ui.pitch.value = previousPitch;
            }
            for (const card of plays) {
                const name = card.payload.tier === 'TACTICAL' ? card.name + ' (tactical)' : card.name;
                addOption(ui.play, card, name);
            }
            if (plays.some(card => String(card.id) === previousPlay)) ui.play.value = previousPlay;
        }
    }

    function refresh() {
        if (!active) return;
        fetchPending = true;
        synchronized = false;
        if (!hydration) {
            hydration = (async () => {
                while (active && fetchPending) {
                    fetchPending = false;
                    try {
                        const view = await apiRequest('GET', endpoint + '/state');
                        if (!active) return;
                        if (!fetchPending) {
                            state = view;
                            render(view);
                            synchronized = true;
                        }
                    } catch (error) {
                        if (active) ui.status.textContent = error.message;
                    }
                }
            })().finally(() => {
                hydration = undefined;
                if (active) updateControls();
            });
        }
        updateControls();
        return hydration;
    }

    ui.refresh.onclick = () => {
        clearApiError();
        refresh();
    };
    ui.move.onsubmit = async event => {
        event.preventDefault();
        if (!active || submitting || !synchronized || !state?.isViewerTurn || state.status !== 'ACTIVE') return;
        const pitching = state.turnPhase === 'AWAITING_PITCH';
        const playCardId = Number(ui.play.value);
        const pitchCardId = Number(ui.pitch.value);
        if (!playCardId || (pitching && !pitchCardId)) return;
        const move = pitching ? { actionType: 'PITCH', pitchCardId, playCardId } : { actionType: 'BATTER_ACTION', playCardId };
        submitting = true;
        updateControls();
        clearApiError();
        try {
            await apiRequest('POST', endpoint + '/move', move);
        } catch {
            // apiRequest reports the error. Refetch because it may be a stale or already applied move.
        } finally {
            if (active) {
                await refresh();
                submitting = false;
                if (active) updateControls();
            }
        }
    };

    const socket = connect();
    socket.on('open', () => {
        socket.send('JOIN_GAME', { gameId });
        refresh();
    });
    socket.on('GAME_STATE_UPDATED', payload => {
        if (payload.gameId === gameId && (!state || payload.turnNumber > state.turnNumber)) refresh();
    });
    socket.on('GAME_OVER', payload => {
        if (payload.gameId === gameId) refresh();
    });
    socket.on('WS_ERROR', error => { ui.status.textContent = error.message; });

    currentGame = { gameId, stop() {
        active = false;
        socket.close();
        ui.refresh.onclick = null;
        ui.move.onsubmit = null;
        ui.move.hidden = true;
        ui.events.replaceChildren();
        ui.pitch.replaceChildren();
        ui.play.replaceChildren();
        field.replaceChildren();
        for (const name of ['score', 'batter', 'pitcher', 'hint', 'telemetry']) ui[name].textContent = '';
    } };
    refresh();
}
