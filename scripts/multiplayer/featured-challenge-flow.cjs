const assert = require('node:assert/strict')
const { once } = require('node:events')
const { readdirSync } = require('node:fs')
const { join } = require('node:path')
const { isDeepStrictEqual } = require('node:util')
const { basket, basketShot, command, connect, inventory, pause, release, shortShot, until } = require('./parkland-41.cjs')

const players = ['Featured_Host', 'Featured_Guest'].map(connect)
const [host, guest] = players
const afterRestart = process.argv.includes('--after-restart')
const archiveWeek = process.env.NDG_TEST_ARCHIVE_WEEK
const challenge = 'featured challenge'
const checkText = item => JSON.stringify(item?.components ?? [])
const liveGhostPoints = new Map(players.map(state => [state, 0]))
for (const state of players) {
  state.bot._client.on('world_particles', packet => {
    if (packet.particle.type === 'dust' && (packet.particle.data.color & 0xffffff) === 0xa88bff)
      liveGhostPoints.set(state, liveGhostPoints.get(state) + 1)
  })
}

async function open(state, action) {
  const result = once(state.bot, 'windowOpen', { signal: AbortSignal.timeout(15000) })
  await action()
  return (await result)[0]
}

async function boardFromLibrary() {
  const library = await open(host, () => command(host, 'library'))
  await until(() => checkText(library.slots[46]).includes('Featured Challenge'), 'Library links to the challenge')
  const board = await open(host, () => host.bot.clickWindow(46, 0, 0))
  await until(() => checkText(board.slots[46]).includes('Play Featured Challenge'), 'challenge board has its own queue button')
  const header = checkText(board.slots[4])
  for (const label of ['Parkland', 'Seed 41', 'Week of', 'Next layout']) assert.ok(header.includes(label))
  assert.match(checkText(board.slots[49]), /Your Weekly Best/)
  return board
}

async function start(action, featured) {
  const turns = host.turns.length
  const marks = players.map(state => state.messages.length)
  await action()
  await until(() => host.turns.length > turns && players.every(state => state.bot.game.gameMode === 'adventure'),
    'both players reached the same tee', 120000)
  for (const state of players) {
    await command(state, 'status', /^Parkland.*Seed 41/)
    if (featured) assert.ok(state.messages.slice(marks[players.indexOf(state)]).some(line =>
      line.startsWith('Featured Challenge') && line.includes('Week of ')))
    await command(state, 'shot timing on', /timing on/)
  }
  return marks
}

async function play(marks, { hostMisses = false, guestConcedes = false } = {}) {
  const finished = new Set()
  while (finished.size < players.length) {
    const active = () => players.find(state => state.name === host.turns.at(-1) && !finished.has(state))
    await until(active, 'an unfinished player gets the turn')
    const state = active()
    const turn = host.turns.length
    await command(state, 'lie')
    await pause(250)
    if (state === guest && guestConcedes) {
      await command(state, 'concede', /^Hole conceded:/)
      finished.add(state)
    } else {
      const miss = state === host && hostMisses
      const shot = miss ? shortShot(state.bot, 20, -1.48, basket) : await basketShot(state.bot, 'driver', basket)
      assert.ok(shot, 'the fixed layout has a scoring line')
      const first = state.messages.length
      await release(state, shot)
      if (miss) {
        hostMisses = false
      } else {
        await until(() => state.messages.slice(first).some(line => line.startsWith(state.name + ' completed hole 1!')),
          state.name + ' holes out')
        finished.add(state)
      }
    }
    await until(() => host.turns.length > turn || finished.size === players.length, 'the turn advances')
  }
  await until(() => players.every((state, index) => state.messages.slice(marks[index]).includes('Round complete!')
    && state.bot.game.gameMode === state.original.mode), 'both players finish and return to the lobby')
  await until(() => players.every(state => isDeepStrictEqual(inventory(state.bot), state.original.items)),
    'both clients receive their restored inventories')
}

