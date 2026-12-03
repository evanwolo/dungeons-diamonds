import { connect } from './ws.js';

let leaveLobby;

export function startLobby() {
    if (leaveLobby) return;
    const status = document.querySelector('#lobby-status');
    const players = document.querySelector('#lobby-players');
    const chat = document.querySelector('#lobby-chat');
    const form = document.querySelector('#lobby-chat-form');
    const message = document.querySelector('#lobby-message');
    const send = document.querySelector('#lobby-send');

    function setConnected(connected, description) {
        status.textContent = description;
        message.disabled = send.disabled = !connected;
    }

    function listItem(text) {
        const item = document.createElement('li');
        item.textContent = text;
        return item;
    }

    setConnected(false, 'Connecting to the lobby…');
    const connection = connect();
    connection.on('open', () => connection.send('JOIN_LOBBY'));
    connection.on('close', reconnecting => {
        players.replaceChildren();
        setConnected(false, reconnecting ? 'Reconnecting to the lobby…' : 'Lobby connection ended. Reload to reconnect.');
    });
    connection.on('PRESENCE_UPDATE', ({ onlinePlayers }) => {
        players.replaceChildren(...onlinePlayers.map(player => listItem(player.username)));
        setConnected(true, '');
    });
    connection.on('CHAT_MESSAGE', entry => chat.append(listItem(entry.username + ': ' + entry.message)));
    connection.on('WS_ERROR', error => {
        if (error.code === 'ROOM_ACCESS_DENIED') setConnected(false, error.message);
        else status.textContent = error.message;
    });

    form.onsubmit = event => {
        event.preventDefault();
        const text = message.value;
        if (!text.trim() || [...text].length > 500) {
            status.textContent = 'Enter a message of 1–500 characters.';
            return;
        }
        if (connection.send('CHAT_SEND', { roomType: 'LOBBY', message: text })) {
            message.value = '';
            status.textContent = '';
        }
    };

    leaveLobby = () => {
        connection.close();
        form.onsubmit = null;
        players.replaceChildren();
        chat.replaceChildren();
        message.value = '';
        setConnected(false, '');
    };
}

export function stopLobby() {
    leaveLobby?.();
    leaveLobby = undefined;
}
