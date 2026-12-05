package com.vaultspec.pass.autofill

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.ItemType

/** A field on a card, address or ID form that an item can fill. */
enum class Role(val group: Group) {
    CARD_NAME(Group.CARD), CARD_NUMBER(Group.CARD), CARD_EXPIRY(Group.CARD), CARD_EXPIRY_MONTH(Group.CARD),
    CARD_EXPIRY_YEAR(Group.CARD), CARD_CODE(Group.CARD),
    NAME(Group.PERSON), GIVEN_NAME(Group.PERSON), FAMILY_NAME(Group.PERSON), EMAIL(Group.PERSON), PHONE(Group.PERSON),
    COMPANY(Group.PERSON), BIRTHDAY(Group.PERSON),
    ADDRESS(Group.PERSON), ADDRESS_LINE1(Group.PERSON), ADDRESS_LINE2(Group.PERSON), POSTAL_CODE(Group.PERSON),
    AADHAAR(Group.ID), PAN(Group.ID);

    enum class Group { CARD, PERSON, ID }
}

/** A field to fill; drop-downs (month, year) carry their choices. */
class Slot(val id: AutofillId, val options: List<String>? = null)

object FormFields {
    private fun has(text: String, vararg words: String) = words.any { it in text }

    /**
     * What a field is for, from its autofill hints, HTML `autocomplete`/`name`, view id and hint text.
     * Login fields (user name, password, one-time code) are found by [Form.parse] itself.
     */
    fun role(node: AssistStructure.ViewNode): Role? {
        val hints = node.autofillHints.orEmpty().joinToString(" ").lowercase()
        val html = node.htmlInfo?.attributes.orEmpty()
        val autocomplete = html.firstOrNull { it.first == "autocomplete" }?.second?.lowercase()?.trim().orEmpty()
        val text = listOfNotNull(hints, node.idEntry, node.hint, autocomplete, html.firstOrNull { it.first == "name" }?.second,
                                 html.firstOrNull { it.first == "id" }?.second, html.firstOrNull { it.first == "aria-label" }?.second,
                                 html.firstOrNull { it.first == "placeholder" }?.second)
            .joinToString(" ").lowercase().replace('_', ' ')
        val variation = node.inputType and InputType.TYPE_MASK_VARIATION
        val cls = node.inputType and InputType.TYPE_MASK_CLASS
        // The HTML autocomplete token, when present, is the clearest signal
        when (autocomplete.substringAfterLast(' ')) {
            "cc-name" -> return Role.CARD_NAME
            "cc-number" -> return Role.CARD_NUMBER
            "cc-exp" -> return Role.CARD_EXPIRY
            "cc-exp-month" -> return Role.CARD_EXPIRY_MONTH
            "cc-exp-year" -> return Role.CARD_EXPIRY_YEAR
            "cc-csc" -> return Role.CARD_CODE
            "name" -> return Role.NAME
            "given-name" -> return Role.GIVEN_NAME
            "family-name" -> return Role.FAMILY_NAME
            "email" -> return Role.EMAIL
            "tel", "tel-national" -> return Role.PHONE
            "organization" -> return Role.COMPANY
            "bday" -> return Role.BIRTHDAY
            "street-address" -> return Role.ADDRESS
            "address-line1" -> return Role.ADDRESS_LINE1
            "address-line2" -> return Role.ADDRESS_LINE2
            "postal-code" -> return Role.POSTAL_CODE
        }
        return when {
            has(text, "aadhaar", "aadhar", "uidai") -> Role.AADHAAR
            Regex("(^|[^a-z])pan([^a-z]|$)").containsMatchIn(text) || has(text, "pancard", "pan card", "panno", "pan no", "pan number") -> Role.PAN
            has(text, "creditcardnumber", "cc-number", "ccnumber", "cardnumber", "card number", "card-number", "card no") -> Role.CARD_NUMBER
            has(text, "creditcardsecuritycode", "cc-csc", "cvv", "cvc", "csc", "card security") -> Role.CARD_CODE
            has(text, "creditcardexpirationmonth", "cc-exp-month", "expmonth", "exp-month", "expiry month", "expiration month") -> Role.CARD_EXPIRY_MONTH
            has(text, "creditcardexpirationyear", "cc-exp-year", "expyear", "exp-year", "expiry year", "expiration year") -> Role.CARD_EXPIRY_YEAR
            has(text, "creditcardexpirationdate", "cc-exp", "expiry", "expiration", "exp date", "mm/yy", "mm / yy") -> Role.CARD_EXPIRY
            has(text, "cc-name", "cardholder", "card holder", "name on card", "nameoncard") -> Role.CARD_NAME
            has(text, "persongivenname", "given-name", "first name", "firstname", "fname") -> Role.GIVEN_NAME
            has(text, "personfamilyname", "family-name", "last name", "lastname", "lname", "surname") -> Role.FAMILY_NAME
            has(text, "personname", "full name", "fullname", "your name") -> Role.NAME
            has(text, "address-line2", "address line 2", "addressline2", "apartment") -> Role.ADDRESS_LINE2
            has(text, "address-line1", "address line 1", "addressline1", "street") -> Role.ADDRESS_LINE1
            has(text, "postaladdress", "street-address", "address") -> Role.ADDRESS
            has(text, "postalcode", "postal-code", "zip", "pincode", "pin code", "postcode") -> Role.POSTAL_CODE
            has(text, "birthdate", "birthday", "date of birth", "dob", "bday") -> Role.BIRTHDAY
            has(text, "organization", "organisation", "company") -> Role.COMPANY
            has(text, "emailaddress", "e-mail", "email") || variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS -> Role.EMAIL
            has(text, "phone", "mobile", "telephone") || cls == InputType.TYPE_CLASS_PHONE -> Role.PHONE
            else -> null
        }
    }

