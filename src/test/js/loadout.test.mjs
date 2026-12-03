import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { SourceTextModule, createContext } from 'node:vm';

const root = new URL('../../main/resources/static/js/', import.meta.url);
const [apiSource, loadoutSource] = await Promise.all(
    ['api.js', 'loadout.js'].map(file => readFile(new URL(file, root), 'utf8'))
);

async function setup(save) {
    function element(tag) {
        return {
            tag, value: '', textContent: '', children: [],
            append(...children) { this.children.push(...children); },
            replaceChildren(...children) { this.children = children; }
        };
    }

    const elements = new Map(['loadout-form', 'loadout-status', 'loadout-slots', 'loadout-fields',
        'loadout-cost', 'error-banner'].map(id => ['#' + id, element('div')]));
    const cards = [
        { id: 1, cardType: 'BATTER', name: '<b>Hitter</b>', rarity: 'UNCOMMON', loadoutCost: 2, payload: {} },
        { id: 2, cardType: 'PITCHER', name: 'Pitcher', rarity: 'COMMON', loadoutCost: 1, payload: {} },
        { id: 3, cardType: 'EQUIPMENT', name: 'Bat', rarity: 'COMMON', loadoutCost: 1, payload: { slotTarget: 'BATTER' } },
        { id: 4, cardType: 'PLAY', name: 'Basic', rarity: 'COMMON', loadoutCost: 0, payload: { tier: 'BASIC' } }
    ];
    const slots = [
        { slotType: 'BATTER', slotIndex: 0, cardId: 1, attachedToCardId: null },
        { slotType: 'PITCHER', slotIndex: 0, cardId: 2, attachedToCardId: null },
        { slotType: 'EQUIPMENT', slotIndex: 0, cardId: 3, attachedToCardId: 1 }
    ];
    const requests = [];
    const context = createContext({
        document: { querySelector: key => elements.get(key), createElement: element },
        async fetch(path, options) {
            requests.push({ path, ...options });
            if (options.method === 'PUT') return save(JSON.parse(options.body), slots);
            return { status: 200, ok: true, json: async () => path === '/api/cards'
                ? cards : { maxCost: 30, totalCost: 4, slots } };
        }
    });
    const api = new SourceTextModule(apiSource, { context });
    const loadout = new SourceTextModule(loadoutSource, { context });
    await loadout.link(() => api);
    await loadout.evaluate();
    return {
        ...loadout.namespace, requests, elements, slots,
        select: id => elements.get('#loadout-slots').children.flatMap(row => row.children)
            .find(child => child.id === id)
    };
}

test('renders owned options as text, filters attachments and saves the flat array', async () => {
    const app = await setup((body, slots) => {
        assert.deepEqual(body, { slots });
        return { status: 200, ok: true, json: async () => ({ maxCost: 30, totalCost: 4, slots }) };
    });
    await app.startLoadout();
    assert.equal(app.elements.get('#loadout-cost').textContent, '4 / 30 points');
    assert.equal(app.select('loadout-batter-0').children[1].textContent, '<b>Hitter</b> — UNCOMMON, 2 pt');
    assert.equal(app.select('loadout-equipment-0-target').value, '1');
    assert.deepEqual(app.select('loadout-equipment-0-target').children.map(option => option.value), ['', '1']);
    assert.equal(app.select('loadout-tactical_deck-0').children.length, 1);
    await app.elements.get('#loadout-form').onsubmit({ preventDefault() {} });
    assert.equal(app.requests.at(-1).method, 'PUT');
    assert.equal(app.elements.get('#loadout-status').textContent, 'Loadout saved.');
    app.stopLoadout();
    assert.equal(app.elements.get('#loadout-form').hidden, true);
    assert.equal(app.elements.get('#loadout-slots').children.length, 0);
});

test('keeps unsaved edits and shows the server error when validation fails', async () => {
    const app = await setup(() => ({
        status: 400, ok: false, json: async () => ({ code: 'INVALID_LOADOUT', message: 'Equip all required slots.' })
    }));
    await app.startLoadout();
    const batter = app.select('loadout-batter-0');
    batter.value = '';
    batter.onchange();
    assert.equal(app.elements.get('#loadout-cost').textContent, '2 / 30 points');
    await app.elements.get('#loadout-form').onsubmit({ preventDefault() {} });
    assert.equal(batter.value, '');
    assert.equal(app.elements.get('#loadout-status').textContent, 'Equip all required slots.');
    assert.equal(app.elements.get('#loadout-fields').disabled, false);
});
