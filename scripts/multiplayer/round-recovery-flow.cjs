const assert = require('node:assert/strict')
const { once } = require('node:events')
const { readFileSync } = require('node:fs')
const { basename, join: pathJoin } = require('node:path')
const { basketShot, command, connect, inventory, openCourseLobbies, pause, release, shortShot, until } = require('./parkland-41.cjs')

const seats = ['RecoverA', 'RecoverB', 'RecoverC', 'RecoverD'].map(name => ({ name }))
const groups = [seats.slice(0, 2), seats.slice(2)]

function join(seat) {
  const client = seat.client = connect(seat.name)
  client.bot.on('actionBar', message => { client.hint = String(message) })
  client.bot._client.on('camera', packet => { client.camera = packet.cameraId })
  client.bot.on('message', message => {
    const choice = JSON.stringify(message.json).match(/\/ndg lie ([12]) ([a-f0-9-]{36})/)
    if (choice) (client.choices ??= new Map()).set(Number(choice[1]), choice[2])
  })
  return until(() => client.spawned, seat.name + ' joins')
}

async function drop(seat) {
  const ended = once(seat.client.bot, 'end', { signal: AbortSignal.timeout(10000) })
  seat.client.bot.quit()
  await ended
}

async function reconnect(seat) {
  await join(seat)
  await until(() => seat.client.messages.includes(seat.name + ' rejoined the round.'), seat.name + ' recovers their round')
}

const send = (seat, text, response) => command(seat.client, text, response)
const onTurn = (observer) => seats.find(seat => seat.name === observer.client.turns.at(-1))
const correctModes = (active) => seats.every(({ client, name }) =>
  client.bot.game.gameMode === (name === active.name ? 'adventure' : 'spectator'))

async function browse(seat, slot) {
  const opened = once(seat.client.bot, 'windowOpen', { signal: AbortSignal.timeout(10000) })
  await send(seat, 'menu')
  await opened
  return openCourseLobbies(seat.client, slot)
}

async function invite(leader, member) {
  await send(leader, 'party invite ' + member.name, /Party invite sent/)
  await send(member, 'party accept', /joined the party/)
}

async function openMenu(seat, text) {
  const opened = once(seat.client.bot, 'windowOpen', { signal: AbortSignal.timeout(12000) })
  await send(seat, text)
  return (await opened)[0]
}

async function readyAndStart(leader, existingWindow = null) {
  const window = existingWindow || await openMenu(leader, 'lobby')
  await until(() => window.slots[4]?.name === 'compass' && window.slots[10]?.name === 'gray_dye',
    'private ready check lists party members')
  await send(seats[1], 'lobby start', /Only the private lobby leader/)
  await until(() => JSON.stringify(window.slots[4]?.components).includes('Course ready'), 'course finishes while players are unready', 120000)
  await send(leader, 'lobby start', /everyone must be ready/)
  for (const seat of seats.slice(1)) await send(seat, 'lobby ready', new RegExp(seat.name + ' is ready'))
  await until(() => window.slots[23]?.name === 'emerald', 'Start Now becomes available for the leader')
  await leader.client.bot.clickWindow(23, 0, 0)
  await until(() => leader.client.messages.at(-1) === 'Starting private round now.'
    || leader.client.bot.game.gameMode !== leader.initial.mode, 'leader starts without waiting for the countdown')
}

async function lobbyVisibility() {
  const [owner, guest] = seats
  await send(owner, 'queue best-shot new private', /Invite enough players/)
  const guestBrowser = await browse(guest, 11)
  await browse(owner, 11)
  await owner.client.bot.clickWindow(51, 0, 0)
  await until(() => owner.client.bot.currentWindow?.slots[51]?.name === 'iron_door', 'private visibility selected')
  await owner.client.bot.clickWindow(49, 0, 0)
  await until(() => owner.client.messages.some(line => line.includes('Private lobby')), 'GUI creates a private lobby')
  const before = owner.client.messages.length
  await send(owner, 'status', /^(Lobby|Round): ndg_/)
  const id = owner.client.messages.slice(before).find(line => /^(Lobby|Round): ndg_/.test(line)).split(': ')[1]
  await send(guest, 'queue ffa ' + id, /lobby has already started or closed/)
  assert.equal(guestBrowser.slots[13]?.name, 'paper', 'private lobby is hidden')
  guest.client.bot.closeWindow(guestBrowser)
  await until(() => /Private round starts in [12]s/.test(owner.client.hint), 'short private countdown', 120000)
  await until(() => owner.client.bot.game.gameMode === 'adventure', 'private solo round starts')
  await send(owner, 'quit', /forfeited/)

  await send(owner, 'queue ffa new public parkland', /queued for FFA/)
  const publicBrowser = await browse(guest, 11)
  await until(() => publicBrowser.slots[0]?.name === 'grass_block', 'public lobby is listed')
  await guest.client.bot.clickWindow(0, 0, 0)
  await until(() => /Round starts in [678]s/.test(owner.client.hint), 'long public countdown', 120000)
  await until(() => guest.client.bot.game.gameMode === 'adventure', 'guest joins public round')
  await send(owner, 'status', /^Players: 2$/)
  await drop(guest)
  await until(() => owner.client.messages.some(line => line.includes(guest.name + "'s reconnect window expired")), 'grace expires', 24000)
  await send(owner, 'status', /^Players: 1$/)
  await join(guest)
  await send(guest, 'status', /not in a round or queue/)
  assert.equal(guest.client.bot.game.gameMode, guest.initial.mode)
  assert.deepEqual(inventory(guest.client.bot), guest.initial.items)
  await send(owner, 'quit', /forfeited/)
  console.log('PASS: GUI privacy, denied lobby-ID join, public discovery/join, distinct countdowns, and expiry restoration.')
}

