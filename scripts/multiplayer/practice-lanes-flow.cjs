const assert = require('node:assert/strict')
const { once } = require('node:events')
const { readFileSync, writeFileSync } = require('node:fs')
const { Vec3 } = require('vec3')
const { basketShot, command, connect, inventory, pause, shortShot, until } = require('./parkland-41.cjs')

const shopRange = process.argv.includes('--shop-range')
const players = (shopRange ? ['Range_A', 'Range_B'] : ['Lane_A', 'Lane_B']).map(connect)
const [a, b] = players
const queued = /You are queued for Match Play|Your round is preparing/
const queuedDoubles = /You are queued for Best Shot Doubles|Your round is preparing/
const colors = [0x62ddec, 0xffbe55]
const report = 'practice-lanes-test.json'
for (const state of players) {
  state.traces = new Map(colors.map(color => [color, []]))
  state.cameraTargets = []
  state.bot._client.on('camera', packet => state.cameraTargets.push(packet.cameraId))
  state.bot._client.on('world_particles', packet => {
    if (packet.particle.type !== 'dust') return
    const points = state.traces.get(packet.particle.data.color & 0xffffff)
    if (points) points.push(new Vec3(packet.x, packet.y, packet.z))
  })
}

function origin(yaml) {
  return [...yaml.matchAll(/^[xyz]: (-?\d+)$/gm)].map(match => Number(match[1]))
}

function readSite() {
  const yaml = readFileSync('plugins/NormalDiscGolf/clubhouse-site.yml', 'utf8')
  const base = origin(yaml)
  assert.deepEqual(base, origin(readFileSync('legacy-clubhouse-site.yml', 'utf8')), 'upgrade keeps the original clubhouse')
  const lanes = Object.fromEntries(['drive', 'gap'].map(id => {
    const match = yaml.match(new RegExp('^  ' + id + ':\\r?\\n    x: (-?\\d+)\\r?\\n    y: (-?\\d+)\\r?\\n    z: (-?\\d+)\\r?\\n    built: true$', 'm'))
    assert.ok(match, id + ' was saved')
    return [id, match.slice(1).map(Number)]
  }))
  return { base, ...lanes }
}

async function open(state, action) {
  const opened = once(state.bot, 'windowOpen', { signal: AbortSignal.timeout(15000) })
  await action()
  return (await opened)[0]
}

async function startTrial(state, tee, disc, blocks, fromMenu = false) {
  const window = await open(state, () => command(state, fromMenu ? 'practice' : 'practice tee ' + tee))
  await until(() => window.slots[10] && window.slots[40]?.name === 'compass' && window.slots[41]?.name === 'spruce_sapling',
    'both long lanes and the loaner catalog appear')
  if (fromMenu) {
    await state.bot.clickWindow(tee === 'drive' ? 40 : 41, 0, 0)
    await until(() => JSON.stringify(window.slots[4]?.components).includes(blocks + ' blocks to basket'), 'menu selects the lane')
  }
  const mark = state.messages.length
  await state.bot.clickWindow(disc, 0, 0)
  await until(() => state.messages.slice(mark).some(line => line.endsWith(' from ' + blocks + ' blocks.')), 'the loaner trial starts')
  await until(() => !state.bot.currentWindow, 'the menu closes for play')
}

