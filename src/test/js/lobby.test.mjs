import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { SourceTextModule, createContext } from 'node:vm';

const root = new URL('../../main/resources/static/js/', import.meta.url);
const [wsSource, lobbySource] = await Promise.all(
    ['ws.js', 'lobby.js'].map(file => readFile(new URL(file, root), 'utf8'))
);

async function setup() {
    const sockets = [];
    const timers = new Map();
    let timerId = 0;

    class Socket {
        static OPEN = 1;
        readyState = 0;
        handlers = new Map();
        sent = [];

        constructor(url) {
            this.url = String(url);
            sockets.push(this);
        }

        addEventListener(type, handler) { this.handlers.set(type, handler); }
        send(text) { this.sent.push(JSON.parse(text)); }
        emit(type, event) { this.handlers.get(type)?.(event); }
        open() { this.readyState = Socket.OPEN; this.emit('open'); }
        close(code = 1000) { this.readyState = 3; this.emit('close', { code }); }
        receive(type, payload) { this.emit('message', { data: JSON.stringify({ type, payload }) }); }
    }

    function element() {
        return {
            children: [], value: '', textContent: '',
            replaceChildren(...children) { this.children = children; },
            append(child) { this.children.push(child); }
        };
    }

    const elements = new Map(['status', 'players', 'chat', 'chat-form', 'message', 'send']
        .map(id => [id, element()]));
    const context = createContext({
        URL, WebSocket: Socket,
        location: new URL('https://example.test/'),
        document: {
            querySelector: selector => elements.get(selector.slice('#lobby-'.length)),
            createElement: element
        },
        setTimeout(handler) { timers.set(++timerId, handler); return timerId; },
        clearTimeout(id) { timers.delete(id); }
    });
    const lobby = new SourceTextModule(lobbySource, { context });
    const ws = new SourceTextModule(wsSource, { context });
    await lobby.link(() => ws);
    await lobby.evaluate();
    return { ...lobby.namespace, sockets, timers, elements };
}

test('joins the lobby and renders presence and chat as text', async () => {
    const { startLobby, stopLobby, sockets, elements } = await setup();
    startLobby();
    startLobby();
    assert.equal(sockets.length, 1);
    const [socket] = sockets;
    assert.equal(socket.url, 'wss://example.test/ws');
    socket.open();
    assert.deepEqual(socket.sent, [{ type: 'JOIN_LOBBY', payload: {} }]);
    assert.equal(elements.get('send').disabled, true);
    socket.receive('PRESENCE_UPDATE', { onlinePlayers: [{ userId: 1, username: '<alice>' }] });
    assert.equal(elements.get('send').disabled, false);
    assert.equal(elements.get('players').children[0].textContent, '<alice>');
    socket.receive('CHAT_MESSAGE', { username: '<alice>', message: '<b>hi</b>' });
    assert.equal(elements.get('chat').children[0].textContent, '<alice>: <b>hi</b>');

    const submit = () => elements.get('chat-form').onsubmit({ preventDefault() {} });
    elements.get('message').value = ' ';
    submit();
    assert.equal(socket.sent.length, 1);
    elements.get('message').value = 'Hello!';
    submit();
    assert.deepEqual(socket.sent.at(-1), {
        type: 'CHAT_SEND', payload: { roomType: 'LOBBY', message: 'Hello!' }
    });

    stopLobby();
    assert.equal(socket.readyState, 3);
    assert.equal(elements.get('chat').children.length, 0);
});

test('rejoins after a dropped connection and cancels retries on exit', async () => {
    const { startLobby, stopLobby, sockets, timers, elements } = await setup();
    startLobby();
    sockets[0].open();
    sockets[0].close(1006);
    assert.equal(elements.get('send').disabled, true);
    const [[id, retry]] = timers;
    timers.delete(id);
    retry();
    sockets[1].open();
    assert.deepEqual(sockets[1].sent, [{ type: 'JOIN_LOBBY', payload: {} }]);
    sockets[1].close(1006);
    assert.equal(timers.size, 1);
    stopLobby();
    assert.equal(timers.size, 0);
});