    fun slot(node: AssistStructure.ViewNode, id: AutofillId): Slot? = when (node.autofillType) {
        View.AUTOFILL_TYPE_TEXT -> Slot(id)
        View.AUTOFILL_TYPE_LIST -> Slot(id, node.autofillOptions?.map { it.toString() } ?: return null)
        else -> null
    }

    /** Which roles each item type can fill. */
    private fun canFill(type: ItemType, group: Role.Group) = when (type) {
        ItemType.CARD -> group == Role.Group.CARD
        ItemType.IDENTITY -> group == Role.Group.PERSON
        ItemType.AADHAAR, ItemType.PAN -> group == Role.Group.ID || group == Role.Group.PERSON
        else -> false
    }

    /** Values of [item] for the card, address and ID fields of [form]. */
    fun values(item: Item, form: Form): List<Pair<AutofillId, AutofillValue>> {
        val p = item.payload
        val type = p.type
        // Address and name fields alone (a sign-up form) are filled from an Identity; ID items fill them only next to their number
        val idOnForm = form.slots.keys.any { it.group == Role.Group.ID }
        return form.slots.mapNotNull { (role, slot) ->
            if (!canFill(type, role.group)) return@mapNotNull null
            if (type != ItemType.IDENTITY && role.group == Role.Group.PERSON && type != ItemType.CARD && !idOnForm) return@mapNotNull null
            val text = text(p, role) ?: return@mapNotNull null
            value(slot, text, role)?.let { slot.id to it }
        }
    }

    /** Whether the form has fields [item] could fill, so it's worth suggesting. */
    fun suggests(item: Item, form: Form): Boolean {
        val groups = form.slots.keys.map { it.group }.toSet()
        return when (item.payload.type) {
            ItemType.CARD -> Role.Group.CARD in groups
            ItemType.IDENTITY -> Role.Group.PERSON in groups && personForm(form)
            ItemType.AADHAAR -> Role.AADHAAR in form.slots
            ItemType.PAN -> Role.PAN in form.slots
            else -> false
        } && values(item, form).isNotEmpty()
    }

    /** A sign-up or address form, not a sign-in screen that happens to ask for an email. */
    fun personForm(form: Form): Boolean =
        form.password == null && form.slots.keys.count { it.group == Role.Group.PERSON } >= if (Role.EMAIL in form.slots) 2 else 1

    private fun text(p: com.vaultspec.pass.data.ItemPayload, role: Role): String? {
        val name = (p.text("full_name").ifBlank { p.text("cardholder") }).trim()
        val parts = name.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val address = p.text("address").lines().map { it.trim() }.filter { it.isNotEmpty() }
        val expiry = expiry(p.text("expiry"))
        return when (role) {
            Role.CARD_NAME -> p.text("cardholder")
            Role.CARD_NUMBER -> p.text("number").filter(Char::isDigit)
            Role.CARD_EXPIRY -> expiry?.let { (m, y) -> "$m/${y.takeLast(2)}" }
            Role.CARD_EXPIRY_MONTH -> expiry?.first
            Role.CARD_EXPIRY_YEAR -> expiry?.second
            Role.CARD_CODE -> p.text("cvv")
            Role.NAME -> name
            Role.GIVEN_NAME -> parts.firstOrNull()
            Role.FAMILY_NAME -> parts.drop(1).joinToString(" ").ifEmpty { null }
            Role.EMAIL -> p.text("email")
            Role.PHONE -> p.text("phone")
            Role.COMPANY -> p.text("company")
            Role.BIRTHDAY -> p.text("birthday")
            Role.ADDRESS -> address.joinToString(", ")
            Role.ADDRESS_LINE1 -> address.firstOrNull()
            Role.ADDRESS_LINE2 -> address.getOrNull(1)?.takeIf { address.size > 2 }
            Role.POSTAL_CODE -> Regex("\\b\\d{6}\\b|\\b\\d{5}(-\\d{4})?\\b").find(p.text("address"))?.value
            Role.AADHAAR -> p.text("aadhaar_number").filter(Char::isDigit)
            Role.PAN -> p.text("pan_number").uppercase().filterNot(Char::isWhitespace)
        }?.takeIf { it.isNotBlank() }
    }

    /** "08/29", "8/2029", "2029-08" → ("08", "2029"). */
    private fun expiry(raw: String): Pair<String, String>? {
        val numbers = Regex("\\d+").findAll(raw).map { it.value }.toList()
        if (numbers.size < 2) return null
        val (a, b) = numbers
        val (month, year) = if (a.length == 4) b to a else a to b
        val m = month.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val y = if (year.length == 2) "20$year" else year
        return "%02d".format(m) to y
    }

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private fun value(slot: Slot, text: String, role: Role): AutofillValue? {
        val options = slot.options ?: return AutofillValue.forText(text)
        val wanted = buildList {
            add(text)
            if (role == Role.CARD_EXPIRY_MONTH) text.toIntOrNull()?.let { add("$it"); add(months[it - 1]) }
            if (role == Role.CARD_EXPIRY_YEAR) add(text.takeLast(2))
        }.map { it.lowercase() }
        val index = options.indexOfFirst { o -> o.trim().lowercase().let { it in wanted || wanted.any { w -> it.startsWith(w) && w.length >= 3 } } }
        return if (index >= 0) AutofillValue.forList(index) else null
    }
}
