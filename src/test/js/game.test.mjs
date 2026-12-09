import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { SourceTextModule, SyntheticModule, createContext } from 'node:vm';

const source = await readFile(
    new URL('../../main/resources/static/js/game.js', import.meta.url),
    'utf8'
);
const cardsSource = await readFile(
    new URL('../../main/resources/static/js/cards.js', import.meta.url),
    'utf8'
);
const tick = () => new Promise(setImmediate);

function snapshot(turn = 1, pitch = true, isViewerTurn = true) {
    const player = {
        card: { name: '<b>Player</b>', rarity: 'COMMON' },
        effectiveStats: {
            str: 10,
            dex: 10,
            con: 10,
            intStat: 10,
            wis: 10,
            cha: 10
        }
    };
    return {
        gameId: 9,
        turnNumber: turn,
        turnPhase: pitch ? 'AWAITING_PITCH' : 'AWAITING_SWING',
        status: 'ACTIVE',
        homeScore: 1,
        awayScore: 0,
        half: 'TOP',
        inning: 2,
        isViewerTurn,
        activeBatter: player,
        activePitcher: player,
        pitcherStamina: { current: 80, max: 90 },
        pitcherArsenal: [{ id: 21, name: 'Slider' }],
        scoutingHint: pitch ? null : 'Fast pitch',
        basicPlays: [{ id: 1, name: 'Basic', payload: { tier: 'BASIC' } }],
        tacticalHand: [
            {
                id: 2,
                name: 'Offense',
                payload: { tier: 'TACTICAL', side: 'OFFENSE' }
            },
            {
                id: 3,
                name: 'Defense',
                payload: { tier: 'TACTICAL', side: 'DEFENSE' }
            }
        ],
        recentEvents: [
            {
                inning: 2,
                half: 'TOP',
                outcomeCode: 'SINGLE',
                outcomeText: '<b>Single</b>'
            }
        ]
    };
}

function element() {
    return {
        children: [],
        value: '',
        textContent: '',
        dataset: {},
        attrs: {},
        style: { setProperty() {} },
        setAttribute(key, value) {
            this.attrs[key] = value;
        },
        replaceChildren(...children) {
            this.children = children;
            this.value = '';
        },
        append(...children) {
            this.children.push(...children);
        },
        showModal() {
            this.open = true;
        },
        close() {
            this.open = false;
        }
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
                if (!elements.has(selector)) {
                    const node = element();
                    node.hidden = selector === '#game-lineup-popup'; // Initially hidden in the page.
                    elements.set(selector, node);
                }
                return elements.get(selector);
            },
            createElement: element,
            createElementNS(namespace, tag) {
                return {
                    ...element(),
                    namespace,
                    tag,
                    attrs: {},
                    setAttribute(key, value) {
                        this.attrs[key] = value;
                    }
                };
            }
        }
    });
    const move = context.document.querySelector('#game-move');
    move.elements = {};
    for (const name of ['pitch', 'predict', 'play', 'zone']) {
        const containerId =
            name === 'zone' ? '#game-strike-zone' : '#game-' + name;
        Object.defineProperty(move.elements, name, {
            get() {
                return elements
                    .get(containerId)
                    ?.children.map((face) => face.children[0])
                    .find((input) => input.checked);
            }
        });
    }

    function module(exports) {
        return new SyntheticModule(
            Object.keys(exports),
            function bind() {
                for (const [key, value] of Object.entries(exports))
                    this.setExport(key, value);
            },
            { context }
        );
    }

    const views = [];
    const api = module({
        showView(view) {
            views.push(view);
        },
        clearApiError() {},
        apiRequest(method, path, body) {
            calls.push({
                method,
                path,
                body: body && JSON.parse(JSON.stringify(body))
            });
            return path.endsWith('/chat') ? history() : handler(method, path);
        }
    });
    const wire = module({
        connect: () => ({
            on(type, callback) {
                events.set(type, callback);
            },
            send(type, payload) {
                frames.push({ type, gameId: payload.gameId });
            },
            close() {
                closed = true;
            }
        })
    });
    const board = module({
        renderField(_, state, previous) {
            rendered.push({ state, previous });
        }
    });
    const cards = new SourceTextModule(cardsSource, { context });
    await cards.link(() => {
        throw new Error('Unexpected import in cards.js');
    });
    const game = new SourceTextModule(source, { context });
    await game.link(
        (specifier) =>
            ({
                './api.js': api,
                './ws.js': wire,
                './svg-board.js': board,
                './cards.js': cards
            })[specifier]
    );
    await game.evaluate();
    return {
        ...game.namespace,
        calls,
        frames,
        rendered,
        views,
        emit: (type, payload) => events.get(type)(payload),
        ui: (name) => elements.get('#game-' + name),
        closed: () => closed
    };
}

