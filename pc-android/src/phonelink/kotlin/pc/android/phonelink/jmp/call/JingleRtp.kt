/*
 * KeyLine: JMP calls (Jingle RTP, XEP-0166/0167/0176/0320/0293/0294/0338/0339/0353).
 *
 * Ported to Kotlin from Conversations (eu.siacs.conversations.xmpp.jingle: SessionDescription, RtpContentMap,
 * stanzas.RtpDescription, stanzas.IceUdpTransportInfo, stanzas.Group, JingleRtpConnection, JingleConnectionManager)
 * as shipped in Cheogram Android (https://git.singpolyma.net/cheogram-android, commit fb099f9b, Dec 14, 2026).
 * Conversations: Copyright (c) Daniel Gultsch and the Conversations contributors.
 * Cheogram Android: Copyright (c) Soprani.ca, Stephen Paul Weber and the Cheogram contributors.
 * KeyLine changes: Copyright (c) the KeyLine contributors.
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version. This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details. KeyLine as a whole is licensed under the GNU AGPL v3; section 13
 * of both licenses allows combining the two. See NOTICE.md.
 */
package pc.android.phonelink.jmp.call

import org.w3c.dom.Element
import org.w3c.dom.Node
import pc.android.phonelink.jmp.JmpXml

object JNs {
    const val JINGLE = "urn:xmpp:jingle:1"
    const val RTP = "urn:xmpp:jingle:apps:rtp:1"
    const val ICE = "urn:xmpp:jingle:transports:ice-udp:1"
    const val DTLS = "urn:xmpp:jingle:apps:dtls:0"
    const val FB = "urn:xmpp:jingle:apps:rtp:rtcp-fb:0"
    const val HDREXT = "urn:xmpp:jingle:apps:rtp:rtp-hdrext:0"
    const val SSMA = "urn:xmpp:jingle:apps:rtp:ssma:0"
    const val GROUPING = "urn:xmpp:jingle:apps:grouping:0"
    const val JMI = "urn:xmpp:jingle-message:0"
    const val ERRORS = "urn:xmpp:jingle:errors:1"
}

// ---------------------------------------------------------------- SDP (SessionDescription.java)

class SdpMedia(val media: String, val port: Int, val protocol: String, val formats: List<String>, val connection: String?, val attrs: List<Pair<String, String>>) {
    fun all(k: String) = attrs.filter { it.first == k }.map { it.second }
    fun one(k: String) = attrs.firstOrNull { it.first == k }?.second
    fun has(k: String) = attrs.any { it.first == k }
}

class Sdp(val version: Int, val name: String, val connection: String?, val attrs: List<Pair<String, String>>, val media: List<SdpMedia>) {
    fun one(k: String) = attrs.firstOrNull { it.first == k }?.second

    override fun toString(): String = buildString {
        append("v=").append(version).append(NL)
        append("o=- 8770656990916039506 2 IN IP4 127.0.0.1").append(NL)   // as Conversations: fixed origin line
        append("s=").append(name).append(NL)
        append("t=0 0").append(NL)
        if (connection != null) append("c=").append(connection).append(NL)
        attrs.forEach { appendAttr(it) }
        for (m in media) {
            append("m=").append(m.media).append(' ').append(m.port).append(' ').append(m.protocol)
            m.formats.forEach { append(' ').append(it) }
            append(NL)
            if (m.connection != null) append("c=").append(m.connection).append(NL)
            m.attrs.forEach { appendAttr(it) }
        }
    }
    private fun StringBuilder.appendAttr(a: Pair<String, String>) { append("a=").append(a.first); if (a.second.isNotEmpty()) append(':').append(a.second); append(NL) }

