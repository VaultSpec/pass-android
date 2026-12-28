package com.vaultspec.pass.autofill

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.graphics.BlendMode
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.service.autofill.InlinePresentation
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillEventHistory
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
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
import com.vaultspec.pass.data.Reported
import com.vaultspec.pass.data.itemsForApp
import com.vaultspec.pass.data.itemsMatching
import java.util.UUID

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

    /** The last suggestions whose use was reported, so reading Android's history again doesn't report them twice. */
    private var reported: String? = null

    /** Android fills a suggestion without telling us; it only keeps a history, until the next form. */
    private fun reportUse() {
        val history = fillEventHistory ?: return
        val about = history.clientState?.getString(RESPONSE) ?: return
        if (about == reported || store.phase.value != PassStore.Phase.Unlocked) return
        val used = history.events.orEmpty().filter { it.type == FillEventHistory.Event.TYPE_DATASET_SELECTED }.mapNotNull { it.datasetId }.toSet()
        if (used.isEmpty()) return
        reported = about
        store.items.value.filter { it.id in used }.forEach { store.report(Reported.USED, it) }
    }

    override fun onDisconnected() = reportUse()

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        reportUse()
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess(quiet())
        val form = Form.parse(structure)
        if (form.packageName == packageName) return callback.onSuccess(null)
        if (form.isEmpty) return callback.onSuccess(quiet())
        // Asked for from the text menu ("Autofill"): always answered
        val asked = request.flags and FillRequest.FLAG_MANUAL_REQUEST != 0
        // A name or address box on its own isn't worth a suggestion
        if (!asked && !form.isLogin && form.slots.keys.none { it.group != Role.Group.PERSON } && !FormFields.personForm(form)) return callback.onSuccess(quiet())
        // An email or phone box alone is the first step of most sign-ins, so it's offered. With a name next to it, it's
        // more likely a newsletter or contact form: offered only when a saved login is for this site or app.
        if (!asked && form.usernameOnly && !form.usernameExplicit && form.slots.isNotEmpty() &&
            (store.phase.value != PassStore.Phase.Unlocked || itemsFor(store, form).none { it.payload.type == ItemType.LOGIN })) {
            return callback.onSuccess(quiet())
        }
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
        private const val RESPONSE = "response"

        /**
         * Nothing to show for this field. Unlike a null answer, which makes Android stop asking about the whole screen
         * until it's opened again, the next field (the password step of a sign-in, say) is still asked about.
         */
        private fun quiet(): FillResponse? {
            if (Build.VERSION.SDK_INT < 29) return null
            // Android takes an answer with nothing in it for null. "Save later", with nothing named to save, isn't, and never asks to save.
            return FillResponse.Builder().setSaveInfo(SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_GENERIC).setFlags(SaveInfo.FLAG_DELAY_SAVE).build()).build()
        }

        /** The logins and codes saved for the website (in a browser) or the app. */
        fun itemsFor(store: PassStore, form: Form): List<Item> =
            form.webDomain?.let(store::itemsMatching) ?: store.itemsForApp(form.packageName)

        /**
         * Suggestions for an open vault: codes for the site or app if there's a code field, logins if there's a login
         * form, then the Pass logo to search everything.
         */
        fun response(context: Context, store: PassStore, form: Form, ui: Suggestions): FillResponse {
            val items = itemsFor(store, form).take(20)
            val builder = FillResponse.Builder().setClientState(Bundle().apply { putString(RESPONSE, UUID.randomUUID().toString()) })
            form.code?.let { id ->
                for (item in items) for ((_, label, code) in item.payload.oneTimeCodes) {
                    val name = if (item.payload.oneTimeCodes.size > 1) "${item.payload.displayTitle} · $label" else item.payload.displayTitle
                    builder.addDataset(ui.dataset(listOf(id to AutofillValue.forText(code.code())), name, "One-time code", item.id))
                }
            }
            if (form.username != null || form.password != null) {
                for (item in items.filter { it.payload.type == ItemType.LOGIN }) {
                    val values = loginValues(item, form)
                    if (values.isNotEmpty()) builder.addDataset(ui.dataset(values, item.payload.displayTitle, item.payload.username.ifBlank { null }, item.id))
                }
            }
            // Cards, identities, Aadhaar and PAN for the fields they fit
            if (form.slots.isNotEmpty()) {
                for (item in store.items.value.filter { FormFields.suggests(it, form) }.take(12)) {
                    builder.addDataset(ui.dataset(FormFields.values(item, form), item.payload.displayTitle, item.payload.subtitle.ifBlank { item.payload.type.label }, item.id))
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

    /** A suggestion that fills [values] straight away. With [id], Android's history says if it was used. */
    @Suppress("DEPRECATION")
    fun dataset(values: List<Pair<AutofillId, AutofillValue>>, title: String, subtitle: String?, itemId: String? = null): Dataset {
        val menu = menu(title, subtitle)
        val chip = if (next < slots - 1) inline(next++, title, subtitle, pinned = false) else null
        val builder = Dataset.Builder(menu).setId(itemId)
        for ((id, value) in values) {
            if (chip != null && Build.VERSION.SDK_INT >= 30) builder.setValue(id, value, menu, chip) else builder.setValue(id, value, menu)
        }
        return builder.build()
    }

    /**
     * The Pass logo: opens the vault to pick any login. Pinned at the end next to other suggestions; on its own it's a
     * titled chip, since keyboards hide a lone pinned chip.
     */
    @Suppress("DEPRECATION")
    fun searchDataset(ids: List<AutofillId>, sender: IntentSender): Dataset {
        val menu = menu("VaultSpec Pass", "Search your vault")
        val alone = next == 0
        val chip = when {
            slots <= 0 -> null
            alone -> inline(0, "VaultSpec Pass", "Search vault", pinned = false)
            else -> inline(slots - 1, null, null, pinned = true)
        }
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
                val slots: Map<Role, Slot> = emptyMap(),
                /** The user name field says it is one: "username" or "login", not only an email or phone box. */
                val usernameExplicit: Boolean = false) {
    val ids get() = (listOfNotNull(username, password, code) + slots.values.map { it.id }).distinct()
    val isLogin get() = username != null || password != null || code != null
    val isEmpty get() = ids.isEmpty()
    /** The first step of a two-step sign-in (Google, Microsoft, banks): a user name and nothing else. */
    val usernameOnly get() = username != null && password == null && code == null && slots.keys.none { it.group != Role.Group.PERSON }
    /** What "remember" saves on a login: the website in a browser, else the app. */
    val rememberUrl get() = webDomain?.let { "https://$it" } ?: "${ItemPayload.APP_SCHEME}$packageName"

    /** "github.com", or the app's name. */
    fun targetLabel(context: Context): String = webDomain?.removePrefix("www.") ?: appName(context, packageName)

    companion object {
        fun appName(context: Context, pkg: String): String = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)

        private fun info(node: AssistStructure.ViewNode) = FieldInfo(
            hints = node.autofillHints.orEmpty().toList(),
            idEntry = node.idEntry,
            hint = node.hint,
            description = node.contentDescription?.toString(),
            html = node.htmlInfo?.attributes.orEmpty().associate { it.first.lowercase() to it.second },
            inputType = node.inputType,
            isText = node.autofillType == View.AUTOFILL_TYPE_TEXT,
            visible = node.visibility == View.VISIBLE,
        )

        fun parse(structure: AssistStructure): Form {
            var web: String? = null
            val nodes = mutableListOf<Pair<AutofillId, AssistStructure.ViewNode>>()
            fun visit(node: AssistStructure.ViewNode) {
                if (web == null) node.webDomain?.takeIf { it.isNotBlank() }?.let { web = it.lowercase() }
                node.autofillId?.let { if (node.autofillType != View.AUTOFILL_TYPE_NONE) nodes += it to node }
                for (i in 0 until node.childCount) visit(node.getChildAt(i))
            }
            for (i in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(i).rootViewNode)

            val fields = nodes.map { info(it.second) }
            val roles = fields.map { if (it.visible) FormFields.role(it) else null }
            val slots = linkedMapOf<Role, Slot>()
            for ((i, role) in roles.withIndex()) {
                if (role != null && role !in slots) FormFields.slot(nodes[i].second, nodes[i].first)?.let { slots[role] = it }
            }
            // A card's security code or an ID number isn't a password or user name
            val found = LoginFields.find(fields) { i -> roles[i] == null || roles[i]!!.group == Role.Group.PERSON }
            val username = found.username?.let { nodes[it].first }
            val password = found.password?.let { nodes[it].first }
            val code = found.code?.let { nodes[it].first }
            // A user name with no password is the first step of a sign-in only if the field says so; else it's
            // too often a search or chat box
            val keepUsername = username != null && (password != null || found.usernameNamed)
            // Login fields are filled as a login, not as an identity's email or phone
            val loginIds = setOfNotNull(username.takeIf { keepUsername }, password, code)
            if (password != null) { slots.remove(Role.EMAIL); slots.remove(Role.PHONE) }
            slots.entries.removeAll { it.value.id in loginIds }
            return Form(structure.activityComponent.packageName, web, username.takeIf { keepUsername }, password, code, slots,
                        usernameExplicit = keepUsername && found.usernameExplicit)
        }
    }
}
