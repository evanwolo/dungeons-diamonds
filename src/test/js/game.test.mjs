import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { SourceTextModule, SyntheticModule, createContext } from 'node:vm';

const source = await readFile(new URL('../../main/resources/static/js/game.js', import.meta.url), 'utf8');
const tick = () => new Promise(setImmediate);

function snapshot(turn = 1, pitch = true, isViewerTurn = true) {
    const player = { card: { name: '<b>Player</b>', rarity: 'COMMON' },
        effectiveStats: { str: 10, dex: 10, con: 10, intStat: 10, wis: 10, cha: 10 } };
    return {
        gameId: 9, turnNumber: turn, turnPhase: pitch ? 'AWAITING_PITCH' : 'AWAITING_SWING', status: 'ACTIVE',
        homeScore: 1, awayScore: 0, half: 'TOP', inning: 2, isViewerTurn,
        activeBatter: player, activePitcher: player, pitcherStamina: { current: 80, max: 90 },
        pitcherArsenal: [{ id: 21, name: 'Slider' }], scoutingHint: pitch ? null : 'Fast pitch',
        basicPlays: [{ id: 1, name: 'Basic', payload: { tier: 'BASIC' } }],
        tacticalHand: [{ id: 2, name: 'Offense', payload: { tier: 'TACTICAL', side: 'OFFENSE' } },
            { id: 3, name: 'Defense', payload: { tier: 'TACTICAL', side: 'DEFENSE' } }],
        recentEvents: [{ outcomeText: '<b>Single</b>' }]
    };
}

function element() {
    return {
        children: [], value: '', textContent: '',
        replaceChildren(...children) { this.children = children; this.value = ''; },
        append(...children) { this.children.push(...children); },
        showModal() { this.open = true; }, close() { this.open = false; }
    };
}

async function setup(handler, history = async () => []) {
    const elements = new Map();
    const calls = [];
    const frames = [];
    const events = new Map();
    const rendered = [];
    let closed = false;
    const context = createContext({
        window: { confirm: () => true },
        document: {
            querySelector(selector) {
                if (!elements.has(selector)) elements.set(selector, element());
                return elements.get(selector);
            },
            createElement: element
        }
    });
    const move = context.document.querySelector('#game-move');
    move.elements = {};
    for (const name of ['pitch', 'play']) {
        Object.defineProperty(move.elements, name, { get() {
            return elements.get('#game-' + name)?.children.map(face => face.children[0]).find(input => input.checked);
        } });
    }

    function module(exports) {
        return new SyntheticModule(Object.keys(exports), function bind() {
            for (const [key, value] of Object.entries(exports)) this.setExport(key, value);
        }, { context });
    }

    const views = [];
    const api = module({ showView(view) { views.push(view); }, clearApiError() {}, apiRequest(method, path, body) {
        calls.push({ method, path, body: body && JSON.parse(JSON.stringify(body)) });
        return path.endsWith('/chat') ? history() : handler(method, path);
    } });
    const wire = module({ connect: () => ({
        on(type, callback) { events.set(type, callback); },
        send(type, payload) { frames.push({ type, gameId: payload.gameId }); },
        close() { closed = true; }
    }) });
    const board = module({ renderField(_, state, previous) { rendered.push({ state, previous }); } });
    const game = new SourceTextModule(source, { context });
    await game.link(specifier => ({ './api.js': api, './ws.js': wire, './svg-board.js': board })[specifier]);
    await game.evaluate();
    return { ...game.namespace, calls, frames, rendered, views, emit: (type, payload) => events.get(type)(payload),
        ui: name => elements.get('#game-' + name), closed: () => closed };
}

test('hydrates the game, joins the game room, and limits moves to compatible cards', async () => {
    const app = await setup(async () => snapshot());
    app.startGame('9');
    app.emit('open');
    await tick();
    assert.deepEqual(app.frames, [{ type: 'JOIN_GAME', gameId: 9 }]);
    assert.equal(app.ui('score').textContent, 'Away 0 · Home 1 — Top of inning 2');
    assert.equal(app.ui('events').children[0].textContent, '<b>Single</b>');
    assert.equal(app.ui('batter').children[1].textContent, '<b>Player</b>');
    assert.deepEqual(app.ui('play').children.map(face => face.children[0].value), ['1', '3']);
    assert.equal(app.ui('move').elements.pitch.required, true);
    const [basic, tactical] = app.ui('play').children;
    basic.children[0].checked = false;
    tactical.children[0].checked = true;
    app.ui('refresh').onclick();
    await tick();
    assert.equal(app.ui('move').elements.play.value, '3');
    await app.ui('move').onsubmit({ preventDefault() {} });
    assert.equal(app.calls.find(call => call.method === 'POST').body.playCardId, 3);
    app.stopGame();
    assert.equal(app.closed(), true);
});

