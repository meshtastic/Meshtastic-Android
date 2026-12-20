# Desktop Marti verification with TAK-X 5.8.0

## Run a development instance

From the repository root with ANDROID_HOME set to an Android SDK with platform 37.2, run

```bash
./kotlin test -m takserver -p jvm -p android
dev=$(mktemp -d "$HOME/meshtastic-marti.XXXXXXXX")
mkdir -m 700 "$dev/data"
```

Quit the production application including its tray process. Check for other owners with
`ss -ltnp '( sport = :8089 or sport = :8443 )'`. Both ports must be free. Leave other services and their settings alone.
In the same shell run

```bash
MESHTASTIC_DATA_DIR="$dev/data" ./kotlin run -m desktopApp
```

## Connect and verify

1. Enable the built-in TAK Server in Desktop TAK settings. Repeat the socket check in another terminal.
   Expect only IPv4 loopback on 8089 and 8443. Check the Desktop log for the Marti HTTPS startup message.
   A Marti bind error sets the manager's `martiDegraded` flag while CoT stays available. Verify HTTPS separately.
2. Export a fresh TAK data package into the private development directory. Treat the entire ZIP as a credential.
   Keep production profiles disconnected. Import the package into a separate TAK-X test profile if supported.
   Otherwise configure a test server with host `127.0.0.1`, SSL/TLS CoT port `8089`, and HTTPS API port `8443`.
   Select the package's `client.p12` for client authentication and `truststore.p12` for server trust.
   The packaged preference file contains the passwords. Keep verification enabled and do not share the files or passwords.
3. Connect and check TAK-X diagnostics over at least two discovery cycles. Expect HTTP 200 with empty collections
   for client endpoints, groups, missions and both invitation paths, and bodyless 204 for connection and tool profiles.
   Record the observed statuses and whether errors recur. A connected CoT stream alone cannot establish HTTPS success.
4. With a consenting test peer and a test channel, enable mesh-to-CoT forwarding, verify test positions and exchange
   messages in both directions. Check for regular t-x-c-t-r pongs and no recurring deletion events.
5. Disconnect and reconnect. Disable TAK Server and verify both ports close. Enable it again, then quit Desktop
   and verify both ports close. Relaunch with the same data directory and reconnect with the same test profile.
6. Regenerate certificates in the development instance. The old profile must fail to reconnect.
   Export and import the replacement package and repeat discovery and CoT checks. Quit the test app
   and disconnect the test profile before reopening production. Keep any logs private.

## Lifecycle and recovery

The shared coordinator assigns each enable interval an owner. Disabling the server or cancelling its scope invalidates
the owner and schedules cleanup of both listeners on the I/O dispatcher. Port release is asynchronous.
A subsequent start waits for socket transitions and closes any earlier generation before binding.

Certificate regeneration closes Marti first. If issuance or persistence fails, an existing CoT listener
continues with its previous identity. Marti stays offline in this process, even across a disable/enable
cycle. Resolve the storage problem and retry **Regenerate certificates**. A successful retry retires
old connections and starts CoT before Marti if the same owner is still enabled. If cancellation interrupts
the operation after replacement, retry regeneration before relying on discovery. A failed attempt does
not persist a revocation marker. Restarting Desktop reloads the last successfully saved identity.

If replacement succeeds but CoT cannot bind, free its port and disable/enable TAK Server to retry with
the saved credentials. If only Marti cannot bind, CoT continues operating. Free port 8443 and disable/enable
the server. Export the current package after successful replacement.

Marti retries failed accepts with exponential backoff from 50 ms to 2 seconds. A successful accept
resets the shared failure count. After 64 consecutive failures across the eight workers, HTTPS closes
and the manager reports degradation. CoT stays available. Disable and re-enable the server to retry
after resolving the cause. The five-second idle
timeout and ten-second monotonic deadline apply after acceptance. The timer closes the transport.
The bounded in-memory parser can finish independently, with deadline checks before dispatch and writing.
