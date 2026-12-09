export function connect() {
    const listeners = new Map();
    const url = new URL('/ws', location.href);
    url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
    let socket;
    let retry;
    let stopped = false;
    let retryDelay = 1000;

    function emit(type, payload) {
        listeners.get(type)?.(payload);
    }

    function open() {
        socket = new WebSocket(url);
        socket.addEventListener('open', () => {
            if (stopped) return;
            retryDelay = 1000;
            emit('open');
        });
        socket.addEventListener('message', (event) => {
            if (stopped) return;
            let envelope;
            try {
                envelope = JSON.parse(event.data);
            } catch {
                return;
            }
            if (typeof envelope?.type === 'string')
                emit(envelope.type, envelope.payload);
        });
        socket.addEventListener('close', (event) => {
            if (stopped) return;
            const reconnecting = event.code !== 1008;
            emit('close', reconnecting);
            if (reconnecting && !stopped) {
                retry = setTimeout(open, retryDelay);
                retryDelay = Math.min(retryDelay * 2, 15000);
            }
        });
    }

    open();
    return {
        on(type, listener) {
            listeners.set(type, listener);
        },
        send(type, payload = {}) {
            if (stopped || socket.readyState !== WebSocket.OPEN) return false;
            socket.send(JSON.stringify({ type, payload }));
            return true;
        },
        close() {
            stopped = true;
            clearTimeout(retry);
            socket.close();
        }
    };
}
