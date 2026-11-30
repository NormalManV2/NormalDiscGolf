const assert = require('node:assert/strict')
const { createHash } = require('node:crypto')
const { existsSync, readFileSync, readdirSync } = require('node:fs')
const { once } = require('node:events')
const { basename, join } = require('node:path')
const { command, connect, pause, until } = require('./parkland-41.cjs')

const admin = connect('Diag_Admin')
const guest = connect('Diag_Guest')
const directory = 'plugins/NormalDiscGolf/diagnostics'
const seed = '-9223372036854775501'
const reports = () => existsSync(directory) ? readdirSync(directory).filter(name => name.endsWith('.json')) : []

admin.bot._client.on('add_resource_pack', async pack => {
  try {
    const url = new URL(pack.url)
    assert.equal(url.hostname, '127.0.0.1')
    assert.equal(url.searchParams.get('token'), 'NDG_DIAGNOSTIC_SECRET_URL')
    const response = await fetch(url, { signal: AbortSignal.timeout(5000) })
    assert.equal(response.status, 200)
    admin.packHash = createHash('sha1').update(Buffer.from(await response.arrayBuffer())).digest('hex')
    assert.equal(admin.packHash, pack.hash)
    admin.bot._client.write('resource_pack_receive', { uuid: pack.uuid, result: 3 })
    admin.bot._client.write('resource_pack_receive', { uuid: pack.uuid, result: 0 })
  } catch (error) { admin.error = error.message }
})
guest.bot._client.on('add_resource_pack', pack => {
  guest.bot._client.write('resource_pack_receive', { uuid: pack.uuid, result: 1 })
})

async function report(action) {
  const before = admin.messages.length
  const existing = new Set(reports())
  await action()
  let line
  await until(() => (line = admin.messages.slice(before).find(message => message.startsWith('Diagnostics saved to '))),
    'the admin receives the local report filename')
  const file = basename(line)
  assert.match(file, /^ndg-report-[\d-]+\.json$/)
  assert.ok(!existing.has(file))
  const contents = readFileSync(join(directory, file), 'utf8')
  for (const privateText of ['NDG_DIAGNOSTIC_SECRET_', 'http://', '127.0.0.1', admin.name, guest.name]) {
    assert.ok(!contents.includes(privateText), 'report omits ' + privateText)
  }
  const data = JSON.parse(contents)
  assert.equal(data.reportVersion, 1)
  assert.match(data.pluginVersion, /\d/)
  assert.match(data.serverVersion, /1\.21\.8/)
  assert.equal(data.courseDefaults.fixedSeed, seed)
  assert.equal(data.resourcePack.delivery, 'local-only')
  assert.equal(data.resourcePack.required, false)
  assert.equal(data.resourcePack.sha1, admin.packHash)
  assert.deepEqual(data.resourcePack.clientCounts, { LOADED: 1, DECLINED: 1 })
  assert.ok(data.recentWarningsAndErrors.some(issue => issue.location.includes('#prepareDiagnosticsFixture')
    && issue.exception === 'java.io.IOException'))
  assert.ok(data.recentWarningsAndErrors.some(issue => issue.location.includes('#failPreparation')
    && issue.exception === 'java.lang.IllegalStateException' && issue.frames.length > 0))
  const failure = data.recentCourses.find(course => course.phase === 'PREPARATION_FAILED')
  assert.equal(failure?.recipe.seed, '9223372036854775806')
  assert.equal(failure?.recipe.preset, 'Failure Fixture')
  return data
}

async function main() {
  await until(() => admin.spawned && guest.spawned && admin.packHash, 'two 1.21.8 clients and a downloaded pack', 30000)
  await until(() => admin.messages.includes('Parkland disc models are ready.'), 'the server recorded the pack result')
  await until(() => guest.messages.some(line => line.includes('Enable server resource packs')),
    'the server recorded the guest declining the optional pack')
  const before = reports()
  await command(guest, 'admin diagnostics', /do not have permission/)
  assert.deepEqual(reports(), before, 'a guest cannot create an export')

  await command(guest, 'queue match new desert pilot', /queued for Match Play/)
  const lobby = await report(() => command(admin, 'admin diagnostics'))
  assert.equal(lobby.liveRoundCount, 1)
  const live = lobby.liveRounds[0]
  assert.equal(live.format, 'match')
  assert.equal(live.recipe.seed, seed)
  assert.equal(live.recipe.preset, 'Pilot')
  assert.equal(live.recipe.settings.terrain, 'DESERT')
  assert.equal(live.recipe.settings.fairwayWidth, 18)
  assert.equal(live.recipe.mandatoryRoutesEnabled, false)

  await command(admin, 'queue match', /queued for Match Play/)
  await until(() => admin.bot.game.gameMode === 'adventure' && guest.bot.game.gameMode === 'adventure', 'both players start Match Play', 120000)
  const menuEvent = once(admin.bot, 'windowOpen', { signal: AbortSignal.timeout(10000) })
  await command(admin, 'admin')
  const [settings] = await menuEvent
  await until(() => JSON.stringify(settings.slots[35]?.components).includes('Export Diagnostics'), 'the admin GUI has an export action')
  const active = await report(() => admin.bot.clickWindow(35, 0, 0))
  assert.equal(active.liveRounds[0].phase, 'ACTIVE')
  assert.equal(active.liveRounds[0].round, live.round)
  assert.equal(active.liveRounds[0].currentHole, 1)
  assert.equal(active.liveRounds[0].players, 2)

  await command(guest, 'quit', /forfeited/)
  const after = await report(() => command(admin, 'admin diagnostics'))
  assert.equal(after.liveRoundCount, 0)
  assert.ok(after.recentCourses.some(course => course.round === live.round && course.recipe.seed === seed))
  console.log('PASS: admin-only export, live and failed course recipes, exact 64-bit seeds, anonymous pack outcomes, and sanitized errors.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(async () => {
  admin.bot.quit()
  guest.bot.quit()
  await pause(500)
  process.exit(process.exitCode || 0)
})
