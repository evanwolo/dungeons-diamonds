import { apiRequest, clearApiError, showView } from './api.js';
import { connect } from './ws.js';
import { renderField } from './svg-board.js';
import { cardArt } from './cards.js';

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

function renderScoreboard(container, view) {
    const frameCount = Math.max(view.totalInnings ?? 3, view.inning ?? 1);
    const linescore = document.createElement('div');
    linescore.className = 'scoreboard-linescore';

    const head = document.createElement('div');
    head.className = 'scoreboard-line-row scoreboard-line-head';
    head.append(cardText('span', 'INN', 'scoreboard-line-label'));
    for (let n = 1; n <= frameCount; n++) {
        head.append(cardText('span', String(n), 'scoreboard-frame scoreboard-frame-head'
            + (view.status === 'ACTIVE' && n === view.inning ? ' is-current' : '')));
    }
    head.append(cardText('span', 'R', 'scoreboard-frame scoreboard-frame-head scoreboard-runs-head'));
    linescore.append(head);

    for (const [side, label, runs, batting] of [
        ['AWAY', 'Away', view.awayScore, view.half === 'TOP'],
        ['HOME', 'Home', view.homeScore, view.half === 'BOTTOM']
    ]) {
        const row = document.createElement('div');
        row.className = 'scoreboard-team scoreboard-line-row' + (view.status === 'ACTIVE' && batting ? ' is-batting' : '');
        const name = document.createElement('span');
        name.className = 'scoreboard-team-name';
        name.append(cardText('span', '', 'scoreboard-bat-dot'), cardText('span', label));
        if (view.viewerSide === side) name.append(cardText('span', 'You', 'scoreboard-you'));
        row.append(name);
        for (let n = 1; n <= frameCount; n++) {
            const isActive = view.status === 'ACTIVE' && n === view.inning && batting;
            const isComplete = view.status !== 'ACTIVE' || n < view.inning
                || (n === view.inning && side === 'AWAY' && view.half === 'BOTTOM');
            const stateClass = isActive ? ' is-active' : isComplete ? ' is-complete' : '';
            const symbol = isActive ? '●' : isComplete ? '✓' : '·';
            row.append(cardText('span', symbol, 'scoreboard-frame' + stateClass));
        }
        row.append(cardText('span', String(runs), 'scoreboard-runs'));
        linescore.append(row);
    }

    const inning = document.createElement('div');
    inning.className = 'scoreboard-inning';
    const halfLabel = view.status === 'ACTIVE'
        ? (view.half === 'TOP' ? '▲ TOP' : '▼ BOT')
        : (view.status === 'CONCEDED' ? 'CONC' : 'FINAL');
    inning.append(
        cardText('span', halfLabel, 'scoreboard-half'),
        cardText('span', String(view.inning), 'scoreboard-inning-num')
    );
    if (view.totalInnings != null) {
        inning.append(cardText('span', 'of ' + view.totalInnings, 'scoreboard-inning-total'));
    }

    const bases = view.bases ?? {};
    const diamond = document.createElement('div');
    diamond.className = 'scoreboard-diamond';
    for (const base of ['second', 'first', 'third']) {
        diamond.append(cardText('span', '', 'scoreboard-base scoreboard-base-' + base
            + (bases[base] != null ? ' is-occupied' : '')));
    }

    const bso = document.createElement('div');
    bso.className = 'scoreboard-bso';
    for (const [label, count, size, tone] of [
        ['B', view.balls ?? 0, 4, 'is-ball'],
        ['S', view.strikes ?? 0, 3, 'is-strike'],
        ['O', view.outs ?? 0, 3, 'is-out']
    ]) {
        const row = document.createElement('div');
        row.className = 'scoreboard-bso-row';
        const pips = document.createElement('div');
        pips.className = 'scoreboard-pips';
        for (let i = 0; i < size; i++) {
            pips.append(cardText('span', '', 'scoreboard-pip' + (i < count ? ' is-lit ' + tone : '')));
        }
        row.append(cardText('span', label, 'scoreboard-bso-label'), pips);
        bso.append(row);
    }

    container.replaceChildren(linescore, inning, diamond, bso);
}

