# PulseOps 3.0 | 27 December 2026

[Open PulseOps](https://pulseops-gpxv.onrender.com/account). Choose Monitor website and paste the final public HTTPS homepage. A bare domain also works. Use the canonical address because redirect destinations are not followed.

## Visitor monitoring

No custom headers are needed. Each homepage check validates DNS, TLS, certificate expiration and HTTP. The app compares a digest of normalized homepage text, records changes in Activity and displays the last change time. It reads up to 192 KiB of server-rendered HTML. It doesn't store page bodies or run JavaScript. Timings cover server requests, not full browser rendering.

Each homepage can include three common public navigation pages, one stylesheet, two images and four explicitly published health paths. Visitor pages include common destinations such as about, menu, pricing, contact and support. Only direct same-host HTTPS references with simple paths are eligible. Forms, query strings, embedded credentials, external hosts and private IPs are excluded. Each asset check tests HTTP availability, not visual correctness. No recursive crawling. An HTML base tag disables automatic HTML links to prevent wrong-origin requests.

Names and results are public. Only workspace members see the discovery source, DNS timing and text change details. Withdrawn links pause automatically and retain history. Remove obsolete checks when the ten saved child slots are full. Normal five-minute scheduling pauses during free host sleep.

Test with Java 21 using the commands below. The test fixture covers ordinary HTML with no service headers, chunked bodies, text changes, automatic monitoring, isolation, pause and restart. Never deploy the fixture.

## Historical release notes

# PulseOps 2.0 release checkpoint | 26 December 2026

[Create a workspace](https://pulseops-gpxv.onrender.com/account) or [sign in](https://pulseops-gpxv.onrender.com/account?action=login). The operator demo at / and /status is separate. Render Free uses GitHub main with Neon Postgres in Singapore.

## Live checks

- Google and GitHub each created a team and signed back into it. Keep the callback query intact until Neon exchanges the verifier in ui/auth.js. Keep /identity and the trusted domain aligned with the Render origin.
- Monitor website accepts a bare domain or public HTTPS homepage. The test entered github.com alone and received HTTP 200. A second workspace showed no monitors. Each team can add up to five homepages. Defaults are 300 seconds and a 3000 ms latency budget. Redirects count as reachable without following the destination. The original release checked the homepage only.
- Owner invitation delivered through Neon Auth. The recipient opened the link, verified email and joined as a viewer. PulseOps enforces membership, roles, revocation and a 24-hour invitation lifetime in its own registry. Private invitation codes remain available.
- GitHub Actions passed on the release. Locally compile with Java 21 using `javac -encoding UTF-8 -d out src/Pulse.java src/Portal.java src/PortalStore.java tests/PortalFixture.java` and run `python tests/portal.py`. The fixture simulates identity, email delivery, DNS and HTTP. Never run that fixture as the public server.

## Remaining operational constraints

- Render Free sleeps after 15 minutes without inbound traffic. Checks pause while asleep. A continuously active Neon database at 0.25 CU would consume 180 CU-hours in 30 days, above the 100 CU-hour free allowance. Do not promise continuous coverage. A future independent scheduler needs durable batching, unique per-target check slots and coordination with the current single-writer snapshot store. Test idle outage and recovery before claiming coverage.
- Custom paths require the workspace TXT proof at _pulseops.<hostname>. Test addition and removal against a controlled DNS zone when available. Public IPv4 checks and pinned TLS connections must remain enforced. Never put credentials in monitor URLs.
- Keep all provider credentials outside Git. Render deploys manually. Confirm the revision and rerun both login flows after application releases.

## Automatic discovery | 27 December 2026

Paste a public HTTPS homepage into Monitor website. Each successful homepage check reads response headers over the same pinned connection. DNS and TLS results and the certificate expiration date appear in the workspace. A certificate with under 14 days remaining gets a reminder.

A site can publish up to four safe, public, read-only paths in its homepage response. Example headers follow.

    PulseOps-Monitor: /health, /checkout/status
    Link: </status>; rel="status"

Use relative paths on the same host. Names and check results are public. No query strings, fragments, credentials, cross-origin links, crawling or redirect following. Existing manual targets are preserved. Child checks run at the homepage interval, pause when the homepage is paused or the path is withdrawn, and retain history. Remove old children before replacing a full set of four. Removing a child suppresses its automatic return. Remove children before removing their homepage. Unpublished custom paths still require DNS ownership proof. Free hosting sleep limits still apply.
