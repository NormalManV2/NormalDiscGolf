const assert = require('node:assert/strict')
const { once } = require('node:events')
const { readdirSync, readFileSync } = require('node:fs')
const { join } = require('node:path')
const { command, connect, inventory, pause, release, shortShot, until } = require('./parkland-41.cjs')

// One seeded Gap Shot hole, with flyovers enabled and wind disabled.
const players = ['Gate_A', 'Gate_B'].map(connect)
const [host, guest] = players
const active = () => players.find(state => state.name === host.turns.at(-1))
const rule = /^Mandatory route • Throw through the gold gate/
const clear = 'Mandatory gate cleared.'
const penalty = 'Mandatory gate missed. One penalty stroke. Play from the aqua drop zone.'
const gold = 0xffa122, aqua = 0x2cffe5

for (const state of players) {
  state.colors = new Set()
  state.bot._client.on('world_particles', packet => {
    if (packet.particle.type === 'dust') state.colors.add(packet.particle.data.color & 0xffffff)
  })
}

async function markers(state) {
  const { bot } = state
  const find = (name, count) => bot.findBlocks({ matching: bot.registry.blocksByName[name].id, maxDistance: 64, count })
  let posts, zone
  await until(() => (posts = find('gold_block', 2)).length === 2 && (zone = find('sea_lantern', 1)[0]),
    'the gate posts and drop zone marker are visible from the tee')
  const drop = zone.offset(.5, 1, .5)
  const gate = posts[0].plus(posts[1]).scale(.5).offset(.5, .5, .5)
  assert.equal(bot.blockAt(gate.offset(0, 1, 0))?.name, 'yellow_stained_glass')
  assert.equal(bot.blockAt(zone.offset(1, 0, 0))?.name, 'cyan_concrete')
  assert.ok(drop.distanceTo(gate) > 5)
  return { gate, drop }
}

async function launch(state, target, power, pitch) {
  await until(() => active() === state, 'the requested player has the turn')
  await command(state, 'lie')
  await pause(220)
  const mark = state.messages.length
  const turns = host.turns.length
  await release(state, shortShot(state.bot, power, pitch, target))
  await until(() => host.turns.length > turns || host.messages.includes('Round complete!'), 'the throw resolves and the turn advances')
  const lines = state.messages.slice(mark)
  assert.equal(lines.filter(line => line.startsWith('Throw result • ')).length, 1)
  return lines
}

async function ready(turnCount = 0) {
  await until(() => host.turns.length > turnCount && players.every(state => state.bot.game.gameMode === 'adventure'
    && state.colors.has(gold) && state.colors.has(aqua)), 'both flyovers show gold and aqua markers and return to play', 120000)
}

async function main() {
  await until(() => players.every(state => state.spawned), 'two players connect', 45000)
  await command(host, 'party invite ' + guest.name, /Party invite sent/)
  await command(guest, 'party accept', /joined the party/)
  await command(host, 'queue ffa', /queued for FFA/)
  await ready()
  const first = active()
  const second = players.find(state => state !== first)
  const { gate, drop } = await markers(first)
  for (const state of players) {
    assert.ok(state.messages.some(line => rule.test(line)))
    await command(state, 'shot timing on', /timing on/)
  }

  const short = await launch(first, gate, 20, -1.48)
  assert.ok(!short.includes(clear) && !short.includes(penalty), 'a layup before the opening leaves the gate pending')
  await command(first, 'score text', /^Current hole strokes: 1$/)

  const missed = await launch(second, gate, 85, .63)
  assert.ok(missed.includes(penalty), 'a throw over the opening adds one stroke')
  assert.ok(missed.some(line => /Mandatory gate missed • \+1 penalty • New lie: Drop zone/.test(line)))
  await command(second, 'score text', /^Current hole strokes: 2$/)

  const legal = await launch(first, gate, 45, .04)
  assert.ok(legal.includes(clear), 'the other player can still clear their own gate')
  assert.ok(!legal.includes(penalty))
  await until(() => active() === second, 'the penalized player gets the next turn')
  await command(second, 'lie')
  await until(() => second.bot.entity.position.distanceTo(drop) < .08, 'the new lie matches the marked pad')
  const fromDrop = await launch(second, drop.plus(drop.minus(gate).normalize().scaled(10)), 20, -1.45)
  assert.ok(!fromDrop.includes(penalty), 'the next throw plays from the drop zone without a second mandatory penalty')

  for (let attempts = 0; !host.messages.includes('Round complete!') && attempts < 2; attempts++) {
    const turns = host.turns.length
    await command(active(), 'concede', /^Hole conceded:/)
    await until(() => host.turns.length > turns || host.messages.includes('Round complete!'), 'the hole advances')
  }
  await until(() => players.every(state => state.messages.includes('Round complete!') && state.bot.game.gameMode === state.original.mode),
    'both players return to the lobby')
  await until(() => players.every(state => JSON.stringify(inventory(state.bot)) === JSON.stringify(state.original.items)), 'round inventories are restored')

  const opened = once(host.bot, 'windowOpen', { signal: AbortSignal.timeout(15000) })
  await command(host, 'summary')
  const [summary] = await opened
  await until(() => summary.slots[33]?.name === 'filled_map', 'the summary offers Save Course')
  const mark = host.messages.length
  await host.bot.clickWindow(33, 0, 0)
  await until(() => host.messages.slice(mark).includes('Course saved to your Course Library.'), 'the layout saves')
  const folder = join('plugins', 'NormalDiscGolf', 'course-library', host.bot.players[host.name].uuid)
  const name = readdirSync(folder).find(file => file.endsWith('.yml'))
  assert.match(readFileSync(join(folder, name), 'utf8'), /^mandatory-routes: true$/m)
  if (process.env.NDG_GATE_REPLAY === '1') {
    const turns = host.turns.length
    for (const state of players) state.colors.clear()
    await command(host, 'library play ' + name.replace(/\.yml$/, ''), /^Your party queued/)
    await ready(turns)
    const replay = await markers(active())
    assert.deepEqual(replay, { gate, drop })
    await command(guest, 'quit')
    await pause(300)
    await command(host, 'quit')
  }
  console.log('PASS: mandatory flyover and tee markers, legal crossing, one penalty and drop-zone play, and a saved layout.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(async () => {
  for (const state of players) state.bot.quit()
  await pause(650)
  process.exit(process.exitCode || 0)
})