async function assertStandings(expected) {
  const start = guest.messages.length
  await command(guest, challenge + ' records', /^Featured Challenge.*Week of/)
  await until(() => expected.every(line => guest.messages.slice(start).includes(line)), 'weekly leaderboard has the expected places')
}

async function assertSummary(state, weekly, personal) {
  const summary = await open(state, () => command(state, 'summary'))
  await until(() => checkText(summary.slots[23]).includes(personal), state.name + ' sees their personal best outcome')
  assert.match(checkText(summary.slots[4]), /Featured Challenge.*Parkland/)
  const placement = checkText(summary.slots[21])
  assert.match(placement, /Weekly Placement/)
  assert.match(placement, /Week of \d{4}-\d{2}-\d{2} UTC/)
  assert.ok(placement.includes(weekly), state.name + ' sees their weekly result')
  assert.match(checkText(summary.slots[29]), /View Challenge Leaderboard/)
  assert.match(checkText(summary.slots[35]), /Retry Featured Challenge/)
  return summary
}

async function verifyArchive() {
  const current = await boardFromLibrary()
  assert.match(checkText(current.slots[49]), /Your Weekly Best/)
  assert.match(checkText(current.slots[49]), /-1 \(2 strokes\)/)
  assert.match(checkText(current.slots[51]), /Your Challenge Best/)
  assert.match(checkText(current.slots[51]), /-2 \(1 stroke\)/)
  assert.match(checkText(current.slots[51]), /Personal ghost ready/)
  const archive = await open(host, () => host.bot.clickWindow(47, 0, 0))
  await until(() => checkText(archive.slots[9]).includes(archiveWeek), 'the archive lists the completed week')
  const archived = await open(host, () => host.bot.clickWindow(9, 0, 0))
  await until(() => checkText(archived.slots[4]).includes('Week ended'), 'the archived leaderboard opens')
  assert.match(checkText(archived.slots[4]), new RegExp(archiveWeek))
  assert.match(checkText(archived.slots[9]), /1\. Featured_Host/)
  assert.match(checkText(archived.slots[10]), /2\. Featured_Guest/)
  assert.ok(!archived.slots[46], 'an archived result cannot be queued')
  const mark = host.messages.length
  await host.bot.clickWindow(53, 0, 0)
  await until(() => host.messages.slice(mark).includes('1. Featured_Host - -2 (1 stroke)')
    && host.messages.slice(mark).includes('2. Featured_Guest - -1 (2 strokes)')
    && host.messages.slice(mark).some(line => line.includes('Week of ' + archiveWeek)), 'the archive has its own chat standings')
  await command(guest, challenge + ' archive 2026-11-30-invalid', /^Enter the Monday date/)
  console.log('PASS: archived weeks, previous standings in the menu and chat, and the current layout ghost status.')
}

