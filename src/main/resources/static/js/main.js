import { onViewChange } from './api.js';
import { initializeAuth } from './auth.js';
import { startLobby, stopLobby } from './lobby.js';
import { startLoadout, stopLoadout } from './loadout.js';
import { startGame, stopGame } from './game.js';

onViewChange(view => {
    if (view !== 'view-game') stopGame();
    if (view === 'view-lobby') {
        startLobby();
        startLoadout();
    } else {
        stopLobby();
        stopLoadout();
    }
    if (view === 'view-game') startGame(document.querySelector('#view-game').dataset.gameId);
});
initializeAuth();
