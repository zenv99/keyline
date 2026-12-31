package pc.android.bridges.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions

import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.android.home.KeylineColors

data class BridgeCountry(
    val iso: String,
    val name: String,
    val flag: String,
    val dialCode: String,
) {
    val dialDigits: String get() = dialCode.filter { it.isDigit() }
}

val BRIDGE_COUNTRIES: List<BridgeCountry> = listOf(
    BridgeCountry("US", "United States", "🇺🇸", "+1"),
    BridgeCountry("CA", "Canada", "🇨🇦", "+1"),
    BridgeCountry("GB", "United Kingdom", "🇬🇧", "+44"),
    BridgeCountry("ID", "Indonesia", "🇮🇩", "+62"),
    BridgeCountry("AU", "Australia", "🇦🇺", "+61"),
    BridgeCountry("DE", "Germany", "🇩🇪", "+49"),
    BridgeCountry("FR", "France", "🇫🇷", "+33"),
    BridgeCountry("ES", "Spain", "🇪🇸", "+34"),
    BridgeCountry("IT", "Italy", "🇮🇹", "+39"),
    BridgeCountry("NL", "Netherlands", "🇳🇱", "+31"),
    BridgeCountry("CH", "Switzerland", "🇨🇭", "+41"),
    BridgeCountry("SE", "Sweden", "🇸🇪", "+46"),
    BridgeCountry("NO", "Norway", "🇳🇴", "+47"),
    BridgeCountry("DK", "Denmark", "🇩🇰", "+45"),
    BridgeCountry("FI", "Finland", "🇫🇮", "+358"),
    BridgeCountry("PL", "Poland", "🇵🇱", "+48"),
    BridgeCountry("IE", "Ireland", "🇮🇪", "+353"),
    BridgeCountry("PT", "Portugal", "🇵🇹", "+351"),
    BridgeCountry("BE", "Belgium", "🇧🇪", "+32"),
    BridgeCountry("AT", "Austria", "🇦🇹", "+43"),
    BridgeCountry("MX", "Mexico", "🇲🇽", "+52"),
    BridgeCountry("BR", "Brazil", "🇧🇷", "+55"),
    BridgeCountry("AR", "Argentina", "🇦🇷", "+54"),
    BridgeCountry("CO", "Colombia", "🇨🇴", "+57"),
    BridgeCountry("CL", "Chile", "🇨🇱", "+56"),
    BridgeCountry("IN", "India", "🇮🇳", "+91"),
    BridgeCountry("JP", "Japan", "🇯🇵", "+81"),
    BridgeCountry("KR", "South Korea", "🇰🇷", "+82"),
    BridgeCountry("SG", "Singapore", "🇸🇬", "+65"),
    BridgeCountry("MY", "Malaysia", "🇲🇾", "+60"),
    BridgeCountry("TH", "Thailand", "🇹🇭", "+66"),
    BridgeCountry("PH", "Philippines", "🇵🇭", "+63"),
    BridgeCountry("VN", "Vietnam", "🇻🇳", "+84"),
    BridgeCountry("TW", "Taiwan", "🇹🇼", "+886"),
    BridgeCountry("HK", "Hong Kong", "🇭🇰", "+852"),
    BridgeCountry("NZ", "New Zealand", "🇳🇿", "+64"),
    BridgeCountry("ZA", "South Africa", "🇿🇦", "+27"),
    BridgeCountry("AE", "United Arab Emirates", "🇦🇪", "+971"),
    BridgeCountry("IL", "Israel", "🇮🇱", "+972"),
    BridgeCountry("TR", "Turkey", "🇹🇷", "+90"),
    BridgeCountry("UA", "Ukraine", "🇺🇦", "+380"),
)

val DEFAULT_BRIDGE_COUNTRY: BridgeCountry = BRIDGE_COUNTRIES.first()

fun bridgeCountryByIso(iso: String): BridgeCountry =
    BRIDGE_COUNTRIES.firstOrNull { it.iso.equals(iso, ignoreCase = true) } ?: DEFAULT_BRIDGE_COUNTRY

sealed class BridgePhoneValidation {
    /** [e164] starts with '+', [digitsOnly] has no '+' (used by whatsmeow PairPhone). */
    data class Valid(val e164: String, val digitsOnly: String) : BridgePhoneValidation()
    data class Invalid(val message: String) : BridgePhoneValidation()
}

/**
 * Accepts any common phone format (spaces, dashes, brackets, dots, leading 0, 00, or +)
 * and normalizes to E.164 using [selectedCountry] when no explicit country prefix is typed.
 */
