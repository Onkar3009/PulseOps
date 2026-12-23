# PulseOps

[![Verify PulseOps](https://github.com/Onkar3009/PulseOps/actions/workflows/verify.yml/badge.svg)](https://github.com/Onkar3009/PulseOps/actions/workflows/verify.yml)

PulseOps checks HTTP services, flags latency shifts and follows incidents from the first failed check through recovery. Run the Java 21 application locally, or use the Docker Compose server build with PostgreSQL, Kafka, Redis and a React overview.

**Try the Windows demo.** Download the PulseOps-Java21 artifact from a successful [Actions run](https://github.com/Onkar3009/PulseOps/actions/workflows/verify.yml), extract it and open Start-PulseOps.cmd. A GitHub login is required to download Actions artifacts. Source checkouts can also use the launcher with JDK 21 installed.

The portable edition uses local files. The container edition uses a single application replica. Both are intended for demonstrations and staging.

## Start on Windows

Extract PulseOps.zip. Double-click Start-PulseOps.cmd with Java 21 installed. The release includes PulseOps.jar with embedded assets. Run java -jar PulseOps.jar for terminal-only startup. Source checkouts require JDK 21. Leave the terminal open. Copy the generated local key into the operator login. If the browser opens before startup finishes, refresh it.

Alternatively, from the project directory run

```powershell
javac -encoding UTF-8 -d out src/Pulse.java
java -cp out Pulse
```

Open http://127.0.0.1:8091/ and http://127.0.0.1:8091/status. The default local launch seeds one live self-check and four simulated monitors only on first startup. Select Checkout API, simulate an outage, wait for two checks, open Incidents, acknowledge and add a note. Restore the service and export the incident report after two good checks.

## Real monitoring

Create data/targets.properties on the server. Each line maps a simple alias to a service you control. Example for a local test against PulseOps itself

```properties
Self=http://127.0.0.1:8091/health
```

Restart and choose Add monitor. The browser can choose approved aliases only. Avoid credentials in URLs. The server performs GET requests without following redirects. It measures time to response headers, expects 2xx, uses a six-second request timeout and allows 10–3600 second intervals. Dependencies reference earlier monitors. A simultaneous upstream incident is highlighted as a possible link.

All service names, timestamps, latency, HTTP codes, check outcomes and the public notice are public. Notes and target aliases stay in the operator view. Do not publish sensitive information. Use a separate empty DATA directory with DEMO=false to start without simulated history.

## Staging deployment

Use one instance and a persistent writable filesystem supporting atomic rename. Supply a long random PULSE_KEY through the host secret manager. For local Docker evaluation in PowerShell

```powershell
$env:PULSE_KEY = [guid]::NewGuid().ToString()
$env:DEMO = "true"
docker compose up --build -d
```

Retrieve the key in the same shell after starting detached with the -d option if needed. Compose publishes only to localhost. For internet staging build the Dockerfile on a container host with HTTPS, set SECURE_COOKIE=true, DEMO=false, and mount persistent storage at /app/data writable by UID 10001. Set PORT to the host's internal port (8091 by default). Put the operator interface behind access controls and rate limiting. Expose only /status, /public and static assets publicly. Restrict outbound networking to approved destinations. Back up the volume with the app stopped. Health check path is /health. Sessions expire after eight hours or a restart.

## Checks

Run after compilation with Python 3 and Node 20+ installed

```sh
python tests/smoke.py
node tests/render.cjs
```

The smoke suite uses an isolated server and HTTP fixture. The Node suite exercises rendering functions without a browser. The included GitHub workflow additionally builds the container and runs Playwright.

## Scope and limits

One Java process uses virtual threads, synchronized in-memory state and atomic file snapshots. No multi-process coordination. The operator dashboard uses server-sent events with polling fallback. Public status polls every 2.5 seconds. The rolling rule flags latency above 2.5 times the mean of recent successful checks, with a 100 ms floor and eight-check warm-up. This is a heuristic. An incident opens after two violations and closes after two healthy checks.

Up to 32 monitors, 120 recent samples each, 100 activity entries and 200 indexed incidents. Older incident properties can remain in the state file. This is not a long-term availability archive. This edition uses JDK HttpServer, browser JavaScript and file snapshots. Distributed workers, self-service account provisioning, relational storage and production load validation remain outside this build. Docker and browser checks require a functioning external build environment.


## Workspace configuration

The main workspace lives at /. Set WORKSPACES=ops,lab and define separate PULSE_KEY_OPS and PULSE_KEY_LAB secrets to add /w/ops/ and /w/lab/. Always include the trailing slash. Data and targets are under DATA/workspaces/<name> for extra workspaces. Public pages use /w/<name>/status. Each workspace has its own server context, sessions, queue, data file and schedule within one JVM. These share host resources. Use separate processes for stronger isolation.

PULSE_KEY grants administrator rights. Optional PULSE_RESPONDER can acknowledge, annotate, assign and post public notices. PULSE_VIEWER is read-only. Use different random keys for every role and workspace. Rotate by restarting with new keys. Roles use shared secrets without individual accounts or MFA. The supplied Compose file passes main workspace settings only. Add the additional environment variables to Compose when using named workspaces.

The following optional environment variables take a workspace suffix for additional workspaces, for example WEBHOOK_URL_OPS.

- WEBHOOK_URL receives JSON POSTs for opened, escalated and resolved incidents. Use a trusted private HTTPS receiver. Deduplicate on eventId. Delivery is asynchronous with a persisted queue of up to 500 jobs, five attempts and exponential backoff. Operations lists exhausted jobs for manual retry. Delivery order is not guaranteed.
- ESCALATE_SECONDS defaults to 300. An open unacknowledged incident triggers escalation once. Acknowledgement does not resolve an outage.
- MINIVEC_URL points at a trusted MiniVec REST root without trailing slash. PulseOps uses a collection per workspace and 24-dimensional cosine vectors derived from service and error category. The indexer retries after a minute on failure. Local matching remains available. The contract test uses a stub and does not validate a live MiniVec server. Feature hashing can collide. Similarity does not establish causation.

## Detection and evaluation

In addition to HTTP checks, fixed budgets and the rolling baseline, PulseOps fits 48 randomized isolation trees to up to 64 previous passing latencies after 16 observations. An anomaly requires a score of at least 0.55 and latency above both 100 ms and 1.5 times the recent mean. A maintenance window suppresses checks for up to 24 hours.

The synthetic detector test uses seed 1701. It draws 64 training latencies from 100-160 ms per trial, 500 normal samples from 95-180 ms and 500 shifted samples from 180-360 ms. The isolation rule detected 455 shifted samples with 45 misses and no false positives. The 2.5x rule flagged 100 samples. These results describe an artificial workload with separated ranges and cannot predict real-world accuracy. The test covers single observations, not the two-check incident policy.

## Full local verification

Run from the source directory. Updating the JAR also updates the Windows launcher's preferred build.

```powershell
javac -encoding UTF-8 -d out src/Pulse.java tests/DetectorTest.java
jar --create --file PulseOps.jar --main-class Pulse -C out Pulse.class web
java -cp out DetectorTest
node tests/render.cjs
python tests/package.py
python tests/smoke.py
python tests/operations.py
```

The Windows Edge journey uses python tests/edge.py and a disposable extracted copy of the JAR. It checks sign-in, the live health monitor, simulated HTTP 503, incident acknowledgement, recovery and public status. The separate Playwright test is in tests/browser.py. GitHub Actions runs Chromium against both the standalone and Docker server editions. The MiniVec contract fixture runs separately from the optional native test. Load capacity has not been established.

## Server edition

Dockerfile.server compiles the React service overview and combines it with the existing JavaScript detail, incident, activity, publication and operations views. Spring Boot starts the same JDK HTTP handler and monitor scheduler. PostgreSQL stores one serialized snapshot per workspace and an incident outbox. The relay publishes incident transitions to pulseops.incidents with at-least-once delivery. Redis caches public summaries for two seconds. Only one server replica is supported. Kafka is a single local broker without replication or TLS. These services should stay on an isolated network.

For a disposable local stack with Docker Compose and network access, use a fresh directory extracted from the release and run in PowerShell. The following variables exist for the current shell. Preserve the database password in a secure secret store for any persistent installation. Avoid regenerating it on a restart.

```powershell
$env:PULSE_KEY = [guid]::NewGuid().ToString()
$env:DB_PASSWORD = [guid]::NewGuid().ToString()
$env:DEMO = "true"
docker compose -f compose.server.yaml up --build -d
```

Use the PULSE_KEY value for operator login. The server uses the same local URL as the portable edition. Stop the portable process before starting Compose. To stop the server without deleting volumes use docker compose -f compose.server.yaml down. For a new permanent installation disable DEMO before first startup. Neither the sample Compose ports nor the default secrets policy expose an internet deployment.

The server imports a standalone state.properties in /app/data only if the workspace has no stored PostgreSQL row. Back up both stores first. Copy state only with all writers stopped. The server does not write changes back to the original file. The default Compose project shares the state volume between editions, but the ZIP folder's data directory is separate.

### Optional native MiniVec service

Use a trusted checkout containing the native Python bindings and server/app.py with the create_app factory. Set MINIVEC_SOURCE to its absolute path. The optional overlay builds that checkout's Dockerfile. The following test creates and resolves two demo incidents, so use a fresh, disposable demo stack with no outbound webhook.

```powershell
docker compose -f compose.server.yaml -f compose.minivec.yaml up --build -d
python tests/live.py
docker compose -f compose.server.yaml -f compose.minivec.yaml down
```

The CI server job builds the containers, runs the browser journey, checks the PostgreSQL row, Redis key and Kafka messages, and restarts the server. Inspect the latest run for results. The native MiniVec overlay requires a trusted local checkout and is intentionally excluded from public CI.
