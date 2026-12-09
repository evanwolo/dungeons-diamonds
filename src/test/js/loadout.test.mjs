import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { SourceTextModule, createContext } from 'node:vm';

const root = new URL('../../main/resources/static/js/', import.meta.url);
const [apiSource, cardsSource, loadoutSource] = await Promise.all(
    ['api.js', 'cards.js', 'loadout.js'].map((file) =>
        readFile(new URL(file, root), 'utf8')
    )
);

async function setup(handler) {
    function element(tag) {
        const classes = new Set();
        return {
            tag,
            value: '',
            textContent: '',
            children: [],
            hidden: false,
            disabled: false,
            dataset: {},
            open: false,
            attrs: {},
            attributes: new Map(),
            classList: {
                toggle(name, force) {
                    if (force === undefined)
                        classes.has(name)
                            ? classes.delete(name)
                            : classes.add(name);
                    else if (force) classes.add(name);
                    else classes.delete(name);
                },
                contains(name) {
                    return classes.has(name);
                }
            },
            setAttribute(k, v) {
                this.attributes.set(k, v);
                this.attrs[k] = v;
            },
            append(...children) {
                this.children.push(...children);
            },
            replaceChildren(...children) {
                this.children = children;
            },
            showModal() {
                this.open = true;
            },
            close() {
                this.open = false;
            }
        };
    }

    const ids = [
        'loadout-form',
        'loadout-status',
        'loadout-slots',
        'loadout-fields',
        'loadout-cost',
        'loadout-requirements',
        'deck-name',
        'deck-tabs',
        'deck-new',
        'deck-save-as',
        'deck-activate',
        'deck-delete',
        'deck-active-badge',
        'nav-roster',
        'nav-inventory',
        'roster-panel',
        'inventory-panel',
        'sidebar-deck-select',
        'sidebar-deck-meta',
        'inventory-search',
        'inventory-type',
        'inventory-rarity',
        'inventory-count',
        'inventory-grid',
        'card-picker-dialog',
        'card-picker-title',
        'card-picker-subtitle',
        'card-picker-search',
        'card-picker-grid',
        'card-picker-close',
        'error-banner'
    ];
    const elements = new Map(ids.map((id) => ['#' + id, element('div')]));
    elements.get('#inventory-type').value = 'ALL';
    elements.get('#inventory-rarity').value = 'ALL';
    const cards = [
        {
            id: 1,
            cardType: 'BATTER',
            name: '<b>Hitter</b>',
            rarity: 'UNCOMMON',
            loadoutCost: 2,
            payload: {
                handedness: 'R',
                str: 14,
                dex: 12,
                con: 11,
                intStat: 10,
                wis: 10,
                cha: 10,
                baseSpeedFtPerSec: 27
            }
        },
        {
            id: 5,
            cardType: 'BATTER',
            name: 'Slugger',
            rarity: 'COMMON',
            loadoutCost: 1,
            payload: {
                handedness: 'L',
                str: 16,
                dex: 10,
                con: 12,
                intStat: 9,
                wis: 9,
                cha: 10,
                baseSpeedFtPerSec: 25
            }
        },
        {
            id: 2,
            cardType: 'PITCHER',
            name: 'Pitcher',
            rarity: 'COMMON',
            loadoutCost: 1,
            payload: {
                handedness: 'R',
                str: 10,
                dex: 12,
                con: 11,
                intStat: 10,
                wis: 12,
                cha: 10,
                maxStamina: 80
            }
        },
        {
            id: 3,
            cardType: 'EQUIPMENT',
            name: 'Bat',
            rarity: 'COMMON',
            loadoutCost: 1,
            payload: { slotTarget: 'BATTER', statBonuses: { str: 1 } }
        },
        {
            id: 4,
            cardType: 'PLAY',
            name: 'Basic',
            rarity: 'COMMON',
            loadoutCost: 0,
            payload: { side: 'OFFENSE', tier: 'BASIC' }
        }
    ];
    const slots = [
        { slotType: 'BATTER', slotIndex: 0, cardId: 1, attachedToCardId: null },
        {
            slotType: 'PITCHER',
            slotIndex: 0,
            cardId: 2,
            attachedToCardId: null
        },
        { slotType: 'EQUIPMENT', slotIndex: 0, cardId: 3, attachedToCardId: 1 }
    ];
    const deckList = {
        activeDeckId: 10,
        maxCost: 40,
        decks: [
            {
                id: 10,
                name: 'Starter Roster',
                active: true,
                totalCost: 4,
                maxCost: 40,
                slots
            },
            {
                id: 11,
                name: 'Alt Roster',
                active: false,
                totalCost: 3,
                maxCost: 40,
                slots: slots.slice(0, 2)
            }
        ]
    };
    const requests = [];
    const context = createContext({
        document: {
            querySelector: (key) => elements.get(key),
            createElement: element,
            createElementNS: (ns, tag) => ({ ...element(tag), ns })
        },
        async fetch(path, options = { method: 'GET' }) {
            const body = options.body ? JSON.parse(options.body) : undefined;
            requests.push({ path, method: options.method, body });
            if (options.method !== 'GET')
                return handler(path, options.method, body, deckList);
            if (path === '/api/cards')
                return { status: 200, ok: true, json: async () => cards };
            if (path === '/api/decks')
                return { status: 200, ok: true, json: async () => deckList };
            return {
                status: 404,
                ok: false,
                json: async () => ({ message: 'Not found' })
            };
        }
    });
    const api = new SourceTextModule(apiSource, { context });
    const cardsMod = new SourceTextModule(cardsSource, { context });
    const loadout = new SourceTextModule(loadoutSource, { context });
    await cardsMod.link(() => {
        throw new Error('Unexpected import');
    });
    await loadout.link(
        (specifier) => ({ './api.js': api, './cards.js': cardsMod })[specifier]
    );
    await loadout.evaluate();
    return {
        ...loadout.namespace,
        requests,
        elements,
        slots,
        deckList
    };
}

