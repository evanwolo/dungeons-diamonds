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
    const linescore = document.createElement('div');
    linescore.className = 'scoreboard-linescore';

    const head = document.createElement('div');
    head.className = 'scoreboard-line-row scoreboard-line-head';
    head.append(cardText('span', 'TEAM', 'scoreboard-line-label'));
    head.append(
        cardText(
            'span',
            'R',
            'scoreboard-frame scoreboard-frame-head scoreboard-runs-head'
        )
    );
    linescore.append(head);

    for (const [side, label, runs, batting] of [
        ['AWAY', 'Away', view.awayScore, view.half === 'TOP'],
        ['HOME', 'Home', view.homeScore, view.half === 'BOTTOM']
    ]) {
        const row = document.createElement('div');
        row.className =
            'scoreboard-team scoreboard-line-row' +
            (view.status === 'ACTIVE' && batting ? ' is-batting' : '');
        const name = document.createElement('span');
        name.className = 'scoreboard-team-name';
        name.append(
            cardText('span', '', 'scoreboard-bat-dot'),
            cardText('span', label)
        );
        if (view.viewerSide === side)
            name.append(cardText('span', 'You', 'scoreboard-you'));
        row.append(name, cardText('span', String(runs), 'scoreboard-runs'));
        linescore.append(row);
    }

    const inning = document.createElement('div');
    inning.className = 'scoreboard-inning';
    const halfLabel =
        view.status === 'ACTIVE'
            ? view.half === 'TOP'
                ? '▲ TOP'
                : '▼ BOT'
            : view.status === 'CONCEDED'
              ? 'CONC'
              : 'FINAL';
    inning.append(
        cardText('span', halfLabel, 'scoreboard-half'),
        cardText('span', String(view.inning), 'scoreboard-inning-num')
    );
    if (view.totalInnings != null) {
        inning.append(
            cardText(
                'span',
                'of ' + view.totalInnings,
                'scoreboard-inning-total'
            )
        );
    }

    const bases = view.bases ?? {};
    const diamond = document.createElement('div');
    diamond.className = 'scoreboard-diamond';
    const occupied = ['first', 'second', 'third'].filter(
        (base) => bases[base] != null
    );
    diamond.setAttribute('role', 'img');
    diamond.setAttribute(
        'aria-label',
        occupied.length ? 'Runners on ' + occupied.join(', ') : 'Bases empty'
    );
    for (const base of ['second', 'first', 'third']) {
        diamond.append(
            cardText(
                'span',
                '',
                'scoreboard-base scoreboard-base-' +
                    base +
                    (bases[base] != null ? ' is-occupied' : '')
            )
        );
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
            pips.append(
                cardText(
                    'span',
                    '',
                    'scoreboard-pip' + (i < count ? ' is-lit ' + tone : '')
                )
            );
        }
        const description = { B: 'balls', S: 'strikes', O: 'outs' }[label];
        pips.setAttribute('aria-hidden', 'true');
        row.append(
            cardText('span', label, 'scoreboard-bso-label'),
            pips,
            cardText('span', count + ' ' + description, 'visually-hidden')
        );
        bso.append(row);
    }

    container.replaceChildren(linescore, inning, diamond, bso);
}

function renderPlayer(container, role, player, stamina, spriteKind = role) {
    const stats = document.createElement('dl');
    for (const [label, key] of [
        ['STR', 'str'],
        ['DEX', 'dex'],
        ['CON', 'con'],
        ['INT', 'intStat'],
        ['WIS', 'wis'],
        ['CHA', 'cha']
    ]) {
        const stat = document.createElement('div');
        stat.append(
            cardText('dt', label),
            cardText('dd', player.effectiveStats[key])
        );
        stats.append(stat);
    }
    if (container.dataset)
        container.dataset.rarity = String(
            player.card.rarity ?? 'COMMON'
        ).toUpperCase();
    if (container.style) {
        const pct = stamina?.max
            ? Math.max(
                  0,
                  Math.min(
                      100,
                      Math.round((stamina.current / stamina.max) * 100)
                  )
              )
            : 100;
        container.style.setProperty('--stamina-pct', pct + '%');
    }
    container.replaceChildren(
        cardText('span', role, 'card-type'),
        cardText('h3', player.card.name),
        cardText('span', player.card.rarity, 'card-rarity'),
        cardArt(spriteKind),
        stats
    );
    if (stamina)
        container.append(
            cardText('small', 'Stamina ' + stamina.current + '/' + stamina.max)
        );
}

function renderCommandHud(container, role, player, stamina) {
    if (!container || !player) {
        container?.replaceChildren();
        return;
    }
    const rarity = String(player.card.rarity ?? 'COMMON').toUpperCase();
    if (container.dataset) container.dataset.rarity = rarity;

    const head = document.createElement('div');
    head.className = 'hud-card-head';
    head.append(
        cardText('span', role, 'hud-card-role'),
        cardText('span', rarity, 'hud-card-rarity')
    );

    const identity = document.createElement('div');
    identity.className = 'hud-card-identity';
    identity.append(
        cardArt(role),
        cardText('strong', player.card.name, 'hud-card-name')
    );

    const stats = document.createElement('div');
    stats.className = 'hud-card-stats';
    const statKeys =
        role === 'Pitcher'
            ? [
                  ['STR', 'str'],
                  ['DEX', 'dex'],
                  ['INT', 'intStat'],
                  ['WIS', 'wis']
              ]
            : [
                  ['STR', 'str'],
                  ['DEX', 'dex'],
                  ['CON', 'con'],
                  ['CHA', 'cha']
              ];
    for (const [label, key] of statKeys) {
        const chip = document.createElement('span');
        chip.className = 'hud-stat-chip';
        chip.append(
            cardText('span', label, 'hud-stat-label'),
            cardText('strong', String(player.effectiveStats?.[key] ?? 0))
        );
        stats.append(chip);
    }

    const nodes = [head, identity, stats];
    if (stamina) {
        const pct = stamina.max
            ? Math.max(
                  0,
                  Math.min(
                      100,
                      Math.round((stamina.current / stamina.max) * 100)
                  )
              )
            : 100;
        const meter = document.createElement('div');
        meter.className = 'hud-stamina';
        if (pct <= 30) meter.dataset.low = 'true';
        const labelRow = document.createElement('div');
        labelRow.className = 'hud-stamina-row';
        labelRow.append(
            cardText('span', 'STA'),
            cardText('span', stamina.current + '/' + stamina.max)
        );
        const track = document.createElement('div');
        track.className = 'hud-stamina-track';
        const fill = document.createElement('span');
        fill.className = 'hud-stamina-fill';
        fill.style.width = pct + '%';
        track.append(fill);
        meter.append(labelRow, track);
        nodes.push(meter);
    }
    container.replaceChildren(...nodes);
}

