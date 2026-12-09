const spriteInk = {
    R: '#df6553',
    W: '#fff0ce',
    G: '#69b7a0',
    S: '#dda374',
    Y: '#f4c464'
};

export const cardSprites = {
    Batter: [
        '.YY.............',
        '.YYY....RRR.....',
        '..YYY..RWRRR....',
        '...YY..RRRRRRR..',
        '....YY.SSS.S....',
        '.....Y..SSSS....',
        '.....SS..SS.....',
        '.....SSWWRWW....',
        '......RRWRWWW...',
        '.......WWRWWR...',
        '........WWWW....',
        '........RRRR....',
        '.......WW.WWW...',
        '......WW...WW...',
        '.....RRR...RRR..',
        '.....WWW...WWWW.'
    ],
    Pitcher: [
        '........GGG.....',
        '.......GGWGG....',
        '.....GGGGGGG....',
        '.......S.SSS..WW',
        '.......SSSS...WS',
        '........SS...SS.',
        '....YY.WGGW.SS..',
        '...YSYYWWGWWG...',
        '....YYGGWGWW....',
        '........WWWW....',
        '.....WWWGGGG....',
        '....WWWWWWWW....',
        '....GG....WW....',
        '...GGG....WW....',
        '..........GG....',
        '.........WWW....'
    ],
    pitch: [
        '................',
        '................',
        '................',
        '..........WWWW..',
        '....YYY..WRWWRW.',
        '.......YWRWWWWRW',
        '..YYYYYYWWRWWRWW',
        '.....RRRWRWWWWRW',
        'YYYYYYYYWWRWWRWS',
        '....RRRRWSRWWRWS',
        '..YYY....WSRRWS.',
        '..........WSSS..',
        '................'
    ],
    play: [
        '.......WW.......',
        '......GWWG......',
        '.....G....G.....',
        '....G..Y...G....',
        '...G..YYY...G...',
        '..G..Y.Y.Y...G..',
        '.WW....Y.....WW.',
        '.WW....Y.....WW.',
        '..G....Y.....G..',
        '...G...Y....G...',
        '....G......G....',
        '.....G.Y..G.....',
        '......GWWG......',
        '.......WW.......'
    ],
    equipment: [
        '.............YY.',
        '............YYY.',
        '...........YYY..',
        '..........YYY...',
        '.........YYY....',
        '........YYY.....',
        '.......YYY......',
        '..SSS.YYY.......',
        '.SSSSSSS........',
        '.SSWSSSS........',
        '.SSWWSSS........',
        '..SSSSS.........',
        '...SSS..........',
        '................'
    ],
    stadium: [
        '..Y..........Y..',
        '..W..........W..',
        '..G..........G..',
        '......GGGG......',
        '....GG....GG....',
        '...G...WW...G...',
        '..G...W..W...G..',
        '..G..W.GG.W..G..',
        '..G...W..W...G..',
        '...G...YY...G...',
        '....GG....GG....',
        '......GGGG......',
        '..RRRRRRRRRRRR..',
        '................'
    ]
};

function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
}

export function cardArt(kind) {
    const ns = 'http://www.w3.org/2000/svg';
    const rows = cardSprites[kind] ?? cardSprites.play;
    const svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', '0 0 16 ' + rows.length);
    svg.setAttribute('class', 'card-art');
    svg.setAttribute('aria-hidden', 'true');
    svg.setAttribute('focusable', 'false');
    for (const [ink, fill] of Object.entries(spriteInk)) {
        const runs = [];
        rows.forEach((row, y) => {
            for (const run of row.matchAll(new RegExp(ink + '+', 'g'))) {
                const width = run[0].length;
                runs.push(`M${run.index} ${y}h${width}v1h-${width}z`);
            }
        });
        if (!runs.length) continue;
        const path = document.createElementNS(ns, 'path');
        path.setAttribute('d', runs.join(' '));
        path.setAttribute('fill', fill);
        svg.append(path);
    }
    return svg;
}

export function spriteKindForCard(card) {
    switch (card?.cardType) {
        case 'BATTER':
            return 'Batter';
        case 'PITCHER':
            return 'Pitcher';
        case 'PITCH':
            return 'pitch';
        case 'EQUIPMENT':
            return 'equipment';
        case 'STADIUM':
            return 'stadium';
        default:
            return 'play';
    }
}