async function resolve(state, shot, prefix = 'Throw Power:', follow = prefix !== 'Putt Power:') {
  const { bot } = state
  await bot.lookAt(shot.aim, true)
  const mark = state.messages.length
  const tee = bot.entity.position.clone()
  const mode = bot.game.gameMode
  const cameraMark = state.cameraTargets.length
  const other = state === a ? b : a
  const otherCameraMark = other.cameraTargets.length
  let locked = false, released = false
  const meter = bar => {
    const title = String(bar.title)
    if (!locked && title.startsWith(prefix) && Math.round(bar.health * 100) === shot.power) {
      locked = true
      bot.swingArm('right')
    } else if (locked && !released && title.startsWith('Release Timing:') && Math.abs(bar.health - .5) < .02) {
      released = true
      bot.swingArm('right')
    }
  }
  bot.on('bossBarUpdated', meter)
  try {
    await until(() => state.messages.slice(mark).some(line => line.startsWith('Throw result • ')), 'the practice shot resolves', 24000)
  } catch (failure) {
    throw Error(`${state.name} ${prefix} ${shot.power}% (locked=${locked}, released=${released})\n`
      + state.messages.slice(mark).join('\n') + '\n' + Object.values(bot.bossBars).map(bar => String(bar.title)).join('\n'),
    { cause: failure })
  } finally {
    bot.off('bossBarUpdated', meter)
  }
  const messages = state.messages.slice(mark)
  assert.ok(messages.includes('Practice disc released.'))
  assert.ok(!messages.some(line => /^(Skill XP|Round reward):/.test(line)))
  const cameraTargets = state.cameraTargets.slice(cameraMark)
  assert.equal(cameraTargets.some(id => id !== bot.entity.id), follow, 'only enabled range throws follow the disc')
  assert.equal(other.cameraTargets.length, otherCameraMark, 'the other player stays in their own view')
  if (follow) assert.equal(cameraTargets.at(-1), bot.entity.id, 'the camera returns to the thrower')
  await until(() => bot.game.gameMode === mode && bot.entity.position.distanceTo(tee) < .05,
    'practice restores the mode and tee position')
  return messages.find(line => line.startsWith('Throw result • '))
}

async function compare(state, other, fromMenu = false) {
  for (const player of [state, other]) for (const points of player.traces.values()) points.length = 0
  const mark = state.messages.length
  if (fromMenu) {
    const menu = await open(state, () => command(state, 'practice'))
    await until(() => menu.slots[49]?.name === 'spyglass', 'menu offers path comparison')
    await state.bot.clickWindow(49, 0, 0)
  } else await command(state, 'practice compare')
  await until(() => colors.every(color => state.traces.get(color).length >= 4), 'only the owner receives two colored paths')
  assert.ok(colors.every(color => other.traces.get(color).length === 0), 'path colors are private')
  assert.ok(state.messages.slice(mark).some(line => /^Earlier path · .* · [\d.]+ blocks$/.test(line)))
  assert.ok(state.messages.slice(mark).some(line => /^Latest path · .* · [\d.]+ blocks$/.test(line)))
  return state.messages.slice(mark)
}

const teeAt = lane => new Vec3(...lane).offset(.5, 1, 4.5)
const onTee = (state, tee) => state.bot.entity.position.distanceTo(tee) < .05
const aim = (state, power, pitch, x, z) => shortShot(state.bot, power, pitch, state.bot.entity.position.offset(x, 0, z))