async function recovery() {
  for (const member of seats.slice(1)) await invite(seats[0], member)
  const observer = seats[0]
  const before = observer.client.turns.length
  const preset = process.env.NDG_TEST_REMATCH === '1' ? ' rematch-fixture' : ''
  await send(observer, 'queue best-shot new private parkland' + preset, /queued for Best Shot Doubles/)
  await readyAndStart(observer)
  await until(() => observer.client.turns.length > before && correctModes(onTurn(observer)), 'Best Shot card starts', 120000)

  const first = onTurn(observer)
  const firstSide = groups.find(group => group.includes(first))
  const teammate = firstSide.find(seat => seat !== first)
  const opponent = seats.find(seat => !firstSide.includes(seat))
  const origin = first.client.bot.entity.position.clone()
  await send(first, 'shot timing on', /timing on/)
  const aimed = first.client.messages.length
  first.client.bot.chat('/throwdisc putter')
  await until(() => first.client.messages.slice(aimed).some(line => line.startsWith('Throw meter started')), 'aim meter starts')
  await drop(first)
  await until(() => opponent.client.hint?.includes(first.name + ' reconnecting'), 'other players see the reconnect clock')
  await reconnect(first)
  await until(() => correctModes(first) && first.client.bot.entity.position.distanceTo(origin) < 1, 'aim recovers at the original lie')
  await send(first, 'shot cancel', /not aiming a throw/)
  await send(first, 'score text', /^Current hole team strokes: 0$/)

  await release(first.client, shortShot(first.client.bot), 2, null, false)
  await drop(first)
  await until(() => teammate.client.turns.at(-1) === teammate.name && teammate.client.bot.game.gameMode === 'adventure',
    'released disc resolves and the teammate takes over')
  await reconnect(first)
  await until(() => correctModes(teammate), 'returning thrower spectates while their teammate plays')
  assert.ok(teammate.client.bot.entity.position.distanceTo(origin) < 1, 'teammate uses the same lie')
  await send(teammate, 'shot timing on', /timing on/)
  await release(teammate.client, shortShot(teammate.client.bot, 45, -.20))
  await until(() => first.client.choices?.size === 2, 'disconnected throw still becomes one of the two lie options')
  const chosen = first.client.choices.get(2)
  await drop(first)
  await pause(5600)
  await reconnect(first)
  await until(() => first.client.choices?.get(2) === chosen, 'original lie choices survive their nominal timeout')
  await send(first, 'lie 2 ' + chosen, /selected lie 2/)
  await until(() => !firstSide.includes(onTurn(teammate)) && correctModes(onTurn(teammate)), 'opponents get control after selection')
  await send(first, 'score text', /^Current hole team strokes: 1$/)

  const scorer = onTurn(teammate)
  await send(scorer, 'shot timing on', /timing on/)
  const shot = await basketShot(scorer.client.bot)
  assert.ok(shot, 'seed 41 permits a real ace')
  const messages = first.client.messages.length
  await release(scorer.client, shot)
  await until(() => first.client.messages.slice(messages).some(line => line.startsWith('Instant replay: ' + scorer.name))
    && first.client.camera != null && first.client.camera !== first.client.bot.entity.id, 'replay camera attaches')
  await drop(first)
  await reconnect(first)
  await until(() => firstSide.includes(onTurn(teammate)) && correctModes(onTurn(teammate)),
    'replay exits cleanly and returns control to the correct team')
  assert.ok(first.client.camera == null || first.client.camera === first.client.bot.entity.id, 'camera releases back to player')
  await send(onTurn(teammate), 'concede', /Hole conceded/)
  await until(() => seats.every(seat => seat.client.messages.includes('Round complete!')), 'round completes')
  for (const seat of seats) {
    await until(() => seat.client.bot.game.gameMode === seat.initial.mode, seat.name + ' returns to original mode')
    assert.deepEqual(inventory(seat.client.bot), seat.initial.items)
  }
  console.log('PASS: four-player recovery during aim, flight, lie choice, and live ace replay, then final standings and inventory restoration.')
}