fun normalizeBridgePhone(
    rawInput: String,
    selectedCountry: BridgeCountry = DEFAULT_BRIDGE_COUNTRY,
): BridgePhoneValidation {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) {
        return BridgePhoneValidation.Invalid("Enter your phone number. Example: +1 555 123 4567")
    }
    if (trimmed.any { it.isLetter() }) {
        return BridgePhoneValidation.Invalid("Use digits only. Example: +1 555 123 4567")
    }
    // Strip optional trunk zero marker like "+44 (0) 7700 900123" or "+62 [0] 812..."
    val withoutTrunkMarker = trimmed.replace(Regex("[(\\[]\\s*0\\s*[)\\]]"), "")
    val explicitPlus = withoutTrunkMarker.startsWith("+")
    val explicit00 = !explicitPlus && withoutTrunkMarker.startsWith("00")
    val rawDigits = withoutTrunkMarker.filter { it.isDigit() }
    if (rawDigits.isEmpty()) {
        return BridgePhoneValidation.Invalid("Enter your phone number. Example: +1 555 123 4567")
    }

    val fullDigits = when {
        explicitPlus -> rawDigits.dropWhile { it == '0' }
        explicit00 -> rawDigits.drop(2).dropWhile { it == '0' }
        else -> {
            val local = rawDigits.dropWhile { it == '0' }
            if (local.isEmpty()) {
                return BridgePhoneValidation.Invalid("Enter your phone number. Example: +1 555 123 4567")
            }
            val dial = selectedCountry.dialDigits
            // If US/Canada (+1) is selected and the user pasted 11 digits starting with 1, don't double the 1.
            if (dial == "1" && local.length == 11 && local.startsWith("1")) {
                local
            } else {
                dial + local
            }
        }
    }

    if (fullDigits.isEmpty() || fullDigits.startsWith("0")) {
        return BridgePhoneValidation.Invalid("Enter a valid phone number. Example: +1 555 123 4567")
    }
    // NANP (+1) numbers are always 11 digits total (1 + 10-digit subscriber number).
    if (fullDigits.startsWith("1")) {
        if (fullDigits.length < 11) {
            return BridgePhoneValidation.Invalid("Number is too short. Example: +1 555 123 4567")
        }
        if (fullDigits.length > 11) {
            return BridgePhoneValidation.Invalid("Number is too long. Example: +1 555 123 4567")
        }
    } else {
        if (fullDigits.length < 7) {
            return BridgePhoneValidation.Invalid("Number is too short. Example: +1 555 123 4567")
        }
        if (fullDigits.length > 15) {
            return BridgePhoneValidation.Invalid("Number is too long. Example: +1 555 123 4567")
        }
    }

    return BridgePhoneValidation.Valid(e164 = "+$fullDigits", digitsOnly = fullDigits)
}

@Composable
internal fun BridgePhoneNumberField(
    countryIso: String,
    onCountryChange: (String) -> Unit,
    numberInput: String,
    onNumberChange: (String) -> Unit,
    fieldTag: String,
    label: String = "Phone number",
    placeholder: String = "555 123 4567",
    showEmptyError: Boolean = false,
) {
    val focusManager = LocalFocusManager.current
    val country = remember(countryIso) { bridgeCountryByIso(countryIso) }
    var pickerOpen by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    val validation = remember(numberInput, country) { normalizeBridgePhone(numberInput, country) }
    val inlineError = when {
        numberInput.isBlank() && !showEmptyError -> null
        validation is BridgePhoneValidation.Invalid -> validation.message
        else -> null
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .height(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(KeylineColors.Surface)
                    .border(1.dp, KeylineColors.Outline, RoundedCornerShape(14.dp))
                    .clickable {
                        focusManager.clearFocus()
                        search = ""
                        pickerOpen = true
                    }
                    .padding(horizontal = 12.dp)
                    .testTag("kl-phone-country-btn"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${country.flag} ${country.dialCode} ▾",
                    color = KeylineColors.Text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
            OutlinedTextField(
                value = numberInput,
                onValueChange = onNumberChange,
                label = { Text(label) },
                placeholder = { Text(placeholder, color = KeylineColors.Dim) },
                singleLine = true,
                isError = inlineError != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = KeylineColors.Accent,
                    unfocusedBorderColor = KeylineColors.Outline,
                    errorBorderColor = KeylineColors.Red,
                    focusedContainerColor = KeylineColors.Surface,
                    unfocusedContainerColor = KeylineColors.Surface,
                    errorContainerColor = KeylineColors.Surface,
                    focusedTextColor = KeylineColors.Text,
                    unfocusedTextColor = KeylineColors.Text,
                    errorTextColor = KeylineColors.Text,
                    focusedLabelColor = KeylineColors.Accent,
                    unfocusedLabelColor = KeylineColors.Muted,
                    errorLabelColor = KeylineColors.Red,
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).testTag(fieldTag),
            )
        }
        if (inlineError != null) {
            Text(
                text = inlineError,
                color = KeylineColors.Red,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 4.dp).testTag("kl-phone-inline-error"),
            )
        } else {
            Text(
                text = "Example: +1 555 123 4567",
                color = KeylineColors.Muted,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 4.dp).testTag("kl-phone-example"),
            )
        }

        if (pickerOpen) {
        val filtered = remember(search) {
            val q = search.trim()
            if (q.isEmpty()) BRIDGE_COUNTRIES
            else BRIDGE_COUNTRIES.filter {
                it.name.contains(q, ignoreCase = true) ||
                    it.dialCode.contains(q) ||
                    it.iso.equals(q, ignoreCase = true)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(KeylineColors.Surface)
                .border(1.dp, KeylineColors.Outline, RoundedCornerShape(14.dp))
                .padding(12.dp)
                .testTag("kl-phone-country-picker"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Pick country", color = KeylineColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { pickerOpen = false }) {
                    Text("Close", color = KeylineColors.Muted, fontSize = 13.sp)
                }
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search country or code", color = KeylineColors.Dim) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = KeylineColors.Accent,
                    unfocusedBorderColor = KeylineColors.Outline,
                    focusedContainerColor = KeylineColors.Obsidian,
                    unfocusedContainerColor = KeylineColors.Obsidian,
                    focusedTextColor = KeylineColors.Text,
                    unfocusedTextColor = KeylineColors.Text,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("kl-phone-country-search"),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                filtered.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onCountryChange(item.iso)
                                pickerOpen = false
                            }
                            .padding(vertical = 10.dp, horizontal = 6.dp)
                            .testTag("kl-phone-country-" + item.iso),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(item.flag, fontSize = 18.sp)
                        Spacer(Modifier.width(10.dp))
                        Text(item.name, color = KeylineColors.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(item.dialCode, color = KeylineColors.Muted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
    }
}
