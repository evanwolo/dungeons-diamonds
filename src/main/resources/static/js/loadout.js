import { apiRequest, clearApiError } from './api.js';
import { formatCardStats, renderTradingCard } from './cards.js';

let editor;

function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
}

function option(value, label) {
    const entry = document.createElement('option');
    entry.value = value;
    entry.textContent = label;
    return entry;
}

function acceptsEquipment(card, playerType) {
    const target = card?.payload?.slotTarget;
    return target === 'ANY' || target === playerType;
}

export function stopLoadout() {
    if (!editor) return;
    editor.form.hidden = true;
    editor.form.onsubmit = null;
    if (editor.newDeckBtn) editor.newDeckBtn.hidden = true;
    if (editor.sidebarSelect) {
        editor.sidebarSelect.disabled = true;
        editor.sidebarSelect.replaceChildren();
        editor.sidebarSelect.onchange = null;
    }
    if (editor.sidebarMeta) editor.sidebarMeta.textContent = '';
    if (editor.pickerDialog?.open) editor.pickerDialog.close?.();
    editor.container.replaceChildren();
    if (editor.deckTabs) editor.deckTabs.replaceChildren();
    if (editor.inventoryGrid) editor.inventoryGrid.replaceChildren();
    if (editor.pickerGrid) editor.pickerGrid.replaceChildren();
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
    const deckNameInput = document.querySelector('#deck-name');
    const deckTabs = document.querySelector('#deck-tabs');
    const newDeckBtn = document.querySelector('#deck-new');
    const saveAsBtn = document.querySelector('#deck-save-as');
    const activateBtn = document.querySelector('#deck-activate');
    const deleteBtn = document.querySelector('#deck-delete');
    const activeBadge = document.querySelector('#deck-active-badge');
    const requirements = document.querySelector('#loadout-requirements');

    const navRoster = document.querySelector('#nav-roster');
    const navInventory = document.querySelector('#nav-inventory');
    const rosterPanel = document.querySelector('#roster-panel');
    const inventoryPanel = document.querySelector('#inventory-panel');
    const sidebarSelect = document.querySelector('#sidebar-deck-select');
    const sidebarMeta = document.querySelector('#sidebar-deck-meta');

    const invSearch = document.querySelector('#inventory-search');
    const invType = document.querySelector('#inventory-type');
    const invRarity = document.querySelector('#inventory-rarity');
    const invCount = document.querySelector('#inventory-count');
    const inventoryGrid = document.querySelector('#inventory-grid');

    const pickerDialog = document.querySelector('#card-picker-dialog');
    const pickerTitle = document.querySelector('#card-picker-title');
    const pickerSubtitle = document.querySelector('#card-picker-subtitle');
    const pickerSearch = document.querySelector('#card-picker-search');
    const pickerGrid = document.querySelector('#card-picker-grid');
    const pickerClose = document.querySelector('#card-picker-close');

    const session = {
        form,
        status,
        container,
        deckTabs,
        newDeckBtn,
        sidebarSelect,
        sidebarMeta,
        inventoryGrid,
        pickerDialog,
        pickerGrid
    };
    editor = session;
    status.textContent = 'Loading cards and decks…';

    try {
        const [cards, deckList] = await Promise.all([
            apiRequest('GET', '/api/cards'),
            apiRequest('GET', '/api/decks')
        ]);
        if (editor !== session) return;

        const owned = new Map(cards.map((card) => [String(card.id), card]));
        let currentDeckList = deckList;
        let editingDeckId =
            deckList.activeDeckId ?? deckList.decks[0]?.id ?? null;
        let draftSlots = [];
        let activePicker = null;

        function setView(view) {
            const showInventory = view === 'inventory';
            if (rosterPanel) rosterPanel.hidden = showInventory;
            if (inventoryPanel) inventoryPanel.hidden = !showInventory;
            if (navRoster) {
                navRoster.classList?.toggle('is-active', !showInventory);
                navRoster.setAttribute?.(
                    'aria-pressed',
                    String(!showInventory)
                );
            }
            if (navInventory) {
                navInventory.classList?.toggle('is-active', showInventory);
                navInventory.setAttribute?.(
                    'aria-pressed',
                    String(showInventory)
                );
            }
            if (showInventory) renderInventory();
        }

        function activeDeck() {
            return (
                currentDeckList.decks.find(
                    (d) => d.id === currentDeckList.activeDeckId
                ) ?? null
            );
        }

        function editingDeck() {
            return (
                currentDeckList.decks.find((d) => d.id === editingDeckId) ??
                null
            );
        }

        function eligibleCardsFor(slotType) {
            return cards.filter((card) =>
                slotType === 'TACTICAL_DECK'
                    ? card.cardType === 'PLAY' &&
                      card.payload?.tier === 'TACTICAL'
                    : card.cardType === slotType
            );
        }

        function currentSlots() {
            return draftSlots.map((slot) => ({
                slotType: slot.slotType,
                slotIndex: slot.slotIndex,
                cardId: slot.cardId,
                attachedToCardId: slot.attachedToCardId ?? null
            }));
        }

        function equippedPlayers() {
            return draftSlots
                .filter(
                    (slot) =>
                        slot.slotType === 'BATTER' ||
                        slot.slotType === 'PITCHER'
                )
                .sort((a, b) =>
                    a.slotType === b.slotType
                        ? a.slotIndex - b.slotIndex
                        : a.slotType === 'BATTER'
                          ? -1
                          : 1
                );
        }

        function autoAttachTarget(equipmentCard) {
            const counts = new Map();
            for (const slot of draftSlots) {
                if (
                    slot.slotType === 'EQUIPMENT' &&
                    slot.attachedToCardId != null
                ) {
                    counts.set(
                        slot.attachedToCardId,
                        (counts.get(slot.attachedToCardId) ?? 0) + 1
                    );
                }
            }
            for (const player of equippedPlayers()) {
                if (
                    acceptsEquipment(equipmentCard, player.slotType) &&
                    (counts.get(player.cardId) ?? 0) < 2
                ) {
                    return player.cardId;
                }
            }
            return null;
        }

        function reconcileAttachments() {
            const playerTypeById = new Map(
                equippedPlayers().map((p) => [p.cardId, p.slotType])
            );
            for (const slot of draftSlots) {
                if (slot.slotType !== 'EQUIPMENT') continue;
                const targetType = playerTypeById.get(slot.attachedToCardId);
                const card = owned.get(String(slot.cardId));
                if (!targetType || !acceptsEquipment(card, targetType)) {
                    slot.attachedToCardId = autoAttachTarget(card);
                }
            }
        }

        function compactSlots(slotType) {
            const matching = draftSlots
                .filter((s) => s.slotType === slotType)
                .sort((a, b) => a.slotIndex - b.slotIndex);
            matching.forEach((slot, index) => {
                slot.slotIndex = index;
            });
        }

        function assignSlot(slotType, slotIndex, cardId) {
            const card = owned.get(String(cardId));
            if (!card) return;
            const existing = draftSlots.find(
                (s) => s.slotType === slotType && s.slotIndex === slotIndex
            );
            if (existing) {
                existing.cardId = card.id;
                if (slotType === 'EQUIPMENT') {
                    existing.attachedToCardId = autoAttachTarget(card);
                }
            } else {
                draftSlots.push({
                    slotType,
                    slotIndex,
                    cardId: card.id,
                    attachedToCardId:
                        slotType === 'EQUIPMENT' ? autoAttachTarget(card) : null
                });
            }
            reconcileAttachments();
            renderDeckEditor();
        }

        function clearSlot(slotType, slotIndex, compact = false) {
            draftSlots = draftSlots.filter(
                (s) => !(s.slotType === slotType && s.slotIndex === slotIndex)
            );
            if (compact) compactSlots(slotType);
            reconcileAttachments();
            renderDeckEditor();
        }

        function moveBatter(index, delta) {
            const targetIndex = index + delta;
            if (targetIndex < 0 || targetIndex >= 8) return;
            const a = draftSlots.find(
                (s) => s.slotType === 'BATTER' && s.slotIndex === index
            );
            const b = draftSlots.find(
                (s) => s.slotType === 'BATTER' && s.slotIndex === targetIndex
            );
            if (a) a.slotIndex = targetIndex;
            if (b) b.slotIndex = index;
            renderDeckEditor();
        }

        function closePicker() {
            activePicker = null;
            if (pickerDialog) {
                pickerDialog.close?.();
                pickerDialog.hidden = true;
            }
        }

        function renderPickerGrid() {
            if (!pickerGrid || !activePicker) return;
            const { slotType, slotIndex, title } = activePicker;
            if (pickerTitle) pickerTitle.textContent = title;
            const query = (pickerSearch?.value ?? '').trim().toLowerCase();
            const currentSlot = draftSlots.find(
                (s) => s.slotType === slotType && s.slotIndex === slotIndex
            );
            const currentCardId = currentSlot?.cardId ?? null;
            const slottedIds = new Set(draftSlots.map((s) => s.cardId));

            const eligible = eligibleCardsFor(slotType).filter((card) => {
                if (!query) return true;
                const haystack =
                    `${card.name} ${card.traitCode ?? ''} ${formatCardStats(card)}`.toLowerCase();
                return haystack.includes(query);
            });

            if (pickerSubtitle) {
                pickerSubtitle.textContent = eligible.length
                    ? `${eligible.length} eligible card${eligible.length === 1 ? '' : 's'} in your collection`
                    : 'No matching cards found.';
            }

            pickerGrid.replaceChildren(
                ...eligible.map((card) => {
                    const isCurrent = card.id === currentCardId;
                    const isUsedElsewhere =
                        !isCurrent && slottedIds.has(card.id);
                    const badges = [];
                    if (isCurrent)
                        badges.push({ text: 'Current', tone: 'active' });
                    else if (isUsedElsewhere)
                        badges.push({ text: 'In Deck', tone: 'muted' });

                    const btn = renderTradingCard(card, {
                        tag: 'button',
                        className:
                            'picker-card-btn' +
                            (isCurrent ? ' is-current' : '') +
                            (isUsedElsewhere ? ' is-slotted' : ''),
                        badges
                    });
                    btn.type = 'button';
                    btn.disabled = isUsedElsewhere;
                    btn.onclick = () => {
                        assignSlot(slotType, slotIndex, card.id);
                        closePicker();
                    };
                    return btn;
                })
            );
        }

        function openPicker(slotType, slotIndex, title) {
            if (!pickerDialog) return;
            activePicker = { slotType, slotIndex, title };
            if (pickerSearch) pickerSearch.value = '';
            renderPickerGrid();
            pickerDialog.hidden = false;
            pickerDialog.showModal?.();
        }

        function updateMetaAndRequirements() {
            const points = draftSlots.reduce((sum, slot) => {
                const card = owned.get(String(slot.cardId));
                return sum + (card ? card.loadoutCost : 0);
            }, 0);
            const maxCost = currentDeckList.maxCost ?? 40;
            cost.textContent = points + ' / ' + maxCost + ' points';
            if (cost.classList)
                cost.classList.toggle('is-over-cost', points > maxCost);

            if (requirements) {
                const counts = new Map();
                for (const s of draftSlots)
                    counts.set(s.slotType, (counts.get(s.slotType) ?? 0) + 1);
                const rules = [
                    ['Batters', counts.get('BATTER') ?? 0, 8, 8],
                    ['Pitcher', counts.get('PITCHER') ?? 0, 1, 1],
                    ['Stadium', counts.get('STADIUM') ?? 0, 1, 1],
                    ['Pitches', counts.get('PITCH') ?? 0, 2, 4],
                    ['Tactical', counts.get('TACTICAL_DECK') ?? 0, 6, 10]
                ];
                requirements.replaceChildren(
                    ...rules.map(([label, count, min, max]) => {
                        const ok = count >= min && count <= max;
                        const range = min === max ? `${min}` : `${min}–${max}`;
                        return el(
                            'span',
                            'req-pill' + (ok ? ' is-ok' : ''),
                            `${label}: ${count}/${range}`
                        );
                    })
                );
            }
        }

        function renderSidebarDecks() {
            if (!sidebarSelect) return;
            sidebarSelect.replaceChildren(
                ...currentDeckList.decks.map((deck) =>
                    option(
                        String(deck.id),
                        `${deck.name} (${deck.totalCost}/${deck.maxCost} pt)${deck.active ? ' ★' : ''}`
                    )
                )
            );
            sidebarSelect.disabled = currentDeckList.decks.length === 0;
            if (currentDeckList.activeDeckId != null) {
                sidebarSelect.value = String(currentDeckList.activeDeckId);
            }
            const active = activeDeck();
            if (sidebarMeta) {
                sidebarMeta.textContent = active
                    ? `${active.totalCost} / ${active.maxCost} pt · Brought into matches`
                    : 'No active deck selected';
            }
        }

        function renderDeckTabs() {
            if (!deckTabs) return;
            deckTabs.replaceChildren(
                ...currentDeckList.decks.map((deck) => {
                    const btn = el(
                        'button',
                        'deck-tab' +
                            (deck.id === editingDeckId ? ' is-selected' : '') +
                            (deck.active ? ' is-active' : '')
                    );
                    btn.type = 'button';
                    btn.setAttribute?.('role', 'tab');
                    btn.setAttribute?.(
                        'aria-selected',
                        String(deck.id === editingDeckId)
                    );
                    btn.textContent =
                        `${deck.name} (${deck.totalCost} pt)` +
                        (deck.active ? ' • Active' : '');
                    btn.onclick = () => {
                        editingDeckId = deck.id;
                        status.textContent = '';
                        loadDeckIntoEditor(deck);
                    };
                    return btn;
                })
            );
        }

        function updateEditorButtons() {
            const deck = editingDeck();
            const isEditingExisting = deck != null;
            const isActive = deck?.active === true;
            if (activeBadge) activeBadge.hidden = !isActive;
            if (activateBtn) {
                activateBtn.hidden = !isEditingExisting || isActive;
                activateBtn.disabled = !isEditingExisting || isActive;
            }
            if (deleteBtn) {
                deleteBtn.hidden = !isEditingExisting;
                deleteBtn.disabled = !isEditingExisting || isActive;
            }
            if (saveAsBtn) saveAsBtn.hidden = !isEditingExisting;
        }

        function slotActionBtn(
            label,
            title,
            onClick,
            className = 'slot-action-btn'
        ) {
            const btn = el('button', className, label);
            btn.type = 'button';
            btn.title = title;
            btn.onclick = onClick;
            return btn;
        }

        function emptySlotTile(label, slotType, slotIndex, title) {
            const btn = el('button', 'empty-slot-card');
            btn.type = 'button';
            btn.append(
                el('span', 'empty-slot-plus', '+'),
                el('span', 'empty-slot-label', label)
            );
            btn.onclick = () => openPicker(slotType, slotIndex, title);
            return btn;
        }

        function renderFilledSlot(
            slot,
            label,
            pickerTitleText,
            {
                allowMove = false,
                allowRemove = true,
                compactOnRemove = false
            } = {}
        ) {
            const card = owned.get(String(slot.cardId));
            if (!card)
                return emptySlotTile(
                    `Choose ${label}`,
                    slot.slotType,
                    slot.slotIndex,
                    pickerTitleText
                );

            const wrap = el('div', 'deck-slot-item');
            const badges = [];
            if (slot.slotType === 'BATTER') {
                badges.push({ text: `#${slot.slotIndex + 1}`, tone: 'slot' });
                const gearCount = draftSlots.filter(
                    (s) =>
                        s.slotType === 'EQUIPMENT' &&
                        s.attachedToCardId === card.id
                ).length;
                if (gearCount > 0)
                    badges.push({ text: `${gearCount} Gear`, tone: 'active' });
            } else if (slot.slotType === 'PITCHER') {
                const gearCount = draftSlots.filter(
                    (s) =>
                        s.slotType === 'EQUIPMENT' &&
                        s.attachedToCardId === card.id
                ).length;
                if (gearCount > 0)
                    badges.push({ text: `${gearCount} Gear`, tone: 'active' });
            }

            const cardNode = renderTradingCard(card, {
                className: 'deck-slot-card',
                badges
            });
            cardNode.onclick = () =>
                openPicker(slot.slotType, slot.slotIndex, pickerTitleText);
            wrap.append(cardNode);

            if (slot.slotType === 'EQUIPMENT') {
                const attachSelect = el('select', 'slot-attach-select');
                attachSelect.setAttribute?.(
                    'aria-label',
                    `Attach ${card.name} to player`
                );
                attachSelect.append(option('', 'Attach to player…'));
                for (const player of equippedPlayers()) {
                    if (acceptsEquipment(card, player.slotType)) {
                        const playerCard = owned.get(String(player.cardId));
                        const prefix =
                            player.slotType === 'BATTER'
                                ? `#${player.slotIndex + 1}`
                                : 'SP';
                        attachSelect.append(
                            option(
                                String(player.cardId),
                                `${prefix} ${playerCard?.name ?? 'Player'}`
                            )
                        );
                    }
                }
                attachSelect.value =
                    slot.attachedToCardId != null
                        ? String(slot.attachedToCardId)
                        : '';
                attachSelect.onchange = () => {
                    slot.attachedToCardId = attachSelect.value
                        ? Number(attachSelect.value)
                        : null;
                    renderDeckEditor();
                };
                wrap.append(attachSelect);
            }

            const bar = el('div', 'slot-action-bar');
            bar.append(
                slotActionBtn('Swap', `Swap ${label}`, () =>
                    openPicker(slot.slotType, slot.slotIndex, pickerTitleText)
                )
            );
            if (allowMove) {
                const up = slotActionBtn('↑', 'Move up in lineup', () =>
                    moveBatter(slot.slotIndex, -1)
                );
                up.disabled = slot.slotIndex === 0;
                const down = slotActionBtn('↓', 'Move down in lineup', () =>
                    moveBatter(slot.slotIndex, 1)
                );
                down.disabled = slot.slotIndex === 7;
                bar.append(up, down);
            }
            if (allowRemove) {
                bar.append(
                    slotActionBtn(
                        '×',
                        `Remove ${label}`,
                        () =>
                            clearSlot(
                                slot.slotType,
                                slot.slotIndex,
                                compactOnRemove
                            ),
                        'slot-action-btn is-danger'
                    )
                );
            }
            wrap.append(bar);
            return wrap;
        }

        function renderDeckEditor() {
            container.replaceChildren();

            // 1. Batting Lineup (8 fixed slots)
            const batterSection = el('section', 'slot-group');
            batterSection.append(
                el('h4', 'slot-group-heading', 'Batting Lineup (8 required)')
            );
            const batterGrid = el('div', 'slot-card-grid');
            for (let i = 0; i < 8; i++) {
                const slot = draftSlots.find(
                    (s) => s.slotType === 'BATTER' && s.slotIndex === i
                );
                const label = `Batter #${i + 1}`;
                batterGrid.append(
                    slot
                        ? renderFilledSlot(slot, label, `Choose ${label}`, {
                              allowMove: true,
                              allowRemove: true
                          })
                        : emptySlotTile(label, 'BATTER', i, `Choose ${label}`)
                );
            }
            batterSection.append(batterGrid);
            container.append(batterSection);

            // 2. Starting Pitcher & Home Stadium
            const coreSection = el('section', 'slot-group');
            coreSection.append(
                el(
                    'h4',
                    'slot-group-heading',
                    'Starting Pitcher & Home Stadium (1 each required)'
                )
            );
            const coreGrid = el('div', 'slot-card-grid');
            const pitcherSlot = draftSlots.find(
                (s) => s.slotType === 'PITCHER' && s.slotIndex === 0
            );
            coreGrid.append(
                pitcherSlot
                    ? renderFilledSlot(
                          pitcherSlot,
                          'Starting Pitcher',
                          'Choose Starting Pitcher',
                          { allowRemove: false }
                      )
                    : emptySlotTile(
                          'Starting Pitcher',
                          'PITCHER',
                          0,
                          'Choose Starting Pitcher'
                      )
            );
            const stadiumSlot = draftSlots.find(
                (s) => s.slotType === 'STADIUM' && s.slotIndex === 0
            );
            coreGrid.append(
                stadiumSlot
                    ? renderFilledSlot(
                          stadiumSlot,
                          'Home Stadium',
                          'Choose Home Stadium',
                          { allowRemove: false }
                      )
                    : emptySlotTile(
                          'Home Stadium',
                          'STADIUM',
                          0,
                          'Choose Home Stadium'
                      )
            );
            coreSection.append(coreGrid);
            container.append(coreSection);

            // 3. Pitch Arsenal (2–4)
            const pitchSection = el('section', 'slot-group');
            pitchSection.append(
                el('h4', 'slot-group-heading', 'Pitch Arsenal (2–4 required)')
            );
            const pitchGrid = el('div', 'slot-card-grid');
            const pitchSlots = draftSlots
                .filter((s) => s.slotType === 'PITCH')
                .sort((a, b) => a.slotIndex - b.slotIndex);
            for (const slot of pitchSlots) {
                pitchGrid.append(
                    renderFilledSlot(
                        slot,
                        `Pitch ${slot.slotIndex + 1}`,
                        `Choose Pitch ${slot.slotIndex + 1}`,
                        {
                            allowRemove: true,
                            compactOnRemove: true
                        }
                    )
                );
            }
            if (pitchSlots.length < 4) {
                pitchGrid.append(
                    emptySlotTile(
                        'Add Pitch',
                        'PITCH',
                        pitchSlots.length,
                        'Add Pitch to Arsenal'
                    )
                );
            }
            pitchSection.append(pitchGrid);
            container.append(pitchSection);

            // 4. Equipment (max 2 per player)
            const equipSection = el('section', 'slot-group');
            equipSection.append(
                el(
                    'h4',
                    'slot-group-heading',
                    'Equipment (optional, max 2 per player)'
                )
            );
            const equipGrid = el('div', 'slot-card-grid');
            const equipSlots = draftSlots
                .filter((s) => s.slotType === 'EQUIPMENT')
                .sort((a, b) => a.slotIndex - b.slotIndex);
            for (const slot of equipSlots) {
                equipGrid.append(
                    renderFilledSlot(
                        slot,
                        `Equipment ${slot.slotIndex + 1}`,
                        `Choose Equipment`,
                        {
                            allowRemove: true,
                            compactOnRemove: true
                        }
                    )
                );
            }
            if (equipSlots.length < 18) {
                equipGrid.append(
                    emptySlotTile(
                        'Attach Gear',
                        'EQUIPMENT',
                        equipSlots.length,
                        'Attach Equipment'
                    )
                );
            }
            equipSection.append(equipGrid);
            container.append(equipSection);

            // 5. Tactical Deck (6–10)
            const tacticalSection = el('section', 'slot-group');
            tacticalSection.append(
                el(
                    'h4',
                    'slot-group-heading',
                    'Tactical Deck (6–10 plays required)'
                )
            );
            const tacticalGrid = el('div', 'slot-card-grid');
            const tacticalSlots = draftSlots
                .filter((s) => s.slotType === 'TACTICAL_DECK')
                .sort((a, b) => a.slotIndex - b.slotIndex);
            for (const slot of tacticalSlots) {
                tacticalGrid.append(
                    renderFilledSlot(
                        slot,
                        `Tactical ${slot.slotIndex + 1}`,
                        `Choose Tactical Play`,
                        {
                            allowRemove: true,
                            compactOnRemove: true
                        }
                    )
                );
            }
            if (tacticalSlots.length < 10) {
                tacticalGrid.append(
                    emptySlotTile(
                        'Add Tactical Play',
                        'TACTICAL_DECK',
                        tacticalSlots.length,
                        'Add Tactical Play'
                    )
                );
            }
            tacticalSection.append(tacticalGrid);
            container.append(tacticalSection);

            updateMetaAndRequirements();
        }

        function loadDeckIntoEditor(deck) {
            if (deckNameInput)
                deckNameInput.value = deck ? deck.name : 'New Roster';
            draftSlots = (deck?.slots ?? []).map((s) => ({ ...s }));
            renderDeckTabs();
            renderSidebarDecks();
            updateEditorButtons();
            renderDeckEditor();
        }

        function renderInventory() {
            if (!inventoryGrid) return;
            const query = (invSearch?.value ?? '').trim().toLowerCase();
            const typeFilter = invType?.value ?? 'ALL';
            const rarityFilter = invRarity?.value ?? 'ALL';
            const active = activeDeck();
            const equippedIds = new Set(
                (active?.slots ?? []).map((s) => String(s.cardId))
            );

            const filtered = cards.filter((card) => {
                if (typeFilter !== 'ALL' && card.cardType !== typeFilter)
                    return false;
                if (rarityFilter !== 'ALL' && card.rarity !== rarityFilter)
                    return false;
                if (query) {
                    const haystack =
                        `${card.name} ${card.traitCode ?? ''} ${formatCardStats(card)}`.toLowerCase();
                    if (!haystack.includes(query)) return false;
                }
                return true;
            });

            if (invCount)
                invCount.textContent = `Showing ${filtered.length} of ${cards.length} owned cards`;
            inventoryGrid.replaceChildren(
                ...filtered.map((card) => {
                    const badges = equippedIds.has(String(card.id))
                        ? [{ text: 'In Match Deck', tone: 'active' }]
                        : [];
                    return renderTradingCard(card, {
                        className: 'inventory-trading-card',
                        badges
                    });
                })
            );
        }

        async function refreshDecks(selectDeckId) {
            currentDeckList = await apiRequest('GET', '/api/decks');
            if (editor !== session) return;
            if (selectDeckId !== undefined) editingDeckId = selectDeckId;
            else if (
                editingDeckId != null &&
                !currentDeckList.decks.some((d) => d.id === editingDeckId)
            ) {
                editingDeckId =
                    currentDeckList.activeDeckId ??
                    currentDeckList.decks[0]?.id ??
                    null;
            }
            loadDeckIntoEditor(editingDeck());
            if (inventoryPanel && !inventoryPanel.hidden) renderInventory();
        }

        async function runDeckAction(work, successText) {
            if (fields.disabled) return;
            fields.disabled = true;
            if (sidebarSelect) sidebarSelect.disabled = true;
            clearApiError();
            status.textContent = 'Saving…';
            try {
                await work();
                if (editor !== session) return;
                status.textContent = successText;
            } catch (error) {
                if (editor === session) status.textContent = error.message;
            } finally {
                if (editor === session) {
                    fields.disabled = false;
                    if (sidebarSelect)
                        sidebarSelect.disabled =
                            currentDeckList.decks.length === 0;
                    updateEditorButtons();
                }
            }
        }

        if (navRoster) navRoster.onclick = () => setView('roster');
        if (navInventory) navInventory.onclick = () => setView('inventory');
        if (invSearch) invSearch.oninput = renderInventory;
        if (invType) invType.onchange = renderInventory;
        if (invRarity) invRarity.onchange = renderInventory;
        if (pickerClose) pickerClose.onclick = closePicker;
        if (pickerSearch) pickerSearch.oninput = renderPickerGrid;

        if (newDeckBtn) {
            newDeckBtn.hidden = false;
            newDeckBtn.onclick = () => {
                editingDeckId = null;
                status.textContent =
                    'Building a new deck. Click any slot to pick cards, then save.';
                loadDeckIntoEditor(null);
            };
        }

        if (sidebarSelect) {
            sidebarSelect.onchange = () => {
                const targetId = Number(sidebarSelect.value);
                if (!targetId) return;
                runDeckAction(async () => {
                    currentDeckList = await apiRequest(
                        'POST',
                        `/api/decks/${targetId}/select`
                    );
                    renderSidebarDecks();
                    renderDeckTabs();
                    updateEditorButtons();
                    if (inventoryPanel && !inventoryPanel.hidden)
                        renderInventory();
                }, 'Match deck updated.');
            };
        }

        if (activateBtn) {
            activateBtn.onclick = () => {
                if (editingDeckId == null) return;
                runDeckAction(async () => {
                    currentDeckList = await apiRequest(
                        'POST',
                        `/api/decks/${editingDeckId}/select`
                    );
                    loadDeckIntoEditor(editingDeck());
                }, 'Deck selected for matches.');
            };
        }

        if (deleteBtn) {
            deleteBtn.onclick = () => {
                if (editingDeckId == null) return;
                runDeckAction(async () => {
                    currentDeckList = await apiRequest(
                        'DELETE',
                        `/api/decks/${editingDeckId}`
                    );
                    editingDeckId =
                        currentDeckList.activeDeckId ??
                        currentDeckList.decks[0]?.id ??
                        null;
                    loadDeckIntoEditor(editingDeck());
                }, 'Deck deleted.');
            };
        }

        if (saveAsBtn) {
            saveAsBtn.onclick = () => {
                const name =
                    (deckNameInput?.value ?? '').trim() || 'New Roster';
                runDeckAction(async () => {
                    const created = await apiRequest('POST', '/api/decks', {
                        name,
                        slots: currentSlots(),
                        activate: false
                    });
                    await refreshDecks(created.id);
                }, 'Saved as new deck.');
            };
        }

        form.onsubmit = (event) => {
            event.preventDefault();
            const name = (deckNameInput?.value ?? '').trim();
            runDeckAction(async () => {
                if (editingDeckId != null) {
                    const updated = await apiRequest(
                        'PUT',
                        `/api/decks/${editingDeckId}`,
                        {
                            name,
                            slots: currentSlots(),
                            activate: editingDeck()?.active ?? false
                        }
                    );
                    await refreshDecks(updated.id);
                } else {
                    const created = await apiRequest('POST', '/api/decks', {
                        name,
                        slots: currentSlots(),
                        activate: true
                    });
                    await refreshDecks(created.id);
                }
            }, 'Deck saved.');
        };

        loadDeckIntoEditor(editingDeck());
        form.hidden = false;
        fields.disabled = false;
        status.textContent = '';
        setView('roster');
    } catch (error) {
        if (editor === session) {
            status.textContent = error.message;
            editor = undefined;
        }
    }
}
