package com.vaultspec.pass.data

import android.content.Context

/**
 * Known services and their websites (assets/service_directory, from 2FA Directory, MIT), offered while naming a login.
 * Read from the app's assets: nothing typed leaves the device. Same file and ranking as ServiceDirectory.swift.
 */
object ServiceDirectory {
    data class Service(val name: String, val domain: String) {
        /** What goes in the login's website field. */
        val website get() = "https://$domain"
    }

    internal class Entry(val service: Service, val key: String, val words: List<String>, val domainKey: String)

    @Volatile private var entries: List<Entry>? = null

    /** Loads the directory once; call off the main thread the first time. */
    fun load(context: Context) {
        if (entries != null) return
        synchronized(this) {
            if (entries != null) return
            entries = runCatching {
                context.assets.open("service_directory/service-directory.tsv").bufferedReader().useLines { lines ->
                    lines.mapNotNull { line -> line.split('\t').takeIf { it.size == 2 }?.let { (name, domain) -> entry(name, domain) } }.toList()
                }
            }.getOrDefault(emptyList())
        }
    }

    internal fun entry(name: String, domain: String): Entry {
        val labels = domain.split('.')
        return Entry(Service(name, domain), normalize(name),
                     name.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() },
                     if (labels.size >= 2) labels[labels.size - 2] else domain)
    }

    /**
     * Services whose name (or website) starts with what's typed, best first: whole name, then a word of the name, then
     * the website; shorter names first within each.
     */
    fun search(query: String, limit: Int = 5): List<Service> = search(entries.orEmpty(), query, limit)

    internal fun search(all: List<Entry>, query: String, limit: Int): List<Service> {
        val q = normalize(query)
        if (q.length < 2) return emptyList()
        val lower = query.lowercase()
        return all.mapNotNull { e ->
            val rank = when {
                e.key == q -> 0
                e.key.startsWith(q) -> 1
                e.words.any { it.startsWith(q) } -> 2
                e.domainKey.startsWith(q) || e.service.domain.startsWith(lower) -> 3
                else -> return@mapNotNull null
            }
            Triple(rank, e.service.name.length, e.service)
        }.sortedWith(compareBy({ it.first }, { it.second }, { it.third.name })).take(limit).map { it.third }
    }

    private fun normalize(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
}
