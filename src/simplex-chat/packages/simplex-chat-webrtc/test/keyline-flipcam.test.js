// Uses the Android app's bundled call.js with simulated cameras. No network or real calls.
const test = require("node:test")
const assert = require("node:assert/strict")
const fs = require("node:fs")
const path = require("node:path")
const vm = require("node:vm")

const source = fs.readFileSync(
  path.join(__dirname, "../../../apps/multiplatform/common/src/commonMain/resources/assets/www/call.js"),
  "utf8"
)

function fixture({connected = true, reportFacing = true} = {}) {
  class Video {
    constructor() { this.style = {}; this.className = ""; this.srcObject = null }
    play() { return Promise.resolve() }
  }
  class Track {
    constructor(kind, facing) {
      this.kind = kind
      this.facing = facing
      this.enabled = true
      this.stopped = false
      this.readyState = "live"
    }
    stop() { this.stopped = true; this.readyState = "ended" }
    getSettings() { return this.kind === "video" && reportFacing ? {facingMode: this.facing} : {} }
  }
  class Stream {
    constructor(tracks = []) { this.tracks = [...tracks] }
    getTracks() { return [...this.tracks] }
    getVideoTracks() { return this.tracks.filter(t => t.kind === "video") }
    getAudioTracks() { return this.tracks.filter(t => t.kind === "audio") }
    addTrack(t) { this.tracks.push(t) }
    removeTrack(t) { this.tracks = this.tracks.filter(x => x !== t) }
  }

  const ids = ["local-video-stream", "local-screen-video-stream", "remote-video-stream", "remote-screen-video-stream"]
  const els = Object.fromEntries(ids.map(id => [id, new Video()]))
  const audio = new Track("audio")
  const front = new Track("video", "user")
  const local = new Stream([audio, front])
  els["local-video-stream"].srcObject = local
  const tx = [
    {mid:"0", receiver:{track:{kind:"audio"}}, sender:{track:audio, async replaceTrack(t){this.track=t}, getParameters(){return {encodings:[]}}}},
    {mid:"1", receiver:{track:{kind:"video"}}, sender:{track:front, async replaceTrack(t){this.track=t}, getParameters(){return {encodings:[]}}}},
  ]
  const call = {
    connection: {getTransceivers: () => tx},
    localStream: local,
    localScreenStream: new Stream(),
    localCamera: "user",
    localMediaSources: {mic:true, camera:true, screenAudio:false, screenVideo:false},
    peerMediaSources: {mic:true, camera:true, screenAudio:false, screenVideo:false},
    layout: undefined,
  }
  const state = {requests:[], created:[front], fail:() => false, wrongOnce:false, beforeReturn:null}
  const quiet = {log(){}, warn(){}, error(){}, debug(){}}
  const ctx = {
    console: quiet,
    navigator: {
      userAgent:"Android Chrome/120",
      vendor:"Google Inc.",
      mediaDevices: {
        async enumerateDevices(){ return [{kind:"videoinput"},{kind:"videoinput"}] },
        async getUserMedia(c) {
          state.requests.push(c)
          if (!c.video) return new Stream()
          const constraint = c.video.facingMode
          const facing = typeof constraint === "string" ? constraint : constraint.exact
          const open = state.created.filter(t => t.kind === "video" && !t.stopped)
          assert.equal(open.length, 0, "previous camera must close before opening another")
          if (state.fail(facing)) throw Object.assign(new Error("camera unavailable"), {name:"NotReadableError"})
          let actual = facing
          if (state.wrongOnce) {
            state.wrongOnce = false
            actual = facing === "user" ? "environment" : "user"
          }
          const t = new Track("video", actual)
          state.created.push(t)
          if (state.beforeReturn) state.beforeReturn()
          return new Stream([t])
        }
      }
    },
    document:{getElementById:id => els[id]},
    HTMLVideoElement:Video,
    HTMLMediaElement:Video,
    MediaStream:Stream,
    setTimeout, clearTimeout,
    self:{},
  }
  ctx.window = ctx
  vm.createContext(ctx)
  vm.runInContext(source, ctx)
  ctx.__call = call
  vm.runInContext(
    "globalThis.processCommand = processCommand; sendMessageToNative = () => {}; __call.layout = LayoutType.Default;" +
    (connected
      ? "activeCall = __call;"
      : "inactiveCallMediaSources = {mic:true, camera:true, screenAudio:false, screenVideo:false}; notConnectedCall = __call;") +
    "changeLayout(LayoutType.Default);",
    ctx
  )
  const send = camera => ctx.processCommand({command:{type:"camera", camera}})
  return {ctx, els, audio, front, local, tx, call, state, send,
    end: () => ctx.processCommand({command:{type:"end"}})}
}