function renderOnDeckChip(container, player) {
    if (!container || !player) {
        container?.replaceChildren();
        return;
    }
    if (container.dataset)
        container.dataset.rarity = String(
            player.card.rarity ?? 'COMMON'
        ).toUpperCase();
    container.replaceChildren(
        cardText('span', 'On Deck', 'on-deck-label'),
        cardText('strong', player.card.name, 'on-deck-name')
    );
}

function actionStatChips(name, card) {
    const p = card.payload ?? {};
    const chips = [];
    if (name === 'pitch') {
        if (p.baseVeloMph != null)
            chips.push([Math.round(p.baseVeloMph) + ' mph', 'is-velo']);
        if (p.stuffMod)
            chips.push([
                'STF ' + (p.stuffMod > 0 ? '+' : '') + p.stuffMod,
                p.stuffMod > 0 ? 'is-pos' : 'is-neg'
            ]);
        if (p.commandMod)
            chips.push([
                'CMD ' + (p.commandMod > 0 ? '+' : '') + p.commandMod,
                p.commandMod > 0 ? 'is-pos' : 'is-neg'
            ]);
        if (p.staminaCost != null)
            chips.push(['STA -' + p.staminaCost, 'is-cost']);
    } else {
        if (p.contactMod)
            chips.push([
                'HIT ' + (p.contactMod > 0 ? '+' : '') + p.contactMod,
                p.contactMod > 0 ? 'is-pos' : 'is-neg'
            ]);
        if (p.evModMph)
            chips.push([
                'EV ' + (p.evModMph > 0 ? '+' : '') + p.evModMph,
                p.evModMph > 0 ? 'is-pos' : 'is-neg'
            ]);
        if (p.laBiasDeg)
            chips.push([
                'LA ' +
                    (p.laBiasDeg > 0 ? '+' : '') +
                    Math.round(p.laBiasDeg) +
                    '°',
                'is-neutral'
            ]);
        if (p.commandMod)
            chips.push([
                'CMD ' + (p.commandMod > 0 ? '+' : '') + p.commandMod,
                p.commandMod > 0 ? 'is-pos' : 'is-neg'
            ]);
        if (p.stuffMod)
            chips.push([
                'STF ' + (p.stuffMod > 0 ? '+' : '') + p.stuffMod,
                p.stuffMod > 0 ? 'is-pos' : 'is-neg'
            ]);
        if (!chips.length && p.playCode === 'TAKE_PITCH')
            chips.push(['EYE', 'is-neutral']);
        if (!chips.length && p.specialRule)
            chips.push([p.specialRule.replaceAll('_', ' '), 'is-neutral']);
    }
    return chips.slice(0, 4);
}

const PLAY_EFFECTS = {
    ATTACK_ZONE: 'Challenge the hitter in the zone.',
    PAINT_CORNERS: 'Work the edge; a miss can go for a ball.',
    CHASE_PITCH: 'Try to get a swing outside the zone.',
    CONTACT_SWING: 'Trade exit speed for better contact.',
    POWER_SWING: 'Trade contact for harder, higher contact.',
    TAKE_PITCH: 'Let the umpire call it. Edge pitches can be contested.',
    STEAL: 'Send a runner from first or second; no swing.',
    HIT_AND_RUN: 'Swing and send a runner from first or second.',
    BUNT: 'Trade power for a low ball in play.',
    INFIELD_IN: 'Bring the infield in against ground balls.',
    PITCHOUT: 'Automatically catches an attempted steal.',
    MOUND_VISIT: 'Recover up to 15 stamina before this pitch.',
    AMBUSH_FASTBALL: 'Get a contact boost against a fastball.'
};

function renderHand(hand, name, cards, previous) {
    const selected = cards.some((card) => String(card.id) === previous)
        ? previous
        : String(cards[0]?.id);
    const sameHand =
        hand.children.length === cards.length &&
        cards.every(
            (card, index) =>
                hand.children[index]?.children?.[0]?.value === String(card.id)
        );
    if (sameHand) {
        for (const face of hand.children) {
            const radio = face.children[0];
            if (radio) radio.checked = radio.value === selected;
        }
        return;
    }
    hand.replaceChildren(
        ...cards.map((card) => {
            const face = document.createElement('label');
            face.className = 'action-card';
            const rarity = String(card.rarity ?? 'COMMON').toUpperCase();
            if (face.dataset) face.dataset.rarity = rarity;
            const payload = card.payload ?? {};
            const isPitch = name === 'pitch';
            if (face.dataset)
                face.dataset.tier = isPitch
                    ? (payload.pitchClass ?? 'PITCH')
                    : (payload.tier ?? 'BASIC');

            const input = document.createElement('input');
            input.type = 'radio';
            input.name = name;
            input.value = String(card.id);
            input.required = true;
            input.checked = input.value === selected;
            if (input.dataset) {
                input.dataset.label = card.name;
                input.dataset.rule = payload.specialRule ?? '';
            }

            const top = document.createElement('div');
            top.className = 'action-card-top';
            const badgeText = isPitch
                ? (payload.pitchClass ?? 'PITCH')
                : (payload.tier ?? 'BASIC');
            top.append(
                cardText('span', badgeText, 'card-type'),
                cardText('span', '◆', 'card-rarity-gem')
            );

            const titleRow = document.createElement('div');
            titleRow.className = 'action-card-title';
            titleRow.append(cardArt(name), cardText('strong', card.name));

            const statRow = document.createElement('div');
            statRow.className = 'action-card-stats';
            for (const [text, tone] of actionStatChips(name, card)) {
                statRow.append(
                    cardText('span', text, 'action-stat-chip ' + tone)
                );
            }

            face.append(input, top, titleRow);
            const effect =
                !isPitch &&
                PLAY_EFFECTS[payload.specialRule ?? payload.playCode];
            if (effect)
                face.append(cardText('span', effect, 'action-card-effect'));
            face.append(statRow);
            return face;
        })
    );
}

