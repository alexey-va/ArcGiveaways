# ArcGiveaways

Player-funded giveaways for the RusCrafting Paper network. A host escrows the
held item, the invitation is broadcast over Redis, and players click it to join.
Only players physically present in the host world and within the configured
radius enter the final draw snapshot.

Active giveaways show a warm network-wide bossbar. Registered participants get
an actionbar countdown and a title for the final five seconds; each successful
join is announced across every backend. Backend presence uses expiring Redis
leases, so a stopped host backend cannot leave a player permanently blocked by
a stale giveaway claim. When the host changes backends, the giveaway and its
countdown pause during transit, migrate to the new backend, and give every
registered participant an urgent one-click route back to the host.

Cross-backend joins use `RedisArrivalTicket`. The destination checks the
player's current connection before claiming the exact pending join attempt.
[Redis giveaway repository](src/main/kotlin/ru/ruscrafting/giveaways/network/RedisGiveawayRepository.kt)

The host is surrounded by a rotating three-axis particle atom and a geometric
crown with recurring fireworks. The final countdown becomes a pulsing rainbow
star with stacked rings, winner selection renders a triple helix with orbiting
nodes, and victory ends in a rainbow sphere, radial burst, crown, and a dense
multi-effect firework sequence. The exact escrow item floats and rotates above
the active host, follows their current bounding box, disappears during backend
handoff, and is recreated from the durable item payload after the receiving
backend adopts the giveaway. The host and current participants glow for the
active lifecycle, with their original state restored afterwards. Every interval,
particle budget, radius, palette, winner firework parameter, glow role, and item
display transform is bounded and configurable under `effects`; `effects.intensity`
scales the whole show down from `1.0`, while `effects.particles` and
`effects.fireworks` remain master switches.

## Commands

- `/giveaway start [amount]` — start a giveaway with the held item; requires
  `arcgiveaways.start`, granted from the `burgher` progression rank upward.
- `/giveaway join <id>` — move to the host backend when needed, teleport beside
  the host, and join the giveaway.
- `/giveaway follow <id>` — preserve an existing entry while moving to the
  host's new backend and location.
- `/giveaway status` — show active giveaways.
- `/giveaway cancel [id]` — cancel your giveaway and queue a safe refund.
- `/giveaway claim` — retry a pending prize or refund after freeing inventory.
- `/giveaway admin` — view current giveaway availability and actions as an
  online player with `arcgiveaways.admin` or from the local console.
- `/giveaway debug` — local console only, reports cached state, Redis
  reconciliation, inventory locks and active displays without probing Redis.
  The existing `/giveaway qa [id]` command performs a separate administrator check.
- `/giveaway reload` — reload gameplay and locale configuration (admin).

## Build

```bash
./gradlew shadowJar
```

For a focused change, run the relevant unit test explicitly, for example
`./gradlew test --tests '*GiveawayServiceMockBukkitTest' shadowJar`. Full `clean check shadowJar`
verification, including the Redis/Testcontainers integration suite, is opt-in
and normally runs in CI.

The deployable artifact is `build/libs/ArcGiveaways-<version>.jar`. See the
[plugin version](build.gradle.kts) and [arc-core pin](arc-core-consumer.toml).

Native menus use the shared ArcCore dialog history. Commands start a
new flow; Back returns to the actual prior screen and preserves amount drafts.
Only the saved `arc-menu-escape=close` preference closes the complete flow.
Confirmations keep the selected prize and revalidate it immediately before
starting; menu navigation never reserves a prize.
