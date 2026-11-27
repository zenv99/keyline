package pc.android.port

import java.security.SecureRandom

data class PortDraft(
    val phoneNumber: String = "",
    val losingCarrier: String = "",
    val accountNumber: String = "",
    val portOutPin: String = "",
    val authorizedName: String = "",
    val serviceAddress: String = "",
    val loaAccepted: Boolean = false,
)

enum class PortStage { FORM, REVIEW, CONFIRMATION }

enum class PortStatus { SAVED, SUBMITTED_TO_CARRIER, CARRIER_SUBMIT_FAILED }

data class NormalizedPort(
    val phoneNumber: String,
    val displayNumber: String,
    val losingCarrier: String,
    val accountNumber: String,
    val portOutPin: String,
    val authorizedName: String,
    val serviceAddress: String,
)

data class PortRecord(
    val reference: String,
    val status: PortStatus,
    val phoneNumber: String,
    val displayNumber: String,
    val losingCarrier: String,
    val accountNumber: String,
    val portOutPin: String,
    val authorizedName: String,
    val serviceAddress: String,
    val loaAcceptedAt: String,
    val createdAt: String,
    val carrierReference: String? = null,
    val carrierError: String? = null,
    val nextSteps: List<String>,
)

data class PortStep(val id: String, val title: String, val detail: String)

val PORT_FIELDS = listOf("phoneNumber", "losingCarrier", "accountNumber", "portOutPin", "authorizedName", "serviceAddress", "loaAccepted")

const val LOA_STATEMENT =
    "I am the account holder, or I am allowed to act for them. I authorize KeyLine to ask the current carrier to move this number. KeyLine will not send this request to a carrier until a carrier porting connection is configured."

val PORT_TIMELINE = listOf(
    PortStep("check", "Check the number", "KeyLine checks the number, the carrier account, and the port-out PIN before the request is stored."),
    PortStep("loa", "Letter of authorization", "You accept the letter of authorization. The acceptance is stored with the request."),
    PortStep("submit", "Submit", "You get a port reference as soon as the request is saved."),
    PortStep("carrier", "Carrier processing", "After a carrier porting API is connected, the losing carrier usually takes 1 to 10 business days. Wireless ports are often shorter. Nothing is sent to a carrier before that connection exists."),
    PortStep("cutover", "Number moves", "The number is ready here when the carrier confirms the port. Until then, keep using it with the current carrier."),
)

sealed class PhoneResult {
    data class Ok(val e164: String) : PhoneResult()
    data class Err(val error: String) : PhoneResult()
}

fun normalizePhone(input: String): PhoneResult {
    val compact = input.trim().replace(Regex("[\\s().-]"), "")
    if (!compact.startsWith("+")) return PhoneResult.Err("Enter the number in international format, starting with + and the country calling code.")
    val digits = compact.drop(1)
    if (!digits.matches(Regex("^\\d{8,15}$"))) return PhoneResult.Err("Use 8 to 15 digits after the +.")
    return PhoneResult.Ok("+$digits")
}

fun formatPhone(e164: String): String {
    val parsed = normalizePhone(e164) as? PhoneResult.Ok ?: error("invalid e164")
    val digits = parsed.e164.drop(1)
    if (digits.startsWith("1") && digits.length == 11) return "+1 ${digits.substring(1, 4)} ${digits.substring(4, 7)} ${digits.substring(7)}"
    val country = if (digits.length > 10) digits.substring(0, digits.length - 10) else digits.substring(0, minOf(3, digits.length))
    val rest = digits.substring(country.length)
    val groups = rest.chunked(3)
    return (listOf("+$country") + groups).joinToString(" ")
}