const STRIKE_ZONE_CELLS = [
    [1, 1, 'Up-L'],
    [1, 2, 'Up'],
    [1, 3, 'Up-R'],
    [2, 1, 'Mid-L'],
    [2, 2, 'Heart'],
    [2, 3, 'Mid-R'],
    [3, 1, 'Low-L'],
    [3, 2, 'Low'],
    [3, 3, 'Low-R']
];

const PITCH_READS = [
    ['NONE', 'No guess', 'No swing modifier'],
    ['FASTBALL', 'Fastball', 'Read the fastball'],
    ['OFFSPEED', 'Offspeed', 'Includes breaking pitches']
];

function renderPitchPrediction(container, enabled) {
    if (!enabled) {
        container.replaceChildren();
        return;
    }
    if (container.children.length === PITCH_READS.length) return;

    container.replaceChildren(
        ...PITCH_READS.map(([value, label, note]) => {
            const option = document.createElement('label');
            option.className = 'pitch-read';
            const input = document.createElement('input');
            input.type = 'radio';
            input.name = 'predict';
            input.value = value;
            input.checked = value === 'NONE';
            input.dataset.label = label;
            option.append(
                input,
                cardText('strong', label),
                cardText('small', note)
            );
            return option;
        })
    );
}

function renderStrikeZone(grid, enabled, pitching, previous) {
    if (!enabled) {
        grid.replaceChildren();
        return;
    }
    if (
        grid.children.length === 10 &&
        Boolean(grid.children[4].children[0].disabled) === pitching
    )
        return;

    const targets = STRIKE_ZONE_CELLS.map(([row, col, label]) => ({
        value: 'zone:' + row + ',' + col,
        label,
        center: row === 2 && col === 2
    }));
    const validTargets = targets.filter(
        (target) => !pitching || !target.center
    );
    const selected = validTargets.some((target) => target.value === previous)
        ? previous
        : 'auto';
    targets.push({ value: 'auto', label: pitching ? 'Auto' : 'No guess' });
    grid.replaceChildren(
        ...targets.map((target) => {
            const cell = document.createElement('label');
            cell.className =
                'strike-zone-cell' +
                (target.center
                    ? ' is-heart'
                    : target.value === 'auto'
                      ? ' is-auto'
                      : '');
            const input = document.createElement('input');
            input.type = 'radio';
            input.name = 'zone';
            input.value = target.value;
            input.disabled = pitching && target.center;
            input.checked = target.value === selected;
            input.dataset.label = target.label;
            cell.append(input, cardText('span', target.label));
            return cell;
        })
    );
}

const SVG_NS = 'http://www.w3.org/2000/svg';

export function extractFieldDice(log) {
    if (!log) return [];
    const dice = [];
    if (log.commandDie != null)
        dice.push({
            label: 'CMD',
            die: log.commandDie,
            total: log.commandTotal,
            side: 'pitcher'
        });
    if (log.stuffDie != null)
        dice.push({
            label: 'STUFF',
            die: log.stuffDie,
            total: log.stuffScore,
            side: 'pitcher'
        });
    if (log.swingDie != null)
        dice.push({
            label: 'SWING',
            die: log.swingDie,
            total: log.swingScore,
            side: 'batter'
        });
    if (log.batterTakeDie != null)
        dice.push({ label: 'EYE', die: log.batterTakeDie, side: 'batter' });
    if (log.pitcherTakeDie != null)
        dice.push({ label: 'ZONE', die: log.pitcherTakeDie, side: 'pitcher' });
    if (log.stealRunnerDie != null)
        dice.push({ label: 'RUN', die: log.stealRunnerDie, side: 'batter' });
    if (log.stealDefenseDie != null)
        dice.push({ label: 'DEF', die: log.stealDefenseDie, side: 'pitcher' });
    return dice;
}

function createDieSvg(initialValue) {
    const svg = document.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('viewBox', '0 0 40 44');
    svg.setAttribute('class', 'field-die-svg');
    svg.setAttribute('aria-hidden', 'true');
    const shape = (tag, attrs) => {
        const node = document.createElementNS(SVG_NS, tag);
        for (const [k, v] of Object.entries(attrs))
            node.setAttribute(k, String(v));
        return node;
    };
    const outer = shape('polygon', {
        points: '20,2 37,12 37,32 20,42 3,32 3,12',
        class: 'field-die-poly'
    });
    const facet = shape('polygon', {
        points: '20,8 31,28 9,28',
        class: 'field-die-facet'
    });
    const lines = [
        ['20,2', '20,8'],
        ['37,12', '31,28'],
        ['3,12', '9,28'],
        ['20,42', '31,28'],
        ['20,42', '9,28'],
        ['37,12', '20,8'],
        ['3,12', '20,8']
    ].map(([a, b]) => {
        const [x1, y1] = a.split(',');
        const [x2, y2] = b.split(',');
        return shape('line', { x1, y1, x2, y2, class: 'field-die-edge' });
    });
    const valueText = shape('text', {
        x: '20',
        y: '23',
        'text-anchor': 'middle',
        'dominant-baseline': 'central',
        class: 'field-die-num'
    });
    valueText.textContent = String(initialValue);
    svg.append(outer, ...lines, facet, valueText);
    return { svg, valueText };
}

function cancelDiceAnimation(animState) {
    if (
        animState?.frameId != null &&
        typeof globalThis.cancelAnimationFrame === 'function'
    ) {
        globalThis.cancelAnimationFrame(animState.frameId);
        animState.frameId = null;
    }
}