test('hydrates the game, joins the game room, and limits moves to compatible cards', async () => {
    const app = await setup(async () => snapshot());
    app.startGame('9');
    app.emit('open');
    await tick();
    assert.deepEqual(app.frames, [{ type: 'JOIN_GAME', gameId: 9 }]);
    assert.equal(app.ui('control-bar').hidden, false);
    assert.equal(app.ui('turn-banner').textContent, 'Your turn to pitch.');
    assert.equal(
        app.ui('score').textContent,
        'Away 0 · Home 1 — Top of inning 2'
    );
    assert.equal(app.ui('events').children[0].textContent, '▲ Top 2nd');
    assert.equal(app.ui('events').children[1].children[0].textContent, '1B');
    assert.equal(
        app.ui('events').children[1].children[1].textContent,
        '<b>Single</b>'
    );
    assert.equal(app.ui('batter').children[1].textContent, '<b>Player</b>');
    const cards = [
        app.ui('batter'),
        app.ui('pitcher'),
        app.ui('pitch').children[0],
        app.ui('play').children[0]
    ];
    const outlines = cards.map((card) => {
        const art =
            card.children.find((node) => node.tag === 'svg') ??
            card.children[2]?.children.find((node) => node.tag === 'svg');
        assert.equal(art.namespace, 'http://www.w3.org/2000/svg');
        assert.equal(art.attrs['aria-hidden'], 'true');
        assert.ok(
            art.children.every((path) => path.tag === 'path' && path.attrs.fill)
        );
        return art.children.map((path) => path.attrs.d).join(' ');
    });
    assert.equal(new Set(outlines).size, 4);
    assert.deepEqual(
        app.ui('play').children.map((face) => face.children[0].value),
        ['1', '3']
    );
    assert.equal(app.ui('move').elements.pitch.required, true);
    const [basic, tactical] = app.ui('play').children;
    basic.children[0].checked = false;
    tactical.children[0].checked = true;
    app.ui('refresh').onclick();
    await tick();
    assert.equal(app.ui('move').elements.play.value, '3');
    await app.ui('move').onsubmit({ preventDefault() {} });
    assert.equal(
        app.calls.find((call) => call.method === 'POST').body.playCardId,
        3
    );
    app.stopGame();
    assert.equal(app.ui('control-bar').hidden, true);
    assert.equal(app.ui('turn-banner').textContent, '');
    assert.equal(app.closed(), true);
});

test('blocks duplicate submissions, then applies the next turn from a sync ping', async () => {
    let state = snapshot();
    let finishMove;
    const app = await setup((method) =>
        method === 'GET'
            ? Promise.resolve(state)
            : new Promise((resolve) => {
                  finishMove = resolve;
              })
    );
    app.startGame(9);
    await tick();
    const event = { preventDefault() {} };
    const first = app.ui('move').onsubmit(event);
    await app.ui('move').onsubmit(event);
    assert.deepEqual(
        app.calls.filter((call) => call.method === 'POST'),
        [
            {
                method: 'POST',
                path: '/api/games/9/move',
                body: {
                    actionType: 'PITCH',
                    pitchCardId: 21,
                    playCardId: 1
                }
            }
        ]
    );
    state = snapshot(2, false, false);
    finishMove({ accepted: true, turnNumber: 2 });
    await first;
    assert.equal(app.ui('move').hidden, true);
    assert.equal(app.ui('move-fields').disabled, true);
    assert.equal(app.ui('control-bar').hidden, false);
    assert.equal(
        app.ui('turn-banner').textContent,
        'Opponent’s turn to pitch.'
    );
    const before = app.calls.length;
    app.emit('GAME_STATE_UPDATED', { gameId: 8, turnNumber: 10 });
    assert.equal(app.calls.length, before);

    state = snapshot(3, false);
    app.emit('GAME_STATE_UPDATED', { gameId: 9, turnNumber: 3 });
    await tick();
    assert.equal(app.ui('pitch').children.length, 0);
    assert.deepEqual(
        app.ui('play').children.map((face) => face.children[0].value),
        ['1', '2']
    );
    const swing = app.ui('move').onsubmit(event);
    assert.deepEqual(app.calls.at(-1).body, {
        actionType: 'BATTER_ACTION',
        playCardId: 1
    });
    finishMove({ accepted: true });
    await swing;
    app.stopGame();
});

