import { apiRequest, clearApiError, showView } from './api.js';
import { connect } from './ws.js';
import { renderField } from './svg-board.js';

let currentGame;

export function stopGame() {
    currentGame?.stop();
    currentGame = undefined;
}

function cardText(tag, value, className) {
    const node = document.createElement(tag);
    node.textContent = value;
    if (className) node.className = className;
    return node;
}

function renderPlayer(container, role, player, stamina) {
    const stats = document.createElement('dl');
    for (const [label, key] of [['STR', 'str'], ['DEX', 'dex'], ['CON', 'con'],
        ['INT', 'intStat'], ['WIS', 'wis'], ['CHA', 'cha']]) {
        const stat = document.createElement('div');
        stat.append(cardText('dt', label), cardText('dd', player.effectiveStats[key]));
        stats.append(stat);
    }
    container.replaceChildren(cardText('span', role, 'card-type'), cardText('h3', player.card.name),
        cardText('span', player.card.rarity, 'card-rarity'), stats);
    if (stamina) container.append(cardText('small', 'Stamina ' + stamina.current + '/' + stamina.max));
}

function renderHand(hand, name, cards, previous) {
    const selected = cards.some(card => String(card.id) === previous) ? previous : String(cards[0]?.id);
    hand.replaceChildren(...cards.map(card => {
        const face = document.createElement('label');
        face.className = 'action-card';
        const input = document.createElement('input');
        input.type = 'radio';
        input.name = name;
        input.value = String(card.id);
        input.required = true;
        input.checked = input.value === selected;
        const payload = card.payload ?? {};
        const isPitch = name === 'pitch';
        face.append(input, cardText('span', isPitch ? 'Pitch' : payload.tier + ' play', 'card-type'),
            cardText('strong', card.name));
        if (isPitch && payload.baseVeloMph != null) {
            face.append(cardText('small', payload.baseVeloMph + ' mph'));
        }
        if (card.rarity) face.append(cardText('span', card.rarity, 'card-rarity'));
        return face;
    }));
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
        'move-fields', 'pitch-field', 'pitch', 'play', 'events', 'telemetry', 'chat', 'chat-form',
        'message', 'send', 'concede', 'result', 'result-title', 'final-score', 'rewards', 'return']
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
        ui.concede.disabled = submitting || !synchronized;
    }

    function render(view) {
        const ownTurn = view.status === 'ACTIVE' && view.isViewerTurn;
        const pitching = view.turnPhase === 'AWAITING_PITCH';
        ui.status.textContent = view.status !== 'ACTIVE' ? 'Game ended.'
            : ownTurn ? (pitching ? 'Your turn to pitch.' : 'Your turn to bat.') : 'Opponent’s turn.';
        ui.score.textContent = 'Away ' + view.awayScore + ' · Home ' + view.homeScore + ' — '
            + (view.half === 'TOP' ? 'Top' : 'Bottom') + ' of inning ' + view.inning;
        renderPlayer(ui.batter, 'Batter', view.activeBatter);
        renderPlayer(ui.pitcher, 'Pitcher', view.activePitcher, view.pitcherStamina);
        ui.hint.hidden = view.scoutingHint == null;
        ui.hint.textContent = view.scoutingHint ?? '';
        ui.telemetry.textContent = statsText(view.latestEvent);
        ui.telemetry.hidden = !ui.telemetry.textContent;
        ui.events.replaceChildren(...view.recentEvents.map(event => {
            const row = document.createElement('li');
            row.textContent = event.outcomeText;
            return row;
        }));
        ui.concede.hidden = view.status !== 'ACTIVE';
        if (view.status !== 'ACTIVE') {
            const viewerId = view.viewerSide === 'HOME' ? view.homeUserId : view.awayUserId;
            ui['result-title'].textContent = viewerId === view.winnerUserId ? 'You won.' : 'You lost.';
            ui['final-score'].textContent = (view.status === 'CONCEDED' ? 'Conceded' : 'Final')
                + ' — Away ' + view.awayScore + ' · Home ' + view.homeScore;
            ui.rewards.replaceChildren(...(view.postMatchRewards.length
                ? view.postMatchRewards.map(card => cardText('li', card.name + ' · ' + card.rarity))
                : [cardText('li', 'No cards awarded.')]));
            if (!ui.result.open) ui.result.showModal();
        }
        if (!state || state.turnNumber !== view.turnNumber || state.status !== view.status) {
            const previous = view.latestEvent?.turnNumber === state?.turnNumber
                && view.turnNumber === state?.turnNumber + 1 ? state : null;
            renderField(field, view, previous);
        }
        ui.move.hidden = !ownTurn;
        ui['pitch-field'].hidden = !pitching;
        const side = pitching ? 'DEFENSE' : 'OFFENSE';
        const plays = ownTurn ? [...view.basicPlays, ...view.tacticalHand.filter(card => card.payload.side === side)] : [];
        renderHand(ui.pitch, 'pitch', ownTurn && pitching ? view.pitcherArsenal : [], ui.move.elements.pitch?.value);
        renderHand(ui.play, 'play', plays, ui.move.elements.play?.value);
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
                            render(view);
                            state = view;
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
        const playCardId = Number(ui.move.elements.play?.value);
        const pitchCardId = Number(ui.move.elements.pitch?.value);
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
    const messages = new Map();
    function mergeChat(batch) {
        for (const msg of batch) {
            if (msg.roomType === 'GAME' && msg.gameId === gameId) messages.set(msg.id, msg);
        }
        const sorted = [...messages.values()].sort((a, b) => a.id - b.id);
        for (const old of sorted.slice(0, -50)) messages.delete(old.id);
        ui.chat.replaceChildren(...sorted.slice(-50).map(msg => cardText('li', msg.username + ': ' + msg.message)));
    }
    async function loadChat() {
        try {
            const batch = await apiRequest('GET', endpoint + '/chat');
            if (active) mergeChat(batch);
        } catch {
            // The API error banner reports history failures; live messages remain available.
        }
    }
    ui['chat-form'].onsubmit = event => {
        event.preventDefault();
        const message = ui.message.value.trim();
        if (!message || [...message].length > 500) {
            ui.status.textContent = 'Enter a message of 1–500 characters.';
            return;
        }
        if (socket.send('CHAT_SEND', { roomType: 'GAME', gameId, message })) ui.message.value = '';
    };
    ui.concede.onclick = async () => {
        if (!active || submitting || !synchronized || state?.status !== 'ACTIVE'
            || !window.confirm('Concede this game to your opponent?')) return;
        submitting = true;
        updateControls();
        try {
            await apiRequest('POST', endpoint + '/concede');
        } catch {
            // Reload authoritative state even if the request outcome is uncertain.
        } finally {
            if (active) {
                await refresh();
                submitting = false;
                if (active) updateControls();
            }
        }
    };
    ui.result.oncancel = event => event.preventDefault();
    ui.return.onclick = () => showView('view-lobby');
    socket.on('CHAT_MESSAGE', msg => { if (active) mergeChat([msg]); });
    socket.on('close', () => { ui.message.disabled = ui.send.disabled = true; });
    socket.on('open', () => {
        socket.send('JOIN_GAME', { gameId });
        ui.message.disabled = ui.send.disabled = false;
        loadChat();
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
        ui.message.disabled = ui.send.disabled = true;
        ui.message.value = '';
        ui.chat.replaceChildren();
        ui.concede.hidden = true;
        ui.concede.onclick = ui.return.onclick = ui['chat-form'].onsubmit = null;
        if (ui.result.open) ui.result.close();
        ui.rewards.replaceChildren();
        ui.refresh.onclick = null;
        ui.move.onsubmit = null;
        ui.move.hidden = true;
        ui.events.replaceChildren();
        ui.pitch.replaceChildren();
        ui.play.replaceChildren();
        field.replaceChildren();
        for (const name of ['score', 'batter', 'pitcher', 'hint', 'telemetry']) ui[name].textContent = '';
    } };
    loadChat();
    refresh();
}
