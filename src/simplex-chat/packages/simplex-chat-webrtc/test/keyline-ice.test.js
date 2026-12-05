// KeyLine 2.2.9/2.2.10: unit tests for ICE candidate batching in the app's call.js (no browser, fake timers).
const {test, mock} = require("node:test")
const assert = require("node:assert/strict")
const fs = require("fs")
const path = require("path")

const JS = path.join(__dirname, "../../../apps/multiplatform/common/src/commonMain/resources/assets/www/call.js")
const src = fs.readFileSync(JS, "utf8")
const start = src.indexOf("    // KeyLine 2.2.9: a relay candidate")
const end = src.indexOf("    async function initializeCall(")
assert.ok(start > 0 && end > start, "getIceCandidates not found in call.js")
const cfgMatch = src.match(/iceCandidates: \{[\s\S]*?delay: (\d+),[\s\S]*?settle: (\d+),[\s\S]*?extrasInterval: (\d+),[\s\S]*?extrasTimeout: (\d+),/)
const config = {iceCandidates: {delay: +cfgMatch[1], settle: +cfgMatch[2], extrasInterval: +cfgMatch[3], extrasTimeout: +cfgMatch[4]}}

function load() {
  const sent = []
  const fn = new Function(
    "serialize",
    "sendMessageToNative",
    "console",
    src.slice(start, end) + "\nreturn {getIceCandidates, isRelayCandidate, isReachableCandidate}"
  )
  const api = fn((x) => JSON.stringify(x), (m) => sent.push(JSON.parse(m.resp.iceCandidates)), {log() {}})
  return {...api, sent}
}

function fakeConn(policy) {
  return {iceGatheringState: "gathering", getConfiguration: () => ({iceTransportPolicy: policy})}
}
const host = {type: "host", candidate: "candidate:1 1 udp 2122260223 192.168.1.5 50000 typ host"}
const srflx = {type: "srflx", candidate: "candidate:2 1 udp 1686052607 1.2.3.4 50001 typ srflx raddr 0.0.0.0 rport 0"}
const relay = {type: "relay", candidate: "candidate:3 1 tcp 41885439 5.6.7.8 443 typ relay raddr 0.0.0.0 rport 0"}
const srflx2 = {candidate: "candidate:5 1 udp 1686052351 9.9.9.9 50002 typ srflx raddr 0.0.0.0 rport 0"}
const relayNoType = {candidate: "candidate:4 1 udp 41885439 5.6.7.8 3478 typ relay raddr 0.0.0.0 rport 0"}


const flush = () => Promise.resolve()
function withTimers(fn) {
  return async () => {
    mock.timers.enable({apis: ["setTimeout", "setInterval"]})
    try { await fn() } finally { mock.timers.reset() }
  }
}

test("config: 600 ms cap, 60 ms settle, 500 ms extras, 12 s extras timeout", () => {
  assert.equal(config.iceCandidates.delay, 600)
  assert.equal(config.iceCandidates.settle, 60)
  assert.equal(config.iceCandidates.extrasInterval, 500)
  assert.equal(config.iceCandidates.extrasTimeout, 12000)
})

test("candidate type checks read type or the candidate line", () => {
  const {isRelayCandidate, isReachableCandidate} = load()
  assert.ok(isRelayCandidate(relay) && isRelayCandidate(relayNoType))
  assert.ok(!isRelayCandidate(host) && !isRelayCandidate(srflx) && !isRelayCandidate(null))
  assert.ok(isReachableCandidate(srflx) && isReachableCandidate(srflx2) && isReachableCandidate(relay) && isReachableCandidate(relayNoType))
  assert.ok(!isReachableCandidate(host) && !isReachableCandidate(null))
})

test("direct: offer goes out settle ms after the first STUN (srflx) candidate, with it inside", withTimers(async () => {
  const {getIceCandidates, sent} = load()
  const conn = fakeConn("all")
  let first
  getIceCandidates(conn, config).then((x) => (first = JSON.parse(x)))
  conn.onicecandidate({candidate: host})
  mock.timers.tick(250) // STUN reply after 250 ms
  conn.onicecandidate({candidate: srflx})
  mock.timers.tick(config.iceCandidates.settle - 1); await flush()
  assert.equal(first, undefined, "waits the short settle")
  conn.onicecandidate({candidate: srflx2}) // second network rides along
  mock.timers.tick(1); await flush()
  assert.deepEqual(first, [host, srflx, srflx2])
  assert.equal(sent.length, 0)
}))

test("direct: slow STUN (450 ms) is still in the first batch (2.2.9 sent host-only at 300 ms)", withTimers(async () => {
  const {getIceCandidates} = load()
  const conn = fakeConn("all")
  let first
  getIceCandidates(conn, config).then((x) => (first = JSON.parse(x)))
  conn.onicecandidate({candidate: host})
  mock.timers.tick(450); await flush()
  assert.equal(first, undefined)
  conn.onicecandidate({candidate: srflx})
  mock.timers.tick(config.iceCandidates.settle); await flush()
  assert.deepEqual(first, [host, srflx])
}))

test("direct: no reachable candidate -> first batch at the 600 ms cap", withTimers(async () => {
  const {getIceCandidates} = load()
  const conn = fakeConn("all")
  let first
  getIceCandidates(conn, config).then((x) => (first = JSON.parse(x)))
  conn.onicecandidate({candidate: host})
  mock.timers.tick(config.iceCandidates.delay - 1); await flush()
  assert.equal(first, undefined)
  mock.timers.tick(1); await flush()
  assert.deepEqual(first, [host])
}))

test("after the first batch: srflx/relay go out after settle, host waits for the extras tick, no duplicates", withTimers(async () => {
  const {getIceCandidates, sent} = load()
  const conn = fakeConn("all")
  getIceCandidates(conn, config)
  mock.timers.tick(config.iceCandidates.delay); await flush()
  conn.onicecandidate({candidate: relay})
  conn.onicecandidate({candidate: srflx})
  mock.timers.tick(config.iceCandidates.settle)
  assert.deepEqual(sent, [[relay, srflx]], "reachable candidates batched once after settle")
  conn.onicecandidate({candidate: host})
  mock.timers.tick(config.iceCandidates.settle)
  assert.equal(sent.length, 1, "host candidate not flushed early")
  mock.timers.tick(config.iceCandidates.extrasInterval)
  assert.deepEqual(sent[1], [host])
  conn.iceGatheringState = "complete"
  conn.onicegatheringstatechange()
  mock.timers.tick(config.iceCandidates.extrasTimeout)
  assert.equal(sent.length, 2)
}))

test("relay only: resolves settle ms after the first relay candidate; srflx/host ignored for timing", withTimers(async () => {
  const {getIceCandidates, sent} = load()
  const conn = fakeConn("relay")
  let first
  getIceCandidates(conn, config).then((x) => (first = JSON.parse(x)))
  conn.onicecandidate({candidate: relay})
  mock.timers.tick(config.iceCandidates.settle); await flush()
  assert.deepEqual(first, [relay])
  conn.onicecandidate({candidate: relayNoType})
  mock.timers.tick(config.iceCandidates.settle)
  assert.deepEqual(sent, [[relayNoType]])
  mock.timers.tick(config.iceCandidates.delay * 10)
  assert.equal(sent.length, 1)
}))

test("gathering complete before anything else resolves at once with everything (upstream behaviour kept)", withTimers(async () => {
  const {getIceCandidates, sent} = load()
  const conn = fakeConn("all")
  let first
  getIceCandidates(conn, config).then((x) => (first = JSON.parse(x)))
  conn.onicecandidate({candidate: host})
  conn.onicecandidate({candidate: relay})
  conn.iceGatheringState = "complete"
  conn.onicegatheringstatechange()
  await flush()
  assert.deepEqual(first, [host, relay])
  mock.timers.tick(config.iceCandidates.extrasTimeout * 2)
  assert.equal(sent.length, 0, "settle timer after resolve sends nothing twice")
}))

test("extras stop after the timeout", withTimers(async () => {
  const {getIceCandidates, sent} = load()
  const conn = fakeConn("all")
  getIceCandidates(conn, config)
  mock.timers.tick(config.iceCandidates.delay)
  for (let t = 0; t <= config.iceCandidates.extrasTimeout; t += 100) mock.timers.tick(100)
  conn.onicecandidate({candidate: srflx})
  mock.timers.tick(config.iceCandidates.extrasInterval * 4)
  assert.equal(sent.length, 0, "no sends after extras timeout")
}))