test('merges scoped socket and recovered chat without duplicates', async () => {
    let resolveHistory;
    const app = await setup(
        async () => snapshot(),
        () =>
            new Promise((resolve) => {
                resolveHistory = resolve;
            })
    );
    app.startGame(9);
    const msg = {
        id: 2,
        roomType: 'GAME',
        gameId: 9,
        username: 'A',
        message: '<hello>'
    };
    app.emit('CHAT_MESSAGE', msg);
    app.emit('CHAT_MESSAGE', { ...msg, gameId: 17, id: 3 });
    resolveHistory([{ ...msg, id: 1, message: 'first' }, msg]);
    await tick();
    assert.deepEqual(
        app.ui('chat').children.map((row) => row.textContent),
        ['A: first', 'A: <hello>']
    );
    app.stopGame();
});

test('concedes, displays the authoritative result and returns to lobby', async () => {
    let view = {
        ...snapshot(),
        viewerSide: 'AWAY',
        awayUserId: 20,
        homeUserId: 21
    };
    const app = await setup(async (method, path) => {
        if (method === 'POST') {
            assert.equal(path, '/api/games/9/concede');
            view = {
                ...view,
                status: 'CONCEDED',
                winnerUserId: 21,
                postMatchRewards: []
            };
        }
        return view;
    });
    app.startGame(9);
    await tick();
    await app.ui('concede').onclick();
    assert.equal(app.ui('control-bar').hidden, true);
    assert.equal(app.ui('result').open, true);
    assert.equal(app.ui('result-title').textContent, 'You lost.');
    assert.equal(
        app.ui('rewards').children[0].textContent,
        'No cards awarded.'
    );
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
    const app = await setup(
        () =>
            new Promise((resolve) => {
                release = resolve;
            })
    );
    app.startGame(9);
    app.stopGame();
    release(snapshot());
    await tick();
    assert.equal(app.rendered.length, 0);
    assert.equal(app.ui('move').hidden, true);
});

test('displays raw dice rolls alongside totals for swing, take, and steal plays', async () => {
    let view = {
        ...snapshot(2),
        latestEvent: {
            turnNumber: 1,
            diceLog: {
                commandDie: 14,
                commandTotal: 17,
                swingDie: 19,
                swingScore: 22,
                stuffDie: 8,
                stuffScore: 12
            },
            telemetry: { exitVelocityMph: 101.5, launchAngleDeg: 24.0 }
        }
    };
    const app = await setup(async () => view);
    app.startGame(9);
    await tick();
    assert.equal(
        app.ui('telemetry').textContent,
        'Command 14 → 17 · Swing 19 → 22 vs. stuff 8 → 12 · 101.5 mph · 24.0° launch'
    );
    assert.equal(app.ui('telemetry').hidden, false);

    view = {
        ...snapshot(3),
        latestEvent: {
            turnNumber: 2,
            diceLog: {
                commandDie: 11,
                commandTotal: 13,
                batterTakeDie: 16,
                pitcherTakeDie: 9,
                stealRunnerDie: 18,
                stealDefenseDie: 10
            }
        }
    };
    app.emit('GAME_STATE_UPDATED', { gameId: 9, turnNumber: 3 });
    await tick();
    assert.equal(
        app.ui('telemetry').textContent,
        'Command 11 → 13 · Take 16 vs. 9 · Steal 18 vs. 10'
    );
    app.stopGame();
});

