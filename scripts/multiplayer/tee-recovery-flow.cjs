const assert = require('node:assert/strict')
const { writeFileSync } = require('node:fs')
const { command, connect, inventory, pause, until } = require('./parkland-41.cjs')

// Start a loopback Paper server with NDG and NDGSmokeChecks. Enable previews and create
// an empty tee-guard.txt in the server directory before startup. Run this from that directory.
const players = ['Tee_Check_A', 'Tee_Check_B'].map(connect)
const [alice, bob] = players
const join = /^You have been queued for Match Play\.$/
const mark = () => players.map(state => state.messages.length)

async function start(mode) {
  writeFileSync('tee-guard.txt', mode)
  const before = mark()
  await command(alice, 'queue match new', join)
  await command(bob, 'queue match', join)
  return before
}

async function expectBoth(before, line) {
  await until(() => players.every((state, i) => state.messages.slice(before[i]).includes(line)), line, 90000)
}

async function restored() {
  await until(() => players.every(({ bot, original }) => bot.game.gameMode === original.mode
    && bot.entity.position.distanceTo(original.position) < 2
    && JSON.stringify(inventory(bot)) === JSON.stringify(original.items)), 'original positions, modes, and inventories restored')
  for (const state of players) await command(state, 'status', /not in a round or queue/)
}

async function main() {
  await until(() => players.every(state => state.spawned), 'two players spawn', 60000)
  await until(() => players.every(({ bot }) => inventory(bot).some(([name, count]) => name === 'apple' && count === 3)),
    'both players receive the fixture inventory')
  for (const state of players) state.original.items = inventory(state.bot)

  const blocked = 'Could not move Tee_Check_B to the tee. You can queue again.'
  let before = await start('entry')
  await expectBoth(before, blocked)
  await expectBoth(before, 'Round canceled.')
  await restored()

  before = await start('landing')
  await until(() => players.every(state => state.bot.game.gameMode === 'spectator'), 'both previews start', 90000)
  await command(bob, 'skip')
  await expectBoth(before, blocked)
  await expectBoth(before, 'Round canceled.')
  await restored()

  before = await start('camera')
  await until(() => alice.bot.game.gameMode === 'spectator' && bob.bot.game.gameMode === 'adventure'
    && bob.bot.entity.position.distanceTo(bob.original.position) > 5, 'blocked camera falls back to the tee', 90000)
  await command(alice, 'skip')
  await until(() => players.every(state => state.bot.game.gameMode === 'adventure'), 'Alice leaves the flyover')
  for (const state of players) await command(state, 'status', /^Hole: 1\//)
  assert.ok(players.every((state, i) => !state.messages.slice(before[i]).includes('Round canceled.')))
  await command(bob, 'quit', /You forfeited the round/)
  await restored()
  console.log('PASS: blocked course entry and flyover exit restore both players, requeue works, and a denied camera falls back to the tee.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(async () => {
  for (const state of players) state.bot.quit()
  await pause(650)
  process.exit(process.exitCode || 0)
})
