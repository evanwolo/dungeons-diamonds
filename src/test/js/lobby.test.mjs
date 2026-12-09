import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { SourceTextModule, createContext } from 'node:vm';

const root = new URL('../../main/resources/static/js/', import.meta.url);
const [wsSource, lobbySource, apiSource] = await Promise.all(
    ['ws.js', 'lobby.js', 'api.js'].map((file) =>
        readFile(new URL(file, root), 'utf8')
    )
);

async function setup(
    handler = () => ({
        onlinePlayers: [],
        pendingChallenges: [],
        recentChat: []
    })
) {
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

        addEventListener(type, handler) {
            this.handlers.set(type, handler);
        }
        send(text) {
            this.sent.push(JSON.parse(text));
        }
        emit(type, event) {
            this.handlers.get(type)?.(event);
        }
        open() {
            this.readyState = Socket.OPEN;
            this.emit('open');
        }
        close(code = 1000) {
            this.readyState = 3;
            this.emit('close', { code });
        }
        receive(type, payload) {
            this.emit('message', { data: JSON.stringify({ type, payload }) });
        }
    }

    function element() {
        return {
            children: [],
            value: '',
            textContent: '',
            dataset: {},
            replaceChildren(...children) {
                this.children = children;
            },
            append(...children) {
                this.children.push(...children);
            }
        };
    }

    const elements = new Map(
        [
            'status',
            'players',
            'chat',
            'chat-form',
            'message',
            'send',
            'challenges',
            'challenge-status'
        ].map((id) => [id, element()])
    );
    for (const id of [
        'view-auth',
        'view-lobby',
        'view-game',
        'session-bar',
        'current-user',
        'password',
        'error-banner'
    ]) {
        elements.set(id, { ...element(), id, hidden: id === 'view-game' });
    }
    elements.get('current-user').textContent = 'alice';
    const requests = [];
    const context = createContext({
        URL,
        WebSocket: Socket,
        location: new URL('https://example.test/'),
        document: {
            querySelector: (selector) =>
                elements.get(
                    selector.replace(/^#lobby-/, '').replace(/^#/, '')
                ),
            querySelectorAll: () =>
                ['view-auth', 'view-lobby', 'view-game'].map((id) =>
                    elements.get(id)
                ),
            createElement: element
        },
        async fetch(path, options) {
            const request = {
                path,
                method: options.method,
                body: options.body && JSON.parse(options.body)
            };
            requests.push(request);
            return {
                status: 200,
                ok: true,
                json: async () => handler(request)
            };
        },
        setTimeout(handler) {
            timers.set(++timerId, handler);
            return timerId;
        },
        clearTimeout(id) {
            timers.delete(id);
        }
    });
    const lobby = new SourceTextModule(lobbySource, { context });
    const ws = new SourceTextModule(wsSource, { context });
    const api = new SourceTextModule(apiSource, { context });
    await lobby.link((specifier) => (specifier === './ws.js' ? ws : api));
    await lobby.evaluate();
    return { ...lobby.namespace, sockets, timers, elements, requests };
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
    socket.receive('PRESENCE_UPDATE', {
        onlinePlayers: [{ userId: 1, username: '<alice>' }]
    });
    assert.equal(elements.get('send').disabled, false);
    assert.equal(elements.get('players').children[0].textContent, '<alice>');
    socket.receive('CHAT_MESSAGE', {
        id: 1,
        username: '<alice>',
        message: '<b>hi</b>'
    });
    assert.equal(
        elements.get('chat').children[0].textContent,
        '<alice>: <b>hi</b>'
    );

    const submit = () =>
        elements.get('chat-form').onsubmit({ preventDefault() {} });
    elements.get('message').value = ' ';
    submit();
    assert.equal(socket.sent.length, 1);
    elements.get('message').value = 'Hello!';
    submit();
    assert.deepEqual(socket.sent.at(-1), {
        type: 'CHAT_SEND',
        payload: { roomType: 'LOBBY', message: 'Hello!' }
    });

    stopLobby();
    assert.equal(socket.readyState, 3);
    assert.equal(elements.get('chat').children.length, 0);
});

test('loads challenge history, deduplicates live chat, and routes accept to the game view', async () => {
    const entry = { id: 7, username: 'bob', message: '<b>Ready?</b>' };
    const state = {
        onlinePlayers: [
            { userId: 1, username: 'alice' },
            { userId: 2, username: 'bob' }
        ],
        pendingChallenges: [
            {
                challengeId: 4,
                challengerId: 2,
                challengerUsername: 'bob',
                challengedId: 1,
                challengedUsername: 'alice'
            }
        ],
        recentChat: [entry]
    };
    const app = await setup((request) =>
        request.method === 'GET' ? state : { status: 'ACCEPTED', gameId: 24 }
    );
    app.startLobby();
    app.sockets[0].open();
    app.sockets[0].receive('PRESENCE_UPDATE', state);
    app.sockets[0].receive('CHAT_MESSAGE', entry);
    await new Promise(setImmediate);
    assert.equal(app.elements.get('chat').children.length, 1);
    assert.equal(
        app.elements.get('chat').children[0].textContent,
        'bob: <b>Ready?</b>'
    );
    const accept = app.elements
        .get('challenges')
        .children[0].children.find((child) => child.textContent === 'Accept');
    await accept.onclick();
    assert.deepEqual(app.requests.at(-1), {
        path: '/api/lobby/challenges/4/respond',
        method: 'POST',
        body: { action: 'ACCEPT' }
    });
    assert.equal(app.elements.get('view-game').dataset.gameId, '24');
    assert.equal(app.elements.get('view-game').hidden, false);
    app.stopLobby();
});

test('routes the challenger on GAME_STARTED without a REST response', async () => {
    const app = await setup();
    app.startLobby();
    app.sockets[0].open();
    app.sockets[0].receive('GAME_STARTED', { gameId: 51 });
    assert.equal(app.elements.get('view-game').dataset.gameId, '51');
    app.stopLobby();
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
