import assert from 'node:assert/strict';
import { setTimeout as delay } from 'node:timers/promises';
import { test, expect, waitUntil } from '@drownek/plugwright';

async function startGiveaway(player, signal, checkDeniedStart = false) {
  await player.giveItem('diamond', 1);
  await waitUntil(() => player.bot.inventory.items().some((item) => item.name === 'diamond'), {
    signal,
    message: 'Synthetic giveaway item was not delivered',
  });
  await player.bot.equip(player.bot.inventory.items().find((item) => item.name === 'diamond'), 'hand');
  if (checkDeniedStart) await assertStartDenied(player);
  await player.makeOp();
  if (checkDeniedStart) {
    // The default-op admin route confirms that the operator permissions are active.
    const since = player.getMessageBufferIndex();
    player.chat('/giveaway admin');
    await expect(player).toHaveReceivedMessage(/Active giveaways — \d+\./, { since });
    await assertStartDenied(player);
  }
  player.chat(`/lp user ${player.username} permission set arcgiveaways.start true`);
  await expect(player).toHaveReceivedMessage('Set arcgiveaways.start to true');
  await player.deOp();
  player.chat('/giveaway start 1');
  await expect(player).toHaveReceivedMessage(/The giveaway is live|Раздача началась/i);
  await waitUntil(() => !player.bot.inventory.items().some((item) => item.name === 'diamond'), {
    signal,
    message: 'Escrowed diamond remained in host inventory',
  });
}

function diamonds(player) {
  return player.bot.inventory.items().filter(item => item.name === 'diamond').reduce((sum, item) => sum + item.count, 0);
}

async function assertStartDenied(player) {
  const since = player.getMessageBufferIndex();
  player.chat('/giveaway start 1');
  await expect(player).toHaveReceivedMessage('You do not have permission to use this command.', { since });
  assert.equal(diamonds(player), 1, 'Starting without permission must preserve the prize');
}

async function assertDeliverySettled(recipient, other, signal) {
  // The inventory update can arrive before the terminal Redis acknowledgement.
  const deadline = Date.now() + 10_000;
  const response = /No prize or refund is pending\.$|Checking the pending delivery…$/;
  while (Date.now() < deadline) {
    const since = recipient.getMessageBufferIndex();
    recipient.chat('/giveaway claim');
    await expect(recipient).toHaveReceivedMessage(response, { since, timeout: deadline - Date.now() });
    assert.equal(diamonds(recipient), 1);
    assert.equal(diamonds(other), 0);
    const reply = recipient.messageBuffer.slice(since).find(message => response.test(message));
    if (reply.endsWith('No prize or refund is pending.')) return;
    assert.ok(reply.endsWith('Checking the pending delivery…'));
    if (deadline - Date.now() <= 250) break;
    await delay(250, undefined, { signal });
  }
  assert.fail('Delivery did not settle within 10 seconds');
}

async function activeId(player) {
  // Resolve the same ID offered to a player typing the join command.
  const matches = await player.bot.tabComplete('/giveaway join ');
  assert.equal(matches.length, 1, 'Expected exactly one active giveaway');
  const id = matches[0].match;
  assert.match(id, /^[0-9a-f]{8}$/);
  return id;
}

test('only an authorized host can start and cancel escrow, returning one item', async ({ player, createPlayer, signal }) => {
  const intruder = await createPlayer({ username: 'GiveawayVisitor' });
  await startGiveaway(player, signal, true);
  const id = await activeId(intruder);
  const since = intruder.getMessageBufferIndex();
  intruder.chat('/giveaway status');
  await expect(intruder).toHaveReceivedMessage(/diamond/i, { since });
  intruder.chat(`/giveaway cancel ${id}`);
  await expect(intruder).toHaveReceivedMessage('You can only cancel your own giveaway.');
  assert.equal(await activeId(intruder), id);
  assert.equal(diamonds(player), 0);
  assert.equal(diamonds(intruder), 0);

  player.chat(`/giveaway cancel ${id}`);
  await expect(player).toHaveReceivedMessage('The giveaway was cancelled.');
  await waitUntil(() => diamonds(player) === 1, { signal });
  player.chat(`/giveaway cancel ${id}`);
  await expect(player).toHaveReceivedMessage('Registration for this giveaway is already closed.');
  await assertDeliverySettled(player, intruder, signal);
});