    companion object {
        const val NL = "\r\n"
        const val MEDIA_PROTOCOL = "UDP/TLS/RTP/SAVPF"
        const val MEDIA_PORT = 9
        const val CONNECTION = "IN IP4 0.0.0.0"

        fun parse(input: String): Sdp {
            var version = 0; var name = "-"; var conn: String? = null
            var sessionAttrs: List<Pair<String, String>> = emptyList()
            var attrs = ArrayList<Pair<String, String>>()
            val media = ArrayList<SdpMedia>()
            var cur: Array<Any?>? = null   // media, port, protocol, formats, connection
            fun closeMedia() { val c = cur ?: return; @Suppress("UNCHECKED_CAST") media += SdpMedia(c[0] as String, c[1] as Int, c[2] as String, c[3] as List<String>, c[4] as String?, attrs) }
            for (line in input.split('\n')) {
                val pair = line.trim().split("=", limit = 2)
                if (pair.size < 2 || pair[0].length != 1) continue
                val v = pair[1]
                when (pair[0][0]) {
                    'v' -> version = v.toIntOrNull() ?: 0
                    's' -> name = v
                    'c' -> { val c = cur; if (c != null) c[4] = v else conn = v }
                    'a' -> { val i = v.indexOf(':'); attrs.add(if (i < 0) v to "" else v.substring(0, i) to v.substring(i + 1)) }
                    'm' -> {
                        if (cur == null) sessionAttrs = attrs else closeMedia()
                        attrs = ArrayList()
                        val p = v.split(' ')
                        cur = arrayOf<Any?>(p.getOrElse(0) { "" }, p.getOrNull(1)?.toIntOrNull() ?: 0, p.getOrElse(2) { "" }, p.drop(3), null)
                    }
                }
            }
            if (cur == null) sessionAttrs = attrs else closeMedia()
            return Sdp(version, name, conn, sessionAttrs, media)
        }
    }
}

// ---------------------------------------------------------------- Jingle RTP model (RtpDescription / IceUdpTransportInfo / Group)

data class RtcpFb(val type: String, val subtype: String? = null)
data class PayloadType(val id: Int, val name: String, val clockrate: Int, val channels: Int = 1, val params: List<Pair<String, String>> = emptyList(), val fb: List<RtcpFb> = emptyList()) {
    fun rtpmap() = "$id $name/$clockrate" + if (channels > 1) "/$channels" else ""
}
data class HdrExt(val id: String, val uri: String)
data class Source(val ssrc: String, val params: List<Pair<String, String>>)
data class SourceGroup(val semantics: String, val ssrcs: List<String>)
data class Fingerprint(val hash: String, val value: String, val setup: String?)
data class Candidate(
    val foundation: String, val component: Int, val protocol: String, val priority: Long, val ip: String, val port: Int,
    val type: String, val generation: Int = 0, val id: String = "", val network: Int? = null, val relAddr: String? = null, val relPort: Int? = null,
) {
    /** The SDP "candidate:" value (IceUdpTransportInfo.Candidate.toSdpAttribute). */
    fun toSdp(ufrag: String?): String = buildString {
        append("candidate:").append(foundation).append(' ').append(component).append(' ').append(protocol).append(' ')
            .append(priority).append(' ').append(ip).append(' ').append(port).append(" typ ").append(type)
        if (relAddr != null && relPort != null) append(" raddr ").append(relAddr).append(" rport ").append(relPort)
        append(" generation ").append(generation)
        if (ufrag != null) append(" ufrag ").append(ufrag)
        if (network != null) append(" network-id ").append(network)
    }
    companion object {
        private val rnd = java.security.SecureRandom()
        /** Parses "candidate:..." (with or without the "candidate:" prefix, as WebRTC gives it). Null if malformed. */
        fun fromSdp(line: String, idGen: () -> String = { java.lang.Long.toHexString(rnd.nextLong() ushr 4) }): Candidate? {
            val p = line.trim().removePrefix("a=").removePrefix("candidate:").split(' ').filter { it.isNotEmpty() }
            if (p.size < 8 || p[6] != "typ") return null
            val extra = HashMap<String, String>()
            var i = 8; while (i + 1 < p.size) { extra[p[i]] = p[i + 1]; i += 2 }
            return Candidate(p[0], p[1].toIntOrNull() ?: return null, p[2].lowercase(), p[3].toLongOrNull() ?: return null, p[4], p[5].toIntOrNull() ?: return null,
                p[7], extra["generation"]?.toIntOrNull() ?: 0, idGen(), extra["network-id"]?.toIntOrNull(), extra["raddr"], extra["rport"]?.toIntOrNull())
        }
    }
}
data class Transport(val ufrag: String?, val pwd: String?, val fingerprint: Fingerprint?, val candidates: List<Candidate> = emptyList(), val iceOptions: List<String> = emptyList())
data class RtpContent(
    val name: String, val media: String, val creator: String = "initiator", val senders: String = "both",
    val payloads: List<PayloadType> = emptyList(), val fbAll: List<RtcpFb> = emptyList(), val hdrExts: List<HdrExt> = emptyList(),
    val extmapAllowMixed: Boolean = false, val sources: List<Source> = emptyList(), val groups: List<SourceGroup> = emptyList(),
    val rtcpMux: Boolean = true, val transport: Transport,
)
data class ContentGroup(val semantics: String, val names: List<String>)
data class JingleRtp(val contents: List<RtpContent>, val group: ContentGroup? = null)

