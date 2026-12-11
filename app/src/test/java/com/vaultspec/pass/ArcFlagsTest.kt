package com.vaultspec.pass

import com.vaultspec.pass.ui.spacedArcFlags
import org.junit.Assert.assertEquals
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.PathParser
import java.io.File
import org.junit.Test

class ArcFlagsTest {
    @Test fun spacesPackedArcFlags() {
        assertEquals("M 7.12 11.084a .683 .683 0 0 0 -1.16 .126L .075 22.974z",
            spacedArcFlags("M7.12 11.084a.683.683 0 00-1.16.126L.075 22.974z"))
    }

    @Test fun keepsRepeatedArcsAndExponents() {
        assertEquals("a 1 1 0 1 1 2 2 1 1 0 0 0 -2 -2l 1e-3 0",
            spacedArcFlags("a1 1 0 112 2 1 1 0 00-2-2l1e-3 0"))
    }

    /** Every bundled brand path keeps all its arcs once the flags are spaced out (Atlassian's has seven). */
    @Test fun composeParsesEveryArcInBundledBrandPaths() {
        val dir = File("src/main/assets/brand_icons/p")
        fun arcs(d: String) = PathParser().parsePathString(d).toNodes()
            .count { it is PathNode.ArcTo || it is PathNode.RelativeArcTo }
        val atlassian = File(dir, "atlassian").readText()
        assertEquals(7, arcs(spacedArcFlags(atlassian)))
        val broken = dir.listFiles()!!.filter { f ->
            val d = f.readText()
            Regex("[aA]").findAll(d).count() > 0 && runCatching { arcs(spacedArcFlags(d)) }.getOrDefault(-1) < Regex("[aA]").findAll(d).count()
        }
        println("raw atlassian arcs: ${runCatching { arcs(atlassian) }.getOrDefault(-1)}, files with lost arcs after fix: ${broken.size}")
        assertEquals(emptyList<String>(), broken.map { it.name })
    }
}
