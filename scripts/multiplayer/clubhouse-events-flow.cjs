const assert = require('node:assert/strict')
const { once } = require('node:events')
const { readFileSync, writeFileSync } = require('node:fs')
const { Vec3 } = require('vec3')
const { basketShot, command, connect, inventory, pause, release, shortShot, until } = require('./parkland-41.cjs')

const [owner, friend] = ['Club_A', 'Club_B'].map(connect)
const itemText = item => JSON.stringify(item?.components ?? [])
const resultsFile = 'clubhouse-events-results.json'

async function open(state, action) {
  const pending = once(state.bot, 'windowOpen', { signal: AbortSignal.timeout(12000) })
  await action()
  return (await pending)[0]
}

async function finishRound(state, action, targets, ghostOptions) {
  const mark = state.messages.length
  const turns = state.turns.length
  await action()
  await until(() => state.turns.length > turns && state.bot.game.gameMode === 'adventure', 'clubhouse round starts', 90000)
  await command(state, 'skip')
  await command(state, 'shot timing on', /timing on/)
  await command(state, 'shot preview off', /preview off/)
  if (ghostOptions) {
    await command(state, ghostOptions + ' status', /ghost paths are (on|off)/)
    await command(state, ghostOptions + ' play', /Replaying your .* ghost on hole/)
  }
  for (const [holeIndex, basket] of targets.entries()) {
    if (holeIndex > 0) {
      await until(() => state.messages.slice(mark).some(line => line.startsWith('Hole ' + (holeIndex + 1) + ' of '))
        || state.turns.length > turns + holeIndex, 'next hole opens')
      await command(state, 'skip')
    }
    await command(state, 'lie')
    await pause(220)
    let scored = false
    for (let stroke = 0; stroke < 7 && !scored; stroke++) {
      const shot = await basketShot(state.bot, 'driver', basket)
      assert.ok(shot, `${state.name} has a scoring line toward ${basket}`)
      const start = state.messages.length
      await release(state, shot, 2, null, false)
      await until(() => state.messages.slice(start).some(line => line.startsWith('Throw result •')), 'throw resolves')
      scored = state.messages.slice(start).some(line => line.includes('Basket • Hole complete'))
      if (!scored) await pause(350)
    }
    assert.ok(scored, 'the event card holes out')
  }
  await until(() => state.messages.slice(mark).includes('Round complete!') && state.bot.game.gameMode === state.original.mode,
    'round finishes and restores player', 20000)
  assert.deepEqual(inventory(state.bot), state.original.items)
  return state.messages.slice(mark)
}

async function practiceTargets() {
  const practice = await open(owner, () => command(owner, 'practice'))
  await until(() => itemText(practice.slots[53]).includes('Range Target Challenge'), 'target challenge is in Practice Lanes')
  const range = await open(owner, () => owner.bot.clickWindow(53, 0, 0))
  await until(() => itemText(range.slots[29]).includes('Start Challenge'), 'challenge menu loads')
  const mark = owner.messages.length
  const titles = []
  owner.bot.on('entitySpawn', entity => { if (entity.name === 'text_display') titles.push(entity) })
  await owner.bot.clickWindow(29, 0, 0)
  for (let index = 1; index <= 6; index++) {
    await until(() => owner.messages.slice(mark).some(line => line.startsWith(`Range target ${index}/6`)), 'target is marked')
    const bot = owner.bot
    const shot = shortShot(bot, 25, -.25, bot.entity.position.offset(0, 0, 10))
    await bot.lookAt(shot.aim, true)
    let locked = false, clicked = false
    const click = bar => {
      const title = String(bar.title)
      if (!locked && title.startsWith('Throw Power:') && Math.round(bar.health * 100) === shot.power) {
        locked = true
        bot.swingArm('right')
      } else if (locked && !clicked && title.startsWith('Release Timing:') && Math.abs(bar.health - .5) < .02) {
        clicked = true
        bot.swingArm('right')
      }
    }
    bot.on('bossBarUpdated', click)
    try {
      await until(() => owner.messages.slice(mark).filter(line => line.startsWith('Range result •')).length === index,
        'one result per target', 25000)
    } finally {
      bot.off('bossBarUpdated', click)
    }
    if (index < 6) await command(owner, 'practice repeat')
  }
  await until(() => itemText(owner.bot.currentWindow?.slots[4]).includes('Personal best'), 'long range card shows saved best')
  assert.ok(titles.length > 0, 'range markers were sent to the thrower')
  const result = owner.messages.slice(mark).find(line => line.startsWith('Range Target Challenge complete'))
  assert.match(result, /\d+\/30/)
  assert.ok(!friend.messages.some(line => line.startsWith('Range result')))
  owner.bot.closeWindow(owner.bot.currentWindow)
  return Number(result.match(/(\d+)\/30/)[1])
}