test('renders the baseball scoreboard element with runs, inning, bases, and count pips', async () => {
    const app = await setup(async () => ({
        ...snapshot(4),
        awayScore: 3,
        homeScore: 2,
        inning: 2,
        totalInnings: 3,
        half: 'BOTTOM',
        viewerSide: 'HOME',
        balls: 2,
        strikes: 1,
        outs: 2,
        bases: { first: 101, second: null, third: 103 }
    }));
    app.startGame(9);
    await tick();

    const scoreboard = app.ui('scoreboard');
    assert.equal(scoreboard.children.length, 4);
    const [linescore, inning, diamond, bso] = scoreboard.children;

    const [head, awayRow, homeRow] = linescore.children;
    assert.deepEqual(
        head.children.map((cell) => cell.textContent),
        ['TEAM', 'R']
    );

    assert.equal(awayRow.className, 'scoreboard-team scoreboard-line-row');
    assert.deepEqual(
        awayRow.children.slice(1).map((cell) => cell.textContent),
        ['3']
    );
    assert.equal(
        homeRow.className,
        'scoreboard-team scoreboard-line-row is-batting'
    );
    assert.equal(homeRow.children[0].children[2].textContent, 'You');
    assert.deepEqual(
        homeRow.children.slice(1).map((cell) => cell.textContent),
        ['2']
    );

    assert.equal(inning.children[0].textContent, '▼ BOT');
    assert.equal(inning.children[1].textContent, '2');
    assert.equal(inning.children[2].textContent, 'of 3');

    assert.deepEqual(
        diamond.children.map((base) => base.className.includes('is-occupied')),
        [false, true, true]
    );

    const litCounts = bso.children.map(
        (row) =>
            row.children[1].children.filter((pip) =>
                pip.className.includes('is-lit')
            ).length
    );
    assert.deepEqual(litCounts, [2, 1, 2]);

    app.stopGame();
    assert.equal(scoreboard.children.length, 0);
});

test('renders independent edge targets for pitchers and optional pitch and location guesses for batters', async () => {
    const app = await setup(async (method) => {
        if (method === 'POST')
            return { accepted: true, turnNumber: 2, gameStatus: 'ACTIVE' };
        return {
            ...snapshot(1, true, true),
            basicPlays: [
                {
                    id: 1,
                    name: 'Attack Zone',
                    payload: { tier: 'BASIC', playCode: 'ATTACK_ZONE' }
                },
                {
                    id: 4,
                    name: 'Paint Corners',
                    payload: { tier: 'BASIC', playCode: 'PAINT_CORNERS' }
                }
            ]
        };
    });
    app.startGame(9);
    await tick();

    assert.equal(app.ui('zone-field').hidden, false);
    const cells = app.ui('strike-zone').children;
    assert.equal(cells.length, 10);
    assert.equal(cells[4].className, 'strike-zone-cell is-heart');
    assert.equal(cells[4].children[0].disabled, true);
    assert.equal(cells[9].children[0].checked, true);

    const [attack, paint] = app.ui('play').children;
    attack.children[0].checked = false;
    paint.children[0].checked = true;
    cells[9].children[0].checked = false;
    cells[2].children[0].checked = true;
    assert.equal(paint.children[0].checked, true);

    await app.ui('move').onsubmit({ preventDefault() {} });
    assert.deepEqual(
        app.calls.find(
            (call) =>
                call.method === 'POST' && call.path === '/api/games/9/move'
        )?.body,
        {
            actionType: 'PITCH',
            pitchCardId: 21,
            playCardId: 4,
            targetRow: 1,
            targetCol: 3
        }
    );

    // When batting, strike zone grid shows 9 cells (no bumpers) for optional zone prediction and pitch prediction cards
    const batApp = await setup(async (method) =>
        method === 'POST'
            ? { accepted: true, turnNumber: 3, gameStatus: 'ACTIVE' }
            : snapshot(2, false, true)
    );
    batApp.startGame(9);
    await tick();
    assert.equal(batApp.ui('predict-field').hidden, false);
    assert.equal(batApp.ui('predict').children.length, 3);
    assert.equal(batApp.ui('predict').children[0].children[0].checked, true);
    assert.equal(batApp.ui('zone-field').hidden, false);
    assert.equal(batApp.ui('strike-zone').children.length, 10);
    assert.equal(batApp.ui('move').elements.zone.value, 'auto');

    // Select Fastball prediction and Heart (2,2) zone prediction, then submit
    batApp.ui('predict').children[0].children[0].checked = false;
    batApp.ui('predict').children[1].children[0].checked = true;
    batApp.ui('strike-zone').children[4].children[0].checked = true;
    batApp.ui('strike-zone').children[9].children[0].checked = false;
    await batApp.ui('move').onsubmit({ preventDefault() {} });
    assert.deepEqual(
        batApp.calls.find(
            (call) =>
                call.method === 'POST' && call.path === '/api/games/9/move'
        )?.body,
        {
            actionType: 'BATTER_ACTION',
            playCardId: 1,
            predictedPitch: 'FASTBALL',
            targetRow: 2,
            targetCol: 2
        }
    );

    app.stopGame();
    batApp.stopGame();
});

