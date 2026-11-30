const assert = require('node:assert/strict')
const { command, connect, pause, until } = require('./parkland-41.cjs')

// One-hole Parkland fixture with seeded wind enabled and camera previews disabled.
const players = ['Wind_A', 'Wind_B'].map(connect)
const [host, guest] = players
const active = () => players.find(state => state.name === host.turns.at(-1))
const meter = (state, prefix) => Object.values(state.bot.bossBars).find(bar => String(bar.title).startsWith(prefix))
const points = [[0, 1], [-1, 0], [0, -1], [1, 0]]
const direction = /Wind: (tailwind|headwind|left-to-right crosswind|right-to-left crosswind)$/

async function aim(state, [x, z], down = 0) {
  const { bot } = state
  await bot.lookAt(bot.entity.position.offset(x, bot.entity.eyeHeight - down, z), true)
}

async function arm(state) {
  await command(state, 'lie')
  state.bot.setQuickBarSlot(2)
  await pause(200)
  state.bot.activateItem()
  await until(() => meter(state, 'Throw Power:'), 'the thrower has a power meter')
}

async function confirmFeedback(state, mark, partner, otherMark, release) {
  await until(() => state.messages.slice(mark).some(line => line.startsWith('Throw result • ')), 'the throw resolves')
  const result = state.messages.slice(mark).filter(line => line.startsWith('Throw result • '))
  assert.equal(result.length, 1)
  assert.match(result[0], new RegExp('^Throw result • ' + release + ' • \\d+\\.\\d blocks • (New|Previous) lie: '))
  assert.ok(!partner.messages.slice(otherMark).some(line => line.startsWith('Throw result • ')))
}

async function main() {
  await until(() => players.every(state => state.spawned), 'both 1.21.8 clients connect', 45000)
  await command(host, 'party invite ' + guest.name, /Party invite sent/)
  await command(guest, 'party accept', /joined the party/)
  await command(host, 'queue ffa', /queued for FFA/)
  await until(() => active() && players.every(state => state.bot.game.gameMode === 'adventure'), 'the round is playable', 120000)
  const first = active()
  const second = players.find(state => state !== first)
  await command(first, 'shot timing on', /timing on/)
  await command(first, 'shot preview off', /preview off/)
  await arm(first)
  const readings = []
  for (const [index, point] of points.entries()) {
    await aim(first, point)
    await pause(150)
    const mark = first.messages.length
    await command(first, 'shot wind', /Wind:.*Relative to aim:/)
    const line = first.messages.slice(mark).find(message => message.startsWith('Wind:'))
    const reading = line.split('Relative to aim: ')[1]
    await until(() => String(meter(first, 'Throw Power:')?.title).endsWith('Wind: ' + reading),
      'the power meter matches the wind command at heading ' + index + ' (' + reading + ')')
    readings.push(reading)
  }
  assert.deepEqual(new Set(readings), new Set(['headwind', 'tailwind', 'left-to-right crosswind', 'right-to-left crosswind']))
  assert.equal(meter(second, 'Throw Power:'), undefined, 'the other player sees no power bar for this throw')

  first.bot.swingArm('right')
  await until(() => direction.test(String(meter(first, 'Release Timing:')?.title)), 'the timing meter retains the wind readout')
  await aim(first, points[1], 9)
  await until(() => String(meter(first, 'Release Timing:')?.title).endsWith('Wind: ' + readings[1]), 'the wind updates during the timing phase')
  const marks = players.map(state => state.messages.length)
  const index = players.indexOf(first)
  await until(() => (meter(first, 'Release Timing:')?.health ?? 1) < .21, 'the timing marker is early')
  first.bot.swingArm('right')
  await confirmFeedback(first, marks[index], second, marks[1 - index], 'Early release')

  await until(() => active() === second, 'the other player gets the next throw')
  await arm(second)
  await aim(second, points[0], 9)
  await pause(150)
  const secondMark = second.messages.length
  const firstMark = first.messages.length
  second.bot.swingArm('right')
  await confirmFeedback(second, secondMark, first, firstMark, 'Timing off')

  for (let player = 0; player < 2; player++) {
    const turn = host.turns.length
    await command(active(), 'concede', /^Hole conceded:/)
    await until(() => host.turns.length > turn || host.messages.includes('Round complete!'), 'the hole advances')
  }
  await until(() => players.every(state => state.messages.includes('Round complete!') && state.bot.game.gameMode === state.original.mode),
    'both players complete the round and return to the lobby')
  console.log('PASS: aim-relative wind tracks both meters, throw feedback is private, and early and untimed throws resolve correctly.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(async () => {
  for (const state of players) state.bot.quit()
  await pause(650)
  process.exit(process.exitCode || 0)
})
