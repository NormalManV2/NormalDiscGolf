const assert = require('node:assert/strict')
const { once } = require('node:events')
const { command: sendCommand, connect, inventory, openCourseLobbies, pause, until } = require('./parkland-41.cjs')

const players = ['Switch_A', 'Switch_B', 'Switch_C'].map(connect)
const [alice, bob, casey] = players
const roomId = /^(?:Lobby|Round): (ndg_[a-z_]+_[a-f0-9-]+)$/
const joinMatch = /You have been queued for Match Play\./
const itemText = item => JSON.stringify(item?.components ?? [])
const roomSlot = (window, player) => window.slots.slice(0, 36).findIndex(item => itemText(item).includes(player.name))

async function command(state, text, response) {
  // Leave time for the server's chat spam counter to clear between bot commands.
  const delay = (state.lastCommand ?? 0) + 1050 - Date.now()
  if (delay > 0) await pause(delay)
  state.lastCommand = Date.now()
  await sendCommand(state, text, response)
}

async function lobby(state) {
  const mark = state.messages.length
  await command(state, 'status', roomId)
  return state.messages.slice(mark).find(line => roomId.test(line)).match(roomId)[1]
}

async function browse(state, mode = 13) {
  const opened = once(state.bot, 'windowOpen', { signal: AbortSignal.timeout(15000) })
  await command(state, 'menu')
  const [picker] = await opened
  await until(() => picker.slots[mode], 'round picker loads')
  return openCourseLobbies(state, mode)
}

async function waitForClick(state, window, target, response) {
  await until(() => roomSlot(window, target) >= 0, 'the target is listed in the lobby browser')
  const mark = state.messages.length
  await state.bot.clickWindow(roomSlot(window, target), 0, 0)
  await until(() => state.messages.slice(mark).some(line => response.test(line)), 'the click returns a queue result')
}

async function main() {
  await until(() => players.every(state => state.spawned), 'three players connect', 45000)
  // The first membership must already exist before a later New Lobby request is handled.
  await command(alice, 'queue match', joinMatch)
  await command(bob, 'queue match new', joinMatch)
  const aliceLobby = await lobby(alice), bobLobby = await lobby(bob)
  assert.notEqual(aliceLobby, bobLobby, 'Quick Join and New Lobby are independent')

  const browser = await browse(alice)
  await until(() => roomSlot(browser, alice) >= 0 && roomSlot(browser, bob) >= 0, 'both rooms are listed')
  assert.match(itemText(browser.slots[roomSlot(browser, alice)]), /Your current lobby/)
  assert.doesNotMatch(itemText(browser.slots[roomSlot(browser, bob)]), /Your current lobby/)
  await waitForClick(alice, browser, alice, /already queued/)
  assert.equal(alice.bot.currentWindow, browser, 'reselecting the existing lobby keeps the menu open')
  await command(alice, 'queue match missing-room', /That lobby has already started or closed/)
  assert.equal(await lobby(alice), aliceLobby)

  await command(alice, 'leave', /You left the disc golf queue/)
  await command(alice, 'party invite ' + casey.name, /Party invite sent/)
  await command(casey, 'party accept', /joined the party/)
  await command(alice, 'queue doubles new', /Your party has been queued for Doubles/)
  const doublesLobby = await lobby(alice)
  assert.equal(await lobby(casey), doublesLobby)
  const matchBrowser = await browse(alice)
  await waitForClick(alice, matchBrowser, bob, /No queued round has enough space/)
  assert.equal(alice.bot.currentWindow, matchBrowser, 'a rejected join keeps the browser open')
  assert.equal(await lobby(alice), doublesLobby, 'party leader keeps the old room when the target cannot fit both players')
  assert.equal(await lobby(casey), doublesLobby, 'the teammate keeps their spot too')
  const doublesBrowser = await browse(bob, 15)
  await until(() => roomSlot(doublesBrowser, alice) === roomSlot(doublesBrowser, casey) && roomSlot(doublesBrowser, alice) >= 0,
    'both party members appear together in the old roster')

  await browse(alice, 15)
  const queued = alice.messages.length
  await alice.bot.clickWindow(49, 0, 0)
  await until(() => alice.messages.slice(queued).includes('Your party has been queued for Doubles.'), 'New Lobby moves the whole party')
  await until(() => !alice.bot.currentWindow, 'a confirmed switch closes the browser')
  const together = await lobby(alice)
  assert.ok(![aliceLobby, bobLobby, doublesLobby].includes(together))
  assert.equal(await lobby(casey), together)
  assert.equal(await lobby(bob), bobLobby)
  await until(() => roomSlot(doublesBrowser, alice) === roomSlot(doublesBrowser, casey) && roomSlot(doublesBrowser, alice) >= 0
    && doublesBrowser.slots.slice(0, 36).filter(item => itemText(item).includes('queued')).length === 1,
    'one roster lists both players in the replacement Doubles lobby')
  assert.match(itemText(doublesBrowser.slots[roomSlot(doublesBrowser, alice)]), /2 \/ \d+ queued/)

  await command(alice, 'queue match new', /Your party has been queued for Match Play/)
  await until(() => roomSlot(doublesBrowser, alice) === -1 && roomSlot(doublesBrowser, casey) === -1,
    'both members disappear from the Doubles roster')
  const observer = await browse(bob)
  await command(bob, 'queue doubles', /You have been queued for Doubles/)
  assert.match(await lobby(bob), /^ndg_doubles_/)
  await until(() => roomSlot(observer, bob) === -1, 'switching modes removes the old room from the open browser')
  await command(bob, 'leave', /You left the disc golf queue/)
  await command(bob, 'status', /not in a round or queue/)

  await until(() => [alice, casey].every(state => state.messages.some(line => line.startsWith('Match Play:'))
    && state.bot.game.gameMode === 'adventure'), 'only the moved party starts Match Play', 120000)
  assert.equal(bob.bot.game.gameMode, bob.original.mode)
  await command(casey, 'quit', /You forfeited the round/)
  await until(() => players.every(state => state.bot.game.gameMode === state.original.mode
    && JSON.stringify(inventory(state.bot)) === JSON.stringify(state.original.items)), 'inventories and modes restored')
  console.log('PASS: distinct lobbies, intact spots after a failed switch, party transfer, live rosters, and Match Play handoff.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(async () => {
  for (const state of players) state.bot.quit()
  await pause(650)
  process.exit(process.exitCode || 0)
})
