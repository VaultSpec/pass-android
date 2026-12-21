package com.vaultspec.pass.data

/**
 * What your organisations ask this app to do (business plan B4; api.md "Policies"). With several organisations, the
 * strictest of each applies. The server enforces the others, by holding the vaults back ([RemoteOrg.withheld]).
 *
 * [autoLock]: minutes without use before locking, at most; null leaves it to the person. [clearClipboard]: seconds.
 */
data class OrgRules(val autoLock: Int? = null, val clearClipboard: Int? = null, val secondPasswordLength: Int = PassStore.MIN_PASSWORD) {
    companion object {
        fun of(orgs: List<RemoteOrg>): OrgRules {
            val policies = orgs.filter { it.status == "active" }.mapNotNull { it.policies }
            return OrgRules(
                policies.mapNotNull { it.auto_lock }.minOrNull(), policies.mapNotNull { it.clear_clipboard }.minOrNull(),
                maxOf(PassStore.MIN_PASSWORD, policies.filter { it.second_password }.maxOfOrNull { it.second_password_length } ?: 0),
            )
        }

        /** The person's own choice, no longer than [limit]. */
        fun within(chosen: Int, limit: Int?) = if (limit == null) chosen else minOf(chosen, limit)

        /** "turn on two-step sign-in and set a second password" */
        fun fix(withheld: List<String>) = withheld.joinToString(" and ") {
            when (it) { "two_step" -> "turn on two-step sign-in"; "second_password" -> "set a second password"; else -> "update VaultSpec Pass" }
        }
    }
}
