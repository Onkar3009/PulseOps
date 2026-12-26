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