fun validatePortDraft(draft: PortDraft): Pair<NormalizedPort?, Map<String, String>> {
    val errors = mutableMapOf<String, String>()
    val phone = normalizePhone(draft.phoneNumber)
    if (phone is PhoneResult.Err) errors["phoneNumber"] = phone.error
    val carrier = draft.losingCarrier.trim()
    if (carrier.length < 2 || carrier.length > 80) errors["losingCarrier"] = "Enter the current carrier name."
    val account = draft.accountNumber.trim()
    if (!account.matches(Regex("^[A-Za-z0-9-]{4,30}$"))) errors["accountNumber"] = "Enter the carrier account number (4 to 30 letters, digits, or dashes)."
    val pin = draft.portOutPin.trim()
    if (!pin.matches(Regex("^\\d{4,15}$"))) errors["portOutPin"] = "Enter the port-out PIN from the current carrier (4 to 15 digits)."
    val name = draft.authorizedName.trim().replace(Regex("\\s+"), " ")
    if (name.length < 2 || name.length > 80) errors["authorizedName"] = "Enter the name of the person authorized on the account."
    val address = draft.serviceAddress.trim().replace(Regex("\\s+"), " ")
    if (address.length < 8 || address.length > 160) errors["serviceAddress"] = "Enter the service address on the carrier account."
    if (!draft.loaAccepted) errors["loaAccepted"] = "Accept the letter of authorization to continue."
    if (phone !is PhoneResult.Ok || errors.isNotEmpty()) return null to errors
    return NormalizedPort(phone.e164, formatPhone(phone.e164), carrier, account, pin, name, address) to emptyMap()
}

fun newPortReference(nowMs: Long = System.currentTimeMillis(), random: SecureRandom = SecureRandom()): String {
    val bytes = ByteArray(4); random.nextBytes(bytes)
    val hex = bytes.joinToString("") { "%02X".format(it) }
    return "KL-PORT-${nowMs.toString(36).uppercase()}-$hex"
}

fun nextStepsFor(status: PortStatus, carrierReference: String?): List<String> = when (status) {
    PortStatus.SUBMITTED_TO_CARRIER -> listOf(
        "Keep reference ${carrierReference ?: ""}.".trim(),
        "The carrier accepted the submission.",
        "Processing usually takes 1 to 10 business days.",
        "The number stays with the current carrier until the carrier confirms the move.",
    )
    PortStatus.CARRIER_SUBMIT_FAILED -> listOf(
        "The request is saved on this device.",
        "The carrier connection did not accept it, so it was not marked complete.",
        "Correct the carrier credentials and submit the saved request again.",
    )
    PortStatus.SAVED -> listOf(
        "Keep the KeyLine port reference.",
        "The request is saved on this device.",
        "It has not been sent to a carrier, because no carrier porting API is configured.",
        "The number stays with the current carrier until a carrier accepts the port.",
    )
}

class MemoryPortStore {
    private val records = linkedMapOf<String, PortRecord>()
    @Synchronized fun save(record: PortRecord) { records[record.reference] = record }
    @Synchronized fun get(reference: String): PortRecord? = records[reference]
    @Synchronized fun all(): List<PortRecord> = records.values.toList()
}

/** Local-only submit: stores the request and returns a KL-PORT-… reference. No carrier is contacted until a gateway is configured. */
fun submitPort(draft: PortDraft, store: MemoryPortStore, nowMs: Long = System.currentTimeMillis(), reference: String = newPortReference(nowMs)): Pair<PortRecord?, Map<String, String>> {
    val (value, errors) = validatePortDraft(draft)
    if (value == null) return null to errors
    val iso = java.time.Instant.ofEpochMilli(nowMs).toString()
    val record = PortRecord(
        reference = reference, status = PortStatus.SAVED,
        phoneNumber = value.phoneNumber, displayNumber = value.displayNumber,
        losingCarrier = value.losingCarrier, accountNumber = value.accountNumber, portOutPin = value.portOutPin,
        authorizedName = value.authorizedName, serviceAddress = value.serviceAddress,
        loaAcceptedAt = iso, createdAt = iso, nextSteps = nextStepsFor(PortStatus.SAVED, null),
    )
    store.save(record)
    return record to emptyMap()
}
