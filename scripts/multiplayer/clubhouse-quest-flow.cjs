const assert = require('node:assert/strict')
const { createHash } = require('node:crypto')
const { mkdirSync, readFileSync, writeFileSync } = require('node:fs')
const { basketShot, command, connect, pause, release, until } = require('./parkland-41.cjs')

const name = 'Quest' + process.pid
const uuidBytes = createHash('md5').update('OfflinePlayer:' + name).digest()
uuidBytes[6] = (uuidBytes[6] & 15) | 48
uuidBytes[8] = (uuidBytes[8] & 63) | 128
const uuid = uuidBytes.toString('hex').replace(/^(........)(....)(....)(....)(............)$/, '$1-$2-$3-$4-$5')
const folder = 'plugins/NormalDiscGolf/player-profiles'
const path = folder + '/' + uuid + '.yml'
const day = new Date().toISOString().slice(0, 10)
const dayIndex = Math.floor(Date.parse(day) / 86400000) % 3
const [target, reward] = [[5, 35], [2, 45], [2, 30]][dayIndex]
mkdirSync(folder, { recursive: true })
writeFileSync(path, 'disc-shop:\n  credits: 100\nclubhouse:\n  daily:\n    date: "' + day + '"\n    count: ' + (target - 1) + '\n', { flag: 'wx' })

async function play(state, expectedReward) {
  const from = state.messages.length
  await command(state, 'daily play', /queued for Daily Course/)
  await until(() => state.messages.slice(from).some(line => line.includes("'s turn"))
    && state.bot.game.gameMode === 'adventure', 'Daily round starts', 90000)
  await command(state, 'shot timing on', /timing on/)
  await command(state, 'lie')
  await pause(250)
  let pin
  await until(() => (pin = state.bot.findBlock({ matching: state.bot.registry.blocksByName.yellow_concrete.id, maxDistance: 65 })),
    'Daily basket becomes visible')
  const shot = await basketShot(state.bot, 'driver', pin.position.offset(.5, -1.1, .5))
  assert.ok(shot, 'a real ace is available on the one-hole fixture')
  await release(state, shot)
  await until(() => state.messages.slice(from).includes('Round complete!'), 'Daily round completes')
  const messages = state.messages.slice(from)
  assert.ok(messages.some(line => line.startsWith('Round reward: +' + (10 + expectedReward) + ' credits.')))
  assert.equal(messages.filter(line => line.startsWith('Daily challenge complete:')).length, expectedReward ? 1 : 0)
}

async function main() {
  let state = connect(name)
  try {
    await until(() => state.spawned, 'player joins the quest fixture', 30000)
    await play(state, reward)
    assert.match(readFileSync(path, 'utf8'), new RegExp('credits: ' + (110 + reward) + '\\b'))
    assert.match(readFileSync(path, 'utf8'), new RegExp('count: ' + target + '\\b'))
    state.bot.quit()
    await pause(500)
    state = connect(name)
    await until(() => state.spawned, 'player reconnects', 30000)
    await play(state, 0)
    assert.match(readFileSync(path, 'utf8'), new RegExp('credits: ' + (120 + reward) + '\\b'))
    console.log('PASS: a completed Daily Course paid the clubhouse quest to the shop balance exactly once across reconnects')
  } finally {
    state.bot.quit()
  }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
