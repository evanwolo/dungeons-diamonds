import { apiRequest, clearApiError, showApiError, showView } from './api.js';

export async function initializeAuth() {
    const form = document.querySelector('#auth-form');
    const fields = document.querySelector('#auth-fields');
    const username = document.querySelector('#username');
    const password = document.querySelector('#password');
    const heading = document.querySelector('#auth-heading');
    const status = document.querySelector('#auth-status');
    const submit = document.querySelector('#auth-submit');
    const toggle = document.querySelector('#auth-switch');
    const logout = document.querySelector('#logout');
    let mode = 'login';
    let nonce = null;
    let busy = false;

    function setMode(nextMode) {
        mode = nextMode;
        nonce = null;
        password.value = '';
        const registering = mode === 'register';
        heading.textContent = registering
            ? 'Create your account'
            : 'Sign in to the clubhouse';
        submit.textContent = registering ? 'Create account' : 'Sign in';
        toggle.textContent = registering
            ? 'Back to sign in'
            : 'Create an account';
        password.autocomplete = registering
            ? 'new-password'
            : 'current-password';
        password.minLength = registering ? 8 : 1;
        if (registering) username.pattern = '[A-Za-z0-9_]{3,24}';
        else username.removeAttribute('pattern');
        document.querySelector('#username-help').textContent = registering
            ? '3–24 letters, numbers, or underscores.'
            : 'Your account username.';
        document.querySelector('#password-help').textContent = registering
            ? 'Use at least 8 characters.'
            : 'Your account password.';
    }

    async function perform(message, action) {
        if (busy) return;
        busy = true;
        fields.disabled = toggle.disabled = logout.disabled = true;
        form.setAttribute('aria-busy', 'true');
        clearApiError();
        status.textContent = message;
        try {
            await action();
        } catch (error) {
            status.textContent = '';
            showApiError(error.message || 'Request failed. Please try again.');
        } finally {
            busy = false;
            fields.disabled = toggle.disabled = logout.disabled = false;
            form.setAttribute('aria-busy', 'false');
        }
    }

    async function refreshNonce() {
        nonce = await apiRequest('GET', '/api/auth/nonce');
    }

    function routeUser(user) {
        document.querySelector('#current-user').textContent = user.username;
        document.querySelector('#view-game').dataset.gameId =
            user.activeGameId == null ? '' : String(user.activeGameId);
        status.textContent = '';
        password.value = '';
        showView(user.activeGameId == null ? 'view-lobby' : 'view-game');
    }

    toggle.addEventListener('click', async () => {
        await perform('Preparing account form…', async () => {
            setMode(mode === 'login' ? 'register' : 'login');
            if (mode === 'register') await refreshNonce();
            status.textContent = '';
        });
        if (!busy) username.focus();
    });

    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        if (!form.reportValidity()) return;
        await perform(
            mode === 'register' ? 'Creating your account…' : 'Signing in…',
            async () => {
                const credentials = {
                    username: username.value,
                    password: password.value
                };
                if (mode === 'login') {
                    routeUser(
                        await apiRequest('POST', '/api/auth/login', credentials)
                    );
                    return;
                }

                if (!nonce || Date.parse(nonce.expiresAt) <= Date.now())
                    await refreshNonce();
                const token = nonce.nonce;
                nonce = null;
                try {
                    await apiRequest('POST', '/api/auth/register', {
                        ...credentials,
                        nonce: token
                    });
                } catch (error) {
                    if (error.code === 'INVALID_NONCE') await refreshNonce();
                    throw error;
                }
                setMode('login');
                status.textContent = 'Account created. Sign in to continue.';
            }
        );
    });

    logout.addEventListener('click', async () => {
        await perform('Signing out…', async () => {
            try {
                await apiRequest('POST', '/api/auth/logout');
            } catch (error) {
                if (error.status !== 401) throw error;
            }
            form.reset();
            setMode('login');
            showView('view-auth');
            clearApiError();
            status.textContent = 'Signed out.';
        });
    });

    await perform('Checking your session…', async () => {
        try {
            routeUser(await apiRequest('GET', '/api/auth/me'));
        } catch (error) {
            showView('view-auth');
            if (error.status !== 401) throw error;
            clearApiError();
            status.textContent = '';
        }
    });
}
