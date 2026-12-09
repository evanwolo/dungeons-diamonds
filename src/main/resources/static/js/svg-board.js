const SVG = 'http://www.w3.org/2000/svg';
const ANGLES = [-45, -22.5, 0, 22.5, 45];
const INFIELD_SCALE = 2;
const BASE = (90 / Math.sqrt(2)) * INFIELD_SCALE;
const MOUND_Y = 60.5 * INFIELD_SCALE;
const TRACK_WIDTH = 12;

export function fieldPoint(angle, distance) {
    const radians = (angle * Math.PI) / 180;
    return [distance * Math.sin(radians), -distance * Math.cos(radians)];
}

export function fieldGeometry(stadium) {
    const distances = [
        stadium.lfLineDistFt,
        stadium.lfAlleyDistFt,
        stadium.cfDistFt,
        stadium.rfAlleyDistFt,
        stadium.rfLineDistFt
    ];
    const fence = [];
    const track = [];
    for (let segment = 0; segment < ANGLES.length - 1; segment++) {
        // Sample the same piecewise-linear polar fence distance used by the engine.
        for (let offset = 0; offset < 9; offset++) {
            const fraction = offset / 9;
            const angle =
                ANGLES[segment] +
                fraction * (ANGLES[segment + 1] - ANGLES[segment]);
            const distance =
                distances[segment] +
                fraction * (distances[segment + 1] - distances[segment]);
            fence.push(fieldPoint(angle, distance));
            track.push(fieldPoint(angle, distance - TRACK_WIDTH));
        }
    }
    fence.push(fieldPoint(ANGLES.at(-1), distances.at(-1)));
    track.push(fieldPoint(ANGLES.at(-1), distances.at(-1) - TRACK_WIDTH));
    return { fence, track };
}

function svgElement(document, name, attributes, content) {
    const element = document.createElementNS(SVG, name);
    for (const [key, value] of Object.entries(attributes))
        element.setAttribute(key, String(value));
    if (content != null) element.textContent = content;
    return element;
}

function path(points, close = false) {
    const commands = points.map(
        ([x, y], index) =>
            (index ? 'L' : 'M') + x.toFixed(2) + ' ' + y.toFixed(2)
    );
    return commands.join(' ') + (close ? ' Z' : '');
}

const DIAMOND = [
    [0, 0],
    [BASE, -BASE],
    [0, -2 * BASE],
    [-BASE, -BASE],
    [0, 0]
];
const BASE_KEYS = ['first', 'second', 'third'];

export function runnerRoutes(previous, current) {
    if (previous.half !== current.half || previous.inning !== current.inning)
        return [];
    const starts = [
        previous.activeBatter.card.id,
        ...BASE_KEYS.map((key) => previous.bases[key])
    ];
    const ends = BASE_KEYS.map((key) => current.bases[key]);
    const runs =
        current.awayScore +
        current.homeScore -
        previous.awayScore -
        previous.homeScore;
    const missing = starts.filter(
        (id, i) =>
            id != null &&
            !ends.includes(id) &&
            (i > 0 || current.latestEvent.outcomeCode === 'HOME_RUN')
    );
    const routes = [];
    starts.forEach((id, start) => {
        if (id == null) return;
        const scored =
            runs > 0 && missing.length === runs && missing.includes(id);
        const end = scored ? 4 : ends.indexOf(id) + 1;
        if (end > start) routes.push(DIAMOND.slice(start, end + 1));
    });
    return routes;
}