function renderFieldDice(container, view, animate, animState) {
    if (!container) return;
    cancelDiceAnimation(animState);
    const dice = extractFieldDice(view.latestEvent?.diceLog);
    if (!dice.length) {
        container.hidden = true;
        container.replaceChildren();
        return;
    }
    container.hidden = false;
    const canAnimate =
        animate &&
        typeof globalThis.requestAnimationFrame === 'function' &&
        (!globalThis.matchMedia ||
            !globalThis.matchMedia('(prefers-reduced-motion: reduce)').matches);
    const entries = dice.map((entry) => {
        const card = document.createElement('div');
        card.className =
            'field-die field-die-' +
            entry.side +
            (canAnimate ? ' is-rolling' : ' is-landed');
        const label = cardText('span', entry.label, 'field-die-label');
        const { svg, valueText } = createDieSvg(
            canAnimate ? 1 + Math.floor(Math.random() * 20) : entry.die
        );
        const total =
            entry.total != null
                ? cardText('span', '→ ' + entry.total, 'field-die-total')
                : null;
        if (!canAnimate) {
            if (entry.die === 20) card.className += ' is-crit';
            else if (entry.die === 1) card.className += ' is-fumble';
        }
        card.append(...(total ? [label, svg, total] : [label, svg]));
        return { ...entry, card, valueText };
    });
    container.replaceChildren(...entries.map((e) => e.card));
    if (!canAnimate) return;
    const durationMs = 650;
    const stepMs = 65;
    const start = globalThis.performance?.now
        ? globalThis.performance.now()
        : Date.now();
    let lastStep = start;
    function tick(now) {
        const elapsed = now - start;
        if (elapsed >= durationMs) {
            animState.frameId = null;
            for (const item of entries) {
                item.valueText.textContent = String(item.die);
                let cls = 'field-die field-die-' + item.side + ' is-landed';
                if (item.die === 20) cls += ' is-crit';
                else if (item.die === 1) cls += ' is-fumble';
                item.card.className = cls;
            }
            return;
        }
        if (now - lastStep >= stepMs) {
            lastStep = now;
            for (const item of entries) {
                item.valueText.textContent = String(
                    1 + Math.floor(Math.random() * 20)
                );
            }
        }
        animState.frameId = globalThis.requestAnimationFrame(tick);
    }
    animState.frameId = globalThis.requestAnimationFrame(tick);
}

function renderDiceWindow(container, turnBadge, view) {
    if (!container) return;
    const latest = view.latestEvent;
    if (turnBadge) {
        turnBadge.textContent = latest
            ? 'Turn ' + latest.turnNumber
            : 'Turn ' + (view.turnNumber ?? 1);
    }
    const log = latest?.diceLog;
    if (!log) {
        container.replaceChildren(
            cardText('p', 'Awaiting first pitch roll…', 'dice-empty')
        );
        return;
    }
    const rows = [];
    if (log.commandDie != null) {
        rows.push([
            'Command',
            'd20: ' + log.commandDie,
            String(log.commandTotal ?? '—')
        ]);
    }
    if (log.stuffDie != null) {
        rows.push([
            'Stuff',
            'd20: ' + log.stuffDie,
            String(log.stuffScore ?? '—')
        ]);
    }
    if (log.swingDie != null) {
        rows.push([
            'Swing',
            'd20: ' + log.swingDie,
            String(log.swingScore ?? '—')
        ]);
    }
    if (log.batterTakeDie != null || log.pitcherTakeDie != null) {
        rows.push([
            'Take',
            (log.batterTakeDie ?? '—') + ' vs ' + (log.pitcherTakeDie ?? '—'),
            'Eye'
        ]);
    }
    if (log.stealRunnerDie != null || log.stealDefenseDie != null) {
        rows.push([
            'Steal',
            (log.stealRunnerDie ?? '—') + ' vs ' + (log.stealDefenseDie ?? '—'),
            'Speed'
        ]);
    }
    if (!rows.length) {
        container.replaceChildren(
            cardText('p', 'No dice rolled.', 'dice-empty')
        );
        return;
    }
    const table = document.createElement('table');
    table.className = 'data-table dice-table';
    const thead = document.createElement('thead');
    const headRow = document.createElement('tr');
    for (const col of ['Check', 'Roll', 'Total'])
        headRow.append(cardText('th', col));
    thead.append(headRow);
    const tbody = document.createElement('tbody');
    for (const [check, roll, total] of rows) {
        const tr = document.createElement('tr');
        tr.append(
            cardText('td', check, 'dice-check'),
            cardText('td', roll, 'dice-die-cell'),
            cardText('td', total, 'dice-total-cell')
        );
        tbody.append(tr);
    }
    table.append(thead, tbody);
    container.replaceChildren(table);
}

function renderMatchupTable(container, view) {
    if (!container) return;
    const pitcher = view.activePitcher;
    const batter = view.activeBatter;
    if (!pitcher || !batter) {
        container.replaceChildren(
            cardText('p', 'Matchup unavailable.', 'dice-empty')
        );
        return;
    }
    const table = document.createElement('table');
    table.className = 'data-table matchup-table';
    const thead = document.createElement('thead');
    const headRow = document.createElement('tr');
    headRow.append(
        cardText('th', 'Stat'),
        cardText('th', 'P: ' + pitcher.card.name),
        cardText('th', 'B: ' + batter.card.name)
    );
    thead.append(headRow);
    const tbody = document.createElement('tbody');
    for (const [label, key] of [
        ['STR', 'str'],
        ['DEX', 'dex'],
        ['CON', 'con'],
        ['INT', 'intStat'],
        ['WIS', 'wis'],
        ['CHA', 'cha']
    ]) {
        const tr = document.createElement('tr');
        tr.append(
            cardText('td', label, 'dice-check'),
            cardText('td', String(pitcher.effectiveStats[key])),
            cardText('td', String(batter.effectiveStats[key]))
        );
        tbody.append(tr);
    }
    if (view.pitcherStamina) {
        const tr = document.createElement('tr');
        tr.append(
            cardText('td', 'STAM', 'dice-check'),
            cardText(
                'td',
                view.pitcherStamina.current + '/' + view.pitcherStamina.max
            ),
            cardText('td', '—')
        );
        tbody.append(tr);
    }
    table.append(thead, tbody);
    container.replaceChildren(table);
}

