package com.inspira.app

import com.inspira.app.data.ReferenceFixtureRepository
import com.inspira.app.data.RelatedMaterialIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RelatedMaterialIndexTest {
    @Test
    fun goodDesignUsesRealSameTagMaterialsInDeterministicFixtureOrder() {
        val material = ReferenceFixtureRepository.savedLibrary.single { it.id.value == "good-design" }

        val related = RelatedMaterialIndex.forMaterial(material)

        assertEquals(listOf("workspace", "sketches"), related.map { it.id.value })
        assertFalse(related.any { it.id == material.id })
    }

    @Test
    fun resultIsCappedAtTwoRealMaterials() {
        val material = ReferenceFixtureRepository.savedLibrary.single { it.id.value == "workspace" }

        val related = RelatedMaterialIndex.forMaterial(material)

        assertEquals(2, related.size)
        assertFalse(related.any { it.id == material.id })
    }

    @Test
    fun sameTitleVariantIsNotReturnedAsRelatedMaterial() {
        val material = ReferenceFixtureRepository.saved.single { it.id.value == "morning" }

        val related = RelatedMaterialIndex.forMaterial(material)

        assertFalse(related.any { it.title == material.title })
        assertFalse(related.any { it.id.value == "morning-coffee" })
    }
}