async function checkShopRange(drive, gap) {
  const bot = a.bot
  await command(a, 'queue match', /queued for Match Play/)
  const shop = await open(a, () => command(a, 'shop'))
  await until(() => shop.slots[29]?.name === 'fire_charge', 'the Tailwind offer appears')
  const originalBalance = JSON.stringify(shop.slots[49]?.components)
  await bot.clickWindow(29, 0, 0)
  await until(() => shop.slots[34]?.name === 'compass', 'Try on the Range appears on the listing')
  const range = await open(a, () => bot.clickWindow(34, 0, 0))
  await until(() => range.slots[22]?.name === 'fire_charge' && range.slots[24]?.name === 'spruce_sapling', 'the offer and both lanes appear')
  assert.match(JSON.stringify(range.title), /Try on the Range/)
  assert.equal(range.slots[49]?.name, 'gray_dye')
  await bot.clickWindow(22, 0, 0)
  await until(() => a.messages.includes('Trying Tailwind from 96 blocks.') && onTee(a, drive), 'the shop loaner starts from the driving tee')
  await resolve(a, aim(a, 55, .10, 0, 12))
  await command(a, 'practice compare', /Throw both the shop disc and a different disc/)

  const preparedHeading = bot.entity.yaw
  const switcher = await open(a, () => command(a, 'practice'))
  await until(() => switcher.slots[38]?.name === 'fire_charge', 'the packed starter driver appears')
  await bot.clickWindow(38, 0, 0)
  await until(() => a.messages.includes('Trying Starter Driver from 96 blocks.') && onTee(a, drive), 'the bag disc uses the identical tee')
  assert.ok(Math.cos(bot.entity.yaw - preparedHeading) > .9998, 'switching at the same tee keeps the aim')
  await resolve(a, aim(a, 55, .10, 0, 12))
  await command(a, 'practice repeat', /Practice meter started for Starter Driver/)
  await command(a, 'camera off', /Disc camera: off for practice range throws/)
  await resolve(a, aim(a, 45, .07, 0, 12), 'Throw Power:', false)
  await command(a, 'camera on', /Disc camera: on for practice range throws/)

  await startTrial(b, 'drive', 28, 96)
  await command(b, 'shot cancel', /Aim cancelled/)
  const comparison = await open(a, () => command(a, 'practice'))
  await until(() => comparison.slots[49]?.name === 'spyglass', 'the pair survives repeating the bag shot')
  const start = a.messages.length
  await bot.clickWindow(49, 0, 0)
  await until(() => colors.every(color => a.traces.get(color).length >= 4), 'the two private paths are drawn')
  assert.ok(colors.every(color => b.traces.get(color).length === 0), 'the other player at the range does not see the paths')
  assert.ok(a.messages.slice(start).some(line => /^Shop path · Tailwind · .* · (basket|[\d.]+ blocks from the basket)$/.test(line)))
  assert.ok(a.messages.slice(start).some(line => /^Bag path · Starter Driver · .* · (basket|[\d.]+ blocks from the basket)$/.test(line)))

  await open(a, () => command(a, 'practice'))
  const listing = await open(a, () => bot.clickWindow(45, 0, 0))
  await until(() => listing.slots[34]?.name === 'compass' && listing.slots[22]?.name === 'fire_charge', 'returns directly to the same offer')
  assert.match(JSON.stringify(listing.slots[22].components), /Tailwind/)
  assert.equal(JSON.stringify(listing.slots[49]?.components), originalBalance)
  const resumed = await open(a, () => bot.clickWindow(34, 0, 0))
  await until(() => resumed.slots[49]?.name === 'spyglass', 'returning from the offer restores the comparison')
  await bot.clickWindow(24, 0, 0)
  await until(() => resumed.slots[49]?.name === 'gray_dye', 'the Gap has its own comparison')
  await bot.clickWindow(22, 0, 0)
  await until(() => a.messages.includes('Trying Tailwind from 44 blocks.') && onTee(a, gap), 'the same loaner starts from the Wooded Gap')
  await resolve(a, aim(a, 55, 0, 0, 14))
  await command(a, 'practice compare', /Throw both the shop disc and a different disc/)
  await command(a, 'shop pack tailwind', /Unlock Tailwind first/)
  await command(a, 'status', queued)
  assert.deepEqual(inventory(bot), a.original.items)

  await command(a, 'practice repeat', /Practice meter started for Tailwind/)
  await command(b, 'queue match', /queued for Match Play/)
  await until(() => players.every(state => state.messages.some(line => line.startsWith('Match Play:'))
    && state.bot.game.gameMode === 'adventure'), 'the queue starts Match Play during a range trial', 120000)
  await command(a, 'practice leave', /Choose a trial disc/)
  assert.ok(!JSON.stringify(bot.inventory.items().map(item => item.components)).includes('Tailwind'), 'the loaner never enters the round kit')
  await command(b, 'quit', /forfeited/)
  await until(() => players.every(state => state.bot.game.gameMode === state.original.mode), 'both players return from the match')
  console.log('PASS: shop loaner and bag disc shared a tee, comparison survived retries, exact offer reopened, changing lanes reset the pair, and the queue started without the loaner.')
}

