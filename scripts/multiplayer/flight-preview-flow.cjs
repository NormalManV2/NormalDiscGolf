const assert = require('node:assert/strict')
const { createHash } = require('node:crypto')
const { command, connect, pause, until } = require('./parkland-41.cjs')

const players = ['A', 'B'].map(side => connect('Aim' + side + process.pid % 10000))
const [host, guest] = players
const packEnabled = process.env.NDG_EXPECT_DISC_VISUALS === '1'
const previewColors = [0x61ddc3, 0xf4bc6b, 0xa1f4df, 0xa3e0b4, 0xf4a29e]

for (const state of players) {
  state.previewDust = new Set()
  state.bot._client.on('add_resource_pack', async pack => {
    try {
      const bytes = Buffer.from(await (await fetch(pack.url)).arrayBuffer())
      assert.equal(createHash('sha1').update(bytes).digest('hex'), pack.hash)
      assert.ok(bytes.includes('gui/hud/landing.png') && bytes.includes('gui/hud/hazard.png'))
      for (const result of [3, 0])
        state.bot._client.write('resource_pack_receive', { uuid: pack.uuid, result })
      state.pack = pack
      state.packReady = true
    } catch (error) {
      state.error = error.message
    }
  })
  state.bot._client.on('world_particles', packet => {
    if (packet.particle.type !== 'dust') return
    const color = packet.particle.data.color & 0xffffff
    if (previewColors.includes(color)) state.previewDust.add(color)
  })
}

function landing(state) {
  const textIndex = state.bot.registry.entitiesByName.text_display.metadataKeys.indexOf('text')
  for (const entity of Object.values(state.bot.entities)) {
    if (entity.name !== 'text_display') continue
    const text = JSON.stringify(entity.metadata[textIndex])
    if (/Predicted lie|Basket line|Hazard/.test(text)) return { entity, text }
  }
}

async function aim(state, x, z) {
  const eye = state.bot.entity.position.offset(0, state.bot.entity.eyeHeight, 0)
  await state.bot.lookAt(eye.offset(x, -5, z), true)
}

async function main() {
  await until(() => players.every(state => state.spawned && (!packEnabled || state.packReady)), 'both clients join')
  await command(host, 'party invite ' + guest.name, /Party invite sent/)
  await command(guest, 'party accept', /joined the party/)
  await command(host, 'queue ffa', /queued for FFA/)
  await until(() => host.turns.length && players.every(state => state.bot.game.gameMode === 'adventure'),
    'the shared round starts', 120000)
  const thrower = players.find(state => state.name === host.turns.at(-1))
  const other = players.find(state => state !== thrower)
  await command(thrower, 'lie')
  await command(thrower, 'shot preview on', /preview on/)
  await aim(thrower, 14, 2)
  thrower.bot.chat('/throwdisc starter-driver')
  let start
  await until(() => (start = landing(thrower)), 'the thrower sees a predicted landing')
  assert.match(start.text, /Predicted lie/)
  assert.match(start.text, /\d+ blocks/)
  const styleIndex = thrower.bot.registry.entitiesByName.text_display.metadataKeys.indexOf('style_flags')
  assert.ok(start.entity.metadata[styleIndex] & 2, 'the predicted lie tag stays readable behind terrain')
  assert.equal(start.text.includes('\ue75b'), packEnabled, 'the icon follows this client’s pack status')
  await until(() => [0x61ddc3, 0xa1f4df].every(color => thrower.previewDust.has(color)),
    'the air path and landing reticle use their HUD colors')
  assert.equal(landing(other), undefined, 'the marker is private')
  assert.equal(other.previewDust.size, 0, 'the preview particles are private')

  const initialPosition = start.entity.position.clone()
  await aim(thrower, 2, 14)
  await until(() => landing(thrower)?.entity.position.distanceTo(initialPosition) > 2, 'the marker follows an aim change')
  assert.equal(landing(thrower).entity.id, start.entity.id, 'aim changes reuse the marker entity')
  await command(thrower, 'shot cancel')
  await until(() => !landing(thrower), 'cancel removes the marker')
  if (packEnabled) {
    thrower.bot._client.write('resource_pack_receive', { uuid: thrower.pack.uuid, result: 7 })
    await until(() => thrower.messages.some(line => line.startsWith('Using vanilla disc icons.')), 'the aiming player discards the optional pack')
  }

  await command(thrower, 'shot preview off', /preview off/)
  thrower.previewDust.clear()
  thrower.bot.chat('/throwdisc starter-driver')
  await until(() => Object.values(thrower.bot.bossBars).some(bar => String(bar.title).startsWith('Throw Power:')), 'aim still works with preview disabled')
  await pause(650)
  assert.equal(landing(thrower), undefined)
  assert.equal(thrower.previewDust.size, 0)
  await command(thrower, 'shot cancel')

  await command(thrower, 'shot preview on', /preview on/)
  thrower.bot.chat('/throwdisc starter-driver')
  await until(() => landing(thrower), 'a new aim shows a fresh marker')
  assert.doesNotMatch(landing(thrower).text, /[\ue750-\ue765]/, 'the plain label survives without the pack')
  thrower.bot.swingArm('right')
  await until(() => thrower.messages.includes('Disc released.') && !landing(thrower), 'release removes the marker')
  assert.equal(landing(other), undefined)
  console.log('PASS: private flight path, readable landing distance, moving tag, preview toggle, cancel and release on a two-player card.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(() => {
  for (const { bot } of players) bot.quit()
})