test('sets data-rarity on player cards and action cards for rarity-colored borders', async () => {
    const app = await setup(async () => ({
        ...snapshot(1, true, true),
        activeBatter: {
            card: { name: 'Slugger', rarity: 'LEGENDARY' },
            effectiveStats: {
                str: 10,
                dex: 10,
                con: 10,
                intStat: 10,
                wis: 10,
                cha: 10
            }
        },
        activePitcher: {
            card: { name: 'Ace', rarity: 'EPIC' },
            effectiveStats: {
                str: 10,
                dex: 10,
                con: 10,
                intStat: 10,
                wis: 10,
                cha: 10
            }
        },
        pitcherArsenal: [{ id: 21, name: 'Slider', rarity: 'RARE' }],
        basicPlays: [
            {
                id: 1,
                name: 'Attack Zone',
                payload: { tier: 'BASIC', playCode: 'ATTACK_ZONE' }
            }
        ],
        tacticalHand: [
            {
                id: 3,
                name: 'Mound Visit',
                rarity: 'UNCOMMON',
                payload: { tier: 'TACTICAL', side: 'DEFENSE' }
            }
        ]
    }));
    app.startGame(9);
    await tick();

    assert.equal(app.ui('batter').dataset.rarity, 'LEGENDARY');
    assert.equal(app.ui('pitcher').dataset.rarity, 'EPIC');
    assert.equal(app.ui('pitch').children[0].dataset.rarity, 'RARE');
    assert.equal(app.ui('play').children[0].dataset.rarity, 'COMMON');
    assert.equal(app.ui('play').children[1].dataset.rarity, 'UNCOMMON');
    app.stopGame();
});

test('keeps control bar popped up with batter hero, on-deck, lineup popup, and pitcher hero in same slot', async () => {
    const makePlayer = (name, rarity = 'COMMON') => ({
        card: { name, rarity },
        effectiveStats: {
            str: 12,
            dex: 11,
            con: 10,
            intStat: 9,
            wis: 8,
            cha: 7
        }
    });
    const lineup = [
        makePlayer('Leadoff', 'COMMON'),
        makePlayer('Cleanup', 'LEGENDARY'),
        makePlayer('Third Up', 'RARE')
    ];
    let state = {
        ...snapshot(1, true, false),
        viewerSide: 'AWAY',
        half: 'TOP',
        activeBatter: lineup[0],
        activePitcher: makePlayer('Ace Pitcher', 'EPIC'),
        battingLineup: lineup,
        activeBatterIndex: 0
    };
    const app = await setup(async () => state);
    app.startGame(9);
    await tick();

    // Keep the dugout visible while hiding actions on the opponent's turn.
    assert.equal(app.ui('control-bar').hidden, false);
    assert.equal(app.ui('control-bar').dataset.role, 'batter');
    assert.equal(app.ui('move').hidden, true);
    assert.equal(app.ui('move-fields').disabled, true);
    assert.equal(
        app.ui('bar-player').children[0].children[0].textContent,
        'Batter'
    );
    assert.equal(
        app.ui('bar-player').children[1].children[1].textContent,
        'Leadoff'
    );
    assert.equal(app.ui('batter-dugout').hidden, false);
    assert.equal(app.ui('on-deck').hidden, false);
    assert.equal(app.ui('on-deck').children[0].textContent, 'On Deck');
    assert.equal(app.ui('on-deck').children[1].textContent, 'Cleanup');
    assert.equal(app.ui('lineup-popup').hidden, true);
    app.ui('lineup-toggle').onclick();
    assert.equal(app.ui('lineup-popup').hidden, false);
    assert.equal(app.ui('lineup-list').children.length, 3);
    assert.equal(
        app.ui('lineup-list').children[0].children[2].textContent,
        'At bat'
    );
    assert.equal(
        app.ui('lineup-list').children[1].children[2].textContent,
        'On deck'
    );
    app.ui('lineup-close').onclick();
    assert.equal(app.ui('lineup-popup').hidden, true);

    // Switch to pitching half-inning: pitcher occupies the same bar-player slot and dugout hides
    state = {
        ...state,
        turnNumber: 2,
        half: 'BOTTOM',
        turnPhase: 'AWAITING_PITCH',
        isViewerTurn: true
    };
    app.emit('GAME_STATE_UPDATED', { gameId: 9, turnNumber: 2 });
    await tick();
    assert.equal(app.ui('control-bar').dataset.role, 'pitcher');
    assert.equal(app.ui('move-fields').disabled, false);
    assert.equal(
        app.ui('bar-player').children[0].children[0].textContent,
        'Pitcher'
    );
    assert.equal(
        app.ui('bar-player').children[1].children[1].textContent,
        'Ace Pitcher'
    );
    assert.equal(app.ui('batter-dugout').hidden, true);
    assert.equal(app.ui('pitch-field').hidden, false);
    assert.equal(app.ui('zone-field').hidden, false);
    app.stopGame();
});

