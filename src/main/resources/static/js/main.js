import { onViewChange } from './api.js';
import { initializeAuth } from './auth.js';
import { startLobby, stopLobby } from './lobby.js';
import { startLoadout, stopLoadout } from './loadout.js';
import { startGame, stopGame } from './game.js';

onViewChange((view) => {
    if (view !== 'view-game') stopGame();
    if (view === 'view-lobby') {
        startLobby();
        startLoadout();
    } else {
        stopLobby();
        stopLoadout();
    }
    if (view === 'view-game')
        startGame(document.querySelector('#view-game').dataset.gameId);
});
for (const key of ['players', 'challenges']) {
    const tab = document.querySelector('#lobby-tab-' + key);
    if (tab) {
        tab.onclick = () => {
            for (const other of ['players', 'challenges']) {
                const isSelected = other === key;
                const otherTab = document.querySelector('#lobby-tab-' + other);
                const pane = document.querySelector('#lobby-pane-' + other);
                if (pane) pane.hidden = !isSelected;
                if (otherTab) {
                    otherTab.classList.toggle('is-active', isSelected);
                    otherTab.setAttribute('aria-selected', String(isSelected));
                }
            }
        };
    }
}

initializeAuth();
