import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { SourceTextModule } from 'node:vm';

const source = await readFile(
    new URL('../../main/resources/static/js/svg-board.js', import.meta.url),
    'utf8'
);
const module = new SourceTextModule(source);
await module.link(() => {});
await module.evaluate();
const { fieldPoint, fieldGeometry, renderField } = module.namespace;

const stadium = {
    name: 'Test Park',
    payload: {
        lfLineDistFt: 310,
        lfAlleyDistFt: 360,
        cfDistFt: 405,
        rfAlleyDistFt: 380,
        rfLineDistFt: 330
    }
};

test('fence and warning track pass through the five polar control angles', () => {
    const { fence, track } = fieldGeometry(stadium.payload);
    const distances = Object.values(stadium.payload);
    [-45, -22.5, 0, 22.5, 45].forEach((angle, index) => {
        assert.deepEqual(fence[index * 9], fieldPoint(angle, distances[index]));
        assert.deepEqual(
            track[index * 9],
            fieldPoint(angle, distances[index] - 12)
        );
    });
    assert.deepEqual(fence[4], fieldPoint(-35, 310 + 50 * (4 / 9)));
});

test('moves runners around the bases, credits only observed runs, and skips half changes', () => {
    const previous = {
        half: 'TOP',
        inning: 1,
        awayScore: 0,
        homeScore: 0,
        activeBatter: { card: { id: 10 } },
        bases: { first: 11, third: 12 }
    };
    const view = {
        ...previous,
        awayScore: 1,
        bases: { second: 10, third: 11 },
        latestEvent: { outcomeCode: 'DOUBLE' }
    };
    const routes = module.namespace.runnerRoutes(previous, view);
    assert.deepEqual(
        routes.map((route) => route.length),
        [3, 3, 2]
    );
    assert.deepEqual(routes[2].at(-1), [0, 0]);
    assert.deepEqual(
        module.namespace.runnerRoutes(previous, { ...view, half: 'BOTTOM' }),
        []
    );
});

test('renders outlines, occupied bases, and accessible count without markup injection', () => {
    const doc = {
        createElementNS(namespace, tag) {
            assert.equal(namespace, 'http://www.w3.org/2000/svg');
            return {
                tag,
                attributes: {},
                children: [],
                setAttribute(key, value) {
                    this.attributes[key] = value;
                },
                append(child) {
                    this.children.push(child);
                }
            };
        }
    };
    const svg = doc.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.ownerDocument = doc;
    svg.replaceChildren = (...children) => {
        svg.children = children;
    };
    renderField(svg, {
        stadium,
        bases: { first: 42, second: null, third: 8 },
        balls: 2,
        strikes: 1,
        outs: 0
    });
    assert.equal(
        svg.attributes['aria-label'],
        'Test Park — Runners on first, third. 2 balls, 1 strikes, 0 outs.'
    );
    assert.match(svg.children[0].attributes.d, /^M0.00 0.00 L.* Z$/);
    const bases = svg.children.filter((child) => child.tag === 'rect');
    assert.deepEqual(
        bases.map((base) => base.attributes.fill),
        ['none', 'currentColor', 'none', 'currentColor']
    );
    const lamps = svg.children
        .at(-1)
        .children.filter((child) => child.tag === 'circle');
    assert.equal(
        lamps.filter((lamp) => lamp.attributes.fill === 'currentColor').length,
        3
    );
});

test('positions batter away from pitcher mound so cards do not overlap', () => {
    const props = new Map();
    const doc = {
        createElementNS: (namespace, tag) => ({
            tag,
            attributes: {},
            children: [],
            setAttribute(key, value) {
                this.attributes[key] = value;
            },
            append(child) {
                this.children.push(child);
            }
        })
    };
    const svg = doc.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.ownerDocument = doc;
    svg.replaceChildren = (...children) => {
        svg.children = children;
    };
    svg.parentElement = {
        style: {
            setProperty(key, value) {
                props.set(key, value);
            }
        }
    };
    renderField(svg, {
        stadium,
        bases: { first: null, second: null, third: null },
        balls: 0,
        strikes: 0,
        outs: 0
    });
    const moundX = parseFloat(props.get('--mound-x'));
    const batterX = parseFloat(props.get('--batter-x'));
    const moundY = parseFloat(props.get('--mound-y'));
    const batterY = parseFloat(props.get('--batter-y'));
    assert.ok(
        batterX - moundX >= 18,
        `expected batterX (${batterX}) - moundX (${moundX}) >= 18%`
    );
    assert.ok(
        batterY - moundY >= 24,
        `expected batterY (${batterY}) - moundY (${moundY}) >= 24%`
    );
});
