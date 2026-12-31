// Node test for the JMP call page (assets/kl-jmp/jmp-call.js) with a fake RTCPeerConnection. Run: node jmp-call.test.js
"use strict";
const assert = require("assert");
const path = require("path");
let pcs = [];
class FakeSender { constructor() { this.dtmf = { canInsertDTMF: true, tones: [], insertDTMF: (t, d, g) => this.dtmf.tones.push([t, d, g]) }; } }
class FakePc {
  constructor(cfg) { this.cfg = cfg; this.added = []; this.senders = []; this.remoteDescription = null; this.localDescription = null; this.closed = false; pcs.push(this); }
  addTrack(t, s) { const x = new FakeSender(); this.senders.push([t, x]); return x; }
  async createOffer() { return { type: "offer", sdp: "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111 126\r\na=mid:0\r\n" }; }
  async createAnswer() { if (!this.remoteDescription) throw new Error("no remote"); return { type: "answer", sdp: "v=0\r\nanswer\r\n" }; }
  async setLocalDescription(d) { this.localDescription = d; }
  async setRemoteDescription(d) { this.remoteDescription = d; }
  async addIceCandidate(c) { this.added.push(c); }
  close() { this.closed = true; }
}
global.RTCPeerConnection = FakePc;
global.MediaStream = class { constructor(t) { this.t = t; } };
let micAllowed = true;
const track = { enabled: true, stopped: false, stop() { this.stopped = true; } };
Object.defineProperty(globalThis, "navigator", { configurable: true, value: { mediaDevices: { getUserMedia: async (c) => {
  assert.strictEqual(c.video, false, "audio only");
  if (!micAllowed) { const e = new Error("Permission denied"); e.name = "NotAllowedError"; throw e; }
  return { getAudioTracks: () => [track], getTracks: () => [track] };
} } } });
const mod = require(path.join(__dirname, "../../phonelink/assets/kl-jmp/jmp-call.js"));
const out = [];
mod.setNative((m) => out.push(m));
const call = (command) => mod.KlJmpCall.process({ corrId: out.length + 1, command });
let passed = 0;
async function t(name, f) { pcs = []; out.length = 0; track.enabled = true; micAllowed = true; await f(); passed++; console.log("ok - " + name); }

