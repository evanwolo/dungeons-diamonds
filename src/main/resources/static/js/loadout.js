import { apiRequest, clearApiError } from './api.js';

const groups = [
    { type: 'BATTER', label: 'Batter', count: 4 },
    { type: 'PITCHER', label: 'Pitcher', count: 1 },
    { type: 'PITCH', label: 'Pitch', count: 4 },
    { type: 'STADIUM', label: 'Stadium', count: 1 },
    { type: 'EQUIPMENT', label: 'Equipment', count: 10 },
    { type: 'TACTICAL_DECK', label: 'Tactical play', count: 10 }
];
let editor;

function option(value, label) {
    const entry = document.createElement('option');
    entry.value = value;
    entry.textContent = label;
    return entry;
}

function select(label, id) {
    const caption = document.createElement('label');
    caption.htmlFor = id;
    caption.textContent = label;
    const input = document.createElement('select');
    input.id = id;
    return { caption, input };
}

export function stopLoadout() {
    if (!editor) return;
    editor.form.hidden = true;
    editor.form.onsubmit = null;
    editor.container.replaceChildren();
    editor.status.textContent = '';
    editor = undefined;
}

export async function startLoadout() {
    if (editor) return;
    const form = document.querySelector('#loadout-form');
    const status = document.querySelector('#loadout-status');
    const container = document.querySelector('#loadout-slots');
    const fields = document.querySelector('#loadout-fields');
    const cost = document.querySelector('#loadout-cost');
    const session = { form, status, container };
    editor = session;
    status.textContent = 'Loading loadout…';
    try {
        const [cards, loadout] = await Promise.all([
            apiRequest('GET', '/api/cards'), apiRequest('GET', '/api/loadout')
        ]);
        if (editor !== session) return;
        const owned = new Map(cards.map(card => [String(card.id), card]));
        const controls = [];

        function currentSlots() {
            return controls.filter(row => row.card.value).map(row => ({
                slotType: row.type, slotIndex: row.index, cardId: owned.get(row.card.value).id,
                attachedToCardId: owned.get(row.attachment?.value)?.id ?? null
            }));
        }

        function refreshAttachments() {
            const players = controls.filter(row =>
                (row.type === 'BATTER' || row.type === 'PITCHER') && row.card.value);
            for (const row of controls.filter(row => row.attachment)) {
                const current = row.attachment.value;
                const target = owned.get(row.card.value)?.payload.slotTarget;
                row.attachment.replaceChildren(option('', 'Choose an attachment'));
                for (const player of players) {
                    if (target === 'ANY' || player.type === target) {
                        const card = owned.get(player.card.value);
                        row.attachment.append(option(player.card.value, card.name + ' — slot ' + (player.index + 1)));
                    }
                }
                row.attachment.value = current;
                row.attachment.disabled = !row.card.value;
            }
        }

        function updateCost() {
            const points = currentSlots().reduce((sum, slot) => sum + owned.get(String(slot.cardId)).loadoutCost, 0);
            cost.textContent = points + ' / ' + loadout.maxCost + ' points';
        }

        function render(slots) {
            controls.length = 0;
            container.replaceChildren();
            for (const group of groups) {
                const choices = cards.filter(card => group.type === 'TACTICAL_DECK'
                    ? card.cardType === 'PLAY' && card.payload.tier === 'TACTICAL'
                    : card.cardType === group.type);
                for (let index = 0; index < group.count; index++) {
                    const slot = slots.find(entry => entry.slotType === group.type && entry.slotIndex === index);
                    const id = 'loadout-' + group.type.toLowerCase() + '-' + index;
                    const row = document.createElement('div');
                    const { caption, input } = select(group.label + ' ' + (index + 1), id);
                    input.append(option('', 'None'));
                    for (const card of choices) {
                        input.append(option(String(card.id),
                            card.name + ' — ' + card.rarity + ', ' + card.loadoutCost + ' pt'));
                    }
                    input.value = slot ? String(slot.cardId) : '';
                    row.append(caption, input);
                    let attachment;
                    if (group.type === 'EQUIPMENT') {
                        const target = select('Attach equipment ' + (index + 1) + ' to', id + '-target');
                        attachment = target.input;
                        row.append(target.caption, attachment);
                    }
                    input.onchange = () => {
                        refreshAttachments();
                        updateCost();
                    };
                    controls.push({ type: group.type, index, card: input, attachment, slot });
                    container.append(row);
                }
            }
            refreshAttachments();
            for (const row of controls.filter(row => row.attachment && row.slot?.attachedToCardId != null)) {
                row.attachment.value = String(row.slot.attachedToCardId);
            }
            updateCost();
        }

        render(loadout.slots);
        form.hidden = false;
        status.textContent = '';
        form.onsubmit = async event => {
            event.preventDefault();
            if (fields.disabled) return;
            fields.disabled = true;
            clearApiError();
            status.textContent = 'Saving loadout…';
            try {
                const saved = await apiRequest('PUT', '/api/loadout', { slots: currentSlots() });
                if (editor !== session) return;
                render(saved.slots);
                status.textContent = 'Loadout saved.';
            } catch (error) {
                if (editor === session) status.textContent = error.message;
            } finally {
                if (editor === session) fields.disabled = false;
            }
        };
        fields.disabled = false;
    } catch (error) {
        if (editor === session) {
            status.textContent = error.message;
            editor = undefined;
        }
    }
}