test('renders dice rolls as d20 SVG elements on the field view', async () => {
    let state = snapshot(1, true, true);
    const app = await setup(async () => state);
    assert.equal(app.extractFieldDice(null).length, 0);
    assert.deepEqual(
        JSON.parse(
            JSON.stringify(
                app.extractFieldDice({
                    commandDie: 20,
                    commandTotal: 25,
                    swingDie: 1,
                    swingScore: 3
                })
            )
        ),
        [
            { label: 'CMD', die: 20, total: 25, side: 'pitcher' },
            { label: 'SWING', die: 1, total: 3, side: 'batter' }
        ]
    );

    app.startGame(9);
    await tick();
    assert.equal(app.ui('field-dice').hidden, true);
    assert.equal(app.ui('field-dice').children.length, 0);

    state = {
        ...snapshot(2, false, true),
        latestEvent: {
            turnNumber: 1,
            outcomeText: 'Double!',
            diceLog: {
                commandDie: 20,
                commandTotal: 25,
                stuffDie: 14,
                stuffScore: 18,
                swingDie: 1,
                swingScore: 3
            }
        }
    };
    app.emit('GAME_STATE_UPDATED', { gameId: 9, turnNumber: 2 });
    await tick();

    const fieldDice = app.ui('field-dice');
    assert.equal(fieldDice.hidden, false);
    assert.equal(fieldDice.children.length, 3);
    assert.match(fieldDice.children[0].className, /is-crit/);
    assert.match(fieldDice.children[2].className, /is-fumble/);
    assert.equal(fieldDice.children[0].children[0].textContent, 'CMD');
    const dieSvg = fieldDice.children[0].children[1];
    assert.equal(dieSvg.tag, 'svg');
    assert.equal(dieSvg.children.at(-1).textContent, '20');
    assert.equal(fieldDice.children[0].children[2].textContent, '→ 25');

    app.stopGame();
    assert.equal(fieldDice.hidden, true);
    assert.equal(fieldDice.children.length, 0);
});

test('renders play-by-play grouped by half-inning and handles empty history', async () => {
    let view = { ...snapshot(), recentEvents: [] };
    const app = await setup(async () => view);
    app.startGame(9);
    await tick();
    assert.equal(app.ui('events').children.length, 1);
    assert.equal(app.ui('events').children[0].className, 'pbp-empty');

    view = {
        ...snapshot(5),
        recentEvents: [
            {
                inning: 2,
                half: 'TOP',
                outcomeCode: 'HOME_RUN',
                outcomeText: 'Alice hits a solo home run'
            },
            {
                inning: 2,
                half: 'TOP',
                outcomeCode: 'BALL',
                outcomeText: 'Ball from Bob — 1-0'
            },
            {
                inning: 1,
                half: 'BOTTOM',
                outcomeCode: 'STRIKEOUT_LOOKING',
                outcomeText: 'Dan strikes out looking'
            }
        ]
    };
    app.emit('GAME_STATE_UPDATED', { gameId: 9, turnNumber: 5 });
    await tick();
    const children = app.ui('events').children;
    assert.equal(children.length, 5);
    assert.equal(children[0].textContent, '▲ Top 2nd');
    assert.equal(children[1].className, 'pbp-item pbp-hr');
    assert.equal(children[1].children[0].textContent, 'HR');
    assert.equal(children[2].className, 'pbp-item pbp-pitch');
    assert.equal(children[3].textContent, '▼ Bot 1st');
    assert.equal(children[4].className, 'pbp-item pbp-k');
});

test('opens the rules modal when the game launches and lets the user close and reopen it', async () => {
    const app = await setup(async () => snapshot());
    app.startGame(9);
    await tick();
    const dialog = app.ui('rules-dialog');
    assert.equal(dialog.open, true);

    app.ui('rules-close').onclick();
    assert.equal(dialog.open, false);

    app.ui('rules-open').onclick();
    assert.equal(dialog.open, true);

    app.stopGame();
    assert.equal(dialog.open, false);
});
