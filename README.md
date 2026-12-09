# dungeons-diamonds

## Local and public deployment

For local Compose, set distinct `MYSQL_PASSWORD` and `MYSQL_ROOT_PASSWORD` values in a local, ignored `.env`. The app is published on `127.0.0.1:8081` by default. MySQL has no published host port and requires TLS for TCP connections; local Unix socket access is still supported. MySQL only applies initialization passwords to a new data volume. For an existing volume, rotate its accounts in MySQL and update the application secret together; do not remove the volume to change passwords.

For public deployment, place the application behind an HTTPS reverse proxy that forwards WebSocket upgrades. Set both `DD_SECURE_COOKIES=true` and `DD_PUBLIC_ORIGIN=https://your-host` (exact origin, no trailing slash), and keep the backend HTTP listener private. Set `DD_DB_URL` to a JDBC URL with `sslMode=VERIFY_IDENTITY` and configure the MySQL CA trust and hostname. The local default requires encryption but does not verify DB identity. Use a dedicated application account; initialize the schema separately and disable startup SQL initialization if giving the runtime account DML-only grants.

The in-process request budgets are per instance. Configure edge limits for requests, bodies, and concurrent WebSocket connections, especially when multiple clients share one proxy address. Expired nonces and sessions are removed automatically; chat is retained for 30 days. Existing active session credentials are converted to digests on startup; stop old app instances before the first upgraded startup so they no longer write plaintext session tokens. Rolling back to an old build requires users to sign in again.
