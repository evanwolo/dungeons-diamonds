import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { SourceTextModule, createContext } from 'node:vm';

const sourceRoot = new URL('../../main/resources/static/', import.meta.url);
const [html, apiSource, authSource] = await Promise.all([
    readFile(new URL('index.html', sourceRoot), 'utf8'),
    readFile(new URL('js/api.js', sourceRoot), 'utf8'),
    readFile(new URL('js/auth.js', sourceRoot), 'utf8')
]);

// Small DOM double for behavior tests. Browser rendering is checked separately.
async function setup(
    handler = () =>
        response(401, {
            code: 'UNAUTHORIZED',
            message: 'Authentication required.'
        })
) {
    const elements = new Map();
    let document;
    for (const match of html.matchAll(/<[^>]+\bid="([^"]+)"[^>]*>/g)) {
        const listeners = new Map();
        const attributes = new Map();
        const element = {
            id: match[1],
            hidden: /\bhidden\b/.test(match[0]),
            disabled: /\bdisabled\b/.test(match[0]),
            value: '',
            textContent: '',
            dataset: {},
            valid: true,
            setAttribute: (key, value) => attributes.set(key, value),
            getAttribute: (key) => attributes.get(key),
            removeAttribute(key) {
                attributes.delete(key);
                this[key] = '';
            },
            addEventListener: (type, listener) => listeners.set(type, listener),
            emit: (type) => listeners.get(type)?.({ preventDefault() {} }),
            reportValidity() {
                return this.valid;
            },
            focus() {
                document.activeElement = this;
            }
        };
        elements.set(`#${element.id}`, element);
    }
    document = {
        querySelector: (selector) => elements.get(selector),
        querySelectorAll: (selector) => {
            assert.equal(selector, '.view');
            return ['auth', 'lobby', 'game'].map((name) =>
                elements.get(`#view-${name}`)
            );
        }
    };
    const form = elements.get('#auth-form');
    form.reset = () => {
        elements.get('#username').value = '';
        elements.get('#password').value = '';
    };
    const requests = [];
    const context = createContext({
        document,
        fetch: async (path, options) => {
            const request = {
                path,
                ...options,
                body:
                    options.body === undefined
                        ? undefined
                        : JSON.parse(options.body)
            };
            requests.push(request);
            return handler(request);
        }
    });
    const api = new SourceTextModule(apiSource, { context });
    const auth = new SourceTextModule(authSource, { context });
    await auth.link((specifier) => {
        assert.equal(specifier, './api.js');
        return api;
    });
    await auth.evaluate();
    return {
        api: api.namespace,
        initialize: auth.namespace.initializeAuth,
        requests,
        element: (id) => elements.get(`#${id}`),
        visibleView: () =>
            document
                .querySelectorAll('.view')
                .filter((view) => !view.hidden)
                .map((view) => view.id),
        credentials(username = 'alice', password = 'correct horse') {
            elements.get('#username').value = username;
            elements.get('#password').value = password;
        }
    };
}

function response(status, payload) {
    return {
        status,
        ok: status >= 200 && status < 300,
        json: async () => payload
    };
}

function deferred() {
    let resolve;
    const promise = new Promise((done) => {
        resolve = done;
    });
    return { promise, resolve };
}

const unauthorized = () =>
    response(401, {
        code: 'UNAUTHORIZED',
        message: 'Authentication required.'
    });
const freshNonce = (value) =>
    response(200, {
        nonce: value,
        expiresAt: new Date(Date.now() + 60_000).toISOString()
    });

test('signed-out startup shows the form without an authentication error', async () => {
    const app = await setup();
    await app.initialize();
    assert.deepEqual(app.visibleView(), ['view-auth']);
    assert.equal(app.element('error-banner').hidden, true);
    assert.equal(app.element('auth-fields').disabled, false);
    assert.equal(app.element('session-bar').hidden, true);
    assert.equal(app.requests[0].path, '/api/auth/me');
    assert.equal(app.requests[0].credentials, 'same-origin');
});

test('reload chooses the server-reported lobby or active game', async () => {
    for (const activeGameId of [null, 42]) {
        const app = await setup(() =>
            response(200, { userId: 7, username: '<b>alice</b>', activeGameId })
        );
        await app.initialize();
        assert.deepEqual(app.visibleView(), [
            activeGameId === null ? 'view-lobby' : 'view-game'
        ]);
        assert.equal(app.element('current-user').textContent, '<b>alice</b>');
        assert.equal(
            app.element('view-game').dataset.gameId,
            activeGameId === null ? '' : '42'
        );
        assert.equal(app.element('session-bar').hidden, false);
    }
});