function renderPlayer(container, role, player, stamina, spriteKind = role) {
    const stats = document.createElement('dl');
    for (const [label, key] of [['STR', 'str'], ['DEX', 'dex'], ['CON', 'con'],
        ['INT', 'intStat'], ['WIS', 'wis'], ['CHA', 'cha']]) {
        const stat = document.createElement('div');
        stat.append(cardText('dt', label), cardText('dd', player.effectiveStats[key]));
        stats.append(stat);
    }
    if (container.dataset) container.dataset.rarity = String(player.card.rarity ?? 'COMMON').toUpperCase();
    if (container.style) {
        const pct = stamina?.max ? Math.max(0, Math.min(100, Math.round(stamina.current / stamina.max * 100))) : 100;
        container.style.setProperty('--stamina-pct', pct + '%');
    }
    container.replaceChildren(cardText('span', role, 'card-type'), cardText('h3', player.card.name),
        cardText('span', player.card.rarity, 'card-rarity'), cardArt(spriteKind), stats);
    if (stamina) container.append(cardText('small', 'Stamina ' + stamina.current + '/' + stamina.max));
}

function renderHand(hand, name, cards, previous) {
    const selected = cards.some(card => String(card.id) === previous) ? previous : String(cards[0]?.id);
    const sameHand = hand.children.length === cards.length
        && cards.every((card, index) => hand.children[index]?.children?.[0]?.value === String(card.id));
    if (sameHand) {
        for (const face of hand.children) {
            const radio = face.children[0];
            if (radio) radio.checked = radio.value === selected;
        }
        return;
    }
    hand.replaceChildren(...cards.map(card => {
        const face = document.createElement('label');
        face.className = 'action-card';
        if (face.dataset) face.dataset.rarity = String(card.rarity ?? 'COMMON').toUpperCase();
        const input = document.createElement('input');
        input.type = 'radio';
        input.name = name;
        input.value = String(card.id);
        input.required = true;
        input.checked = input.value === selected;
        const payload = card.payload ?? {};
        const isPitch = name === 'pitch';
        face.append(input, cardText('span', isPitch ? 'Pitch' : payload.tier + ' play', 'card-type'),
            cardArt(name), cardText('strong', card.name));
        if (isPitch && payload.baseVeloMph != null) {
            face.append(cardText('small', payload.baseVeloMph + ' mph'));
        }
        if (card.rarity) face.append(cardText('span', card.rarity, 'card-rarity'));
        return face;
    }));
}

const STRIKE_ZONE_CELLS = [
    [1, 1, 'Up-L'], [1, 2, 'Up'], [1, 3, 'Up-R'],
    [2, 1, 'Mid-L'], [2, 2, 'Heart'], [2, 3, 'Mid-R'],
    [3, 1, 'Low-L'], [3, 2, 'Low'], [3, 3, 'Low-R']
];

const SHADOW_BUMPERS = [
    [1, 1, 'TL', 'is-tl'],
    [1, 3, 'TR', 'is-tr'],
    [3, 1, 'BL', 'is-bl'],
    [3, 3, 'BR', 'is-br']
];

