package com.vaultspec.pass.autofill

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.os.CancellationSignal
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
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vaultspec.pass.PassApplication
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.itemsForApp
import com.vaultspec.pass.data.itemsMatching

/**
 * Android autofill: one-time codes, and logins in apps that don't use Credential Manager.
 * A locked vault offers one "Unlock VaultSpec Pass" suggestion, which opens [AutofillActivity].
 */
class PassAutofillService : AutofillService() {
    private val store get() = (application as PassApplication).store

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess(null)
        val form = Form.parse(structure)
        if (form.packageName == packageName || form.isEmpty) return callback.onSuccess(null)
        when (store.phase.value) {
            PassStore.Phase.Unlocked -> callback.onSuccess(response(this, store, form))
            PassStore.Phase.Locked -> {
                val intent = Intent(this, AutofillActivity::class.java).setPackage(packageName)
                val sender = PendingIntent.getActivity(this, form.hashCode(), intent,
                                                       PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT).intentSender
                callback.onSuccess(FillResponse.Builder()
                    .setAuthentication(form.ids.toTypedArray(), sender, presentation(this, "Unlock VaultSpec Pass"))
                    .build())
            }
            else -> callback.onSuccess(null)
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) = callback.onSuccess()

    companion object {
        fun presentation(context: Context, text: String) =
            RemoteViews(context.packageName, android.R.layout.simple_list_item_1).apply { setTextViewText(android.R.id.text1, text) }

        /** Datasets for an open vault: codes for the site or app if there's a code field, logins if there's a login form. */
        fun response(context: Context, store: PassStore, form: Form): FillResponse? {
            val items = (form.webDomain?.let(store::itemsMatching) ?: store.itemsForApp(form.packageName)).take(20)
            val builder = FillResponse.Builder()
            var any = false
            form.code?.let { id ->
                for (item in items) for ((_, label, code) in item.payload.oneTimeCodes) {
                    val name = if (item.payload.oneTimeCodes.size > 1) "${item.payload.displayTitle} · $label" else item.payload.displayTitle
                    @Suppress("DEPRECATION")
                    builder.addDataset(Dataset.Builder().setValue(id, AutofillValue.forText(code.code()), presentation(context, "Code · $name")).build())
                    any = true
                }
            }
            if (form.username != null || form.password != null) {
                for (item in items.filter { it.payload.type == ItemType.LOGIN }) {
                    login(context, item, form)?.let { builder.addDataset(it); any = true }
                }
            }
            return if (any) builder.build() else null
        }

        @Suppress("DEPRECATION")
        private fun login(context: Context, item: Item, form: Form): Dataset? {
            val p = item.payload
            val label = presentation(context, listOf(p.displayTitle, p.username).filter { it.isNotBlank() }.distinct().joinToString(" · "))
            val dataset = Dataset.Builder()
            var filled = false
            form.username?.takeIf { p.username.isNotEmpty() }?.let { dataset.setValue(it, AutofillValue.forText(p.username), label); filled = true }
            form.password?.takeIf { p.password.isNotEmpty() }?.let { dataset.setValue(it, AutofillValue.forText(p.password), label); filled = true }
            return if (filled) dataset.build() else null
        }
    }
}

/** The fields worth filling on a screen, and whose screen it is. */
data class Form(val packageName: String, val webDomain: String?, val username: AutofillId?, val password: AutofillId?, val code: AutofillId?) {
    val ids get() = listOfNotNull(username, password, code)
    val isEmpty get() = ids.isEmpty()

    companion object {
        private val codeWords = listOf("otp", "one-time", "onetime", "2fa", "mfa", "totp", "verification code", "verificationcode",
                                       "security code", "auth code", "authcode", "authentication code", "two-factor", "twofactor")
        private val userWords = listOf("user", "email", "e-mail", "login", "account", "phone")

        fun parse(structure: AssistStructure): Form {
            var web: String? = null
            var username: AutofillId? = null
            var password: AutofillId? = null
            var code: AutofillId? = null
            fun visit(node: AssistStructure.ViewNode) {
                if (web == null) node.webDomain?.takeIf { it.isNotBlank() }?.let { web = it.lowercase() }
                val id = node.autofillId
                if (id != null && node.autofillType == View.AUTOFILL_TYPE_TEXT && node.visibility == View.VISIBLE) {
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
            return Form(structure.activityComponent.packageName, web, username, password, code)
        }
    }
}

/** Opened from the "Unlock VaultSpec Pass" suggestion: unlocks, then hands back the suggestions for the screen. */
class AutofillActivity : androidx.fragment.app.FragmentActivity() {
    private val store get() = (application as PassApplication).store

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE, android.view.WindowManager.LayoutParams.FLAG_SECURE)
        @Suppress("DEPRECATION")
        val structure = intent.getParcelableExtra<AssistStructure>(AutofillManager.EXTRA_ASSIST_STRUCTURE) ?: return finish()
        val form = Form.parse(structure)
        setContent {
            com.vaultspec.pass.ui.PassTheme {
                val phase by store.phase.collectAsState()
                if (phase == PassStore.Phase.Locked) com.vaultspec.pass.ui.LockScreen(store)
                LaunchedEffect(phase) {
                    when (phase) {
                        PassStore.Phase.Unlocked -> {
                            val response = PassAutofillService.response(this@AutofillActivity, store, form)
                            setResult(RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response))
                            finish()
                        }
                        PassStore.Phase.Locked -> Unit
                        else -> finish()
                    }
                }
            }
        }
    }
}