function findAll(node, predicate, out = []) {
    if (!node) return out;
    if (predicate(node)) out.push(node);
    for (const child of node.children ?? []) findAll(child, predicate, out);
    return out;
}

test('renders real cards in deckbuilder & inventory, supports picker and saves active deck', async () => {
    const app = await setup((path, method, body, deckList) => {
        if (method === 'PUT' && path === '/api/decks/10') {
            assert.equal(body.name, 'Starter Roster');
            assert.deepEqual(body.slots, app.slots);
            return {
                status: 200,
                ok: true,
                json: async () => deckList.decks[0]
            };
        }
        if (method === 'POST' && path === '/api/decks/11/select') {
            deckList.activeDeckId = 11;
            deckList.decks[0].active = false;
            deckList.decks[1].active = true;
            return { status: 200, ok: true, json: async () => deckList };
        }
        return { status: 200, ok: true, json: async () => deckList };
    });

    await app.startLoadout();
    assert.equal(
        app.elements.get('#loadout-cost').textContent,
        '4 / 40 points'
    );
    assert.equal(app.elements.get('#deck-name').value, 'Starter Roster');
    assert.equal(app.elements.get('#sidebar-deck-select').children.length, 2);

    // Real trading cards rendered in deckbuilder (3 filled slots: Batter 1, Pitcher, Equipment)
    const deckCards = findAll(app.elements.get('#loadout-slots'), (n) =>
        n.className?.split(/\s+/).includes('trading-card')
    );
    assert.equal(deckCards.length, 3);
    assert.equal(deckCards[0].dataset.rarity, 'UNCOMMON');
    assert.equal(deckCards[0].children[1].textContent, '<b>Hitter</b>');

    // Equipment attachment select defaults to Batter 1
    const attachSelect = findAll(
        app.elements.get('#loadout-slots'),
        (n) => n.className === 'slot-attach-select'
    )[0];
    assert.equal(attachSelect.value, '1');

    await app.elements.get('#loadout-form').onsubmit({ preventDefault() {} });
    await new Promise(setImmediate);
    assert.equal(
        app.requests.some(
            (r) => r.method === 'PUT' && r.path === '/api/decks/10'
        ),
        true
    );
    assert.equal(
        app.elements.get('#loadout-status').textContent,
        'Deck saved.'
    );

    // Open picker on Batter #2 empty slot and pick Slugger (id 5)
    const emptyBatter2 = findAll(
        app.elements.get('#loadout-slots'),
        (n) => n.className === 'empty-slot-card'
    )[0];
    emptyBatter2.onclick();
    assert.equal(app.elements.get('#card-picker-dialog').open, true);
    const pickerBtns = app.elements.get('#card-picker-grid').children;
    assert.equal(pickerBtns.length, 2);
    assert.equal(pickerBtns[0].disabled, true); // card 1 already in deck
    assert.equal(pickerBtns[1].disabled, false); // card 5 available
    pickerBtns[1].onclick();
    assert.equal(app.elements.get('#card-picker-dialog').open, false);
    assert.equal(
        app.elements.get('#loadout-cost').textContent,
        '5 / 40 points'
    );

    // Switch to Inventory and verify real trading cards + filtering
    app.elements.get('#nav-inventory').onclick();
    assert.equal(app.elements.get('#roster-panel').hidden, true);
    assert.equal(app.elements.get('#inventory-panel').hidden, false);
    assert.equal(app.elements.get('#inventory-grid').children.length, 5);
    assert.equal(
        app.elements.get('#inventory-grid').children[0].dataset.cardType,
        'BATTER'
    );

    app.elements.get('#inventory-type').value = 'BATTER';
    app.elements.get('#inventory-type').onchange();
    assert.equal(app.elements.get('#inventory-grid').children.length, 2);

    app.elements.get('#sidebar-deck-select').value = '11';
    await app.elements.get('#sidebar-deck-select').onchange();
    assert.equal(
        app.requests.some(
            (r) => r.method === 'POST' && r.path === '/api/decks/11/select'
        ),
        true
    );

    app.stopLoadout();
    assert.equal(app.elements.get('#loadout-form').hidden, true);
    assert.equal(app.elements.get('#loadout-slots').children.length, 0);
});

test('keeps unsaved edits and shows the server error when validation fails', async () => {
    const app = await setup(() => ({
        status: 400,
        ok: false,
        json: async () => ({
            code: 'INVALID_LOADOUT',
            message: 'Equip all required slots.'
        })
    }));
    await app.startLoadout();
    const removeBtns = findAll(app.elements.get('#loadout-slots'), (n) =>
        n.className?.includes('is-danger')
    );
    removeBtns[0].onclick();
    // The pitcher and the now-unattached bat remain in the draft.
    assert.equal(
        app.elements.get('#loadout-cost').textContent,
        '2 / 40 points'
    );
    await app.elements.get('#loadout-form').onsubmit({ preventDefault() {} });
    await new Promise(setImmediate);
    assert.deepEqual(app.requests.at(-1).body.slots, [
        app.slots[1],
        { ...app.slots[2], attachedToCardId: null }
    ]);
    assert.equal(
        app.elements.get('#loadout-cost').textContent,
        '2 / 40 points'
    );
    assert.equal(
        app.elements.get('#loadout-status').textContent,
        'Equip all required slots.'
    );
    assert.equal(app.elements.get('#loadout-fields').disabled, false);
});
