package com.vaultspec.pass.autofill

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.graphics.BlendMode
import android.graphics.drawable.Icon
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.InlinePresentation
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.vaultspec.pass.MainActivity
import com.vaultspec.pass.PassApplication
import com.vaultspec.pass.R
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.itemsForApp
import com.vaultspec.pass.data.itemsMatching

/**
 * Android autofill: logins and one-time codes in apps and browsers.
 *
 * Suggestions show in the keyboard where it supports them (Android 11+), each with the Pass logo, else in a dropdown:
 * the logins saved for this website or app, then a pinned Pass logo that opens [AutofillActivity] to search the whole
 * vault (and, if the user wants, remember the website or app on the chosen login). A locked vault offers
 * "Unlock VaultSpec Pass", which unlocks and then shows the same suggestions.
 */
class PassAutofillService : AutofillService() {
    private val store get() = (application as PassApplication).store

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess(null)
        val form = Form.parse(structure)
        if (form.packageName == packageName || form.isEmpty) return callback.onSuccess(null)
        // A lone email or phone box (newsletter, chat) isn't worth a suggestion
        if (!form.isLogin && form.slots.keys.none { it.group != Role.Group.PERSON } && !FormFields.personForm(form)) return callback.onSuccess(null)
        val ui = Suggestions(this, if (Build.VERSION.SDK_INT >= 30) request.inlineSuggestionsRequest else null)
        when (store.phase.value) {
            PassStore.Phase.Unlocked -> callback.onSuccess(response(this, store, form, ui))
            PassStore.Phase.Locked -> {
                val sender = AutofillActivity.sender(this, form, pick = false)
                val builder = FillResponse.Builder()
                ui.authentication(builder, form.ids, sender, "Unlock VaultSpec Pass", form.targetLabel(this))
                callback.onSuccess(builder.build())
            }
            else -> callback.onSuccess(null)
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) = callback.onSuccess()

    companion object {
        /**
         * Suggestions for an open vault: codes for the site or app if there's a code field, logins if there's a login
         * form, then the Pass logo to search everything.
         */
        fun response(context: Context, store: PassStore, form: Form, ui: Suggestions): FillResponse {
            val items = (form.webDomain?.let(store::itemsMatching) ?: store.itemsForApp(form.packageName)).take(20)
            val builder = FillResponse.Builder()
            form.code?.let { id ->
                for (item in items) for ((_, label, code) in item.payload.oneTimeCodes) {
                    val name = if (item.payload.oneTimeCodes.size > 1) "${item.payload.displayTitle} · $label" else item.payload.displayTitle
                    builder.addDataset(ui.dataset(listOf(id to AutofillValue.forText(code.code())), name, "One-time code"))
                }
            }
            if (form.username != null || form.password != null) {
                for (item in items.filter { it.payload.type == ItemType.LOGIN }) {
                    val values = loginValues(item, form)
                    if (values.isNotEmpty()) builder.addDataset(ui.dataset(values, item.payload.displayTitle, item.payload.username.ifBlank { null }))
                }
            }
            // Cards, identities, Aadhaar and PAN for the fields they fit
            if (form.slots.isNotEmpty()) {
                for (item in store.items.value.filter { FormFields.suggests(it, form) }.take(12)) {
                    builder.addDataset(ui.dataset(FormFields.values(item, form), item.payload.displayTitle, item.payload.subtitle.ifBlank { item.payload.type.label }))
                }
            }
            builder.addDataset(ui.searchDataset(form.ids, AutofillActivity.sender(context, form, pick = true)))
            return builder.build()
        }

        /** The values of [item] for the fields on [form]: user name and password, and a one-time code if asked for. */
        fun loginValues(item: Item, form: Form, codeToo: Boolean = false): List<Pair<AutofillId, AutofillValue>> {
            val p = item.payload
            return buildList {
                form.username?.takeIf { p.username.isNotEmpty() }?.let { add(it to AutofillValue.forText(p.username)) }
                form.password?.takeIf { p.password.isNotEmpty() }?.let { add(it to AutofillValue.forText(p.password)) }
                if (codeToo) form.code?.let { id -> p.oneTimeCodes.firstOrNull()?.let { add(id to AutofillValue.forText(it.third.code())) } }
            }
        }
    }
}

/**
 * Builds suggestions: a dropdown row with the Pass logo, and on Android 11+ a keyboard chip when the keyboard asks for
 * them. The last keyboard slot is kept for the pinned Pass logo.
 */
class Suggestions(private val context: Context, private val inline: android.view.inputmethod.InlineSuggestionsRequest?) {
    private var next = 0
    private val slots get() = if (Build.VERSION.SDK_INT >= 30) inline?.maxSuggestionCount ?: 0 else 0

    fun menu(title: String, subtitle: String? = null) =
        RemoteViews(context.packageName, R.layout.autofill_suggestion).apply {
            setTextViewText(R.id.autofill_title, title)
            if (subtitle != null) {
                setTextViewText(R.id.autofill_subtitle, subtitle)
                setViewVisibility(R.id.autofill_subtitle, View.VISIBLE)
            }
        }

    /** A suggestion that fills [values] straight away. */
    @Suppress("DEPRECATION")
    fun dataset(values: List<Pair<AutofillId, AutofillValue>>, title: String, subtitle: String?): Dataset {
        val menu = menu(title, subtitle)
        val chip = if (next < slots - 1) inline(next++, title, subtitle, pinned = false) else null
        val builder = Dataset.Builder(menu)
        for ((id, value) in values) {
            if (chip != null && Build.VERSION.SDK_INT >= 30) builder.setValue(id, value, menu, chip) else builder.setValue(id, value, menu)
        }
        return builder.build()
    }

