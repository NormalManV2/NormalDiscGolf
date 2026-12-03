const assert = require('node:assert/strict')
const { once } = require('node:events')
const { connect, until, command, pause, basketShot, release, tee } = require('./parkland-41.cjs')

const player = connect('NDGRCMatrix')
const course = 'cb2d074f-879b-3371-8c12-f61b42f1fb41'

async function main() {
  await until(() => player.spawned, 'the preserved account joins the upgraded server')
  await command(player, 'profile', /^Rating: 926$/)
  const opened = once(player.bot, 'windowOpen', { signal: AbortSignal.timeout(12000) })
  await command(player, 'admin wizard')
  const [wizard] = await opened
  await until(() => wizard.slots[14]?.name === 'emerald', 'setup opens with a missing default preset')
  await player.bot.clickWindow(14, 0, 0)
  await until(() => player.messages.includes('Course defaults saved and active.'), 'the wizard clears the bad default')
  player.bot.closeWindow(wizard)
  await command(player, 'admin check', /^Config check passed\.$/)

  await command(player, 'library play ' + course, /queued/i)
  await until(() => player.turns.length && player.bot.game.gameMode === 'adventure'
    && player.bot.entity.position.distanceTo(tee) < .75, 'the client reaches the original saved tee', 120000)
  await command(player, 'status', /^Parkland.*Seed 41.*Course Library/)
  await command(player, 'shot timing on', /timing on/)
  await command(player, 'lie')
  await pause(350)
  assert.ok(player.bot.entity.position.distanceTo(tee) < .5, 'the original saved tee is present')
  const shot = await basketShot(player.bot)
  assert.ok(shot, 'the saved layout still has a playable line to the basket')
  await release(player, shot)
  await until(() => player.messages.includes('Round complete!') && player.bot.game.gameMode === player.original.mode,
    'the saved hole scores and exits normally')
  console.log('PASS: player rating preserved, missing preset fixed through the wizard, and saved course replayed into the basket.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(() => player.bot.quit())
