package pc.android

import pc.identity.*
import java.io.File

/**
 * TOFU pins for SimpleX contacts: pins SimpleX's per-connection security code (derived from both sides' keys) the first
 * time a call or chat sees it. A different code later = key change → red banner on the call screen until accepted.
 */
class CodePinStore(private val file: File) {
    enum class Observation { FIRST_USE, SAME, CHANGED }
    private fun load(): MutableMap<String, String> = if (!file.exists()) mutableMapOf() else CanonicalReader(file.readBytes(), "pc-codepins-v1").run {
        val n = u64().toInt(); val m = LinkedHashMap<String, String>(); repeat(n) { m[str()] = str() }; end(); m }
    private fun save(m: Map<String, String>) { file.parentFile?.mkdirs(); val w = CanonicalWriter("pc-codepins-v1").u64(m.size.toLong()); m.forEach { (k, v) -> w.str(k).str(v) }
        val tmp = File(file.path + ".tmp"); tmp.writeBytes(w.toByteArray()); check(tmp.renameTo(file)) }
    @Synchronized fun observe(id: String, code: String): Observation {
        val norm = code.filter { it.isDigit() }; val m = load()
        return when (val p = m[id]) { null -> { m[id] = norm; save(m); Observation.FIRST_USE }; norm -> Observation.SAME; else -> Observation.CHANGED }
    }
    /** "I know, they got a new phone". */
    @Synchronized fun accept(id: String, code: String) { val m = load(); m[id] = code.filter { it.isDigit() }; save(m) }
}