test('a registered participant outside the radius at draw time leaves the prize with the host', async ({ player, createPlayer, signal }) => {
  const participant = await createPlayer({ username: 'GiveawayAway' });
  await startGiveaway(player, signal);
  const id = await activeId(participant);
  participant.chat(`/giveaway join ${id}`);
  await expect(participant).toHaveReceivedMessage('You joined.');
  participant.chat(`/giveaway join ${id}`);
  await expect(participant).toHaveReceivedMessage('You are beside the host again. Your entry is preserved.');
  const since = participant.messageBuffer.length;
  participant.chat('/giveaway status');
  await expect(participant).toHaveReceivedMessage('Participants: 1', { since });
  assert.equal(diamonds(player), 0);
  assert.equal(diamonds(participant), 0);

  const center = player.bot.entity.position.clone();
  await participant.teleport(center.x + 160, center.y, center.z);
  await waitUntil(() => participant.bot.entity.position.x > center.x + 150, {
    signal,
    message: 'The entrant did not leave the giveaway radius before the draw',
  });
  await expect(player).toHaveReceivedMessage('Fewer than 1 players remained nearby.', { timeout: 70000 });
  await waitUntil(() => diamonds(player) === 1, { signal });
  const beforeClaim = participant.getMessageBufferIndex();
  participant.chat('/giveaway claim');
  await expect(participant).toHaveReceivedMessage('No prize or refund is pending.', { since: beforeClaim });
  await assertDeliverySettled(player, participant, signal);
});

test('a sole eligible entrant with a free slot automatically receives exactly one prize', async ({ player, createPlayer, signal }) => {
  const participant = await createPlayer({ username: 'GiveawayWinner' });
  await startGiveaway(player, signal);
  const id = await activeId(participant);
  participant.chat(`/giveaway join ${id}`);
  await expect(participant).toHaveReceivedMessage('You joined.');
  assert.ok(participant.bot.inventory.emptySlotCount() > 0);

  await expect(participant).toHaveReceivedMessage('The item was delivered to your inventory.', { timeout: 70000 });
  await expect(participant).toHaveReceivedMessage(`Winner — ${participant.username}`);
  await waitUntil(() => diamonds(participant) === 1, { signal });
  await assertDeliverySettled(participant, player, signal);

  const beforeHostClaim = player.getMessageBufferIndex();
  player.chat('/giveaway claim');
  await expect(player).toHaveReceivedMessage('No prize or refund is pending.', { since: beforeHostClaim });
});

test('a full-inventory winner reconnects, retries the player claim, and receives one prize', async ({ player, createPlayer, signal }) => {
  const participant = await createPlayer({ username: 'GiveawayRetry' });
  await startGiveaway(player, signal);
  const id = await activeId(participant);
  participant.chat(`/giveaway join ${id}`);
  await expect(participant).toHaveReceivedMessage('You joined.');

  await participant.giveItem('dirt', 2304);
  await waitUntil(() => participant.bot.inventory.emptySlotCount() === 0, {
    signal,
    message: 'Winner inventory was not full before the draw',
  });
  assert.equal(participant.bot.inventory.items().filter((item) => item.name === 'dirt').reduce((sum, item) => sum + item.count, 0), 2304);

  await expect(participant).toHaveReceivedMessage('Free some inventory space.', { timeout: 70000 });
  await expect(participant).toHaveReceivedMessage(`Winner — ${participant.username}`);
  await participant.rejoin();
  assert.equal(participant.bot.inventory.emptySlotCount(), 0);

  const beforeClaim = participant.getMessageBufferIndex();
  participant.chat('/giveaway claim');
  await expect(participant).toHaveReceivedMessage('Checking the pending delivery…', { since: beforeClaim });
  // Rejoin can already have issued the rate-limited full-inventory notice.
  await expect(participant).toHaveReceivedMessage('Free some inventory space.', { since: beforeClaim, timeout: 15000 });
  const beforeClear = participant.getMessageBufferIndex();
  await participant.executeAndSync(`minecraft:clear ${participant.username}`);
  const beforeRetry = participant.getMessageBufferIndex();
  participant.chat('/giveaway claim');
  await expect(participant).toHaveReceivedMessage(/Checking the pending delivery…|No prize or refund is pending\./, { since: beforeRetry });
  // Automatic delivery can also run while the clear command is synchronizing.
  await expect(participant).toHaveReceivedMessage('The item was delivered to your inventory.', { since: beforeClear });
  await waitUntil(() => diamonds(participant) === 1, { signal });
  await assertDeliverySettled(participant, player, signal);
});