    /** The Pass logo: opens the vault to pick any login. */
    @Suppress("DEPRECATION")
    fun searchDataset(ids: List<AutofillId>, sender: IntentSender): Dataset {
        val menu = menu("VaultSpec Pass", "Search your vault")
        val chip = if (slots > 0) inline(slots - 1, null, null, pinned = true) else null
        val builder = Dataset.Builder(menu).setAuthentication(sender)
        for (id in ids) {
            if (chip != null && Build.VERSION.SDK_INT >= 30) builder.setValue(id, null, menu, chip) else builder.setValue(id, null, menu)
        }
        return builder.build()
    }

    /** One suggestion that has to open Pass first (locked vault). */
    @Suppress("DEPRECATION")
    fun authentication(builder: FillResponse.Builder, ids: List<AutofillId>, sender: IntentSender, title: String, subtitle: String?) {
        val menu = menu(title, subtitle)
        val chip = if (slots > 0) inline(0, title, null, pinned = false) else null
        if (chip != null && Build.VERSION.SDK_INT >= 30) builder.setAuthentication(ids.toTypedArray(), sender, menu, chip)
        else builder.setAuthentication(ids.toTypedArray(), sender, menu)
    }

    private fun inline(index: Int, title: String?, subtitle: String?, pinned: Boolean): InlinePresentation? {
        if (Build.VERSION.SDK_INT < 30) return null
        val specs = inline?.inlinePresentationSpecs.orEmpty()
        if (specs.isEmpty()) return null
        val spec = specs[minOf(index, specs.size - 1)]
        if (!UiVersions.getVersions(spec.style).contains(UiVersions.INLINE_UI_VERSION_1)) return null
        // Long-pressing a chip opens Pass
        val attribution = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val logo = Icon.createWithResource(context, R.mipmap.ic_launcher_round).apply { setTintBlendMode(BlendMode.DST) }
        val content = InlineSuggestionUi.newContentBuilder(attribution).setStartIcon(logo)
            .setContentDescription(listOfNotNull("VaultSpec Pass", title, subtitle).joinToString(", "))
        title?.let(content::setTitle)
        subtitle?.let(content::setSubtitle)
        return InlinePresentation(content.build().slice, spec, pinned)
    }
}

/** The fields worth filling on a screen, and whose screen it is. */
data class Form(val packageName: String, val webDomain: String?, val username: AutofillId?, val password: AutofillId?, val code: AutofillId?,
                /** Card, name, address and ID fields. */
                val slots: Map<Role, Slot> = emptyMap()) {
    val ids get() = (listOfNotNull(username, password, code) + slots.values.map { it.id }).distinct()
    val isLogin get() = username != null || password != null || code != null
    val isEmpty get() = ids.isEmpty()
    /** What "remember" saves on a login: the website in a browser, else the app. */
    val rememberUrl get() = webDomain?.let { "https://$it" } ?: "${ItemPayload.APP_SCHEME}$packageName"

    /** "github.com", or the app's name. */
    fun targetLabel(context: Context): String = webDomain?.removePrefix("www.") ?: appName(context, packageName)

    companion object {
        private val codeWords = listOf("otp", "one-time", "onetime", "2fa", "mfa", "totp", "verification code", "verificationcode",
                                       "security code", "auth code", "authcode", "authentication code", "two-factor", "twofactor")
        private val userWords = listOf("user", "email", "e-mail", "login", "account", "phone")

        fun appName(context: Context, pkg: String): String = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)

        fun parse(structure: AssistStructure): Form {
            var web: String? = null
            var username: AutofillId? = null
            var password: AutofillId? = null
            var code: AutofillId? = null
            val slots = linkedMapOf<Role, Slot>()
            fun visit(node: AssistStructure.ViewNode) {
                if (web == null) node.webDomain?.takeIf { it.isNotBlank() }?.let { web = it.lowercase() }
                val id = node.autofillId
                val role = if (id != null && node.visibility == View.VISIBLE) FormFields.role(node) else null
                if (role != null && role !in slots) FormFields.slot(node, id!!)?.let { slots[role] = it }
                // A card's security code or an ID number isn't a password or user name
                val forLogin = role == null || role.group == Role.Group.PERSON
                if (forLogin && id != null && node.autofillType == View.AUTOFILL_TYPE_TEXT && node.visibility == View.VISIBLE) {
                    val hints = node.autofillHints.orEmpty().map { it.lowercase() }
                    val text = listOfNotNull(node.idEntry, node.hint, node.htmlInfo?.attributes?.firstOrNull { it.first == "name" }?.second,
                                             node.htmlInfo?.attributes?.firstOrNull { it.first == "autocomplete" }?.second)
                        .joinToString(" ").lowercase()
                    val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                    val isPassword = node.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
                        variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
                                           InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                    when {
                        code == null && (hints.any { "otp" in it || it == "onetimecode" } || "one-time-code" in text ||
                            codeWords.any { it in text }) -> code = id
                        password == null && (View.AUTOFILL_HINT_PASSWORD in hints || "current-password" in text || isPassword) -> password = id
                        username == null && (hints.any { it == View.AUTOFILL_HINT_USERNAME || it == View.AUTOFILL_HINT_EMAIL_ADDRESS } ||
                            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || userWords.any { it in text }) -> username = id
                    }
                }
                for (i in 0 until node.childCount) visit(node.getChildAt(i))
            }
            for (i in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(i).rootViewNode)
            // A user name on its own is too often a search box; only fill it alongside a password
            if (password == null) username = null
            // A login's user name is filled as a login, not as an identity's email or phone
            if (password != null) { slots.remove(Role.EMAIL); slots.remove(Role.PHONE) }
            return Form(structure.activityComponent.packageName, web, username, password, code, slots)
        }
    }
}

