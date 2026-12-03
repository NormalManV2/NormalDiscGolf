const assert = require('node:assert/strict')
const { once } = require('node:events')
const { connect, until } = require('./parkland-41.cjs')

const regular = connect('NDGRegular')
const operator = connect('NDGOperator')
let transactionId = 100

async function suggestions(player, text, expectedEmpty = false) {
  const client = player.bot._client
  const requestId = transactionId++
  const response = once(client, 'tab_complete', { signal: AbortSignal.timeout(expectedEmpty ? 2000 : 8000) })
  client.write('tab_complete', { transactionId: requestId, text })
  try {
    const [packet] = await response
    assert.equal(packet.transactionId, requestId, text)
    return packet.matches.map(match => match.match)
  } catch (error) {
    // Some Paper versions suppress the reply when the suggestion list is empty.
    if (expectedEmpty && error.name === 'AbortError') return []
    throw new Error('Tab completion failed for ' + text, { cause: error })
  }
}

async function run(player, text, reply) {
  const before = player.messages.length
  player.bot.chat(text)
  await until(() => player.messages.slice(before).some(line => reply.test(line)), text)
}

async function main() {
  await until(() => regular.spawned && operator.spawned, 'regular and operator clients join')
  const publicRoot = await suggestions(regular, '/ndg ')
  for (const name of ['join', 'queue', 'profile', 'stats', 'cancel']) assert.ok(publicRoot.includes(name), name)
  assert.ok(!publicRoot.includes('admin'))
  assert.deepEqual(await suggestions(regular, '/ndg aDmIn ', true), [])
  assert.deepEqual(await suggestions(regular, '/ndg stats ', true), [])
  assert.deepEqual(await suggestions(regular, '/ndg featured pI', true), [])
  assert.deepEqual(await suggestions(regular, '/ndg tour sCh', true), [])
  assert.deepEqual(await suggestions(regular, '/dg join FF'), ['ffa'])
  assert.deepEqual(await suggestions(regular, '/ndg shop inexistent ', true), [])
  assert.deepEqual(await suggestions(regular, '/ndg party invite NDG'), ['NDGOperator'])
  assert.deepEqual(await suggestions(regular, '/tdisc driver FO'), ['forehand'])
  assert.deepEqual(await suggestions(operator, '/ndg admin wIZ'), ['wizard'])
  assert.deepEqual(await suggestions(operator, '/ndg featured PIN'), ['pin'])
  assert.deepEqual(await suggestions(operator, '/ndg tour sCh'), ['schedule'])
  assert.deepEqual(await suggestions(operator, '/ndg stats RaT'), ['rating'])

  await run(regular, '/ndg admin status', /do not have permission/)
  await run(regular, '/ndg stats save', /do not have permission/)
  await run(regular, '/ndg featured pin INVALID', /do not have permission/)
  await run(regular, '/ndg tour schedule INVALID INVALID INVALID', /do not have permission/)
  await run(regular, '/dg help join', /\/ndg queue \[mode\]/)
  await run(regular, '/discgolf help', /NormalDiscGolf commands/)
  await run(regular, '/normaldiscgolf help clubhouse', /\/ndg practice/)
  await run(regular, '/normaldiscgolf:ndg help queue', /Modes available through the queue/)
  await run(regular, '/ndg madeupcommand', /Unknown disc golf command/)
  await run(regular, '/tdisc driver backhand extra', /Use \/throwdisc/)
  await run(operator, '/ndg admin check', /Config check passed/)
  console.log('PASS: NDG command aliases, help, case-insensitive completions, and permission checks.')
}

main().catch(error => { console.error(error.stack); process.exitCode = 1 }).finally(() => {
  regular.bot.quit()
  operator.bot.quit()
})
