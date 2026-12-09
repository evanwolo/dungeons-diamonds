const errorBanner = document.querySelector('#error-banner');
let viewChangeListener;

export function onViewChange(listener) {
    viewChangeListener = listener;
}

function showApiError(message) {
    if (!errorBanner) return;
    errorBanner.textContent = message;
    errorBanner.hidden = false;
}

export function clearApiError() {
    if (!errorBanner) return;
    errorBanner.textContent = '';
    errorBanner.hidden = true;
}

export function showView(viewId) {
    document.querySelectorAll('.view').forEach((view) => {
        view.hidden = view.id !== viewId;
    });
    document.querySelector('#session-bar').hidden = viewId === 'view-auth';
    if (viewId === 'view-auth') {
        document.querySelector('#current-user').textContent = '';
        document.querySelector('#view-game').dataset.gameId = '';
        document.querySelector('#password').value = '';
    }
    viewChangeListener?.(viewId);
}

export async function apiRequest(method, path, body) {
    const options = {
        method,
        credentials: 'same-origin',
        headers: { Accept: 'application/json' }
    };

    if (body !== undefined) {
        options.headers['Content-Type'] = 'application/json';
        options.body = JSON.stringify(body);
    }

    let response;
    try {
        response = await fetch(path, options);
    } catch {
        const error = Object.assign(
            new Error('Unable to reach the server. Please try again.'),
            {
                code: 'NETWORK_ERROR',
                status: 0
            }
        );
        showApiError(error.message);
        throw error;
    }
    if (response.status === 401) {
        showView('view-auth');
    }

    if (!response.ok) {
        let error = {
            code: 'REQUEST_FAILED',
            message: `Request failed (${response.status}).`
        };
        try {
            const payload = await response.json();
            if (typeof payload?.code === 'string') error.code = payload.code;
            if (typeof payload?.message === 'string' && payload.message)
                error.message = payload.message;
        } catch {
            /* Keep the default envelope. */
        }
        showApiError(error.message);
        throw Object.assign(new Error(error.message), {
            code: error.code,
            status: response.status
        });
    }

    if (response.status === 204) return null;
    return response.json();
}

export { showApiError };
