# Real Paper giveaway lifecycle tests

The GitHub E2E job creates a disposable Redis 7.4 service on 127.0.0.1:6380
with no password and runs `TEST_TIMEOUT=90000 bash ../arc-core/.github/actions/paper-e2e/run.sh build/plugwright --shared-client plugwrightTest`.
The synthetic configuration
never imports ARC credentials. The shared Paper E2E action verifies and stages
Paper 26.3 and the ARC providers in `build/paper-e2e/`.
Plugwright 2.0.4 and Node 22.14.0 drive a native 26.3 client (protocol 777).
Paper binds to 127.0.0.1:25565 and recreates its data in `build/plugwright`.

The scenario checks that both a regular player and an operator need an explicit
LuckPerms grant to start. After the grant, the host escrows one synthetic
diamond, checks status and rejects cancellation by another player. Owner cancellation
and repeat claims return exactly one diamond. A second scenario moves the only
registered player past the radius before the draw and checks that the host
receives the refund. A sole nearby entrant with room receives one diamond
automatically. IDs come from command completion and the draw uses the production
45-second registration and 6-second drawing durations.
The full-inventory winner case fills all 36 storage slots, waits for the real
pending-delivery state, reconnects, retries `/giveaway claim`, frees the inventory
through the fixture command path, and proves exactly one prize is delivered.

The fixture fixes the locale to English and disables only scene particles:
the pinned bot protocol raises `PartialReadError` while decoding Paper dust
particles. Particle rendering is not covered by this suite.

Proximity rejection, cross-server travel and crash recovery retain their
separate JVM/Redis integration coverage. Logs are uploaded on every CI
outcome. Run storage-dependent integration checks in CI as required by AGENTS.md.
