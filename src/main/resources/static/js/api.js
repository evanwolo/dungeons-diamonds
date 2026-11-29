const errorBanner = document.querySelector('#error-banner');

function showApiError(message) {
    if (!errorBanner) return;
    errorBanner.textContent = message;
    errorBanner.hidden = false;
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

    const response = await fetch(path, options);
    if (response.status === 401) {
        window.location.hash = '#view-auth';
    }

    if (!response.ok) {
        let error = { code: 'REQUEST_FAILED', message: `Request failed (${response.status}).` };
        try { error = await response.json(); } catch { /* Keep the default envelope. */ }
        showApiError(error.message || 'Request failed.');
        throw new Error(error.message || error.code);
    }

    if (response.status === 204) return null;
    return response.json();
}

export { showApiError };