/** Jingle <-> SDP (SessionDescription.of(RtpContentMap) and RtpContentMap.of(SessionDescription)). */
object JingleSdp {
    /** SDP (from WebRTC) to Jingle contents. [isInitiator]: this side started the session (direction -> senders). */
    fun fromSdp(sdp: Sdp, isInitiator: Boolean): JingleRtp {
        val contents = sdp.media.filter { it.media == "audio" || it.media == "video" }.map { m ->
            val name = m.one("mid") ?: throw IllegalArgumentException("media has no mid")
            val fmtp = m.all("fmtp").associate { it.substringBefore(' ') to it.substringAfter(' ', "") }
            val fbs = m.all("rtcp-fb").map { it.split(' ').filter { s -> s.isNotEmpty() } }.filter { it.size >= 2 }
            val payloads = m.formats.mapNotNull { f ->
                val id = f.toIntOrNull() ?: return@mapNotNull null
                val map = m.all("rtpmap").firstOrNull { it.substringBefore(' ') == f }?.substringAfter(' ')?.split('/') ?: return@mapNotNull null
                PayloadType(id, map[0], map.getOrNull(1)?.toIntOrNull() ?: 0, map.getOrNull(2)?.toIntOrNull() ?: 1,
                    fmtp[f]?.let { parseFmtp(it) } ?: emptyList(),
                    fbs.filter { it[0] == f && it[1] != "trr-int" }.map { RtcpFb(it[1], it.getOrNull(2)) })
            }
            val senders = when {
                m.has("sendonly") -> if (isInitiator) "initiator" else "responder"
                m.has("recvonly") -> if (isInitiator) "responder" else "initiator"
                m.has("inactive") -> "none"
                else -> "both"
            }
            val sources = LinkedHashMap<String, MutableList<Pair<String, String>>>()
            m.all("ssrc").forEach { a ->
                val id = a.substringBefore(' '); val kv = a.substringAfter(' ', "")
                val l = sources.getOrPut(id) { ArrayList() }
                if (kv.isNotEmpty()) l.add(kv.substringBefore(':') to kv.substringAfter(':', ""))
            }
            val fp = m.one("fingerprint") ?: sdp.one("fingerprint")
            RtpContent(
                name = name, media = m.media, senders = senders, payloads = payloads,
                fbAll = fbs.filter { it[0] == "*" && it[1] != "trr-int" }.map { RtcpFb(it[1], it.getOrNull(2)) },
                hdrExts = m.all("extmap").mapNotNull { e -> val p = e.split(' '); if (p.size < 2) null else HdrExt(p[0].substringBefore('/'), p[1]) },
                extmapAllowMixed = m.has("extmap-allow-mixed") || sdp.attrs.any { it.first == "extmap-allow-mixed" },
                sources = sources.map { (k, v) -> Source(k, v) },
                groups = m.all("ssrc-group").map { g -> val p = g.split(' '); SourceGroup(p[0], p.drop(1)) },
                rtcpMux = m.has("rtcp-mux"),
                transport = Transport(
                    m.one("ice-ufrag") ?: sdp.one("ice-ufrag"), m.one("ice-pwd") ?: sdp.one("ice-pwd"),
                    fp?.let { val p = it.split(' ', limit = 2); Fingerprint(p[0], p.getOrElse(1) { "" }, m.one("setup") ?: sdp.one("setup")) },
                    m.all("candidate").mapNotNull { Candidate.fromSdp(it) },
                    (m.one("ice-options") ?: sdp.one("ice-options"))?.split(' ')?.filter { it.isNotEmpty() } ?: emptyList(),
                ),
            )
        }
        val group = sdp.one("group")?.split(' ')?.let { ContentGroup(it[0], it.drop(1)) }
        return JingleRtp(contents, group)
    }

    private fun parseFmtp(s: String): List<Pair<String, String>> =
        if (!s.contains('=')) listOf("" to s.trim())   // e.g. telephone-event "0-16"
        else s.split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { it.substringBefore('=') to it.substringAfter('=', "") }

