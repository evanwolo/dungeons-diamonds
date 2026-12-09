import { connect } from './ws.js';
import { apiRequest, clearApiError, showView } from './api.js';

let leaveLobby;

export function startLobby() {
    if (leaveLobby) return;
    const status = document.querySelector('#lobby-status');
    const players = document.querySelector('#lobby-players');
    const chat = document.querySelector('#lobby-chat');
    const form = document.querySelector('#lobby-chat-form');
    const message = document.querySelector('#lobby-message');
    const send = document.querySelector('#lobby-send');
    const challenges = document.querySelector('#lobby-challenges');
    const challengeStatus = document.querySelector('#lobby-challenge-status');
    const username = document.querySelector('#current-user').textContent;
    const messages = new Map();
    let active = true;
    let connected = false;
    let requestVersion = 0;

    function setConnected(value, description) {
        connected = value;
        status.textContent = description;
        message.disabled = send.disabled = !connected;
    }

    function gameStarted(gameId) {
        if (!active || gameId == null) return;
        document.querySelector('#view-game').dataset.gameId = String(gameId);
        showView('view-game');
    }

    function action(label, run) {
        const button = document.createElement('button');
        button.type = 'button';
        button.textContent = label;
        button.onclick = async () => {
            if (!active || !connected || button.disabled) return;
            button.disabled = true;
            clearApiError();
            challengeStatus.textContent = '';
            try {
                await run();
            } catch (error) {
                if (active) challengeStatus.textContent = error.message;
            } finally {
                button.disabled = false;
            }
        };
        return button;
    }

    function renderPlayers(onlinePlayers) {
        players.replaceChildren(
            ...onlinePlayers.map((player) => {
                const item = listItem(player.username);
                if (player.username !== username) {
                    item.append(
                        ' ',
                        action('Challenge', async () => {
                            await apiRequest('POST', '/api/lobby/challenges', {
                                challengedUserId: player.userId
                            });
                            if (active)
                                challengeStatus.textContent =
                                    'Challenge sent to ' +
                                    player.username +
                                    '.';
                            await hydrate();
                        })
                    );
                }
                return item;
            })
        );
    }

    function renderChallenges(pending) {
        challenges.replaceChildren(
            ...pending.map((challenge) => {
                const incoming = challenge.challengedUsername === username;
                const item = listItem(
                    incoming
                        ? 'From ' + challenge.challengerUsername
                        : 'To ' + challenge.challengedUsername
                );
                if (incoming) {
                    async function respond(choice) {
                        const result = await apiRequest(
                            'POST',
                            '/api/lobby/challenges/' +
                                challenge.challengeId +
                                '/respond',
                            { action: choice }
                        );
                        if (!active) return;
                        if (result.gameId != null) gameStarted(result.gameId);
                        else await hydrate();
                    }
                    item.append(
                        ' ',
                        action('Accept', () => respond('ACCEPT')),
                        ' ',
                        action('Decline', () => respond('DECLINE'))
                    );
                }
                return item;
            })
        );
    }

    function renderChat() {
        const ordered = [...messages.values()].sort((a, b) => a.id - b.id);
        chat.replaceChildren(
            ...ordered
                .slice(-50)
                .map((entry) => listItem(entry.username + ': ' + entry.message))
        );
        for (const entry of ordered.slice(0, -50)) messages.delete(entry.id);
    }

    async function hydrate() {
        if (!active || !connected) return;
        const version = ++requestVersion;
        try {
            const state = await apiRequest('GET', '/api/lobby/state');
            if (!active || !connected || version !== requestVersion) return;
            renderPlayers(state.onlinePlayers);
            renderChallenges(state.pendingChallenges);
            for (const entry of state.recentChat) messages.set(entry.id, entry);
            renderChat();
        } catch (error) {
            if (active && connected && version === requestVersion)
                challengeStatus.textContent = error.message;
        }
    }

    function listItem(text) {
        const item = document.createElement('li');
        item.textContent = text;
        return item;
    }

    setConnected(false, 'Connecting to the lobby…');
    const connection = connect();
    connection.on('open', () => connection.send('JOIN_LOBBY'));
    connection.on('close', (reconnecting) => {
        players.replaceChildren();
        challenges.replaceChildren();
        challengeStatus.textContent = '';
        requestVersion++;
        setConnected(
            false,
            reconnecting
                ? 'Reconnecting to the lobby…'
                : 'Lobby connection ended. Reload to reconnect.'
        );
    });
    connection.on('PRESENCE_UPDATE', ({ onlinePlayers }) => {
        renderPlayers(onlinePlayers);
        setConnected(true, '');
        hydrate();
    });
    connection.on('CHAT_MESSAGE', (entry) => {
        messages.set(entry.id, entry);
        renderChat();
    });
    connection.on('CHALLENGE_RECEIVED', hydrate);
    connection.on('CHALLENGE_DECLINED', ({ challengedUsername }) => {
        challengeStatus.textContent =
            challengedUsername + ' declined your challenge.';
        hydrate();
    });
    connection.on('GAME_STARTED', ({ gameId }) => gameStarted(gameId));
    connection.on('WS_ERROR', (error) => {
        if (error.code === 'ROOM_ACCESS_DENIED')
            setConnected(false, error.message);
        else status.textContent = error.message;
    });

    form.onsubmit = (event) => {
        event.preventDefault();
        const text = message.value;
        if (!text.trim() || [...text].length > 500) {
            status.textContent = 'Enter a message of 1–500 characters.';
            return;
        }
        if (
            connection.send('CHAT_SEND', { roomType: 'LOBBY', message: text })
        ) {
            message.value = '';
            status.textContent = '';
        }
    };

    leaveLobby = () => {
        active = false;
        connection.close();
        form.onsubmit = null;
        players.replaceChildren();
        chat.replaceChildren();
        challenges.replaceChildren();
        challengeStatus.textContent = '';
        message.value = '';
        setConnected(false, '');
    };
}

export function stopLobby() {
    leaveLobby?.();
    leaveLobby = undefined;
}