function renderStrikeZone(grid, enabled, previous, onSelect) {
    if (!enabled) {
        grid.replaceChildren();
        return;
    }
    const allTargets = [
        ...STRIKE_ZONE_CELLS.map(([r, c, label]) => ({
            value: 'zone:' + r + ',' + c, row: r, col: c, playCode: 'ATTACK_ZONE',
            label, className: 'strike-zone-cell' + (r === 2 && c === 2 ? ' is-heart' : '')
        })),
        ...SHADOW_BUMPERS.map(([r, c, label, pos]) => ({
            value: 'shadow:' + r + ',' + c, row: r, col: c, playCode: 'PAINT_CORNERS',
            label, className: 'strike-zone-bumper ' + pos
        }))
    ];
    const selected = allTargets.some(t => t.value === previous) ? previous : 'zone:2,2';
    grid.replaceChildren(...allTargets.map(target => {
        const cell = document.createElement('label');
        cell.className = target.className;
        const input = document.createElement('input');
        input.type = 'radio';
        input.name = 'zone';
        input.value = target.value;
        input.required = true;
        input.checked = target.value === selected;
        input.onchange = () => onSelect(target.playCode);
        cell.append(input, cardText('span', target.label));
        return cell;
    }));
}

function statsText(event) {
    if (!event) return '';
    const details = [];
    if (event.diceLog?.commandDie != null) {
        details.push('Command ' + event.diceLog.commandDie + ' → ' + event.diceLog.commandTotal);
    }
    if (event.diceLog?.swingDie != null && event.diceLog?.stuffDie != null) {
        details.push('Swing ' + event.diceLog.swingDie + ' → ' + event.diceLog.swingScore
            + ' vs. stuff ' + event.diceLog.stuffDie + ' → ' + event.diceLog.stuffScore);
    }
    if (event.diceLog?.batterTakeDie != null && event.diceLog?.pitcherTakeDie != null) {
        details.push('Take ' + event.diceLog.batterTakeDie + ' vs. ' + event.diceLog.pitcherTakeDie);
    }
    if (event.diceLog?.stealRunnerDie != null && event.diceLog?.stealDefenseDie != null) {
        details.push('Steal ' + event.diceLog.stealRunnerDie + ' vs. ' + event.diceLog.stealDefenseDie);
    }
    if (event.telemetry) {
        details.push(event.telemetry.exitVelocityMph.toFixed(1) + ' mph · '
            + event.telemetry.launchAngleDeg.toFixed(1) + '° launch');
    }
    return details.join(' · ');
}

function isViewerPitching(view) {
    if (view.viewerSide === 'HOME' || view.viewerSide === 'AWAY') {
        return (view.viewerSide === 'HOME' && view.half === 'TOP')
            || (view.viewerSide === 'AWAY' && view.half === 'BOTTOM');
    }
    return view.turnPhase === 'AWAITING_PITCH';
}

function renderLineup(listNode, lineup, activeIndex) {
    if (!Array.isArray(lineup) || !lineup.length) {
        listNode.replaceChildren(cardText('li', 'Lineup unavailable.', 'lineup-empty'));
        return;
    }
    const onDeckIndex = (activeIndex + 1) % lineup.length;
    listNode.replaceChildren(...lineup.map((player, index) => {
        const item = document.createElement('li');
        item.className = 'lineup-item'
            + (index === activeIndex ? ' is-current' : index === onDeckIndex ? ' is-on-deck' : '');
        if (item.dataset) item.dataset.rarity = String(player.card.rarity ?? 'COMMON').toUpperCase();
        const num = cardText('span', String(index + 1), 'lineup-spot');
        const name = cardText('span', player.card.name, 'lineup-name');
        const badge = index === activeIndex
            ? cardText('span', 'At bat', 'lineup-badge is-current')
            : index === onDeckIndex
                ? cardText('span', 'On deck', 'lineup-badge is-on-deck')
                : cardText('span', player.card.rarity ?? 'COMMON', 'lineup-badge');
        item.append(num, name, badge);
        return item;
    }));
}