async function finishCard(observer) {
  const messages = observer.client.messages.length
  const turns = observer.client.turns.length
  await send(onTurn(observer), 'concede', /Hole conceded/)
  await until(() => observer.client.turns.length > turns && correctModes(onTurn(observer)), 'opponents get the remaining throw')
  await send(onTurn(observer), 'concede', /Hole conceded/)
  await until(() => observer.client.messages.slice(messages).includes('Round complete!')
    && seats.every(({ client, initial }) => client.bot.game.gameMode === initial.mode), 'rematch completes and restores the party')
}

async function rematchesAndReport() {
  const [leader, guest] = seats
  await send(guest, 'rematch same', /Only the party leader/)
  const initial = leader.client.turns.length
  const summary = await openMenu(leader, 'summary')
  await until(() => summary.slots[20]?.name === 'map' && summary.slots[22]?.name === 'iron_door', 'summary offers a private same-layout rematch')
  const ready = once(leader.client.bot, 'windowOpen', { signal: AbortSignal.timeout(12000) })
  await leader.client.bot.clickWindow(20, 0, 0)
  const [readyWindow] = await ready
  await until(() => leader.client.messages.some(message => message.includes('Rematch queued on the same layout.') && message.includes('Seed 41')),
    'same-layout rematch keeps the original seed')
  await readyAndStart(leader, readyWindow)
  await until(() => leader.client.turns.length > initial && correctModes(onTurn(leader)), 'same-layout rematch starts as Best Shot Doubles', 120000)
  await send(leader, 'status', /Parkland.*Seed 41.*Rematch Fixture/)
  await finishCard(leader)

  const rotated = await openMenu(leader, 'summary')
  await leader.client.bot.clickWindow(22, 0, 0)
  await until(() => rotated.slots[22]?.name === 'oak_door', 'summary can switch visibility')
  const before = leader.client.messages.length
  await leader.client.bot.clickWindow(24, 0, 0)
  await until(() => leader.client.messages.slice(before).some(message => message.includes('Rematch queued on a new layout.')),
    'party queues a new layout')
  const message = leader.client.messages.slice(before).find(line => line.includes('Rematch queued on a new layout.'))
  assert.match(message, /Parkland.*Seed -?\d+.*Rematch Fixture/)
  assert.notEqual(message.match(/Seed (-?\d+)/)[1], '41')
  await send(guest, 'lobby status', /do not have a private lobby/)
  const next = leader.client.turns.length
  await until(() => leader.client.turns.length > next && correctModes(onTurn(leader)), 'public rematch starts after the public countdown', 120000)
  await finishCard(leader)

  const files = leader.client.messages.length
  await send(leader, 'admin diagnostics', /Diagnostics saved to /)
  const report = basename(leader.client.messages.slice(files).find(line => line.startsWith('Diagnostics saved to ')))
  const raw = readFileSync(pathJoin('plugins/NormalDiscGolf/diagnostics', report), 'utf8')
  const data = JSON.parse(raw)
  const original = data.recentCourses.find(course => course.format === 'best-shot' && course.eventCounts.RECONNECTED === 4)
  assert.equal(data.reportVersion, 2)
  assert.equal(original.phase, 'FINISHED')
  assert.equal(original.recipe.seed, '41')
  assert.equal(original.recipe.preset, 'Rematch Fixture')
  assert.equal(original.privateRound, true)
  assert.ok(original.preparationMillis > 0)
  assert.equal(original.eventCounts.STARTED_EARLY, 1)
  assert.deepEqual(original.events.filter(event => event.event === 'DISCONNECTED').map(event => event.stage).sort(),
    ['AIM', 'FLIGHT', 'LIE_CHOICE', 'REPLAY'])
  assert.ok(data.recentCourses.some(course => course.format === 'best-shot' && !course.privateRound && course.recipe.seed !== '41'))
  for (const seat of seats) assert.ok(!raw.includes(seat.name), 'round report omits player names')
  console.log('PASS: private ready check and leader Start Now, same-layout and new-seed rematches, and anonymous diagnostics.')
}

async function main() {
  try {
    await Promise.all(seats.map(join))
    for (const seat of seats) seat.initial = seat.client.original
    await lobbyVisibility()
    await recovery()
    if (process.env.NDG_TEST_REMATCH === '1') await rematchesAndReport()
  } finally {
    for (const seat of seats) seat.client?.bot.quit()
  }
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 })
