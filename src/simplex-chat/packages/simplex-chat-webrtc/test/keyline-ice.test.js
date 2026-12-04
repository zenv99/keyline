// KeyLine 2.2.9: unit tests for ICE candidate batching in the app's call.js (no browser, fake timers).
const {test, mock} = require("node:test")
const assert = require("node:assert/strict")
const fs = require("fs")
const path = require("path")

const JS = path.join(__dirname, "../../../apps/multiplatform/common/src/commonMain/resources/assets/www/call.js")
const src = fs.readFileSync(JS, "utf8")
const start = src.indexOf("    // KeyLine 2.2.9: a relay candidate")
const end = src.indexOf("    async function initializeCall(")
assert.ok(start > 0 && end > start, "getIceCandidates not found in call.js")
const cfgMatch = src.match(/iceCandidates: \{[\s\S]*?delay: (\d+),[\s\S]*?extrasInterval: (\d+),[\s\S]*?extrasTimeout: (\d+),/)
const config = {iceCandidates: {delay: +cfgMatch[1], extrasInterval: +cfgMatch[2], extrasTimeout: +cfgMatch[3]}}

function load() {
  const sent = []
  const fn = new Function(
    "serialize",
    "sendMessageToNative",
    "console",
    src.slice(start, end) + "\nreturn {getIceCandidates, isRelayCandidate}"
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
const relayNoType = {candidate: "candidate:4 1 udp 41885439 5.6.7.8 3478 typ relay raddr 0.0.0.0 rport 0"}

test("config: faster than upstream (300 ms first batch, 500 ms extras)", () => {
  assert.equal(config.iceCandidates.delay, 300)
  assert.equal(config.iceCandidates.extrasInterval, 500)
  assert.equal(config.iceCandidates.extrasTimeout, 12000)
})

test("isRelayCandidate reads type or the candidate line", () => {
  const {isRelayCandidate} = load()
  assert.ok(isRelayCandidate(relay))
  assert.ok(isRelayCandidate(relayNoType))
  assert.ok(!isRelayCandidate(host))
  assert.ok(!isRelayCandidate(srflx))
  assert.ok(!isRelayCandidate(null))
})

test("direct (policy all): first batch after the delay, relay candidate sent at once, no duplicates", async () => {
  mock.timers.enable({apis: ["setTimeout", "setInterval"]})
  try {
    const {getIceCandidates, sent} = load()
    const conn = fakeConn("all")
    let first
    getIceCandidates(conn, config).then((x) => (first = JSON.parse(x)))
    conn.onicecandidate({candidate: host})
    conn.onicecandidate({candidate: srflx})
    mock.timers.tick(config.iceCandidates.delay - 1)
    await Promise.resolve()
    assert.equal(first, undefined, "not resolved before the delay")
    mock.timers.tick(1)
    await Promise.resolve()
    assert.deepEqual(first, [host, srflx])
    conn.onicecandidate({candidate: relay})
    assert.deepEqual(sent, [[relay]], "relay candidate goes out immediately, not on the next tick")
    mock.timers.tick(config.iceCandidates.extrasInterval * 3)
    assert.equal(sent.length, 1, "nothing re-sent")
    conn.iceGatheringState = "complete"
    conn.onicegatheringstatechange()
    mock.timers.tick(config.iceCandidates.extrasTimeout)
    assert.equal(sent.length, 1)
  } finally {
    mock.timers.reset()
  }
})

test("direct: late srflx goes out on the next 500 ms extras tick", async () => {
  mock.timers.enable({apis: ["setTimeout", "setInterval"]})
  try {
    const {getIceCandidates, sent} = load()
    const conn = fakeConn("all")
    getIceCandidates(conn, config)
    conn.onicecandidate({candidate: host})
    mock.timers.tick(config.iceCandidates.delay)
    conn.onicecandidate({candidate: srflx})
    mock.timers.tick(config.iceCandidates.extrasInterval)
    assert.deepEqual(sent, [[srflx]])
  } finally {
    mock.timers.reset()
  }
})

test("relay only: resolves on the first relay candidate, without waiting for the delay", async () => {
  mock.timers.enable({apis: ["setTimeout", "setInterval"]})
  try {
    const {getIceCandidates, sent} = load()
    const conn = fakeConn("relay")
    let first
    getIceCandidates(conn, config).then((x) => (first = JSON.parse(x)))
    conn.onicecandidate({candidate: relay})
    await Promise.resolve()
    assert.deepEqual(first, [relay])
    conn.onicecandidate({candidate: relayNoType})
    assert.deepEqual(sent, [[relayNoType]])
    mock.timers.tick(config.iceCandidates.delay * 10)
    assert.equal(sent.length, 1)
  } finally {
    mock.timers.reset()
  }
})

test("gathering complete before the delay resolves at once with everything (upstream behaviour kept)", async () => {
  mock.timers.enable({apis: ["setTimeout", "setInterval"]})
  try {
    const {getIceCandidates, sent} = load()
    const conn = fakeConn("all")
    let first
    getIceCandidates(conn, config).then((x) => (first = JSON.parse(x)))
    conn.onicecandidate({candidate: host})
    conn.onicecandidate({candidate: relay}) // policy all: does not resolve early
    conn.iceGatheringState = "complete"
    conn.onicegatheringstatechange()
    await Promise.resolve()
    assert.deepEqual(first, [host, relay])
    mock.timers.tick(config.iceCandidates.extrasTimeout)
    assert.equal(sent.length, 0)
  } finally {
    mock.timers.reset()
  }
})

test("extras stop after the timeout", async () => {
  mock.timers.enable({apis: ["setTimeout", "setInterval"]})
  try {
    const {getIceCandidates, sent} = load()
    const conn = fakeConn("all")
    getIceCandidates(conn, config)
    mock.timers.tick(config.iceCandidates.delay)
    for (let t = 0; t <= config.iceCandidates.extrasTimeout; t += 100) mock.timers.tick(100)
    conn.onicecandidate({candidate: srflx})
    mock.timers.tick(config.iceCandidates.extrasInterval * 4)
    assert.equal(sent.length, 0, "no sends after extras timeout")
  } finally {
    mock.timers.reset()
  }
})
