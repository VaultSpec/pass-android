package com.vaultspec.pass

import com.vaultspec.pass.data.ServiceDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceDirectoryTest {
    private val all = listOf(ServiceDirectory.entry("GitHub", "github.com"), ServiceDirectory.entry("GitLab", "gitlab.com"),
                             ServiceDirectory.entry("Amazon Web Services", "aws.amazon.com"), ServiceDirectory.entry("Netflix", "netflix.com"),
                             ServiceDirectory.entry("Git", "git-scm.com"))

    private fun names(q: String) = ServiceDirectory.search(all, q, 5).map { it.name }

    @Test fun ranksWholeNameThenPrefixShortestFirst() = assertEquals(listOf("Git", "GitHub", "GitLab"), names("git"))
    @Test fun matchesAWordOfTheName() = assertEquals(listOf("Amazon Web Services"), names("web"))
    @Test fun matchesTheWebsite() = assertEquals(listOf("Amazon Web Services"), names("amazon"))
    @Test fun needsTwoCharacters() = assertTrue(names("g").isEmpty())
    @Test fun ignoresCaseAndPunctuation() = assertEquals(listOf("GitHub"), names("Git-H"))
    @Test fun websiteIsHttps() = assertEquals("https://netflix.com", ServiceDirectory.search(all, "netf", 5).single().website)
}
