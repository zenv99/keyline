// Generates a NIP-01 event with nostr-tools (local only, no relays, no network) for the Kotlin interop test,
// and verifies an event produced by the Kotlin code.
import { finalizeEvent, verifyEvent, generateSecretKey } from 'nostr-tools/pure'
import fs from 'fs'
const sk = generateSecretKey()
const ev = finalizeEvent({ kind: 30078, created_at: 1795440000, tags: [['d', 'pc-reach:6498221542879223'], ['t', 'quote " backslash \\ newline \n tab \t']], content: 'héllo 😀\nline2 \\ "q"' }, sk)
fs.writeFileSync('../src/test/resources/nostr-tools-fixture.json', JSON.stringify(ev))
console.log('fixture written, self-verify:', verifyEvent(ev))
const k = process.argv[2]
if (k && fs.existsSync(k)) { const e = JSON.parse(fs.readFileSync(k, 'utf8')); console.log('kotlin event verifies in nostr-tools:', verifyEvent(e)) }
