# PulseOps 2.0 checkpoint · 24 December 2026

Deployed application revision 372ab5b on Render Free. [Workspace signup](https://pulseops-gpxv.onrender.com/account) and [login](https://pulseops-gpxv.onrender.com/account?action=login). Keep the original operator dashboard and /status demo available. Use GitHub main as the baseline after squash merges.

## Working baseline

- Hosted email verification and password recovery worked in browser tests. Separate workspaces have roles, single-use invitation codes, member revocation and public status pages.
- Neon PostgreSQL in Singapore stores the workspace registry and snapshots. The sample repository monitor returned HTTP 200 and history survived redeployment. Keep credentials in provider settings.
- Local portal tests cover domain ownership with fixtures. A real customer DNS challenge remains unverified.

## Resume in this order

1. Reproduce Google and GitHub signup and returning login separately. The laptop failed DNS resolution of the Neon Auth host during the social redirect. Email works via the same-origin /identity proxy. Check ui/auth.js, ui/AuthPortal.java, provider callbacks and trusted origins. Test cancellation and confirm the correct workspace opens.
2. Finish automatic team invitation emails. Keep manual codes, enforce role and workspace boundaries, and test recipient verification, expiration, revocation and reuse.
3. Validate DNS ownership with a controlled real domain. Render Free sleeps when idle, so checks pause. Evaluate a free scheduled worker with persistent, deduplicated checks. Test outage and recovery across idle periods.
4. Simplify onboarding to sign in and paste one website URL. Derive the monitor name and defaults, check ownership automatically where possible, and start the first check without manual monitor setup. Explain any necessary ownership step. Preserve private-network protections and avoid duplicate monitors. Keep advanced settings optional. A homepage alone cannot reveal private databases or internal services.
5. Run portal, smoke, operations and browser tests, verify CI, deploy and repeat the live flows with two separate teams. Keep all services on free plans.