test("flip switches front to back to front and mirrors only the front preview", async () => {
  const f = fixture()
  assert.equal(f.els["local-video-stream"].style.transform, "scaleX(-1)")

  let r = await f.send("environment")
  assert.equal(r.resp.type, "ok")
  assert.equal(f.front.stopped, true)
  assert.equal(f.tx[1].sender.track.facing, "environment")
  assert.equal(f.local.getVideoTracks()[0], f.tx[1].sender.track)
  assert.equal(f.els["local-video-stream"].style.transform, "")

  r = await f.send("user")
  assert.equal(r.resp.type, "ok")
  assert.equal(f.tx[1].sender.track.facing, "user")
  assert.equal(f.els["local-video-stream"].style.transform, "scaleX(-1)")

  for (const id of ["remote-video-stream", "remote-screen-video-stream", "local-screen-video-stream"])
    assert.equal(f.els[id].style.transform, "")
  assert.equal(f.audio.stopped, false)
  assert.equal(f.tx[0].sender.track, f.audio)
  assert.ok(f.state.requests.every(c => c.audio === false))
})

test("mirroring follows the selected camera when the WebView omits facing information", async () => {
  const f = fixture({reportFacing:false})
  assert.equal((await f.send("environment")).resp.type, "ok")
  assert.equal(f.els["local-video-stream"].style.transform, "")
  f.ctx.processCommand({command:{type:"layout", layout:vm.runInContext("LayoutType.LocalVideo", f.ctx)}})
  assert.equal(f.els["local-video-stream"].style.transform, "")
  assert.equal((await f.send("user")).resp.type, "ok")
  assert.equal(f.els["local-video-stream"].style.transform, "scaleX(-1)")
})

test("retries with the requested facing when the WebView returns the wrong camera", async () => {
  const f = fixture()
  f.state.wrongOnce = true
  assert.equal((await f.send("environment")).resp.type, "ok")
  assert.equal(f.tx[1].sender.track.facing, "environment")
  assert.equal(f.state.requests.length, 2)
  assert.equal(f.state.requests[1].video.facingMode.exact, "environment")
})

test("rapid switches run one at a time", async () => {
  const f = fixture()
  const results = await Promise.all([f.send("environment"), f.send("user")])
  assert.deepEqual(results.map(r => r.resp.type), ["ok","ok"])
  assert.equal(f.tx[1].sender.track.facing, "user")
  assert.equal(f.state.created.filter(t => !t.stopped).length, 1)
  assert.equal(f.els["local-video-stream"].style.transform, "scaleX(-1)")
})

test("failed switch restores the previous camera", async () => {
  const f = fixture()
  f.state.fail = facing => facing === "environment"
  assert.equal((await f.send("environment")).resp.type, "error")
  assert.equal(f.call.localCamera, "user")
  assert.equal(f.tx[1].sender.track.facing, "user")
  assert.equal(f.tx[1].sender.track.stopped, false)
  assert.equal(f.els["local-video-stream"].style.transform, "scaleX(-1)")
})

test("camera is released if the call ends during a switch", async () => {
  const f = fixture()
  f.state.beforeReturn = () => { f.end() }
  assert.equal((await f.send("environment")).resp.type, "error")
  assert.ok(f.state.created.every(t => t.stopped))
  assert.equal(f.els["local-video-stream"].srcObject, null)
})

test("switching does not turn a disabled camera back on", async () => {
  const f = fixture()
  f.call.localMediaSources.camera = false
  assert.equal((await f.send("environment")).resp.type, "error")
  assert.equal(f.state.requests.length, 0)
})

test("flip works on the preview before the call connects", async () => {
  const f = fixture({connected:false})
  assert.equal((await f.send("environment")).resp.type, "ok")
  assert.equal(f.local.getVideoTracks()[0].facing, "environment")
  assert.equal(f.els["local-video-stream"].style.transform, "")
  assert.equal((await f.send("user")).resp.type, "ok")
  assert.equal(f.local.getVideoTracks()[0].facing, "user")
  assert.equal(f.els["local-video-stream"].style.transform, "scaleX(-1)")
})