    /** Jingle contents to SDP for WebRTC. [isOffer]: from a session-initiate (setup defaults to actpass) vs an accept. */
    fun toSdp(j: JingleRtp, isOffer: Boolean, isInitiator: Boolean): Sdp {
        val session = ArrayList<Pair<String, String>>()
        // Fix (My Number calls): the WebView runs WebRTC with bundlePolicy "max-bundle", and Chrome's offer has
        // "a=group:BUNDLE 0". JMP's gateway (Asterisk) never sends a BUNDLE group, so the answer built here had none and
        // Chrome refused it ("Answer cannot remove m= section ... from already-established BUNDLE group"); an incoming
        // offer without BUNDLE was refused too ("max-bundle configured but session description has no BUNDLE group").
        // Both ended as "Call failed. Check your connection and try again." Jingle has no BUNDLE element, so add the group
        // for all contents when the Jingle carries none.
        val group = j.group ?: j.contents.takeIf { it.isNotEmpty() }?.let { cs -> ContentGroup("BUNDLE", cs.map { it.name }) }
        group?.let { session += "group" to (it.semantics + " " + it.names.joinToString(" ")) }
        session += "msid-semantic" to " WMS my-media-stream"
        val media = j.contents.map { c ->
            val a = ArrayList<Pair<String, String>>()
            val t = c.transport
            val ufrag = requireNotNull(t.ufrag) { "transport has no ufrag" }; val pwd = requireNotNull(t.pwd) { "transport has no pwd" }
            a += "ice-ufrag" to ufrag; a += "ice-pwd" to pwd
            a += "ice-options" to (t.iceOptions.ifEmpty { listOf("trickle") }).joinToString(" ")
            t.fingerprint?.let { f ->
                a += "fingerprint" to (f.hash + " " + f.value)
                a += "setup" to (f.setup ?: if (isOffer) "actpass" else "active")
            }
            for (p in c.payloads) {
                a += "rtpmap" to p.rtpmap()
                if (p.params.isNotEmpty()) a += "fmtp" to (p.id.toString() + " " +
                    if (p.params.size == 1 && p.params[0].first.isEmpty()) p.params[0].second else p.params.joinToString(";") { it.first + "=" + it.second })
                p.fb.forEach { a += "rtcp-fb" to (p.id.toString() + " " + it.type + (it.subtype?.let { s -> " " + s } ?: "")) }
            }
            c.fbAll.forEach { a += "rtcp-fb" to ("* " + it.type + (it.subtype?.let { s -> " " + s } ?: "")) }
            c.hdrExts.forEach { a += "extmap" to (it.id + " " + it.uri) }
            if (c.extmapAllowMixed) a += "extmap-allow-mixed" to ""
            c.groups.forEach { g -> a += "ssrc-group" to (g.semantics + " " + g.ssrcs.joinToString(" ")) }
            c.sources.forEach { s -> s.params.forEach { (k, v) -> a += "ssrc" to (s.ssrc + " " + k + ":" + v.trim()) } }
            a += "mid" to c.name
            if (c.rtcpMux || group != null) a += "rtcp-mux" to ""
            a += when (c.senders) {
                "none" -> "inactive"
                "initiator" -> if (isInitiator) "sendonly" else "recvonly"
                "responder" -> if (isInitiator) "recvonly" else "sendonly"
                else -> "sendrecv"
            } to ""
            SdpMedia(c.media, Sdp.MEDIA_PORT, Sdp.MEDIA_PROTOCOL, c.payloads.map { it.id.toString() }, Sdp.CONNECTION, a)
        }
        return Sdp(0, "-", null, session, media)
    }
}

// ---------------------------------------------------------------- Jingle XML

data class JingleIq(
    val action: String, val sid: String, val initiator: String?, val responder: String?,
    val rtp: JingleRtp, val reason: String?, val reasonText: String? = null,
)

object JingleXml {
    private fun e(s: String) = JmpXml.esc(s)

    fun candidate(c: Candidate) = buildString {
        append("<candidate component='").append(c.component).append("' foundation='").append(e(c.foundation))
            .append("' generation='").append(c.generation).append("' id='").append(e(c.id)).append("' ip='").append(e(c.ip))
        if (c.network != null) append("' network='").append(c.network)
        append("' port='").append(c.port).append("' priority='").append(c.priority).append("' protocol='").append(e(c.protocol))
        if (c.relAddr != null && c.relPort != null) append("' rel-addr='").append(e(c.relAddr)).append("' rel-port='").append(c.relPort)
        append("' type='").append(e(c.type)).append("'/>")
    }