export function startGame(id) {
    const gameId = Number(id);
    if (!Number.isSafeInteger(gameId) || gameId <= 0 || currentGame?.gameId === gameId) return;
    stopGame();

    const endpoint = '/api/games/' + gameId;
    const ui = Object.fromEntries(['status', 'refresh', 'score', 'scoreboard', 'batter', 'pitcher',
        'runner-first', 'runner-second', 'runner-third',
        'fielder-0', 'fielder-1', 'fielder-2', 'fielder-3',
        'fielder-4', 'fielder-5', 'fielder-6', 'fielder-7', 'hint',
        'control-bar', 'turn-banner', 'bar-player', 'batter-dugout', 'on-deck',
        'lineup-toggle', 'lineup-popup', 'lineup-close', 'lineup-list',
        'move', 'move-fields', 'pitch-field', 'pitch', 'zone-field', 'strike-zone',
        'play-field', 'play', 'events', 'telemetry', 'chat', 'chat-form', 'message', 'send', 'concede', 'result',
        'result-title', 'final-score', 'rewards', 'return']
        .map(name => [name, document.querySelector('#game-' + name)]));
    const field = document.querySelector('#baseball-field');
    let state;
    let active = true;
    let submitting = false;
    let fetchPending = false;
    let hydration;
    let synchronized = false;
    ui.status.textContent = 'Loading game…';
    ui['control-bar'].hidden = true;
    ui['turn-banner'].textContent = '';
    ui.move.hidden = true;

    function setLineupOpen(open) {
        ui['lineup-popup'].hidden = !open;
        ui['lineup-toggle'].setAttribute?.('aria-expanded', String(open));
    }
    ui['lineup-toggle'].onclick = () => setLineupOpen(ui['lineup-popup'].hidden);
    ui['lineup-close'].onclick = () => setLineupOpen(false);

    function updateControls() {
        const ownTurn = state?.status === 'ACTIVE' && Boolean(state.isViewerTurn);
        ui['move-fields'].disabled = submitting || !synchronized || !ownTurn;
        ui.refresh.disabled = Boolean(hydration);
        ui.concede.disabled = submitting || !synchronized;
    }

    function render(view) {
        const ownTurn = view.status === 'ACTIVE' && view.isViewerTurn;
        const viewerPitching = isViewerPitching(view);
        const statusText = view.status !== 'ACTIVE' ? 'Game ended.'
            : ownTurn ? (viewerPitching ? 'Your turn to pitch.' : 'Your turn to bat.')
                : (viewerPitching ? 'Opponent’s turn to bat.' : 'Opponent’s turn to pitch.');
        ui.status.textContent = statusText;
        ui['turn-banner'].textContent = statusText;
        ui['control-bar'].hidden = view.status !== 'ACTIVE';
        if (ui['control-bar'].dataset) {
            ui['control-bar'].dataset.role = viewerPitching ? 'pitcher' : 'batter';
            ui['control-bar'].dataset.turn = ownTurn ? 'own' : 'wait';
        }
        ui.score.textContent = 'Away ' + view.awayScore + ' · Home ' + view.homeScore + ' — '
            + (view.half === 'TOP' ? 'Top' : 'Bottom') + ' of inning ' + view.inning;
        renderScoreboard(ui.scoreboard, view);
        renderPlayer(ui.batter, 'Batter', view.activeBatter);
        renderPlayer(ui.pitcher, 'Pitcher', view.activePitcher, view.pitcherStamina);
        for (const [base, label] of [['first', '1B Runner'], ['second', '2B Runner'], ['third', '3B Runner']]) {
            const node = ui['runner-' + base];
            const runner = view.baseRunners?.[base];
            if (runner) {
                node.hidden = false;
                renderPlayer(node, label, runner, null, 'Batter');
            } else {
                node.hidden = true;
                node.replaceChildren();
            }
        }
        const fielderRoles = ['C', '1B', '2B', '3B', 'SS', 'LF', 'CF', 'RF'];
        for (let i = 0; i < 8; i++) {
            const node = ui['fielder-' + i];
            const fielder = view.fielders?.[i];
            if (fielder) {
                node.hidden = false;
                renderPlayer(node, fielderRoles[i], fielder, null, 'Batter');
            } else {
                node.hidden = true;
                node.replaceChildren();
            }
        }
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
        const activeGame = view.status === 'ACTIVE';
        ui.move.hidden = !activeGame;
        ui['pitch-field'].hidden = !viewerPitching;
        ui['zone-field'].hidden = !viewerPitching;
        ui['batter-dugout'].hidden = !activeGame || viewerPitching;
        if (activeGame) {
            if (viewerPitching) {
                setLineupOpen(false);
                renderPlayer(ui['bar-player'], 'Pitcher', view.activePitcher, view.pitcherStamina);
            } else {
                renderPlayer(ui['bar-player'], 'Batter', view.activeBatter);
                const lineup = view.battingLineup ?? [];
                const activeIdx = Number.isInteger(view.activeBatterIndex) ? view.activeBatterIndex : 0;
                const onDeck = lineup.length > 1 ? lineup[(activeIdx + 1) % lineup.length] : null;
                if (onDeck) {
                    ui['on-deck'].hidden = false;
                    renderPlayer(ui['on-deck'], 'On deck', onDeck, null, 'Batter');
                } else {
                    ui['on-deck'].hidden = true;
                    ui['on-deck'].replaceChildren();
                }
                renderLineup(ui['lineup-list'], lineup, activeIdx);
            }
        } else {
            setLineupOpen(false);
            ui['bar-player'].replaceChildren();
            ui['on-deck'].hidden = true;
            ui['on-deck'].replaceChildren();
            ui['lineup-list'].replaceChildren();
        }
        const side = viewerPitching ? 'DEFENSE' : 'OFFENSE';
        const plays = activeGame
            ? [...(view.basicPlays ?? []), ...(view.tacticalHand ?? []).filter(card => card.payload.side === side)]
            : [];
        renderHand(ui.pitch, 'pitch', activeGame && viewerPitching ? (view.pitcherArsenal ?? []) : [], ui.move.elements.pitch?.value);
        renderHand(ui.play, 'play', plays, ui.move.elements.play?.value);
        renderStrikeZone(ui['strike-zone'], activeGame && viewerPitching, ui.move.elements.zone?.value, targetCode => {
            const match = plays.find(card => card.payload?.playCode === targetCode);
            if (!match) return;
            for (const face of ui.play.children) {
                const radio = face.children[0];
                if (radio) radio.checked = radio.value === String(match.id);
            }
        });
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
        const zoneParts = pitching && ui.move.elements.zone?.value
            ? ui.move.elements.zone.value.split(':')[1]?.split(',').map(Number)
            : null;
        const move = pitching
            ? {
                actionType: 'PITCH',
                pitchCardId,
                playCardId,
                ...(zoneParts?.length === 2 ? { targetRow: zoneParts[0], targetCol: zoneParts[1] } : {})
            }
            : { actionType: 'BATTER_ACTION', playCardId };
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
        ui['lineup-toggle'].onclick = ui['lineup-close'].onclick = null;
        setLineupOpen(false);
        ui['batter-dugout'].hidden = true;
        ui['bar-player'].replaceChildren();
        ui['on-deck'].hidden = true;
        ui['on-deck'].replaceChildren();
        ui['lineup-list'].replaceChildren();
        ui['control-bar'].hidden = true;
        ui['turn-banner'].textContent = '';
        ui.events.replaceChildren();
        ui.pitch.replaceChildren();
        ui.play.replaceChildren();
        ui['strike-zone'].replaceChildren();
        ui['zone-field'].hidden = true;
        ui.scoreboard.replaceChildren();
        field.replaceChildren();
        for (const name of ['score', 'batter', 'pitcher', 'hint', 'telemetry']) ui[name].textContent = '';
        for (const base of ['first', 'second', 'third']) {
            ui['runner-' + base].hidden = true;
            ui['runner-' + base].replaceChildren();
        }
        for (let i = 0; i < 8; i++) {
            ui['fielder-' + i].hidden = true;
            ui['fielder-' + i].replaceChildren();
        }
    } };
    loadChat();
    refresh();
}
