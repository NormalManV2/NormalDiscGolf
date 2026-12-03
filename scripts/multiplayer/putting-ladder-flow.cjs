const assert = require('node:assert/strict')
const { once } = require('node:events')
const { readFileSync } = require('node:fs')
const { Vec3 } = require('vec3')
const { basketShot, command, connect, pause, shortShot, until } = require('./parkland-41.cjs')

const prefix = process.env.NDG_LADDER_TEST_PREFIX || 'Ladder_'
const [player, partner] = ['A', 'B'].map(suffix => connect(prefix + suffix))
const itemText = item => JSON.stringify(item?.components ?? [])
const scoreSlots = [10, 11, 13, 14, 16, 17]
const distances = [4, 4, 8, 8, 12, 12]

async function open(action, title) {
  const pending = once(player.bot, 'windowOpen', { signal: AbortSignal.timeout(15000) })
  await action()
  const [menu] = await pending
  assert.match(JSON.stringify(menu.title), title)
  await until(() => menu.slots[4], 'menu renders its header')
  return menu
}

async function start(menu) {
  const mark = player.messages.length
  await player.bot.clickWindow(29, 0, 0)
  await until(() => player.messages.slice(mark).some(line => line.startsWith('Putting Ladder started.')),
    'a new ladder starts')
  await until(() => !player.bot.currentWindow, 'play closes the scorecard')
}

async function putt(target, distance, goal) {
  const { bot } = player
  await until(() => Math.abs(bot.entity.position.z - (target.z - distance)) < .05, `player moves to the ${distance}-block tee`)
  const shot = goal ? await basketShot(bot, 'putting', target)
    : shortShot(bot, 25, -.3, bot.entity.position.offset(0, 0, -8))
  assert.ok(shot, `a scoring line exists from ${distance} blocks`)
  await bot.lookAt(shot.aim, true)
  const before = player.messages.length
  let locked = false, released = false
  const click = bar => {
    const title = String(bar.title)
    if (!locked && title.startsWith('Putt Power:') && Math.round(bar.health * 100) === shot.power) {
      locked = true
      bot.swingArm('right')
    } else if (locked && !released && title.startsWith('Release Timing:') && Math.abs(bar.health - .5) < .02) {
      released = true
      bot.swingArm('right')
    }
  }
  bot.on('bossBarUpdated', click)
  try {
    await until(() => player.messages.slice(before).some(line => /^Putting Ladder (?:•|complete)/.test(line)),
      'the putt advances the ladder', 25000)
  } finally {
    bot.off('bossBarUpdated', click)
  }
  const messages = player.messages.slice(before)
  assert.equal(messages.some(line => /^Throw result .* • Basket •/.test(line)), goal)
  assert.ok(!messages.some(line => /^(Skill XP|Round reward):/.test(line)))
  return messages
}

async function playCard(menu, target, card) {
  let baskets = 0
  const scorecard = once(player.bot, 'windowOpen', { signal: AbortSignal.timeout(150000) })
  await start(menu)
  for (let i = 0; i < distances.length; i++) {
    const messages = await putt(target, distances[i], card[i])
    if (card[i]) baskets++
    if (i < distances.length - 1) {
      assert.ok(messages.includes(`Putting Ladder • ${baskets}/${i + 1} baskets • Next: ${distances[i + 1]} blocks`))
      await command(player, 'practice repeat', /Practice meter started for Starter Putter/)
    } else assert.ok(messages.includes(`Putting Ladder complete • ${baskets}/6 baskets`))
  }
  const [summary] = await scorecard
  assert.match(JSON.stringify(summary.title), /Putting Ladder/)
  for (const [i, slot] of scoreSlots.entries()) {
    const dye = card[i] ? 'lime_dye' : 'red_dye'
    await until(() => summary.slots[slot]?.name === dye, `putt ${i + 1} uses ${dye}`)
    assert.match(itemText(summary.slots[slot]), new RegExp('From ' + distances[i] + ' blocks'))
  }
  return summary
}

async function main() {
  await until(() => player.spawned && partner.spawned, 'two local players join', 45000)
  const path = 'plugins/NormalDiscGolf/clubhouse-site.yml'
  const site = [...readFileSync(path, 'utf8').matchAll(/^[xyz]: (-?\d+)$/gm)].map(match => Number(match[1]))
  assert.equal(site.length, 3)
  const target = new Vec3(...site).offset(.5, 1.9, 20.5)

  if (process.argv.includes('--after-restart')) {
    const menu = await open(() => command(player, 'practice ladder'), /Putting Ladder/)
    await until(() => itemText(menu.slots[4]).includes('Personal best 2/6'), 'personal best persists after restart')
    assert.match(itemText(menu.slots[29]), /Start Ladder/)
    console.log('PASS: putting ladder personal best survives restart.')
    return
  }

  await command(player, 'queue match', /queued for Match Play/)
  const practice = await open(() => command(player, 'practice'), /Practice Lanes/)
  await until(() => itemText(practice.slots[51]).includes('Putting Ladder'), 'ladder appears in the practice menu')
  const intro = await open(() => player.bot.clickWindow(51, 0, 0), /Putting Ladder/)
  assert.match(itemText(intro.slots[4]), /Set your first record/)
  const best = await playCard(intro, target, [true, false, true, false, false, false])
  await until(() => itemText(best.slots[4]).includes('Personal best 2/6'), 'finished card stores the first record')
  const lower = await playCard(best, target, [false, false, false, false, false, false])
  assert.match(itemText(lower.slots[4]), /Personal best 2\/6/)
  assert.ok(!partner.messages.some(line => line.includes('Putting Ladder')), 'card messages stay private')

  await start(lower)
  await putt(target, 4, false)
  const progress = await open(() => command(player, 'practice ladder'), /Putting Ladder/)
  await until(() => progress.slots[10]?.name === 'red_dye' && progress.slots[11]?.name === 'yellow_dye',
    'the active card shows the miss and next shot')
  const ended = await open(() => player.bot.clickWindow(35, 0, 0), /Putting Ladder/)
  assert.match(itemText(ended.slots[4]), /Personal best 2\/6/)

  await start(ended)
  await command(player, 'status', /You are queued for Match Play|Your round is preparing/)
  await command(partner, 'queue match', /queued for Match Play/)
  await until(() => [player, partner].every(state => state.bot.game.gameMode === 'adventure'
    && state.messages.some(line => line.startsWith('Match Play:'))), 'the queued round takes priority', 120000)
  await command(player, 'practice leave', /Choose a trial disc/)
  await command(partner, 'quit', /forfeited/)
  await until(() => player.bot.game.gameMode === player.original.mode, 'the round restores the player')
  const saved = await open(() => command(player, 'practice ladder'), /Putting Ladder/)
  assert.match(itemText(saved.slots[4]), /Personal best 2\/6/)
  await until(() => itemText(saved.slots[29]).includes('Start Ladder'), 'the interrupted card cleared')
  console.log('PASS: six-shot scoring, private card, best retention, replay, cancellation, and queue handoff.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(async () => {
  player.bot.quit()
  partner.bot.quit()
  await pause(500)
  process.exit(process.exitCode || 0)
})