    fun transport(t: Transport, withFingerprint: Boolean = true) = buildString {
        append("<transport xmlns='").append(JNs.ICE).append('\'')
        if (t.ufrag != null) append(" ufrag='").append(e(t.ufrag)).append('\'')
        if (t.pwd != null) append(" pwd='").append(e(t.pwd)).append('\'')
        append('>')
        if (withFingerprint) t.fingerprint?.let { f ->
            append("<fingerprint xmlns='").append(JNs.DTLS).append("' hash='").append(e(f.hash)).append('\'')
            if (f.setup != null) append(" setup='").append(e(f.setup)).append('\'')
            append('>').append(e(f.value)).append("</fingerprint>")
        }
        t.candidates.forEach { append(candidate(it)) }
        append("</transport>")
    }

    private fun fb(f: RtcpFb) = "<rtcp-fb xmlns='" + JNs.FB + "' type='" + e(f.type) + "'" + (f.subtype?.let { " subtype='" + e(it) + "'" } ?: "") + "/>"

    fun content(c: RtpContent, withDescription: Boolean = true) = buildString {
        append("<content creator='").append(e(c.creator)).append("' name='").append(e(c.name)).append("' senders='").append(e(c.senders)).append("'>")
        if (withDescription) {
            append("<description xmlns='").append(JNs.RTP).append("' media='").append(e(c.media)).append("'>")
            for (p in c.payloads) {
                append("<payload-type id='").append(p.id).append("' name='").append(e(p.name)).append("' clockrate='").append(p.clockrate).append('\'')
                if (p.channels > 1) append(" channels='").append(p.channels).append('\'')
                append('>')
                p.params.forEach { (k, v) -> append("<parameter name='").append(e(k)).append("' value='").append(e(v)).append("'/>") }
                p.fb.forEach { append(fb(it)) }
                append("</payload-type>")
            }
            c.fbAll.forEach { append(fb(it)) }
            c.hdrExts.forEach { append("<rtp-hdrext xmlns='").append(JNs.HDREXT).append("' id='").append(e(it.id)).append("' uri='").append(e(it.uri)).append("'/>") }
            if (c.extmapAllowMixed) append("<extmap-allow-mixed xmlns='").append(JNs.HDREXT).append("'/>")
            c.groups.forEach { g -> append("<ssrc-group xmlns='").append(JNs.SSMA).append("' semantics='").append(e(g.semantics)).append("'>"); g.ssrcs.forEach { append("<source ssrc='").append(e(it)).append("'/>") }; append("</ssrc-group>") }
            c.sources.forEach { s -> append("<source xmlns='").append(JNs.SSMA).append("' ssrc='").append(e(s.ssrc)).append("'>"); s.params.forEach { (k, v) -> append("<parameter name='").append(e(k)).append("' value='").append(e(v)).append("'/>") }; append("</source>") }
            if (c.rtcpMux) append("<rtcp-mux/>")
            append("</description>")
        }
        append(transport(c.transport, withDescription))
        append("</content>")
    }

    /** The <jingle/> IQ child. [reason] for session-terminate (success, decline, busy, cancel, failed-application, ...). */
    fun jingle(action: String, sid: String, initiator: String? = null, responder: String? = null, rtp: JingleRtp? = null,
               reason: String? = null, withDescription: Boolean = true) = buildString {
        append("<jingle xmlns='").append(JNs.JINGLE).append("' action='").append(e(action)).append("' sid='").append(e(sid)).append('\'')
        if (initiator != null) append(" initiator='").append(e(initiator)).append('\'')
        if (responder != null) append(" responder='").append(e(responder)).append('\'')
        append('>')
        rtp?.contents?.forEach { append(content(it, withDescription)) }
        if (withDescription) rtp?.group?.let { g -> append("<group xmlns='").append(JNs.GROUPING).append("' semantics='").append(e(g.semantics)).append("'>"); g.names.forEach { append("<content name='").append(e(it)).append("'/>") }; append("</group>") }
        if (reason != null) append("<reason><").append(e(reason)).append("/></reason>")
        append("</jingle>")
    }