test('login submits credentials once and clears the password', async () => {
    const pending = deferred();
    const app = await setup((request) =>
        request.path.endsWith('/me') ? unauthorized() : pending.promise
    );
    await app.initialize();
    app.credentials();
    const first = app.element('auth-form').emit('submit');
    await app.element('auth-form').emit('submit');
    assert.equal(
        app.requests.filter((request) => request.path.endsWith('/login'))
            .length,
        1
    );
    assert.equal(app.element('auth-fields').disabled, true);
    assert.equal(app.element('auth-switch').disabled, true);
    assert.equal(app.element('auth-form').getAttribute('aria-busy'), 'true');
    pending.resolve(
        response(200, { userId: 7, username: 'alice', activeGameId: null })
    );
    await first;
    assert.deepEqual(app.requests[1].body, {
        username: 'alice',
        password: 'correct horse'
    });
    assert.deepEqual(app.visibleView(), ['view-lobby']);
    assert.equal(app.element('password').value, '');
    assert.equal(app.element('auth-fields').disabled, false);
});

test('invalid form data never sends credentials', async () => {
    const app = await setup();
    await app.initialize();
    app.element('auth-form').valid = false;
    await app.element('auth-form').emit('submit');
    assert.equal(app.requests.length, 1);
});

test('registration provisions a nonce and returns to sign-in without logging in', async () => {
    const app = await setup((request) => {
        if (request.path.endsWith('/nonce')) return freshNonce('token');
        if (request.path.endsWith('/register'))
            return response(201, { userId: 7, username: 'alice' });
        return unauthorized();
    });
    await app.initialize();
    await app.element('auth-switch').emit('click');
    assert.equal(app.element('password').autocomplete, 'new-password');
    assert.equal(app.element('password').minLength, 8);
    assert.equal(app.element('username').pattern, '[A-Za-z0-9_]{3,24}');
    app.credentials();
    await app.element('auth-form').emit('submit');
    assert.deepEqual(app.requests.at(-1).body, {
        username: 'alice',
        password: 'correct horse',
        nonce: 'token'
    });
    assert.equal(
        app.requests.some((request) => request.path.endsWith('/login')),
        false
    );
    assert.deepEqual(app.visibleView(), ['view-auth']);
    assert.equal(app.element('password').value, '');
    assert.equal(app.element('username').value, 'alice');
    assert.equal(app.element('password').autocomplete, 'current-password');
    assert.equal(
        app.element('auth-status').textContent,
        'Account created. Sign in to continue.'
    );
});

test('a nonce that expires before submission is refreshed', async () => {
    let issued = 0;
    const app = await setup((request) => {
        if (request.path.endsWith('/nonce')) {
            issued++;
            return issued === 1
                ? response(200, {
                      nonce: 'expired',
                      expiresAt: '2000-01-01T00:00:00Z'
                  })
                : freshNonce('fresh');
        }
        if (request.path.endsWith('/register'))
            return response(201, { userId: 7, username: 'alice' });
        return unauthorized();
    });
    await app.initialize();
    await app.element('auth-switch').emit('click');
    app.credentials();
    await app.element('auth-form').emit('submit');
    assert.equal(issued, 2);
    assert.equal(app.requests.at(-1).body.nonce, 'fresh');
});

test('INVALID_NONCE refreshes the nonce and waits for an explicit retry', async () => {
    let issued = 0;
    let submitted = 0;
    const app = await setup((request) => {
        if (request.path.endsWith('/nonce'))
            return freshNonce(`token-${++issued}`);
        if (request.path.endsWith('/register'))
            return ++submitted === 1
                ? response(400, {
                      code: 'INVALID_NONCE',
                      message: 'Registration expired. Try again.'
                  })
                : response(201, { userId: 7, username: 'alice' });
        return unauthorized();
    });
    await app.initialize();
    await app.element('auth-switch').emit('click');
    app.credentials();
    await app.element('auth-form').emit('submit');
    assert.equal(issued, 2);
    assert.equal(submitted, 1);
    assert.equal(
        app.element('error-banner').textContent,
        'Registration expired. Try again.'
    );
    assert.equal(app.element('auth-fields').disabled, false);
    await app.element('auth-form').emit('submit');
    assert.equal(app.requests.at(-1).body.nonce, 'token-2');
    assert.equal(app.element('error-banner').hidden, true);
});