test('blocks duplicate submissions, then applies the next turn from a sync ping', async () => {
    let state = snapshot();
    let finishMove;
    const app = await setup(method => method === 'GET' ? Promise.resolve(state)
        : new Promise(resolve => { finishMove = resolve; }));
    app.startGame(9);
    await tick();
    const event = { preventDefault() {} };
    const first = app.ui('move').onsubmit(event);
    await app.ui('move').onsubmit(event);
    assert.deepEqual(app.calls.filter(call => call.method === 'POST'), [
        { method: 'POST', path: '/api/games/9/move', body: { actionType: 'PITCH', pitchCardId: 21, playCardId: 1 } }
    ]);
    state = snapshot(2, false, false);
    finishMove({ accepted: true, turnNumber: 2 });
    await first;
    assert.equal(app.ui('move').hidden, true);
    const before = app.calls.length;
    app.emit('GAME_STATE_UPDATED', { gameId: 8, turnNumber: 10 });
    assert.equal(app.calls.length, before);

    state = snapshot(3, false);
    app.emit('GAME_STATE_UPDATED', { gameId: 9, turnNumber: 3 });
    await tick();
    assert.equal(app.ui('pitch').children.length, 0);
    assert.deepEqual(app.ui('play').children.map(face => face.children[0].value), ['1', '2']);
    const swing = app.ui('move').onsubmit(event);
    assert.deepEqual(app.calls.at(-1).body, { actionType: 'BATTER_ACTION', playCardId: 1 });
    finishMove({ accepted: true });
    await swing;
    app.stopGame();
});

test('merges scoped socket and recovered chat without duplicates', async () => {
    let resolveHistory;
    const app = await setup(async () => snapshot(), () => new Promise(resolve => { resolveHistory = resolve; }));
    app.startGame(9);
    const msg = { id: 2, roomType: 'GAME', gameId: 9, username: 'A', message: '<hello>' };
    app.emit('CHAT_MESSAGE', msg);
    app.emit('CHAT_MESSAGE', { ...msg, gameId: 17, id: 3 });
    resolveHistory([{ ...msg, id: 1, message: 'first' }, msg]);
    await tick();
    assert.deepEqual(app.ui('chat').children.map(row => row.textContent), ['A: first', 'A: <hello>']);
    app.stopGame();
});

test('concedes, displays the authoritative result and returns to lobby', async () => {
    let view = { ...snapshot(), viewerSide: 'AWAY', awayUserId: 20, homeUserId: 21 };
    const app = await setup(async (method, path) => {
        if (method === 'POST') {
            assert.equal(path, '/api/games/9/concede');
            view = { ...view, status: 'CONCEDED', winnerUserId: 21, postMatchRewards: [] };
        }
        return view;
    });
    app.startGame(9);
    await tick();
    await app.ui('concede').onclick();
    assert.equal(app.ui('result').open, true);
    assert.equal(app.ui('result-title').textContent, 'You lost.');
    assert.equal(app.ui('rewards').children[0].textContent, 'No cards awarded.');
    app.ui('return').onclick();
    assert.deepEqual(app.views, ['view-lobby']);
    app.stopGame();
});

test('animates only a newly observed resolution, never hydration, repeated refresh or a missed turn', async () => {
    let view = snapshot(3, false);
    const app = await setup(async () => view);
    app.startGame(9);
    await tick();
    assert.equal(app.rendered[0].previous, null);
    const before = view;
    view = { ...snapshot(4), latestEvent: { turnNumber: 3 } };
    app.emit('GAME_STATE_UPDATED', { gameId: 9, turnNumber: 4 });
    await tick();
    assert.equal(app.rendered.at(-1).previous, before);
    app.ui('refresh').onclick();
    await tick();
    assert.equal(app.rendered.length, 2);
    view = { ...snapshot(8), latestEvent: { turnNumber: 7 } };
    app.ui('refresh').onclick();
    await tick();
    assert.equal(app.rendered.at(-1).previous, null);
    app.stopGame();
});

test('ignores in-flight state after leaving the game', async () => {
    let release;
    const app = await setup(() => new Promise(resolve => { release = resolve; }));
    app.startGame(9);
    app.stopGame();
    release(snapshot());
    await tick();
    assert.equal(app.rendered.length, 0);
    assert.equal(app.ui('move').hidden, true);
});
