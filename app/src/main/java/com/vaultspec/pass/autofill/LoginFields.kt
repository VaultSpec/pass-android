package com.vaultspec.pass.autofill

import android.text.InputType

/**
 * What a field says about itself: its autofill hints, view id, hint text, content description and (in a web page) its
 * HTML attributes. Read from the screen by [Form.parse]; kept apart from Android's view classes so the rules below can
 * be tested without a device.
 */
data class FieldInfo(
    val hints: List<String> = emptyList(),
    val idEntry: String? = null,
    val hint: String? = null,
    val description: String? = null,
    /** HTML attributes, names lowercased: type, name, id, autocomplete, placeholder, aria-label, label. */
    val html: Map<String, String> = emptyMap(),
    val inputType: Int = 0,
    /** Takes text (not a list, toggle or date). */
    val isText: Boolean = true,
    val visible: Boolean = true,
) {
    val hintsLower = hints.map { it.lowercase() }
    val autocomplete = html["autocomplete"]?.lowercase()?.trim().orEmpty()
    val htmlType = html["type"]?.lowercase()?.trim().orEmpty()

    /** Everything a person or a page wrote about the field, lowercased. */
    val text: String = listOfNotNull(idEntry, hint, description, html["name"], html["id"], html["placeholder"],
                                     html["aria-label"], html["label"], autocomplete)
        .joinToString(" ").lowercase()
}

/** Finds the user name, password and one-time code fields of a sign-in screen. */
object LoginFields {
    data class Found(
        val username: Int? = null,
        val password: Int? = null,
        val code: Int? = null,
        /** The user name field says it is one (not just the text box before a password). */
        val usernameNamed: Boolean = false,
        /** It says "user name" or "login", not only email or phone, which a newsletter box also asks for. */
        val usernameExplicit: Boolean = false,
    )

    private val codeWords = listOf("otp", "one-time", "onetime", "one time", "2fa", "mfa", "totp", "verification code",
                                   "verificationcode", "verify code", "auth code", "authcode", "authentication code",
                                   "two-factor", "twofactor", "security code", "passcode sent", "sms code")
    private val explicitWords = listOf("username", "user name", "user-name", "userid", "user id", "user-id", "login",
                                       "log in", "signin", "sign in", "account name", "customer id", "member id", "client id")
    private val namedWords = explicitWords + listOf("email", "e-mail", "mobile", "phone")
    private val notUser = listOf("search", "captcha", "coupon", "promo", "referral", "otp")

    fun isPassword(f: FieldInfo): Boolean {
        if (isCode(f)) return false
        val cls = f.inputType and InputType.TYPE_MASK_CLASS
        val variation = f.inputType and InputType.TYPE_MASK_VARIATION
        return f.hintsLower.any { it == "password" || it == "newpassword" || it == "current-password" || it == "new-password" } ||
            f.htmlType == "password" ||
            "current-password" in f.autocomplete || "new-password" in f.autocomplete ||
            (cls == InputType.TYPE_CLASS_TEXT && variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) ||
            (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    fun isCode(f: FieldInfo): Boolean =
        f.hintsLower.any { "otp" in it || it == "onetimecode" || it == "one-time-code" } ||
            "one-time-code" in f.autocomplete || codeWords.any { it in f.text }

    private fun isSearch(f: FieldInfo) = f.htmlType == "search" || notUser.any { it in f.text }

    /** The field says it takes a user name, email or phone number. */
    private fun named(f: FieldInfo): Boolean {
        val variation = f.inputType and InputType.TYPE_MASK_VARIATION
        val cls = f.inputType and InputType.TYPE_MASK_CLASS
        return f.hintsLower.any { it == "username" || it == "emailaddress" || it == "email" || it == "phone" || it == "phonenumber" } ||
            "username" in f.autocomplete || "webauthn" in f.autocomplete || f.autocomplete == "email" || f.autocomplete == "tel" ||
            f.htmlType == "email" || f.htmlType == "tel" ||
            (cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)) ||
            namedWords.any { it in f.text }
    }

    private fun explicit(f: FieldInfo) =
        f.hintsLower.any { it == "username" } || "username" in f.autocomplete || "webauthn" in f.autocomplete ||
            explicitWords.any { it in f.text }

    /**
     * [fields] in screen order; [eligible] says which may be a login field at all (not a card or ID field). The user
     * name is a field that says so; failing that, the text box just before the password.
     */
    fun find(fields: List<FieldInfo>, eligible: (Int) -> Boolean = { true }): Found {
        fun usable(i: Int) = fields[i].visible && fields[i].isText && eligible(i)
        val code = fields.indices.firstOrNull { usable(it) && isCode(fields[it]) }
        val password = fields.indices.firstOrNull { usable(it) && it != code && isPassword(fields[it]) }
        fun userCandidate(i: Int) = usable(i) && i != code && i != password && !isPassword(fields[i]) && !isSearch(fields[i])
        // A named field before the password wins; one after it only on a screen without a password before it
        val named = fields.indices.filter { userCandidate(it) && named(fields[it]) }
        val username = named.firstOrNull { password == null || it < password } ?: named.firstOrNull()
            ?: password?.let { p -> (p - 1 downTo 0).firstOrNull(::userCandidate) }
        val isNamed = username != null && username in named
        return Found(username, password, code, isNamed, isNamed && explicit(fields[username!!]))
    }
}
