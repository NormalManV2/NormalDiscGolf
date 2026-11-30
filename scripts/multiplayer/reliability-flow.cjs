const assert = require('node:assert/strict')
const { createHash } = require('node:crypto')
const { once } = require('node:events')
const { existsSync, mkdirSync, readFileSync, readdirSync, unlinkSync, writeFileSync } = require('node:fs')
const { join } = require('node:path')
const { command, connect, pause, until } = require('./parkland-41.cjs')

// Use a fresh loopback server with Guard_Admin opped and the resource pack disabled.
// A HIGH-priority listener cancels Guard_Guest's slot 11 Round Picker click and Pro Shop open.
// The HTTPS fixture writes waiting-auto when it holds a scheduled PUT until hold-auto is removed.
const data = 'plugins/NormalDiscGolf'
const profiles = join(data, 'player-profiles')
const remote = process.env.NDG_OFFSITE_TEST_DIR
const hold = join(remote, 'hold-auto')
const waiting = join(remote, 'waiting-auto')
const contents = path => readFileSync(path, 'utf8')
const autoBackups = () => readdirSync(join(data, 'backups')).filter(name => name.startsWith('ndg-auto-'))

function profile(name) {
  const uuid = createHash('md5').update('OfflinePlayer:' + name).digest()
  uuid[6] = (uuid[6] & 0x0f) | 0x30
  uuid[8] = (uuid[8] & 0x3f) | 0x80
  const [, a, b, c, d, e] = uuid.toString('hex').match(/^(\w{8})(\w{4})(\w{4})(\w{4})(\w{12})$/)
  return join(profiles, [a, b, c, d, e].join('-') + '.yml')
}

const malformed = 'schema-version: 8\nrating: [\n'
const future = 'schema-version: 999\nfuture-field: keep-me\n'
const guestName = 'Guard_Guest'
const futureName = 'Guard_Future'
const guestProfile = profile(guestName)
const futureProfile = profile(futureName)
mkdirSync(profiles, { recursive: true })
writeFileSync(guestProfile, malformed)
writeFileSync(futureProfile, future)
const admin = connect('Guard_Admin')
const guest = connect(guestName)
const newer = connect(futureName)

async function open(state, action) {
  const opened = once(state.bot, 'windowOpen', { signal: AbortSignal.timeout(15000) })
  await action()
  return (await opened)[0]
}

async function checkMenus() {
  const [adminMenu, guestMenu] = await Promise.all([admin, guest].map(state => open(state, () => command(state, 'menu'))))
  await until(() => [adminMenu, guestMenu].every(menu => menu.slots[11]?.name === 'emerald'), 'round pickers are ready')
  const lobbies = await open(admin, () => admin.bot.clickWindow(11, 0, 0))
  await until(() => lobbies.slots[48]?.name === 'emerald', 'a normal click opens the course lobbies')
  await guest.bot.clickWindow(11, 0, 0)
  await pause(400)
  assert.equal(guest.bot.currentWindow?.id, guestMenu.id, 'the guard plugin can cancel a round picker action')
  await command(guest, 'shop')
  await pause(400)
  assert.ok(!JSON.stringify(guest.bot.currentWindow?.title ?? '').includes('Pro Shop'), 'the guard can cancel opening the shop')
  const shop = await open(admin, () => command(admin, 'shop'))
  assert.match(JSON.stringify(shop.title), /Pro Shop/)
}

async function checkBackups() {
  await command(admin, 'admin set backups.interval-seconds 2', /Saved backups\.|already set/)
  await command(admin, 'admin set backups.enabled true', /Saved backups\./)
  writeFileSync(hold, '')
  try {
    await command(admin, 'admin apply', /Saved settings are now active/)
    await until(() => existsSync(waiting), 'the remote fixture has paused an automatic upload', 30000)
    await command(admin, 'admin backup status', /operation is in progress/)
    await command(admin, 'admin set backups.enabled false', /Saved backups\./)
    await command(admin, 'admin apply', /Saved settings are now active/)
  } finally {
    unlinkSync(hold)
  }
  await until(() => /Off-server backup verified: ndg-auto-/.test(contents('logs/latest.log')), 'the running upload still verifies')
  await pause(4500)
  const mark = admin.messages.length
  await command(admin, 'admin backup status', /Automatic backups .* Disabled/)
  assert.ok(!admin.messages.slice(mark).some(line => /Next backup due/.test(line)))
  assert.deepEqual(autoBackups(), [contents(waiting)], 'the original ZIP is still the only scheduled backup')
}

async function main() {
  const players = [admin, guest, newer]
  await until(() => players.every(state => state.spawned), 'all clients joined', 60000)
  await until(() => [guest, newer].every(state => state.messages.some(line => /Profile progress is temporary/.test(line))),
    'both protected profiles receive a player-facing notice')
  await checkMenus()
  await command(admin, 'profile rating ' + admin.name + ' 860', /Set rating to 860/)
  await command(admin, 'profile save ' + guestName, /profile is read-only/)
  await command(admin, 'profile rating ' + futureName + ' 900', /profile is read-only/)
  await command(admin, 'profile reload ' + futureName, /Unsupported player profile schema/)
  await command(admin, 'profile reload ' + guestName, /Could not reload profile/)
  guest.bot.quit()
  await until(() => contents('logs/latest.log').includes(guestName + ' lost connection'), 'the protected player disconnects')

  await checkBackups()
  assert.equal(contents(guestProfile), malformed, 'logout and backup preserve the malformed file')
  assert.equal(contents(futureProfile), future, 'admin and backup saves preserve the newer file')
  assert.match(contents(profile(admin.name)), /^  rating: 860$/m)

  writeFileSync(guestProfile, 'disc-shop:\n  credits: 123\n')
  await command(admin, 'profile reload ' + guestName, /Reloaded profile for/)
  await command(admin, 'profile rating ' + guestName + ' 870', /Set rating to 870/)
  const repaired = contents(guestProfile)
  assert.match(repaired, /^  rating: 870$/m)
  assert.match(repaired, /^  credits: 123$/m)
  console.log('PASS: profile files survive logout and backup, reload restores saving, menu cancellation is respected, and disabling a pending schedule lets its upload finish.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(async () => {
  for (const state of [admin, guest, newer]) if (state.bot._client.state === 'play') state.bot.quit()
  await pause(500)
  process.exit(process.exitCode || 0)
})
