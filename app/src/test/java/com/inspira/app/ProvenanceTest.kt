package com.inspira.app

import com.inspira.app.domain.KnowledgeFragment
import com.inspira.app.domain.MaterialId
import com.inspira.app.domain.SourceProvenance
import org.junit.Assert.assertEquals
import org.junit.Test

class ProvenanceTest {
    @Test
    fun derivedKnowledgeRetainsSourceMaterialAndLocator() {
        val fragment = KnowledgeFragment(
            id = "fragment-1",
            title = "Рабочее место",
            content = "Светлое рабочее пространство",
            provenance = SourceProvenance(MaterialId("workspace"), "image:0#region=hero"),
        )
        assertEquals("workspace", fragment.provenance.materialId.value)
        assertEquals("image:0#region=hero", fragment.provenance.locator)
    }
}