export function formatCardStats(card) {
    const p = card?.payload;
    if (!p) return '';
    switch (card.cardType) {
        case 'BATTER':
            return `${p.handedness ?? 'R'}HB · STR ${p.str} DEX ${p.dex} CON ${p.con} · SPD ${Number(p.baseSpeedFtPerSec ?? 0).toFixed(0)} ft/s`;
        case 'PITCHER':
            return `${p.handedness ?? 'R'}HP · STR ${p.str} DEX ${p.dex} CON ${p.con} · STA ${p.maxStamina}`;
        case 'PITCH':
            return `${p.pitchClass ?? ''} · ${Number(p.baseVeloMph ?? 0).toFixed(0)} mph · ${p.baseSpinRpm ?? 0} rpm · STA -${p.staminaCost ?? 0}`;
        case 'EQUIPMENT': {
            const b = p.statBonuses ?? {};
            const mods = [];
            if (b.str) mods.push(`STR +${b.str}`);
            if (b.dex) mods.push(`DEX +${b.dex}`);
            if (b.con) mods.push(`CON +${b.con}`);
            if (b.intStat) mods.push(`INT +${b.intStat}`);
            if (b.wis) mods.push(`WIS +${b.wis}`);
            if (b.cha) mods.push(`CHA +${b.cha}`);
            if (p.evBonusMph) mods.push(`EV +${p.evBonusMph}`);
            if (p.contactBonus) mods.push(`CON +${p.contactBonus}`);
            if (p.commandBonus) mods.push(`CMD +${p.commandBonus}`);
            if (p.spinBonusRpm) mods.push(`SPIN +${p.spinBonusRpm}`);
            return `Target: ${p.slotTarget ?? 'ANY'}${mods.length ? ' · ' + mods.join(', ') : ''}`;
        }
        case 'PLAY':
            return `${p.side ?? ''} · ${p.tier ?? ''}${p.specialRule ? ' · ' + p.specialRule.replaceAll('_', ' ') : ''}`;
        case 'STADIUM':
            return `CF ${p.cfDistFt ?? 0} ft · ${(p.surfaceType ?? '').replaceAll('_', ' ')} · Wind ${p.windSpeedMph ?? 0} mph`;
        default:
            return '';
    }
}

function statCellsForCard(card) {
    const p = card?.payload ?? {};
    switch (card?.cardType) {
        case 'BATTER':
        case 'PITCHER':
            return [
                ['STR', p.str ?? 0],
                ['DEX', p.dex ?? 0],
                ['CON', p.con ?? 0],
                ['INT', p.intStat ?? 0],
                ['WIS', p.wis ?? 0],
                ['CHA', p.cha ?? 0]
            ];
        case 'PITCH':
            return [
                ['VELO', `${Number(p.baseVeloMph ?? 0).toFixed(0)}`],
                ['SPIN', `${p.baseSpinRpm ?? 0}`],
                ['STA', `-${p.staminaCost ?? 0}`],
                ['STAT', p.primaryStat ?? 'STR'],
                [
                    'STF',
                    `${(p.stuffMod ?? 0) >= 0 ? '+' : ''}${p.stuffMod ?? 0}`
                ],
                [
                    'CMD',
                    `${(p.commandMod ?? 0) >= 0 ? '+' : ''}${p.commandMod ?? 0}`
                ]
            ];
        case 'EQUIPMENT': {
            const b = p.statBonuses ?? {};
            const cells = [];
            if (b.str) cells.push(['STR', `+${b.str}`]);
            if (b.dex) cells.push(['DEX', `+${b.dex}`]);
            if (b.con) cells.push(['CON', `+${b.con}`]);
            if (b.intStat) cells.push(['INT', `+${b.intStat}`]);
            if (b.wis) cells.push(['WIS', `+${b.wis}`]);
            if (b.cha) cells.push(['CHA', `+${b.cha}`]);
            if (p.evBonusMph) cells.push(['EV', `+${p.evBonusMph}`]);
            if (p.contactBonus) cells.push(['HIT', `+${p.contactBonus}`]);
            if (p.commandBonus) cells.push(['CMD', `+${p.commandBonus}`]);
            if (p.spinBonusRpm) cells.push(['SPIN', `+${p.spinBonusRpm}`]);
            if (p.staminaCostDelta)
                cells.push(['STA', `${p.staminaCostDelta}`]);
            if (!cells.length) cells.push(['GEAR', p.slotTarget ?? 'ANY']);
            return cells.slice(0, 6);
        }
        case 'PLAY': {
            const cells = [['SIDE', p.side === 'DEFENSE' ? 'DEF' : 'OFF']];
            if (p.contactMod)
                cells.push([
                    'HIT',
                    `${p.contactMod > 0 ? '+' : ''}${p.contactMod}`
                ]);
            if (p.evModMph)
                cells.push(['EV', `${p.evModMph > 0 ? '+' : ''}${p.evModMph}`]);
            if (p.laBiasDeg)
                cells.push([
                    'LA',
                    `${p.laBiasDeg > 0 ? '+' : ''}${Number(p.laBiasDeg).toFixed(0)}°`
                ]);
            if (p.commandMod)
                cells.push([
                    'CMD',
                    `${p.commandMod > 0 ? '+' : ''}${p.commandMod}`
                ]);
            if (p.stuffMod)
                cells.push([
                    'STF',
                    `${p.stuffMod > 0 ? '+' : ''}${p.stuffMod}`
                ]);
            if (cells.length === 1) cells.push(['TIER', p.tier ?? 'BASIC']);
            return cells.slice(0, 6);
        }
        case 'STADIUM':
            return [
                ['LF', `${Math.round(p.lfLineDistFt ?? 330)}`],
                ['CF', `${Math.round(p.cfDistFt ?? 405)}`],
                ['RF', `${Math.round(p.rfLineDistFt ?? 330)}`],
                ['WIND', `${Number(p.windSpeedMph ?? 0).toFixed(0)}`],
                ['WALL', `${Math.round(p.cfWallHeightFt ?? 10)}ft`],
                ['SURF', p.surfaceType === 'FAST_TURF' ? 'TURF' : 'GRAS']
            ];
        default:
            return [];
    }
}