async function main() {
  await until(() => players.every(state => state.spawned), 'both 1.21.8 players connect', 45000)
  const site = readSite()
  const drive = teeAt(site.drive), gap = teeAt(site.gap)
  if (shopRange) {
    await checkShopRange(drive, gap)
    return
  }
  if (process.argv.includes('--after-restart')) {
    assert.deepEqual(site, JSON.parse(readFileSync(report, 'utf8')))
    await startTrial(a, 'gap', 19, 44)
    assert.ok(onTee(a, gap))
    await until(() => a.bot.blockAt(new Vec3(...site.gap).offset(-3, 2, 18))?.name === 'spruce_log',
      'the client receives the preserved gap trees')
    await command(a, 'practice compare', /Complete two practice throws/)
    console.log('PASS: Paper reused both lane sites after restart and cleared the old practice session.')
    return
  }

  await startTrial(b, '8', 10, 8)
  const basket = new Vec3(...site.base).offset(.5, 1.9, 20.5)
  const putt = await basketShot(b.bot, 'putting', basket)
  assert.ok(putt)
  assert.match(await resolve(b, putt, 'Putt Power:'), /Basket • Play again from the tee/)
  await command(b, 'practice leave', /Practice ended/)

  await command(a, 'queue match', /queued for Match Play/)
  await command(b, 'queue best-shot', /queued for Best Shot Doubles/)
  await command(a, 'status', queued)
  await command(b, 'status', queuedDoubles)
  await startTrial(a, 'drive', 28, 96, true)
  await startTrial(b, 'drive', 28, 96)
  await command(b, 'shot cancel', /Aim cancelled/)
  assert.ok(players.every(state => onTee(state, drive)))
  await until(() => a.bot.blockAt(new Vec3(...site.drive).offset(8, 0, 28))?.name === 'white_concrete',
    'the client receives the driving distance marker')
  await command(a, 'practice compare', /Complete two practice throws/)
  assert.match(await resolve(a, aim(a, 65, .10, 0, 12)), /^Throw result • Clean release/)
  await startTrial(a, 'drive', 19, 96, true)
  assert.ok(onTee(a, drive), 'changing discs on this lane uses the same tee')
  await resolve(a, aim(a, 45, .03, 0, 12))
  const driveComparison = await compare(a, b, true)
  assert.ok(driveComparison.some(line => line.startsWith('Earlier path · Starter Driver')))
  assert.ok(driveComparison.some(line => line.startsWith('Latest path · Starter Midrange')))
  await command(b, 'practice compare', /Complete two practice throws/)
  await command(a, 'status', queued)
  await command(b, 'status', queuedDoubles)

  await command(a, 'practice tee gap', /from 44 blocks/)
  assert.ok(onTee(a, gap))
  const trees = new Vec3(...site.gap)
  await until(() => a.bot.blockAt(trees.offset(-3, 2, 18))?.name === 'spruce_log', 'the client receives the gap trees')
  assert.equal(a.bot.blockAt(trees.offset(0, 2, 18))?.name, 'air')
  assert.equal(a.bot.blockAt(trees.offset(0, 5, 18))?.name, 'spruce_leaves')
  await command(a, 'practice compare', /Complete two practice throws/)
  await resolve(a, aim(a, 55, 0, 0, 14))
  await command(a, 'practice repeat', /Practice meter started/)
  assert.ok(onTee(a, gap), 'repeat returns to the identical lie')
  await resolve(a, aim(a, 55, 0, 3, 14))
  await compare(a, b)
  const [older, newer] = colors.map(color => a.traces.get(color).at(-1))
  assert.ok(older.distanceTo(newer) > 3, 'the recorded open and obstructed shots take different paths')
  await command(a, 'status', queued)
  assert.ok(players.every(state => JSON.stringify(inventory(state.bot)) === JSON.stringify(state.original.items)))

  await command(a, 'practice repeat', /Practice meter started/)
  await command(b, 'leave', /left the disc golf queue/)
  await command(b, 'queue match', /queued for Match Play/)
  await until(() => players.every(state => state.messages.some(line => line.startsWith('Match Play:'))
    && state.bot.game.gameMode === 'adventure'), 'both queued players enter Match Play', 120000)
  await command(a, 'practice leave', /Choose a trial disc/)
  assert.ok(!Object.values(a.bot.bossBars).some(bar => String(bar.title).startsWith('Throw Power:')))
  await command(b, 'quit', /forfeited/)
  await until(() => players.every(state => state.bot.game.gameMode === state.original.mode), 'the round returns both players to the lobby')
  writeFileSync(report, JSON.stringify(site))
  console.log('PASS: migrated clubhouse, both lane layouts, repeated shots, private colored paths, and queue handoff.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(async () => {
  for (const state of players) state.bot.quit()
  await pause(650)
  process.exit(process.exitCode || 0)
})