async function main() {
  await until(() => owner.spawned && friend.spawned, 'both test clients join', 45000)
  const entries = readFileSync('clubhouse-events-fixture.txt', 'utf8').trim().split(/\r?\n/).map(line => {
    const [code, id, ...coordinates] = line.split(' ')
    const targets = []
    for (let i = 0; i < coordinates.length; i += 3) targets.push(new Vec3(...coordinates.slice(i, i + 3).map(Number)))
    return { code, id, targets }
  })
  if (process.argv.includes('--after-restart')) {
    const { code, score } = JSON.parse(readFileSync(resultsFile, 'utf8'))
    await command(friend, 'friend preview ' + code.toLowerCase(), /Target \d+ strokes/)
    await command(owner, `featured hole-records ${entries[1].code} 2`, /Your best: \d+ strokes/)
    await command(owner, 'tour board 2026-12-04', /Your place 1/)
    const range = await open(owner, () => command(owner, 'practice targets'))
    await until(() => itemText(range.slots[4]).includes(`Personal best ${score}/30`), 'range record survives restart')
    await command(owner, 'decals equip tour-laurel', /Equipped Tour Laurel|Tour Laurel is already selected/)
    console.log('PASS: range record, challenge code, non-first hole best, completed tour, and reward survive restart.')
    return
  }
  await command(owner, 'queue match', /queued for Match Play/)
  const score = await practiceTargets()
  await command(owner, 'status', /queued for Match Play|Your round is preparing/)
  await command(owner, 'leave', /left the disc golf queue/)
  await command(friend, 'friend play GGGGGGGG', /code is unavailable/)
  const card = await finishRound(owner, () => command(owner, 'friend record ' + entries[0].id, /Queued for Record Friend Challenge/), entries[0].targets)
  const code = card.find(line => line.startsWith('Friend challenge code: '))?.split(' ').at(-1)
  assert.match(code, /^[A-F0-9]{8}$/)
  await command(friend, 'friend preview ' + code.toLowerCase(), /Target \d+ strokes/)
  const comparison = await finishRound(friend, () => command(friend, 'friend play ' + code, /Queued for Friend Challenge/),
    entries[0].targets, 'friend ghost')
  assert.ok(comparison.some(line => /Hole 1: You \d+ \| Best \d+/.test(line)), 'friend scores compare hole by hole')

  const holeCommand = `featured hole-play ${entries[1].code} 2`
  const holes = await open(owner, () => command(owner, `featured holes ${entries[1].code}`))
  await until(() => itemText(holes.slots[10]).includes('Hole 2'), 'signature holes menu renders')
  const onlySecond = [entries[1].targets[1]]
  const signature = await finishRound(owner, () => owner.bot.clickWindow(10, 1, 0), onlySecond)
  assert.ok(signature.some(line => /New signature best on hole 2/.test(line)))
  await command(owner, `featured hole-records ${entries[1].code} 2`, /Your best: \d+ strokes/)
  await finishRound(owner, () => command(owner, holeCommand), onlySecond, 'featured hole-ghost')

  const schedule = 'tour schedule ' + entries.map(entry => entry.code).join(' ')
  await command(friend, schedule, /do not have permission/)
  await command(owner, schedule, /Tour scheduled for 2026-12-04/)
  for (const [leg, entry] of entries.entries()) {
    const legResult = await finishRound(owner, () => command(owner, 'tour play ' + (leg + 1)), entry.targets)
    assert.ok(legResult.some(line => line.startsWith(`Tour leg ${leg + 1} best:`)))
    if (leg < 2) await command(owner, 'tour board', /Finish all three legs/)
    else assert.ok(legResult.some(line => line.startsWith('Tour Laurel unlocked.')))
  }
  await command(owner, 'tour board', /Your place 1/)
  await command(owner, 'decals equip tour-laurel', /Equipped Tour Laurel/)
  writeFileSync(resultsFile, JSON.stringify({ code, score }))
  console.log('PASS: six range targets while queued, friend recording and playback, hole 2 records and replay, all three tour legs, and cosmetic reward.')
}

main().catch(error => {
  console.error(error.stack)
  for (const state of [owner, friend]) console.error(state.name, state.messages.slice(-22).join('\n'))
  process.exitCode = 1
}).finally(async () => {
  owner.bot.quit()
  friend.bot.quit()
  await pause(500)
  process.exit(process.exitCode || 0)
})
