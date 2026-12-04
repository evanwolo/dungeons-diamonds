const SVG = 'http://www.w3.org/2000/svg';
const ANGLES = [-45, -22.5, 0, 22.5, 45];
const BASE = 90 / Math.sqrt(2);
const TRACK_WIDTH = 12;

export function fieldPoint(angle, distance) {
    const radians = angle * Math.PI / 180;
    return [distance * Math.sin(radians), -distance * Math.cos(radians)];
}

export function fieldGeometry(stadium) {
    const distances = [stadium.lfLineDistFt, stadium.lfAlleyDistFt, stadium.cfDistFt,
        stadium.rfAlleyDistFt, stadium.rfLineDistFt];
    const fence = [];
    const track = [];
    for (let segment = 0; segment < ANGLES.length - 1; segment++) {
        // Sample the same piecewise-linear polar fence distance used by the engine.
        for (let offset = 0; offset < 9; offset++) {
            const fraction = offset / 9;
            const angle = ANGLES[segment] + fraction * (ANGLES[segment + 1] - ANGLES[segment]);
            const distance = distances[segment] + fraction * (distances[segment + 1] - distances[segment]);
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
    for (const [key, value] of Object.entries(attributes)) element.setAttribute(key, String(value));
    if (content != null) element.textContent = content;
    return element;
}

function path(points, close = false) {
    const commands = points.map(([x, y], index) => (index ? 'L' : 'M') + x.toFixed(2) + ' ' + y.toFixed(2));
    return commands.join(' ') + (close ? ' Z' : '');
}

const DIAMOND = [[0, 0], [BASE, -BASE], [0, -2 * BASE], [-BASE, -BASE], [0, 0]];
const BASE_KEYS = ['first', 'second', 'third'];

export function runnerRoutes(previous, current) {
    if (previous.half !== current.half || previous.inning !== current.inning) return [];
    const starts = [previous.activeBatter.card.id, ...BASE_KEYS.map(key => previous.bases[key])];
    const ends = BASE_KEYS.map(key => current.bases[key]);
    const runs = current.awayScore + current.homeScore - previous.awayScore - previous.homeScore;
    const missing = starts.filter((id, i) => id != null && !ends.includes(id)
        && (i > 0 || current.latestEvent.outcomeCode === 'HOME_RUN'));
    const routes = [];
    starts.forEach((id, start) => {
        if (id == null) return;
        const scored = runs > 0 && missing.length === runs && missing.includes(id);
        const end = scored ? 4 : ends.indexOf(id) + 1;
        if (end > start) routes.push(DIAMOND.slice(start, end + 1));
    });
    return routes;
}

function animatePlay(svg, previous, view) {
    const win = svg.ownerDocument.defaultView;
    if (!win || win.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    const layer = svgElement(svg.ownerDocument, 'g', { class: 'field-motion', 'aria-hidden': 'true' });
    const marker = (radius, fill) => svgElement(svg.ownerDocument, 'circle', { r: radius, fill });
    const ball = marker(4, 'white');
    const routes = runnerRoutes(previous, view);
    const runners = routes.map(() => marker(5, '#a8d26d'));
    const flight = view.latestEvent.telemetry;
    const pitchMs = 240;
    const flightMs = flight ? Math.max(180, Math.min(1500, flight.hangTimeSec * 450)) : 0;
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
            place(ball, 0, -60.5 * (1 - elapsed / pitchMs));
        } else if (flight && afterPitch < flightMs) {
            const t = afterPitch / flightMs;
            place(ball, t * flight.landingXFt, -t * flight.landingYFt - 4 * t * (1 - t) * flight.apexHeightFt * 0.35);
        } else {
            ball.setAttribute('visibility', 'hidden');
        }
        routes.forEach((route, i) => {
            const t = Math.min(1, Math.max(0, afterPitch / runMs)) * (route.length - 1);
            const leg = Math.min(route.length - 2, Math.floor(t));
            const [x, y] = route[leg];
            const [nextX, nextY] = route[leg + 1];
            place(runners[i], x + (nextX - x) * (t - leg), y + (nextY - y) * (t - leg));
        });
        win.requestAnimationFrame(frame);
    }
    frame(start);
}

export function renderField(svg, view, previous = null) {
    const { stadium, bases, balls, strikes, outs } = view;
    const document = svg.ownerDocument;
    const element = (name, attributes, content) => svgElement(document, name, attributes, content);
    const { fence, track } = fieldGeometry(stadium.payload);
    const points = [[0, 0], ...fence];
    const left = Math.min(...points.map(point => point[0])) - 20;
    const right = Math.max(...points.map(point => point[0])) + 20;
    const top = Math.min(...points.map(point => point[1])) - 20;
    const occupied = [bases.first, bases.second, bases.third].map(id => id != null);
    const namedBases = ['first', 'second', 'third'].filter((_, index) => occupied[index]);
    svg.setAttribute('viewBox', [left, top, right - left, 64 - top].join(' '));
    svg.setAttribute('aria-label', stadium.name + ' — ' + (namedBases.length ? 'Runners on ' + namedBases.join(', ') : 'Bases empty')
        + '. ' + balls + ' balls, ' + strikes + ' strikes, ' + outs + ' outs.');
    const outline = { fill: 'none', stroke: 'currentColor' };
    const diamond = [[0, 0], [BASE, -BASE], [0, -2 * BASE], [-BASE, -BASE]];

    const basesAndRunners = diamond.map(([x, y], index) => element('rect', {
        x: x - 4, y: y - 4, width: 8, height: 8, transform: 'rotate(45 ' + x + ' ' + y + ')',
        fill: occupied[index - 1] ? 'currentColor' : 'none', stroke: 'currentColor'
    }));

    const counts = element('g', { 'aria-hidden': 'true' });
    [['B', balls, 4], ['S', strikes, 3], ['O', outs, 3]].forEach(([label, count, size], row) => {
        const rowX = left + 20 + row * 95;
        counts.append(element('text', { x: rowX, y: 43, fill: 'currentColor' }, label));
        for (let index = 0; index < size; index++) {
            counts.append(element('circle', { cx: rowX + 20 + index * 13, cy: 38, r: 4,
                stroke: 'currentColor', fill: index < count ? 'currentColor' : 'none' }));
        }
    });

    svg.replaceChildren(
        element('path', { ...outline, d: path(points, true) }),
        element('path', { ...outline, d: path(track), 'stroke-dasharray': '3 3' }),
        element('path', { ...outline, d: path(diamond, true) }),
        ...basesAndRunners, counts
    );
    if (previous) animatePlay(svg, previous, view);
}