(async () => {
  await t("outgoing start makes an audio offer with the given ICE servers", async () => {
    const r = await call({ type: "start", iceServers: [{ urls: ["stun:stun.example.com:3478"] }], relay: false });
    assert.strictEqual(r.type, "offer"); assert.ok(r.sdp.includes("m=audio"));
    assert.deepStrictEqual(pcs[0].cfg.iceServers, [{ urls: ["stun:stun.example.com:3478"] }]);
    assert.strictEqual(pcs[0].cfg.iceTransportPolicy, "all"); assert.strictEqual(pcs[0].cfg.bundlePolicy, "max-bundle");
    assert.strictEqual(out[out.length - 1].resp.type, "offer");
  });
  await t("trickle candidates and state go to native as plain JSON", async () => {
    await call({ type: "start", iceServers: [], relay: true });
    assert.strictEqual(pcs[0].cfg.iceTransportPolicy, "relay");
    pcs[0].onicecandidate({ candidate: { candidate: "candidate:1 1 udp 1 1.2.3.4 5 typ host", sdpMid: "0" } });
    pcs[0].onicecandidate({ candidate: null });
    pcs[0].iceConnectionState = "connected"; pcs[0].oniceconnectionstatechange(); pcs[0].oniceconnectionstatechange();
    pcs[0].iceConnectionState = "failed"; pcs[0].oniceconnectionstatechange();
    const ev = out.filter((m) => m.event);
    assert.deepStrictEqual(ev, [{ event: "candidate", candidate: "candidate:1 1 udp 1 1.2.3.4 5 typ host", mid: "0" }, { event: "connected" }, { event: "failed", reason: "ice failed" }]);
  });
  await t("answer applies and early candidates wait for it", async () => {
    await call({ type: "start", iceServers: [] });
    await call({ type: "ice", candidate: "candidate:9 1 udp 1 5.6.7.8 9 typ host", mid: "0" });
    assert.strictEqual(pcs[0].added.length, 0);
    const r = await call({ type: "answer", sdp: "v=0\r\n" });
    assert.strictEqual(r.type, "ok"); assert.strictEqual(pcs[0].remoteDescription.type, "answer");
    assert.deepStrictEqual(pcs[0].added, [{ candidate: "candidate:9 1 udp 1 5.6.7.8 9 typ host", sdpMid: "0" }]);
    await call({ type: "ice", candidate: "candidate:10 1 udp 1 5.6.7.9 9 typ host", mid: "0" });
    assert.strictEqual(pcs[0].added.length, 2);
  });
  await t("incoming offer is answered after the mic is added", async () => {
    await call({ type: "ice", candidate: "candidate:1 1 udp 1 1.1.1.1 1 typ host", mid: "audio" });
    const r = await call({ type: "offer", sdp: "v=0\r\noffer\r\n", iceServers: [] });
    assert.strictEqual(r.type, "answer"); assert.strictEqual(pcs[pcs.length - 1].senders.length, 1);
  });
  await t("mute, DTMF and end", async () => {
    await call({ type: "start", iceServers: [] });
    await call({ type: "mute", muted: true }); assert.strictEqual(track.enabled, false);
    await call({ type: "mute", muted: false }); assert.strictEqual(track.enabled, true);
    assert.strictEqual((await call({ type: "dtmf", tones: "5#" })).type, "ok");
    assert.deepStrictEqual(pcs[0].senders[0][1].dtmf.tones, [["5#", 120, 70]]);
    assert.strictEqual((await call({ type: "dtmf", tones: "5; alert(1)" })).type, "error");
    await call({ type: "end" }); assert.ok(pcs[0].closed); assert.ok(track.stopped);
    assert.strictEqual((await call({ type: "dtmf", tones: "1" })).type, "error");
  });
  await t("a refused STUN/TURN entry is left out and the call still starts", async () => {
    const Real = global.RTCPeerConnection;
    global.RTCPeerConnection = class extends Real {
      constructor(cfg) {
        (cfg.iceServers || []).forEach((s) => { if ((s.urls || []).some((u) => /^turns?:/.test(u)) && !(s.username && s.credential)) { const e = new Error("Both username and credential are required"); e.name = "InvalidAccessError"; throw e; } });
        super(cfg);
      }
    };
    try {
      const servers = [{ urls: ["stun:stun.example.com:3478"] }, { urls: ["turn:turn.example.com:3478?transport=udp"] }];
      let r = await call({ type: "start", iceServers: servers, relay: false });
      assert.strictEqual(r.type, "offer");
      assert.deepStrictEqual(pcs[pcs.length - 1].cfg.iceServers, [{ urls: ["stun:stun.example.com:3478"] }]);
      pcs = [];
      r = await call({ type: "offer", sdp: "v=0\r\noffer\r\n", iceServers: servers, relay: false });
      assert.strictEqual(r.type, "answer");
      assert.deepStrictEqual(pcs[pcs.length - 1].cfg.iceServers, [{ urls: ["stun:stun.example.com:3478"] }]);
      pcs = [];
      const ok = [{ urls: ["stun:stun.example.com:3478"] }, { urls: ["turn:turn.example.com:3478"], username: "u", credential: "c" }];
      r = await call({ type: "start", iceServers: ok, relay: false });
      assert.strictEqual(r.type, "offer"); assert.deepStrictEqual(pcs[pcs.length - 1].cfg.iceServers, ok);
    } finally { global.RTCPeerConnection = Real; }
  });
  await t("mic refused is a clear error", async () => {
    micAllowed = false;
    const r = await call({ type: "start", iceServers: [] });
    assert.strictEqual(r.type, "error"); assert.ok(r.message.includes("NotAllowedError"));
  });
  await t("outgoing: microphone that opens after End is stopped at once", async () => {
    const real = navigator.mediaDevices.getUserMedia;
    let release;
    const late = { enabled: true, stopped: false, stop() { this.stopped = true; } };
    navigator.mediaDevices.getUserMedia = () => new Promise((res) => { release = () => res({ getAudioTracks: () => [late], getTracks: () => [late] }); });
    try {
      const starting = call({ type: "start", iceServers: [] });
      await Promise.resolve();
      await call({ type: "end" });
      release();
      const r = await starting;
      assert.strictEqual(r.type, "error");
      assert.ok(late.stopped, "late microphone stream must be stopped");
      assert.strictEqual(pcs[0].senders.length, 0, "late track must not be added");
    } finally { navigator.mediaDevices.getUserMedia = real; }
  });
  await t("incoming: microphone that opens after End is stopped at once", async () => {
    const real = navigator.mediaDevices.getUserMedia;
    let release;
    const late = { enabled: true, stopped: false, stop() { this.stopped = true; } };
    navigator.mediaDevices.getUserMedia = () => new Promise((res) => { release = () => res({ getAudioTracks: () => [late], getTracks: () => [late] }); });
    try {
      const answering = call({ type: "offer", sdp: "v=0\r\noffer\r\n", iceServers: [] });
      await new Promise((res) => setTimeout(res, 0));
      await call({ type: "end" });
      release();
      const r = await answering;
      assert.strictEqual(r.type, "error");
      assert.ok(late.stopped, "late microphone stream must be stopped");
    } finally { navigator.mediaDevices.getUserMedia = real; }
  });
  await t("a new call after End still gets its microphone", async () => {
    await call({ type: "end" });
    const r = await call({ type: "start", iceServers: [] });
    assert.strictEqual(r.type, "offer");
    assert.strictEqual(pcs[pcs.length - 1].senders.length, 1);
    await call({ type: "end" });
  });
  await t("unknown command", async () => { assert.strictEqual((await call({ type: "eval" })).type, "error"); });
  console.log("# " + passed + " passed");
})().catch((e) => { console.error(e); process.exit(1); });