function footerTextForCard(card) {
    const p = card?.payload ?? {};
    switch (card?.cardType) {
        case 'BATTER':
            return `${p.handedness ?? 'R'}HB · SPD ${Number(p.baseSpeedFtPerSec ?? 0).toFixed(0)} ft/s`;
        case 'PITCHER':
            return `${p.handedness ?? 'R'}HP · STA ${p.maxStamina ?? 0}`;
        case 'PITCH':
            return `${p.pitchClass ?? 'PITCH'} · ${Number(p.hBreakIn ?? 0).toFixed(0)}H / ${Number(p.vBreakIn ?? 0).toFixed(0)}V`;
        case 'EQUIPMENT':
            return `Target: ${p.slotTarget ?? 'ANY'}`;
        case 'PLAY':
            return (p.specialRule ?? p.playCode ?? p.tier ?? 'PLAY').replaceAll(
                '_',
                ' '
            );
        case 'STADIUM':
            return `Walls ${Math.round(p.lfWallHeightFt ?? 10)}/${Math.round(p.cfWallHeightFt ?? 10)}/${Math.round(p.rfWallHeightFt ?? 10)} ft`;
        default:
            return '';
    }
}

function typeLabelForCard(card) {
    const p = card?.payload ?? {};
    switch (card?.cardType) {
        case 'PLAY':
            return `${p.tier ?? ''} PLAY`.trim();
        case 'EQUIPMENT':
            return `GEAR · ${p.slotTarget ?? 'ANY'}`;
        default:
            return card?.cardType ?? 'CARD';
    }
}

export function renderTradingCard(card, options = {}) {
    const root = el(
        options.tag ?? 'article',
        'player-card trading-card' +
            (options.className ? ' ' + options.className : '')
    );
    if (root.dataset) {
        root.dataset.rarity = String(card?.rarity ?? 'COMMON').toUpperCase();
        root.dataset.cardType = String(
            card?.cardType ?? 'BATTER'
        ).toUpperCase();
    }

    const head = el('div', 'trading-card-head');
    head.append(el('span', 'card-type', typeLabelForCard(card)));
    if (card?.loadoutCost != null) {
        head.append(el('span', 'card-cost', `${card.loadoutCost} PT`));
    }
    root.append(head);

    root.append(el('h3', '', card?.name ?? 'Unknown'));
    root.append(el('span', 'card-rarity', card?.rarity ?? 'COMMON'));

    if (options.badges?.length) {
        const badgeRow = el('div', 'trading-card-badges');
        for (const badge of options.badges) {
            badgeRow.append(
                el(
                    'span',
                    'trading-card-badge' +
                        (badge.tone ? ' is-' + badge.tone : ''),
                    badge.text
                )
            );
        }
        root.append(badgeRow);
    }

    root.append(cardArt(spriteKindForCard(card)));

    const stats = document.createElement('dl');
    for (const [label, value] of statCellsForCard(card)) {
        const item = document.createElement('div');
        item.append(el('dt', '', label), el('dd', '', String(value)));
        stats.append(item);
    }
    root.append(stats);

    const footer = footerTextForCard(card);
    if (footer) root.append(el('small', '', footer));

    if (card?.traitCode) {
        root.append(
            el('div', 'trading-card-trait', card.traitCode.replaceAll('_', ' '))
        );
    }

    return root;
}