    private fun Element.kids(name: String? = null, ns: String? = null): List<Element> {
        val out = ArrayList<Element>(); val n = childNodes
        for (i in 0 until n.length) { val c = n.item(i); if (c.nodeType == Node.ELEMENT_NODE && (name == null || local(c) == name) && (ns == null || c.namespaceURI == ns)) out += c as Element }
        return out
    }
    private fun local(n: Node): String = n.localName ?: n.nodeName.substringAfter(':')
    private fun Element.a(x: String): String? = getAttribute(x).takeIf { hasAttribute(x) }

    fun parse(xml: String): JingleIq {
        val j = JmpXml.parse(xml)
        require(local(j) == "jingle" && j.namespaceURI == JNs.JINGLE) { "not jingle" }
        val contents = j.kids("content").map { c ->
            val d = c.kids("description", JNs.RTP).firstOrNull()
            val t = c.kids("transport", JNs.ICE).firstOrNull()
            fun fbs(el: Element) = el.kids("rtcp-fb", JNs.FB).map { RtcpFb(it.a("type") ?: "", it.a("subtype")) }
            RtpContent(
                name = c.a("name") ?: "", media = d?.a("media") ?: "audio", creator = c.a("creator") ?: "initiator", senders = c.a("senders") ?: "both",
                payloads = d?.kids("payload-type")?.map { p ->
                    PayloadType(p.a("id")?.toIntOrNull() ?: -1, p.a("name") ?: "", p.a("clockrate")?.toIntOrNull() ?: 0, p.a("channels")?.toIntOrNull() ?: 1,
                        p.kids("parameter").map { (it.a("name") ?: "") to (it.a("value") ?: "") }, fbs(p))
                }?.filter { it.id >= 0 } ?: emptyList(),
                fbAll = d?.let { fbs(it) } ?: emptyList(),
                hdrExts = d?.kids("rtp-hdrext", JNs.HDREXT)?.map { HdrExt(it.a("id") ?: "", it.a("uri") ?: "") } ?: emptyList(),
                extmapAllowMixed = d?.kids("extmap-allow-mixed", JNs.HDREXT)?.isNotEmpty() == true,
                sources = d?.kids("source", JNs.SSMA)?.map { s -> Source(s.a("ssrc") ?: "", s.kids("parameter").map { (it.a("name") ?: "") to (it.a("value") ?: "") }) } ?: emptyList(),
                groups = d?.kids("ssrc-group", JNs.SSMA)?.map { g -> SourceGroup(g.a("semantics") ?: "", g.kids("source").mapNotNull { it.a("ssrc") }) } ?: emptyList(),
                rtcpMux = d?.kids("rtcp-mux")?.isNotEmpty() == true,
                transport = Transport(
                    t?.a("ufrag"), t?.a("pwd"),
                    t?.kids("fingerprint", JNs.DTLS)?.firstOrNull()?.let { f -> Fingerprint(f.a("hash") ?: "", (f.textContent ?: "").trim(), f.a("setup")) },
                    t?.kids("candidate")?.mapNotNull { k ->
                        Candidate(k.a("foundation") ?: return@mapNotNull null, k.a("component")?.toIntOrNull() ?: return@mapNotNull null, k.a("protocol") ?: "udp",
                            k.a("priority")?.toLongOrNull() ?: 0, k.a("ip") ?: return@mapNotNull null, k.a("port")?.toIntOrNull() ?: return@mapNotNull null,
                            k.a("type") ?: "host", k.a("generation")?.toIntOrNull() ?: 0, k.a("id") ?: "", k.a("network")?.toIntOrNull(), k.a("rel-addr"), k.a("rel-port")?.toIntOrNull())
                    } ?: emptyList(),
                ),
            )
        }
        val group = j.kids("group", JNs.GROUPING).firstOrNull()?.let { g -> ContentGroup(g.a("semantics") ?: "BUNDLE", g.kids("content").mapNotNull { it.a("name") }) }
        val reasonEl = j.kids("reason").firstOrNull()
        val reason = reasonEl?.kids()?.firstOrNull { local(it) != "text" }?.let { local(it) }
        return JingleIq(j.a("action") ?: "", j.a("sid") ?: "", j.a("initiator"), j.a("responder"), JingleRtp(contents, group), reason, reasonEl?.kids("text")?.firstOrNull()?.textContent)
    }
}