async function main() {
  await until(() => players.every(state => state.spawned), 'both clients connect', 30000)
  if (archiveWeek) {
    await verifyArchive()
    return
  }
  await command(host, 'party invite ' + guest.name, /Party invite sent/)
  await command(guest, 'party accept', /joined the party/)
  if (!afterRestart) {
    await command(host, challenge + ' records', /^No Featured Challenge yet/)
    await play(await start(() => command(host, 'queue ffa new parkland library-line', /queued for FFA/), false))
    const summary = await open(host, () => command(host, 'summary'))
    await until(() => checkText(summary.slots[33]).includes('Save Course'), 'round summary offers the layout')
    await host.bot.clickWindow(33, 0, 0)
    await until(() => checkText(summary.slots[33]).includes('Course Saved'), 'layout is saved')
    const root = join('plugins', 'NormalDiscGolf', 'course-library')
    const owner = readdirSync(root).find(name => /^[a-f0-9-]{36}$/.test(name))
    const id = readdirSync(join(root, owner))[0].replace(/\.yml$/, '')
    const share = /^Share code for .*: ([A-HJ-NP-Z2-9]{7})$/
    await command(host, 'library share ' + id, share)
    const code = host.messages.find(line => share.test(line)).match(share)[1]
    await command(guest, 'featured pin ' + code, /do not have permission/)
    await command(host, 'featured pin ' + code, /^Course pinned/)
    await command(host, challenge + ' play 2000-01-03', /^The Featured Challenge rotated/)
    await command(guest, challenge + ' play', /^Only the party leader/)
    const board = await boardFromLibrary()
    assert.match(checkText(board.slots[22]), /No completed cards yet/)
    const first = await start(() => host.bot.clickWindow(46, 0, 0), true)
    await play(first, { hostMisses: true })
    assert.ok(players.every((state, index) => state.messages.slice(first[index]).some(line =>
      line.startsWith('Challenge ghost saved.'))))
    await assertStandings(['1. ' + guest.name + ' - -2 (1 stroke)', '2. ' + host.name + ' - -1 (2 strokes)'])
    await assertSummary(guest, 'Weekly place 1 of 2 • -2 (1 stroke) • New weekly best', 'New personal best • -2 (1 stroke)')
    await assertSummary(host, 'Weekly place 2 of 2 • -1 (2 strokes) • New weekly best', 'New personal best • -1 (2 strokes)')
    const leaderboard = await open(host, () => host.bot.clickWindow(29, 0, 0))
    await until(() => checkText(leaderboard.slots[10]).includes('2. Featured_Host'), 'summary opens the weekly leaderboard')
    await command(host, 'library records ' + id, /^Hole out on every hole in a saved-layout stroke round/)
    await open(host, () => command(host, 'summary'))
    await until(() => checkText(host.bot.currentWindow?.slots[35]).includes('Retry Featured Challenge'), 'retry button is ready')
    const retried = await start(() => host.bot.clickWindow(35, 0, 0), true)
    await play(retried, { hostMisses: true, guestConcedes: true })
    await assertSummary(host, 'Previous weekly best kept', 'Matched your personal best • -1 (2 strokes)')
    await assertSummary(guest, 'Card not posted. Hole out on every hole.', 'Personal best • -2 (1 stroke)')
    const chat = guest.messages.length
    await guest.bot.clickWindow(31, 0, 0)
    await until(() => ['Card not posted. Hole out on every hole.', 'Personal best • -2 (1 stroke)']
      .every(line => guest.messages.slice(chat).includes(line)), 'Show in Chat has the same results')
    console.log('PASS: Pinned layout, weekly standings, personal ghosts, and summary navigation, including party retry and concessions.')
    return
  }

  await assertStandings(['1. ' + guest.name + ' - -2 (1 stroke)', '2. ' + host.name + ' - -1 (2 strokes)'])
  await boardFromLibrary()
  const retry = await start(() => host.bot.clickWindow(46, 0, 0), true)
  for (const state of players) await until(() => state.messages.some(line => line.startsWith('Your Challenge ghost is ready.')),
    state.name + ' loads their own ghost')
  const scorecard = await open(host, () => command(host, 'score'))
  await until(() => checkText(scorecard.slots[53]).includes('Compare Challenge Ghost'), 'scorecard offers ghost comparison')
  assert.match(checkText(scorecard.slots[9]), /Ghost target: 2 strokes/)
  await host.bot.clickWindow(47, 0, 0)
  await until(() => liveGhostPoints.get(host) >= 4, 'the personal trajectory plays back')
  assert.equal(liveGhostPoints.get(guest), 0, 'ghost playback is private')
  await command(host, challenge + ' ghost off', /^Challenge ghost paths are off\.$/)
  await play(retry, { guestConcedes: true })
  assert.ok(guest.messages.slice(retry[1]).includes('Hole out on every hole to post a challenge record.'))
  await assertStandings(['1. ' + host.name + ' - -2 (1 stroke)', '1. ' + guest.name + ' - -2 (1 stroke)'])
  await assertSummary(host, 'Weekly place 1 of 2 • -2 (1 stroke) • New weekly best', 'New personal best • -2 (1 stroke)')
  console.log('PASS: Restart preserves the layout, standings and private ghosts. The summary reflects tied first place.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(async () => {
  for (const state of players) state.bot.quit()
  await pause(650)
  process.exit(process.exitCode || 0)
})