function ordinalInning(n) {
    const mod100 = n % 100;
    if (mod100 >= 11 && mod100 <= 13) return n + 'th';
    const suffix = { 1: 'st', 2: 'nd', 3: 'rd' }[n % 10] ?? 'th';
    return n + suffix;
}

const PLAY_BADGES = {
    HOME_RUN: ['HR', 'hr'],
    TRIPLE: ['3B', 'hit'],
    DOUBLE: ['2B', 'hit'],
    SINGLE: ['1B', 'hit'],
    WALK: ['BB', 'walk'],
    STOLEN_BASE: ['SB', 'walk'],
    STRIKEOUT_LOOKING: ['ꓘ', 'k'],
    STRIKEOUT_SWINGING: ['K', 'k'],
    FOUL_TIP_STRIKEOUT: ['K', 'k'],
    DOUBLE_PLAY: ['DP', 'out'],
    SACRIFICE_FLY: ['SF', 'out'],
    SACRIFICE_BUNT: ['SAC', 'out'],
    GROUNDOUT: ['GO', 'out'],
    LINEOUT: ['LO', 'out'],
    FLYOUT: ['FO', 'out'],
    POPOUT: ['PO', 'out'],
    CAUGHT_STEALING: ['CS', 'out'],
    WILD_PITCH: ['WP', 'walk'],
    BALL: ['BALL', 'pitch'],
    CALLED_STRIKE: ['STR', 'pitch'],
    SWINGING_STRIKE: ['STR', 'pitch'],
    FOUL: ['FOUL', 'pitch']
};

function renderPlayByPlay(container, events) {
    if (!container) return;
    if (!Array.isArray(events) || !events.length) {
        container.replaceChildren(
            cardText('li', 'Awaiting first pitch…', 'pbp-empty')
        );
        return;
    }
    const items = [];
    let currentKey = null;
    for (const event of events) {
        if (event.inning != null && event.half) {
            const key = event.inning + '-' + event.half;
            if (key !== currentKey) {
                currentKey = key;
                const halfText =
                    (event.half === 'TOP' ? '▲ Top ' : '▼ Bot ') +
                    ordinalInning(event.inning);
                items.push(cardText('li', halfText, 'pbp-inning-header'));
            }
        }
        const [badge, tone] = PLAY_BADGES[event.outcomeCode] ?? [
            'PLAY',
            'pitch'
        ];
        const row = document.createElement('li');
        row.className = 'pbp-item pbp-' + tone;
        row.append(
            cardText('span', badge, 'pbp-badge'),
            cardText('span', event.outcomeText ?? '', 'pbp-text')
        );
        items.push(row);
    }
    container.replaceChildren(...items);
}

function statsText(event) {
    if (!event) return '';
    const details = [];
    if (event.diceLog?.commandDie != null) {
        details.push(
            'Command ' +
                event.diceLog.commandDie +
                ' → ' +
                event.diceLog.commandTotal
        );
    }
    if (event.diceLog?.swingDie != null && event.diceLog?.stuffDie != null) {
        details.push(
            'Swing ' +
                event.diceLog.swingDie +
                ' → ' +
                event.diceLog.swingScore +
                ' vs. stuff ' +
                event.diceLog.stuffDie +
                ' → ' +
                event.diceLog.stuffScore
        );
    }
    if (
        event.diceLog?.batterTakeDie != null &&
        event.diceLog?.pitcherTakeDie != null
    ) {
        details.push(
            'Take ' +
                event.diceLog.batterTakeDie +
                ' vs. ' +
                event.diceLog.pitcherTakeDie
        );
    }
    if (
        event.diceLog?.stealRunnerDie != null &&
        event.diceLog?.stealDefenseDie != null
    ) {
        details.push(
            'Steal ' +
                event.diceLog.stealRunnerDie +
                ' vs. ' +
                event.diceLog.stealDefenseDie
        );
    }
    if (event.telemetry) {
        details.push(
            event.telemetry.exitVelocityMph.toFixed(1) +
                ' mph · ' +
                event.telemetry.launchAngleDeg.toFixed(1) +
                '° launch'
        );
    }
    return details.join(' · ');
}

function isViewerPitching(view) {
    if (view.viewerSide === 'HOME' || view.viewerSide === 'AWAY') {
        return (
            (view.viewerSide === 'HOME' && view.half === 'TOP') ||
            (view.viewerSide === 'AWAY' && view.half === 'BOTTOM')
        );
    }
    return view.turnPhase === 'AWAITING_PITCH';
}

function renderLineup(listNode, lineup, activeIndex) {
    if (!Array.isArray(lineup) || !lineup.length) {
        listNode.replaceChildren(
            cardText('li', 'Lineup unavailable.', 'lineup-empty')
        );
        return;
    }
    const onDeckIndex = (activeIndex + 1) % lineup.length;
    listNode.replaceChildren(
        ...lineup.map((player, index) => {
            const item = document.createElement('li');
            item.className =
                'lineup-item' +
                (index === activeIndex
                    ? ' is-current'
                    : index === onDeckIndex
                      ? ' is-on-deck'
                      : '');
            if (item.dataset)
                item.dataset.rarity = String(
                    player.card.rarity ?? 'COMMON'
                ).toUpperCase();
            const num = cardText('span', String(index + 1), 'lineup-spot');
            const name = cardText('span', player.card.name, 'lineup-name');
            const badge =
                index === activeIndex
                    ? cardText('span', 'At bat', 'lineup-badge is-current')
                    : index === onDeckIndex
                      ? cardText('span', 'On deck', 'lineup-badge is-on-deck')
                      : cardText(
                            'span',
                            player.card.rarity ?? 'COMMON',
                            'lineup-badge'
                        );
            item.append(num, name, badge);
            return item;
        })
    );
}

