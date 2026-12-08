package com.vaultspec.pass

import android.text.InputType
import com.vaultspec.pass.autofill.FieldInfo
import com.vaultspec.pass.autofill.LoginFields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sign-in screens as apps and web pages describe them to autofill. */
class LoginFieldsTest {
    private val text = InputType.TYPE_CLASS_TEXT
    private val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    private val email = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
    private val pin = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD

    @Test fun appWithHints() {
        val f = LoginFields.find(listOf(FieldInfo(hints = listOf("username"), inputType = text), FieldInfo(hints = listOf("password"), inputType = password)))
        assertEquals(0, f.username); assertEquals(1, f.password); assertTrue(f.usernameExplicit)
    }

    @Test fun appWithoutHintsUsesTheBoxBeforeThePassword() {
        // React Native and Flutter apps often say nothing about the first box
        val f = LoginFields.find(listOf(FieldInfo(inputType = text), FieldInfo(inputType = password)))
        assertEquals(0, f.username); assertEquals(1, f.password); assertFalse(f.usernameNamed)
    }

    @Test fun webPageReadFromHtml() {
        // Chrome and WebView pass HTML attributes; the input type may be plain text
        val f = LoginFields.find(listOf(
            FieldInfo(html = mapOf("type" to "search", "name" to "q")),
            FieldInfo(html = mapOf("type" to "text", "placeholder" to "Email or phone")),
            FieldInfo(html = mapOf("type" to "password", "name" to "pass")),
        ))
        assertEquals(1, f.username); assertEquals(2, f.password)
    }

    @Test fun firstStepOfATwoStepSignIn() {
        val google = LoginFields.find(listOf(FieldInfo(html = mapOf("type" to "email", "autocomplete" to "username webauthn"))))
        assertEquals(0, google.username); assertNull(google.password); assertTrue(google.usernameNamed); assertTrue(google.usernameExplicit)
        val bank = LoginFields.find(listOf(FieldInfo(hint = "Customer ID", inputType = text)))
        assertEquals(0, bank.username); assertTrue(bank.usernameExplicit)
    }

    @Test fun aNewsletterBoxIsNamedButNotExplicit() {
        val f = LoginFields.find(listOf(FieldInfo(inputType = email, hint = "Your email")))
        assertEquals(0, f.username); assertTrue(f.usernameNamed); assertFalse(f.usernameExplicit)
    }

    @Test fun aSearchBoxIsNotAUserName() {
        val f = LoginFields.find(listOf(FieldInfo(hint = "Search", inputType = text)))
        assertNull(f.username)
    }

    @Test fun numericPinPassword() {
        val f = LoginFields.find(listOf(FieldInfo(hint = "Mobile number", inputType = InputType.TYPE_CLASS_PHONE), FieldInfo(inputType = pin)))
        assertEquals(0, f.username); assertEquals(1, f.password)
    }

    @Test fun oneTimeCode() {
        val f = LoginFields.find(listOf(FieldInfo(html = mapOf("autocomplete" to "one-time-code"), inputType = InputType.TYPE_CLASS_NUMBER)))
        assertEquals(0, f.code); assertNull(f.password); assertNull(f.username)
        val sms = LoginFields.find(listOf(FieldInfo(hints = listOf("smsOTPCode"))))
        assertEquals(0, sms.code)
    }

    @Test fun cardFieldsAreLeftOut() {
        // The card's security code is a password-type box, but not a login password
        val fields = listOf(FieldInfo(hint = "Card number"), FieldInfo(hint = "CVV", inputType = password))
        val f = LoginFields.find(fields) { false }
        assertNull(f.password); assertNull(f.username)
    }

    @Test fun hiddenFieldsAreSkipped() {
        val f = LoginFields.find(listOf(FieldInfo(inputType = password, visible = false), FieldInfo(hint = "username"), FieldInfo(inputType = password)))
        assertEquals(1, f.username); assertEquals(2, f.password)
    }
}

class RegistrableDomainTest {
    @Test fun domains() {
        assertEquals("google.com", com.vaultspec.pass.data.registrableDomain("accounts.google.com"))
        assertEquals("hdfcbank.co.in", com.vaultspec.pass.data.registrableDomain("netbanking.hdfcbank.co.in"))
        assertEquals("amazon.in", com.vaultspec.pass.data.registrableDomain("www.amazon.in"))
        assertEquals("someone.github.io", com.vaultspec.pass.data.registrableDomain("someone.github.io"))
    }
}
