// KeyLine 2.2.11: call path. relay=false (Trusted, no Tor/SOCKS) -> ICE policy "all": direct phone-to-phone first,
// with the TURN relay still gathered as the automatic fallback. relay=true (forced, Tor/SOCKS) -> relay only.
const {test, mock} = require("node:test")
const assert = require("node:assert/strict")
const fs = require("fs")
const path = require("path")

const JS = path.join(__dirname, "../../../apps/multiplatform/common/src/commonMain/resources/assets/www/call.js")
const src = fs.readFileSync(JS, "utf8")
const cfgStart = src.indexOf("    const defaultIceServers = [")
const cfgEnd = src.indexOf("    // KeyLine 2.2.9: a relay candidate")
const iceEnd = src.indexOf("    async function initializeCall(")
assert.ok(cfgStart > 0 && cfgEnd > cfgStart && iceEnd > cfgEnd)

function load() {
  const sent = []
  const fn = new Function("serialize", "sendMessageToNative", "console",
    src.slice(cfgStart, iceEnd) + "\nreturn {getCallConfig, getIceCandidates, defaultIceServers}")
  return {...fn((x) => JSON.stringify(x), (m) => sent.push(JSON.parse(m.resp.iceCandidates)), {log() {}}), sent}
}
const hasTurn = (servers) => servers.some((s) => s.urls.some((u) => /^turns?:/.test(u)))

test("Trusted default (relay=false): policy all = direct first", () => {
  const {getCallConfig} = load()
  assert.equal(getCallConfig(true, undefined, false).peerConnectionConfig.iceTransportPolicy, "all")
})
test("relay forced or Tor/SOCKS (relay=true): relay only, no direct path", () => {
  const {getCallConfig} = load()
  assert.equal(getCallConfig(true, undefined, true).peerConnectionConfig.iceTransportPolicy, "relay")
})
test("fallback: the TURN relay is configured in both modes, so policy all can fall back to it", () => {
  const {getCallConfig} = load()
  assert.ok(hasTurn(getCallConfig(true, undefined, false).peerConnectionConfig.iceServers))
  assert.ok(hasTurn(getCallConfig(true, undefined, true).peerConnectionConfig.iceServers))
  const custom = [{urls: ["stun:a.example:3478"]}, {urls: ["turn:b.example:3478"], username: "u", credential: "c"}]
  assert.deepEqual(getCallConfig(true, custom, false).peerConnectionConfig.iceServers, custom)
})

const host = {type: "host", candidate: "candidate:1 1 udp 2122260223 192.168.1.5 50000 typ host"}
const srflx = {type: "srflx", candidate: "candidate:2 1 udp 1686052607 1.2.3.4 50001 typ srflx raddr 0.0.0.0 rport 0"}
const relay = {type: "relay", candidate: "candidate:3 1 tcp 41885439 5.6.7.8 443 typ relay raddr 0.0.0.0 rport 0"}

test("fallback: with policy all, direct AND relay candidates are both offered to the peer", async () => {
  mock.timers.enable({apis: ["setTimeout", "setInterval"]})
  try {
    const {getIceCandidates, getCallConfig, sent} = load()
    const config = getCallConfig(true, undefined, false)
    const conn = {iceGatheringState: "gathering", getConfiguration: () => ({iceTransportPolicy: "all"})}
    const p = getIceCandidates(conn, config)
    conn.onicecandidate({candidate: host}); conn.onicecandidate({candidate: srflx}); conn.onicecandidate({candidate: relay})
    mock.timers.tick(config.iceCandidates.settle + 1)
    const first = await p
    const all = [first, ...sent].join(" ")
    assert.match(all, /typ host|typ srflx/, "direct candidate offered")
    mock.timers.tick(config.iceCandidates.extrasInterval + 1)
    const everything = [first, ...sent.flat()].join(" ")
    assert.match(everything, /typ relay/, "relay candidate offered too (ICE falls back to it when direct fails)")
  } finally { mock.timers.reset() }
})