function animatePlay(svg, previous, view) {
    const win = svg.ownerDocument.defaultView;
    if (!win || win.matchMedia('(prefers-reduced-motion: reduce)').matches)
        return;
    const layer = svgElement(svg.ownerDocument, 'g', {
        class: 'field-motion',
        'aria-hidden': 'true'
    });
    const marker = (radius, fill) =>
        svgElement(svg.ownerDocument, 'circle', { r: radius, fill });
    const ball = marker(4, 'white');
    const routes = runnerRoutes(previous, view);
    const runners = routes.map(() => marker(5, '#a8d26d'));
    const flight = view.latestEvent.telemetry;
    const pitchMs = 240;
    const flightMs = flight
        ? Math.max(180, Math.min(1500, flight.hangTimeSec * 450))
        : 0;
    const runMs = routes.length ? 850 : 0;
    layer.append(ball, ...runners);
    svg.append(layer);
    const start = win.performance.now();
    function place(node, x, y) {
        node.setAttribute('cx', x);
        node.setAttribute('cy', y);
    }
    function frame(now) {
        if (!svg.contains(layer)) return;
        const elapsed = Math.max(0, now - start);
        const afterPitch = elapsed - pitchMs;
        if (elapsed >= pitchMs + Math.max(flightMs, runMs)) {
            layer.remove();
            return;
        }
        if (afterPitch < 0) {
            place(ball, 0, -MOUND_Y * (1 - elapsed / pitchMs));
        } else if (flight && afterPitch < flightMs) {
            const t = afterPitch / flightMs;
            place(
                ball,
                t * flight.landingXFt,
                -t * flight.landingYFt -
                    4 * t * (1 - t) * flight.apexHeightFt * 0.35
            );
        } else {
            ball.setAttribute('visibility', 'hidden');
        }
        routes.forEach((route, i) => {
            const t =
                Math.min(1, Math.max(0, afterPitch / runMs)) *
                (route.length - 1);
            const leg = Math.min(route.length - 2, Math.floor(t));
            const [x, y] = route[leg];
            const [nextX, nextY] = route[leg + 1];
            place(
                runners[i],
                x + (nextX - x) * (t - leg),
                y + (nextY - y) * (t - leg)
            );
        });
        win.requestAnimationFrame(frame);
    }
    frame(start);
}

function fenceDistanceAt(stadium, angle) {
    const distances = [
        stadium.lfLineDistFt,
        stadium.lfAlleyDistFt,
        stadium.cfDistFt,
        stadium.rfAlleyDistFt,
        stadium.rfLineDistFt
    ];
    for (let i = 0; i < ANGLES.length - 1; i++) {
        if (angle <= ANGLES[i + 1]) {
            const fraction = (angle - ANGLES[i]) / (ANGLES[i + 1] - ANGLES[i]);
            return distances[i] + fraction * (distances[i + 1] - distances[i]);
        }
    }
    return distances.at(-1);
}

function fielderCoordinates(stadiumPayload) {
    return [
        [0, 34], // C
        [BASE * 1.05, -BASE * 1.35], // 1B
        [BASE * 0.52, -BASE * 1.92], // 2B
        [-BASE * 1.05, -BASE * 1.35], // 3B
        [-BASE * 0.52, -BASE * 1.92], // SS
        fieldPoint(-32, fenceDistanceAt(stadiumPayload, -32) * 0.8), // LF
        fieldPoint(0, fenceDistanceAt(stadiumPayload, 0) * 0.82), // CF
        fieldPoint(32, fenceDistanceAt(stadiumPayload, 32) * 0.8) // RF
    ];
}

