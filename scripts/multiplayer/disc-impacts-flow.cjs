const assert = require('node:assert/strict')
const { Vec3 } = require('vec3')
const { basketShot, command, connect, pause, release, until } = require('./parkland-41.cjs')

// The local fixture puts a low stone strip to the east and a log face to the north of the seed-41 tee.
const players = ['A', 'B'].map(side => connect('Impact' + side + process.pid % 10000))
const [host, guest] = players
const colors = { mint: 0x61ddc3, disc: 0xfa9751, skip: 0xf4bc6b, bark: 0xd0935b, lie: 0xa1f4df, basket: 0xa3e0b4 }

for (const state of players) {
  state.dust = new Set()
  state.particles = new Set()
  state.bot._client.on('add_resource_pack', pack => {
    for (const result of [3, 0]) state.bot._client.write('resource_pack_receive', { uuid: pack.uuid, result })
  })
  state.bot._client.on('world_particles', ({ particle }) => {
    state.particles.add(particle.type)
    if (particle.type === 'dust') state.dust.add(particle.data.color & 0xffffff)
  })
}

async function round() {
  const before = host.turns.length
  await command(host, 'queue ffa', /queued for FFA/)
  await until(() => host.turns.length > before && players.every(state => state.bot.game.gameMode === 'adventure'),
    'the shared round starts', 120000)
  for (const state of players) {
    await command(state, 'camera off', /^Disc camera: off/)
    await command(state, 'replay off', /^Instant replays: off/)
    await command(state, 'shot timing on', /timing on/)
    await command(state, 'shot preview off', /preview off/)
  }
  const thrower = players.find(state => state.name === host.turns.at(-1))
  await command(thrower, 'lie')
  await until(() => thrower.bot.blockAt(new Vec3(64, 66, 56))?.name === 'smooth_stone'
    && thrower.bot.blockAt(new Vec3(56, 67, 51))?.name === 'oak_log', 'the test collision surfaces load')
  for (const state of players) {
    state.dust.clear()
    state.particles.clear()
  }
  return thrower
}

async function leave() {
  for (const state of players) await command(state, 'quit')
  await until(() => players.every(state => state.bot.game.gameMode === state.original.mode), 'both players return to the lobby')
}

const eyeOf = bot => bot.entity.position.offset(0, bot.entity.eyeHeight, 0)

async function main() {
  await until(() => players.every(state => state.spawned), 'both players connect')
  await command(host, 'party invite ' + guest.name, /Party invite sent/)
  await command(guest, 'party accept', /joined the party/)

  let thrower = await round()
  const markSkip = thrower.messages.length
  await release(thrower, { power: 65, aim: eyeOf(thrower.bot).offset(10, -.96, 0) })
  assert.ok(thrower.messages.slice(markSkip).includes('Ground skip'), 'the flight actually skipped')
  await until(() => players.every(state => [colors.skip, colors.mint, colors.disc].every(color => state.dust.has(color))),
    'both players receive the dashed live trail and gold skip fan')
  await leave()

  thrower = await round()
  const markTree = thrower.messages.length
  await release(thrower, { power: 65, aim: eyeOf(thrower.bot).offset(0, 0, -10) })
  assert.ok(thrower.messages.slice(markTree).some(line => line === 'Tree hit' || line === 'Tree kick'))
  await until(() => players.every(state => state.dust.has(colors.bark) && state.particles.has('block')),
    'both players receive bark-colored dust and actual log fragments')
  await leave()

  thrower = await round()
  const shot = await basketShot(thrower.bot)
  assert.ok(shot, 'the fixture has a basket line')
  const aim = shot.aim.minus(eyeOf(thrower.bot))
  console.log('Basket aim', shot.power, Math.atan2(-aim.x, aim.z) * 180 / Math.PI,
    Math.atan2(-aim.y, Math.hypot(aim.x, aim.z)) * 180 / Math.PI)
  const markBasket = host.messages.length
  await release(thrower, shot)
  await until(() => host.messages.slice(markBasket).some(line => line.startsWith(thrower.name + ' completed hole 1!')),
    'the basket is scored')
  await until(() => players.every(state => state.dust.has(colors.basket) && state.particles.has('electric_spark')),
    'the chain pulse reaches both players from the tee')
  await leave()

  thrower = await round()
  await release(thrower, { power: 35, aim: eyeOf(thrower.bot).offset(3, -2.5, 1) })
  await until(() => players.every(state => state.dust.has(colors.lie)), 'both players see the grounded landing reticle')
  await leave()

  console.log('PASS: two players saw the live trail, skip, normal landing, tree hit, and scored basket effects.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(() => {
  for (const { bot } of players) bot.quit()
})