export function startGame(id) {
    const gameId = Number(id);
    if (
        !Number.isSafeInteger(gameId) ||
        gameId <= 0 ||
        currentGame?.gameId === gameId
    )
        return;
    stopGame();

    const endpoint = '/api/games/' + gameId;
    const ui = Object.fromEntries(
        [
            'status',
            'refresh',
            'score',
            'scoreboard',
            'batter',
            'pitcher',
            'runner-first',
            'runner-second',
            'runner-third',
            'fielder-0',
            'fielder-1',
            'fielder-2',
            'fielder-3',
            'fielder-4',
            'fielder-5',
            'fielder-6',
            'fielder-7',
            'hint',
            'control-bar',
            'role-badge',
            'turn-banner',
            'bar-player',
            'batter-dugout',
            'on-deck',
            'lineup-toggle',
            'lineup-popup',
            'lineup-close',
            'lineup-list',
            'move',
            'move-fields',
            'pitch-field',
            'pitch',
            'predict-field',
            'predict',
            'zone-field',
            'zone-legend',
            'zone-help',
            'strike-zone',
            'play-field',
            'play-legend',
            'play',
            'move-summary',
            'submit',
            'events',
            'telemetry',
            'chat',
            'chat-form',
            'message',
            'send',
            'concede',
            'result',
            'result-title',
            'final-score',
            'rewards',
            'return',
            'field-meta',
            'field-dice',
            'dice-rolls',
            'dice-turn',
            'last-outcome',
            'matchup-table',
            'tab-events',
            'tab-chat',
            'tab-matchup',
            'pane-events',
            'pane-chat',
            'pane-matchup',
            'rules-open',
            'rules-dialog',
            'rules-close'
        ].map((name) => [name, document.querySelector('#game-' + name)])
    );
    const field = document.querySelector('#baseball-field');
    const diceAnim = { frameId: null, turnNumber: null };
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

    function openRules() {
        const dialog = ui['rules-dialog'];
        if (dialog && !dialog.open) dialog.showModal?.();
    }
    function closeRules() {
        const dialog = ui['rules-dialog'];
        if (dialog?.open) dialog.close?.();
    }
    if (ui['rules-open']) ui['rules-open'].onclick = openRules;
    if (ui['rules-close']) ui['rules-close'].onclick = closeRules;
    if (ui['rules-dialog']) {
        ui['rules-dialog'].onclick = (event) => {
            if (event.target === ui['rules-dialog']) closeRules();
        };
    }
    openRules();

    function setLineupOpen(open) {
        ui['lineup-popup'].hidden = !open;
        ui['lineup-toggle'].setAttribute?.('aria-expanded', String(open));
    }
    ui['lineup-toggle'].onclick = () =>
        setLineupOpen(ui['lineup-popup'].hidden);
    ui['lineup-close'].onclick = () => setLineupOpen(false);

    function selectGameTab(activeTab) {
        for (const key of ['events', 'chat', 'matchup']) {
            const tab = ui['tab-' + key];
            const pane = ui['pane-' + key];
            const isActive = key === activeTab;
            if (pane) pane.hidden = !isActive;
            if (tab) {
                tab.className = 'tile-tab' + (isActive ? ' is-active' : '');
                tab.setAttribute?.('aria-selected', String(isActive));
            }
        }
    }
    for (const key of ['events', 'chat', 'matchup']) {
        if (ui['tab-' + key])
            ui['tab-' + key].onclick = () => selectGameTab(key);
    }

    function updateMoveSummary() {
        if (!ui['move-summary'] || !ui.submit) return;
        const ownTurn =
            state?.status === 'ACTIVE' && Boolean(state.isViewerTurn);
        const viewerPitching = state ? isViewerPitching(state) : false;
        if (state && state.status !== 'ACTIVE') {
            ui['move-summary'].textContent = '';
            return;
        }
        if (state && !ownTurn) {
            ui['move-summary'].textContent = '';
            ui.submit.textContent = 'Opponent Turn';
            return;
        }
        const checkedLabel = (name) =>
            (
                ui.move.querySelector?.(`input[name="${name}"]:checked`) ??
                ui.move.elements?.[name]
            )?.dataset?.label;
        const selectedPitch = checkedLabel('pitch');
        const selectedPredict = checkedLabel('predict');
        const selectedZone =
            ui.move.elements.zone?.value === 'auto'
                ? null
                : checkedLabel('zone');
        const selectedPlay = checkedLabel('play');
        const rule = ui.move.querySelector?.('input[name="play"]:checked')
            ?.dataset?.rule;
        const noStealRunner =
            (rule === 'STEAL' || rule === 'HIT_AND_RUN') &&
            state?.bases?.first == null &&
            state?.bases?.second == null;
        if (viewerPitching) {
            const parts = [selectedPitch, selectedZone, selectedPlay].filter(
                Boolean
            );
            ui['move-summary'].textContent = parts.length
                ? parts.join(' · ')
                : 'Select pitch, target & play';
            ui.submit.textContent = 'Throw Pitch';
        } else {
            const parts = [
                selectedPredict && selectedPredict !== 'No guess'
                    ? 'Guess ' + selectedPredict
                    : null,
                selectedZone ? 'Zone ' + selectedZone : null,
                selectedPlay
            ].filter(Boolean);
            ui['move-summary'].textContent = noStealRunner
                ? 'No runner on first or second to send.'
                : parts.length
                  ? parts.join(' · ')
                  : 'Select a play';
            ui.submit.textContent = 'Play at bat';
        }
    }
    ui.move.onchange = updateMoveSummary;

    function updateControls() {
        const ownTurn =
            state?.status === 'ACTIVE' && Boolean(state.isViewerTurn);
        ui['move-fields'].disabled = submitting || !synchronized || !ownTurn;
        ui.refresh.disabled = Boolean(hydration);
        ui.concede.disabled = submitting || !synchronized;
        updateMoveSummary();
    }

    function render(view) {
        const ownTurn = view.status === 'ACTIVE' && view.isViewerTurn;
        const viewerPitching = isViewerPitching(view);
        const statusText =
            view.status !== 'ACTIVE'
                ? 'Game ended.'
                : ownTurn
                  ? viewerPitching
                      ? 'Your turn to pitch.'
                      : 'Your turn to bat.'
                  : viewerPitching
                    ? 'Opponent’s turn to bat.'
                    : 'Opponent’s turn to pitch.';
        ui.status.textContent = view.status === 'ACTIVE' ? '' : statusText;
        if (ui['turn-banner'].textContent !== statusText)
            ui['turn-banner'].textContent = statusText;
        ui['control-bar'].hidden = view.status !== 'ACTIVE';
        if (ui['control-bar'].dataset) {
            ui['control-bar'].dataset.role = viewerPitching
                ? 'pitcher'
                : 'batter';
            ui['control-bar'].dataset.turn = ownTurn ? 'own' : 'wait';
        }
        if (ui['role-badge']) {
            ui['role-badge'].textContent = viewerPitching
                ? 'PITCHING'
                : 'BATTING';
        }
        if (ui['play-legend']) {
            ui['play-legend'].textContent = viewerPitching
                ? 'Defensive call'
                : 'Swing, take or run';
        }
        if (ui['zone-legend']) {
            ui['zone-legend'].textContent = viewerPitching
                ? 'Edge target'
                : 'Guess location';
        }
        if (ui['zone-help']) {
            ui['zone-help'].textContent = viewerPitching
                ? 'Only used on an edge result.'
                : 'On a swing: exact +3 swing / +2 mph; miss −1 swing.';
        }
        ui.score.textContent =
            'Away ' +
            view.awayScore +
            ' · Home ' +
            view.homeScore +
            ' — ' +
            (view.half === 'TOP' ? 'Top' : 'Bottom') +
            ' of inning ' +
            view.inning;
        renderScoreboard(ui.scoreboard, view);
        renderPlayer(ui.batter, 'Batter', view.activeBatter);
        renderPlayer(
            ui.pitcher,
            'Pitcher',
            view.activePitcher,
            view.pitcherStamina
        );
        for (const [base, label] of [
            ['first', '1B Runner'],
            ['second', '2B Runner'],
            ['third', '3B Runner']
        ]) {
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
        ui.hint.hidden = viewerPitching || !ownTurn;
        ui.hint.textContent = ui.hint.hidden
            ? ''
            : 'Scouting: ' + (view.scoutingHint ?? 'No read');
        if (ui['field-meta']) {
            ui['field-meta'].textContent = view.stadium?.name ?? '';
        }
        if (ui['last-outcome']) {
            const outcome = view.latestEvent?.outcomeText ?? '';
            if (ui['last-outcome'].textContent !== outcome)
                ui['last-outcome'].textContent = outcome;
        }
        renderDiceWindow(ui['dice-rolls'], ui['dice-turn'], view);
        renderMatchupTable(ui['matchup-table'], view);
        ui.telemetry.textContent = statsText(view.latestEvent);
        ui.telemetry.hidden = !ui.telemetry.textContent;
        renderPlayByPlay(ui.events, view.recentEvents);
        ui.concede.hidden = view.status !== 'ACTIVE';
        if (view.status !== 'ACTIVE') {
            const viewerId =
                view.viewerSide === 'HOME' ? view.homeUserId : view.awayUserId;
            ui['result-title'].textContent =
                viewerId === view.winnerUserId ? 'You won.' : 'You lost.';
            ui['final-score'].textContent =
                (view.status === 'CONCEDED' ? 'Conceded' : 'Final') +
                ' — Away ' +
                view.awayScore +
                ' · Home ' +
                view.homeScore;
            ui.rewards.replaceChildren(
                ...(view.postMatchRewards.length
                    ? view.postMatchRewards.map((card) =>
                          cardText('li', card.name + ' · ' + card.rarity)
                      )
                    : [cardText('li', 'No cards awarded.')])
            );
            if (!ui.result.open) ui.result.showModal();
        }
        if (
            !state ||
            state.turnNumber !== view.turnNumber ||
            state.status !== view.status
        ) {
            const previous =
                view.latestEvent?.turnNumber === state?.turnNumber &&
                view.turnNumber === state?.turnNumber + 1
                    ? state
                    : null;
            const latestTurn = view.latestEvent?.turnNumber ?? null;
            const shouldAnimateDice = Boolean(
                previous &&
                    latestTurn != null &&
                    latestTurn !== diceAnim.turnNumber
            );
            diceAnim.turnNumber = latestTurn;
            renderFieldDice(
                ui['field-dice'],
                view,
                shouldAnimateDice,
                diceAnim
            );
            renderField(field, view, previous);
        }
        const activeGame = view.status === 'ACTIVE';
        ui.move.hidden = !ownTurn;
        ui['pitch-field'].hidden = !activeGame || !viewerPitching;
        ui['predict-field'].hidden = !activeGame || viewerPitching;
        ui['zone-field'].hidden = !activeGame;
        ui['batter-dugout'].hidden = !activeGame || viewerPitching;
        if (activeGame) {
            if (viewerPitching) {
                setLineupOpen(false);
                renderCommandHud(
                    ui['bar-player'],
                    'Pitcher',
                    view.activePitcher,
                    view.pitcherStamina
                );
            } else {
                renderCommandHud(ui['bar-player'], 'Batter', view.activeBatter);
                const lineup = view.battingLineup ?? [];
                const activeIdx = Number.isInteger(view.activeBatterIndex)
                    ? view.activeBatterIndex
                    : 0;
                const onDeck =
                    lineup.length > 1
                        ? lineup[(activeIdx + 1) % lineup.length]
                        : null;
                if (onDeck) {
                    ui['on-deck'].hidden = false;
                    renderOnDeckChip(ui['on-deck'], onDeck);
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
            ? [
                  ...(view.basicPlays ?? []),
                  ...(view.tacticalHand ?? []).filter(
                      (card) => card.payload.side === side
                  )
              ]
            : [];
        renderHand(
            ui.pitch,
            'pitch',
            activeGame && viewerPitching ? (view.pitcherArsenal ?? []) : [],
            ui.move.elements.pitch?.value
        );
        renderPitchPrediction(ui.predict, activeGame && !viewerPitching);
        renderHand(ui.play, 'play', plays, ui.move.elements.play?.value);
        const sameRole = state && isViewerPitching(state) === viewerPitching;
        renderStrikeZone(
            ui['strike-zone'],
            activeGame,
            viewerPitching,
            sameRole ? ui.move.elements.zone?.value : null
        );
        state = view;
        updateMoveSummary();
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
                        const view = await apiRequest(
                            'GET',
                            endpoint + '/state'
                        );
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
    ui.move.onsubmit = async (event) => {
        event.preventDefault();
        if (
            !active ||
            submitting ||
            !synchronized ||
            !state?.isViewerTurn ||
            state.status !== 'ACTIVE'
        )
            return;
        const pitching = state.turnPhase === 'AWAITING_PITCH';
        const playCardId = Number(ui.move.elements.play?.value);
        const pitchCardId = Number(ui.move.elements.pitch?.value);
        if (!playCardId || (pitching && !pitchCardId)) return;
        const predictVal = !pitching ? ui.move.elements.predict?.value : null;
        const predictedPitch =
            predictVal === 'FASTBALL' || predictVal === 'OFFSPEED'
                ? predictVal
                : null;
        const zoneParts = ui.move.elements.zone?.value
            ? ui.move.elements.zone.value.split(':')[1]?.split(',').map(Number)
            : null;
        const move = pitching
            ? {
                  actionType: 'PITCH',
                  pitchCardId,
                  playCardId,
                  ...(zoneParts?.length === 2
                      ? { targetRow: zoneParts[0], targetCol: zoneParts[1] }
                      : {})
              }
            : {
                  actionType: 'BATTER_ACTION',
                  playCardId,
                  ...(predictedPitch ? { predictedPitch } : {}),
                  ...(zoneParts?.length === 2
                      ? { targetRow: zoneParts[0], targetCol: zoneParts[1] }
                      : {})
              };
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
            if (msg.roomType === 'GAME' && msg.gameId === gameId)
                messages.set(msg.id, msg);
        }
        const sorted = [...messages.values()].sort((a, b) => a.id - b.id);
        for (const old of sorted.slice(0, -50)) messages.delete(old.id);
        ui.chat.replaceChildren(
            ...sorted
                .slice(-50)
                .map((msg) => cardText('li', msg.username + ': ' + msg.message))
        );
    }
    async function loadChat() {
        try {
            const batch = await apiRequest('GET', endpoint + '/chat');
            if (active) mergeChat(batch);
        } catch {
            // The API error banner reports history failures; live messages remain available.
        }
    }
    ui['chat-form'].onsubmit = (event) => {
        event.preventDefault();
        const message = ui.message.value.trim();
        if (!message || [...message].length > 500) {
            ui.status.textContent = 'Enter a message of 1–500 characters.';
            return;
        }
        if (socket.send('CHAT_SEND', { roomType: 'GAME', gameId, message }))
            ui.message.value = '';
    };
    ui.concede.onclick = async () => {
        if (
            !active ||
            submitting ||
            !synchronized ||
            state?.status !== 'ACTIVE' ||
            !window.confirm('Concede this game to your opponent?')
        )
            return;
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
    ui.result.oncancel = (event) => event.preventDefault();
    ui.return.onclick = () => showView('view-lobby');
    socket.on('CHAT_MESSAGE', (msg) => {
        if (active) mergeChat([msg]);
    });
    socket.on('close', () => {
        ui.message.disabled = ui.send.disabled = true;
    });
    socket.on('open', () => {
        socket.send('JOIN_GAME', { gameId });
        ui.message.disabled = ui.send.disabled = false;
        loadChat();
        refresh();
    });
    socket.on('GAME_STATE_UPDATED', (payload) => {
        if (
            payload.gameId === gameId &&
            (!state || payload.turnNumber > state.turnNumber)
        )
            refresh();
    });
    socket.on('GAME_OVER', (payload) => {
        if (payload.gameId === gameId) refresh();
    });
    socket.on('WS_ERROR', (error) => {
        ui.status.textContent = error.message;
    });

    currentGame = {
        gameId,
        stop() {
            active = false;
            socket.close();
            ui.message.disabled = ui.send.disabled = true;
            ui.message.value = '';
            ui.chat.replaceChildren();
            ui.concede.hidden = true;
            ui.concede.onclick =
                ui.return.onclick =
                ui['chat-form'].onsubmit =
                    null;
            if (ui.result.open) ui.result.close();
            closeRules();
            if (ui['rules-open']) ui['rules-open'].onclick = null;
            if (ui['rules-close']) ui['rules-close'].onclick = null;
            if (ui['rules-dialog']) ui['rules-dialog'].onclick = null;
            ui.rewards.replaceChildren();
            ui.refresh.onclick = null;
            ui.move.onsubmit = null;
            ui.move.onchange = null;
            ui.move.hidden = true;
            if (ui['move-summary']) ui['move-summary'].textContent = '';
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
            ui.predict.replaceChildren();
            ui['predict-field'].hidden = true;
            ui.play.replaceChildren();
            ui['strike-zone'].replaceChildren();
            ui['zone-field'].hidden = true;
            ui.scoreboard.replaceChildren();
            field.replaceChildren();
            for (const name of [
                'score',
                'batter',
                'pitcher',
                'hint',
                'telemetry',
                'field-meta',
                'dice-turn'
            ]) {
                if (ui[name]) ui[name].textContent = '';
            }
            cancelDiceAnimation(diceAnim);
            if (ui['field-dice']) {
                ui['field-dice'].hidden = true;
                ui['field-dice'].replaceChildren();
            }
            ui['dice-rolls']?.replaceChildren();
            ui['matchup-table']?.replaceChildren();
            for (const base of ['first', 'second', 'third']) {
                ui['runner-' + base].hidden = true;
                ui['runner-' + base].replaceChildren();
            }
            for (let i = 0; i < 8; i++) {
                ui['fielder-' + i].hidden = true;
                ui['fielder-' + i].replaceChildren();
            }
        }
    };
    loadChat();
    refresh();
}