export function renderField(svg, view, previous = null) {
    const { stadium, bases, balls, strikes, outs } = view;
    const document = svg.ownerDocument;
    const element = (name, attributes, content) =>
        svgElement(document, name, attributes, content);
    const { fence, track } = fieldGeometry(stadium.payload);
    const points = [[0, 0], ...fence];
    const left = Math.min(...points.map((point) => point[0])) - 20;
    const right = Math.max(...points.map((point) => point[0])) + 20;
    const top = Math.min(...points.map((point) => point[1])) - 20;
    const vbWidth = right - left;
    const vbHeight = 64 - top;
    const occupied = [bases.first, bases.second, bases.third].map(
        (id) => id != null
    );
    const namedBases = ['first', 'second', 'third'].filter(
        (_, index) => occupied[index]
    );
    svg.setAttribute('viewBox', [left, top, vbWidth, vbHeight].join(' '));
    svg.setAttribute(
        'aria-label',
        stadium.name +
            ' — ' +
            (namedBases.length
                ? 'Runners on ' + namedBases.join(', ')
                : 'Bases empty') +
            '. ' +
            balls +
            ' balls, ' +
            strikes +
            ' strikes, ' +
            outs +
            ' outs.'
    );
    const stageStyle = svg.parentElement?.style;
    if (stageStyle) {
        const pctX = (x) => (((x - left) / vbWidth) * 100).toFixed(2) + '%';
        const pctY = (y) => (((y - top) / vbHeight) * 100).toFixed(2) + '%';
        stageStyle.setProperty(
            '--field-aspect',
            (vbWidth / vbHeight).toFixed(4)
        );
        stageStyle.setProperty('--mound-x', pctX(0));
        stageStyle.setProperty('--mound-y', pctY(-MOUND_Y));
        stageStyle.setProperty(
            '--batter-x',
            pctX(Math.max(96, vbWidth * 0.19))
        );
        stageStyle.setProperty('--batter-y', pctY(8));
        stageStyle.setProperty('--first-x', pctX(BASE + 16));
        stageStyle.setProperty('--first-y', pctY(-BASE));
        stageStyle.setProperty('--second-x', pctX(0));
        stageStyle.setProperty('--second-y', pctY(-2 * BASE - 10));
        stageStyle.setProperty('--third-x', pctX(-BASE - 16));
        stageStyle.setProperty('--third-y', pctY(-BASE));
        fielderCoordinates(stadium.payload).forEach(([fx, fy], index) => {
            stageStyle.setProperty(`--fielder-${index}-x`, pctX(fx));
            stageStyle.setProperty(`--fielder-${index}-y`, pctY(fy));
        });
    }
    const outline = { fill: 'none', stroke: 'currentColor' };
    const diamond = [
        [0, 0],
        [BASE, -BASE],
        [0, -2 * BASE],
        [-BASE, -BASE]
    ];
    const grassInset = 16 * INFIELD_SCALE;
    const infieldGrass = [
        [0, -18 * INFIELD_SCALE],
        [BASE - grassInset, -BASE],
        [0, -2 * BASE + grassInset],
        [grassInset - BASE, -BASE]
    ];
    const dirtEdge = (95.5 * INFIELD_SCALE).toFixed(1);
    const dirtRadius = (102 * INFIELD_SCALE).toFixed(1);

    const markings = element('g', { 'aria-hidden': 'true' });
    markings.append(
        element('path', {
            d: `M0 0 L-${dirtEdge} -${dirtEdge} A${dirtRadius} ${dirtRadius} 0 0 1 ${dirtEdge} -${dirtEdge} Z`,
            fill: '#6a4932'
        }),
        element('path', { d: path(infieldGrass, true), fill: '#234a33' }),
        element('circle', {
            cx: 0,
            cy: 0,
            r: 12 * INFIELD_SCALE,
            fill: '#6a4932'
        }),
        element('circle', {
            cx: 0,
            cy: -MOUND_Y,
            r: 9 * INFIELD_SCALE,
            fill: '#6a4932'
        }),
        element('path', {
            d: `M-6 ${-MOUND_Y} L6 ${-MOUND_Y}`,
            stroke: 'currentColor',
            'stroke-width': 2.5
        }),
        element('path', {
            d: path([fence[0], [0, 0], fence.at(-1)]),
            fill: 'none',
            stroke: 'currentColor',
            'stroke-opacity': 0.45
        })
    );

    const basesAndRunners = diamond.map(([x, y], index) =>
        element('rect', {
            x: x - 5,
            y: y - 5,
            width: 10,
            height: 10,
            transform: 'rotate(45 ' + x + ' ' + y + ')',
            fill: occupied[index - 1] ? 'currentColor' : 'none',
            stroke: 'currentColor'
        })
    );

    const counts = element('g', { 'aria-hidden': 'true' });
    [
        ['B', balls, 4],
        ['S', strikes, 3],
        ['O', outs, 3]
    ].forEach(([label, count, size], row) => {
        const rowX = left + 20 + row * 95;
        counts.append(
            element('text', { x: rowX, y: 43, fill: 'currentColor' }, label)
        );
        for (let index = 0; index < size; index++) {
            counts.append(
                element('circle', {
                    cx: rowX + 20 + index * 13,
                    cy: 38,
                    r: 4,
                    stroke: 'currentColor',
                    fill: index < count ? 'currentColor' : 'none'
                })
            );
        }
    });

    svg.replaceChildren(
        element('path', {
            ...outline,
            d: path(points, true),
            fill: '#1b3b28',
            'stroke-width': 2
        }),
        markings,
        element('path', {
            ...outline,
            d: path(track),
            stroke: '#6a4932',
            'stroke-width': 3,
            'stroke-dasharray': '3 3'
        }),
        element('path', {
            ...outline,
            d: path(diamond, true),
            'stroke-width': 1.5
        }),
        ...basesAndRunners,
        counts
    );
    if (previous) animatePlay(svg, previous, view);
}
