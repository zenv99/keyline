/*
 * KeyLine JMP call page. Audio-only WebRTC for Jingle calls to and from JMP (Cheogram gateway), running in the system
 * WebView: the same WebRTC engine KeyLine's own calls use (no extra WebRTC library). Plain JSON commands, trickle ICE.
 * Copyright (c) the KeyLine contributors. GNU AGPL v3 (see LICENSE).
 *
 * Commands (KlJmpCall.process({corrId, command})):
 *   start  {iceServers, relay}        -> {type:"offer", sdp}
 *   offer  {sdp, iceServers, relay}   -> {type:"answer", sdp}
 *   answer {sdp}                      -> {type:"ok"}
 *   ice    {candidate, mid}           -> {type:"ok"}      (queued until the remote description is set)
 *   mute   {muted}                    -> {type:"ok"}
 *   dtmf   {tones}                    -> {type:"ok"}      (RFC 4733 telephone-event, for phone menus)
 *   end                               -> {type:"ok"}
 * Events: {event:"candidate", candidate, mid}, {event:"connected"}, {event:"failed", reason}
 */
"use strict";
var KlJmpNative = function (m) {
    try { KlJmp.post(JSON.stringify(m)); } catch (e) { console.log(JSON.stringify(m)); }
};
var KlJmpCall = (function () {
    var pc = null, stream = null, sender = null, pending = [], connected = false;
    /** Mic fix: counts call starts and ends. A microphone stream that arrives after its call ended is stopped at once. */
    var generation = 0;
    function remoteAudio() { return typeof document !== "undefined" ? document.getElementById("remote") : null; }
    function pcConfig(iceServers, relay) {
        return {
            iceServers: iceServers || [],
            iceTransportPolicy: relay ? "relay" : "all",
            bundlePolicy: "max-bundle",
            rtcpMuxPolicy: "require",
            iceCandidatePoolSize: 0,
        };
    }
    /**
     * Fix: one STUN/TURN entry the browser refuses (for example a TURN entry without a username or password) used to make
     * the RTCPeerConnection constructor throw, and the call failed at once with "Check your connection". Now such entries
     * are left out and the call goes on with the others.
     */
    function usableServers(iceServers, relay) {
        var list = iceServers || [];
        try { new RTCPeerConnection(pcConfig(list, relay)).close(); return list; } catch (e) { /* find the bad entries */ }
        var good = [];
        for (var i = 0; i < list.length; i++) {
            try { new RTCPeerConnection(pcConfig([list[i]], relay)).close(); good.push(list[i]); } catch (e2) { /* refused: skip it */ }
        }
        return good;
    }
    function newPc(iceServers, relay) {
        var c;
        try { c = new RTCPeerConnection(pcConfig(iceServers, relay)); }
        catch (e) { c = new RTCPeerConnection(pcConfig(usableServers(iceServers, relay), relay)); }
        connected = false;
        c.onicecandidate = function (ev) {
            if (ev.candidate && ev.candidate.candidate) KlJmpNative({ event: "candidate", candidate: ev.candidate.candidate, mid: ev.candidate.sdpMid });
        };
        c.ontrack = function (ev) {
            var a = remoteAudio();
            if (!a) return;
            a.srcObject = (ev.streams && ev.streams[0]) || new MediaStream([ev.track]);
            var p = a.play(); if (p && p.catch) p.catch(function (e) { console.log(e); });
        };
        c.oniceconnectionstatechange = function () {
            var s = c.iceConnectionState;
            if ((s === "connected" || s === "completed") && !connected) { connected = true; KlJmpNative({ event: "connected" }); }
            else if (s === "failed") KlJmpNative({ event: "failed", reason: "ice failed" });
        };
        return c;
    }
    async function addMic(c, gen) {
        var s = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true }, video: false });
        // Mic fix: End (or a new call) came while the microphone was opening. Do not keep this stream.
        if (gen !== generation || pc !== c) {
            try { s.getTracks().forEach(function (t) { t.stop(); }); } catch (e) { console.log(e); }
            throw new Error("call ended");
        }
        stream = s;
        var track = stream.getAudioTracks()[0];
        sender = c.addTrack(track, stream);
    }
    async function flush() {
        var p = pending; pending = [];
        for (var i = 0; i < p.length; i++) { try { await pc.addIceCandidate(p[i]); } catch (e) { console.log("ice " + e); } }
    }
    var api = {
        start: async function (cmd) {
            var gen = ++generation;
            pc = newPc(cmd.iceServers, cmd.relay);
            await addMic(pc, gen);
            if (gen !== generation) throw new Error("call ended");
            var o = await pc.createOffer();
            await pc.setLocalDescription(o);
            return { type: "offer", sdp: pc.localDescription.sdp };
        },
        offer: async function (cmd) {
            var gen = ++generation;
            pc = newPc(cmd.iceServers, cmd.relay);
            await pc.setRemoteDescription({ type: "offer", sdp: cmd.sdp });
            await addMic(pc, gen);
            if (gen !== generation) throw new Error("call ended");
            var a = await pc.createAnswer();
            await pc.setLocalDescription(a);
            await flush();
            return { type: "answer", sdp: pc.localDescription.sdp };
        },
        answer: async function (cmd) {
            if (!pc) throw new Error("no call");
            await pc.setRemoteDescription({ type: "answer", sdp: cmd.sdp });
            await flush();
            return { type: "ok" };
        },
        ice: async function (cmd) {
            var c = { candidate: cmd.candidate, sdpMid: cmd.mid };
            if (!pc || !pc.remoteDescription) pending.push(c);
            else await pc.addIceCandidate(c);
            return { type: "ok" };
        },
        mute: function (cmd) {
            if (stream) stream.getAudioTracks().forEach(function (t) { t.enabled = !cmd.muted; });
            return { type: "ok" };
        },
        dtmf: function (cmd) {
            if (!/^[0-9*#]{1,32}$/.test(cmd.tones || "")) return { type: "error", message: "dtmf: bad tones" };
            if (!sender || !sender.dtmf || sender.dtmf.canInsertDTMF === false) return { type: "error", message: "dtmf: not available" };
            sender.dtmf.insertDTMF(cmd.tones, 120, 70);
            return { type: "ok" };
        },
        end: function () {
            generation++;
            try { if (pc) pc.close(); } catch (e) { console.log(e); }
            if (stream) stream.getTracks().forEach(function (t) { t.stop(); });
            pc = null; stream = null; sender = null; pending = []; connected = false;
            return { type: "ok" };
        },
    };
    async function process(body) {
        var corrId = body.corrId, command = body.command || {}, resp;
        try {
            var f = api[command.type];
            resp = f ? await f(command) : { type: "error", message: "unknown command" };
        } catch (e) {
            resp = { type: "error", message: command.type + ": " + ((e && (e.name + " " + e.message)) || e) };
        }
        KlJmpNative({ corrId: corrId, resp: resp });
        return resp;
    }
    return { process: process };
})();
if (typeof module !== "undefined") module.exports = { KlJmpCall: KlJmpCall, setNative: function (f) { KlJmpNative = f; } };