test('other registration failures also discard the submitted nonce', async () => {
    let issued = 0;
    const app = await setup((request) => {
        if (request.path.endsWith('/nonce'))
            return freshNonce(`token-${++issued}`);
        if (request.path.endsWith('/register'))
            return response(409, {
                code: 'USERNAME_TAKEN',
                message: 'Username already exists.'
            });
        return unauthorized();
    });
    await app.initialize();
    await app.element('auth-switch').emit('click');
    app.credentials();
    await app.element('auth-form').emit('submit');
    await app.element('auth-form').emit('submit');
    assert.deepEqual(
        app.requests
            .filter((request) => request.path.endsWith('/register'))
            .map((request) => request.body.nonce),
        ['token-1', 'token-2']
    );
});

test('failed nonce acquisition can be retried and leaving registration discards it', async () => {
    let issued = 0;
    const app = await setup((request) => {
        if (request.path.endsWith('/nonce')) {
            if (++issued === 1) throw new Error('offline');
            return freshNonce(`token-${issued}`);
        }
        if (request.path.endsWith('/register'))
            return response(201, { userId: 7, username: 'alice' });
        return unauthorized();
    });
    await app.initialize();
    await app.element('auth-switch').emit('click');
    assert.equal(app.element('auth-fields').disabled, false);
    assert.match(
        app.element('error-banner').textContent,
        /Unable to reach the server/
    );
    await app.element('auth-switch').emit('click');
    await app.element('auth-switch').emit('click');
    app.credentials();
    await app.element('auth-form').emit('submit');
    assert.equal(app.requests.at(-1).body.nonce, 'token-2');
});

test('API errors preserve status/code and display server strings as text', async () => {
    const app = await setup(() =>
        response(401, {
            code: 'INVALID_CREDENTIALS',
            message: '<img src=x onerror=alert(1)>'
        })
    );
    await assert.rejects(
        app.api.apiRequest('POST', '/api/auth/login', {
            username: 'alice',
            password: 'wrong'
        }),
        (error) => {
            assert.equal(error.status, 401);
            assert.equal(error.code, 'INVALID_CREDENTIALS');
            return true;
        }
    );
    assert.equal(
        app.element('error-banner').textContent,
        '<img src=x onerror=alert(1)>'
    );
    assert.deepEqual(app.visibleView(), ['view-auth']);
});

test('malformed error responses retain a readable fallback', async () => {
    const app = await setup(() => ({
        status: 502,
        ok: false,
        json: async () => {
            throw new Error('not JSON');
        }
    }));
    await assert.rejects(app.api.apiRequest('GET', '/api/auth/me'), (error) => {
        assert.equal(error.code, 'REQUEST_FAILED');
        assert.equal(error.status, 502);
        assert.equal(error.message, 'Request failed (502).');
        return true;
    });
});

test('logout clears the displayed user, game ID, credentials, and view', async () => {
    for (const logoutStatus of [204, 401]) {
        const app = await setup((request) =>
            request.path.endsWith('/me')
                ? response(200, {
                      userId: 7,
                      username: 'alice',
                      activeGameId: 42
                  })
                : response(logoutStatus, {
                      code: 'UNAUTHORIZED',
                      message: 'Authentication required.'
                  })
        );
        await app.initialize();
        app.credentials();
        await app.element('logout').emit('click');
        assert.equal(app.requests.at(-1).path, '/api/auth/logout');
        assert.equal(app.requests.at(-1).body, undefined);
        assert.deepEqual(app.visibleView(), ['view-auth']);
        assert.equal(app.element('current-user').textContent, '');
        assert.equal(app.element('view-game').dataset.gameId, '');
        assert.equal(app.element('username').value, '');
        assert.equal(app.element('password').value, '');
        assert.equal(app.element('error-banner').hidden, true);
    }
});

test('a network failure during session recovery leaves sign-in usable', async () => {
    const app = await setup(() => {
        throw new Error('offline');
    });
    await app.initialize();
    assert.deepEqual(app.visibleView(), ['view-auth']);
    assert.equal(app.element('auth-fields').disabled, false);
    assert.match(
        app.element('error-banner').textContent,
        /Unable to reach the server/
    );
});
