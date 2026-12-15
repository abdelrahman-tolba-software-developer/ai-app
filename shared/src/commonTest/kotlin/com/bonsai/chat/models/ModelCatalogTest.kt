package com.bonsai.chat.models

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelCatalogTest {

    @Test
    fun everyEntryIsWellFormed() {
        for (model in ModelCatalog.ALL) {
            assertTrue(model.displayName.isNotBlank(), "blank name")
            assertTrue(model.hfRepo.startsWith("prism-ml/"), "unexpected repo: ${model.hfRepo}")
            assertTrue(model.stockFile.fileName.endsWith(".gguf"), "not a gguf: ${model.stockFile.fileName}")
            assertTrue(model.minRamGb >= 4, "implausible RAM gate: ${model.minRamGb}")
        }
    }

    @Test
    fun mappingMatchesPlanTable() {
        // user-facing names: 4B default, 7b -> 9B, 13b -> 2.5-27B, low-RAM 2B
        assertEquals("Bonsai 2 4B", ModelCatalog.default().displayName)
        assertEquals(BonsaiModelId.BONSAI_4B, ModelCatalog.recommendedFor(8).id)
        assertEquals(BonsaiModelId.BONSAI_4B, ModelCatalog.recommendedFor(16).id)
        assertEquals(BonsaiModelId.BONSAI_2B, ModelCatalog.recommendedFor(4).id)
        assertEquals(
            "Ternary-Bonsai-2-4B-Q2_0.gguf",
            ModelCatalog.default().stockFile.fileName,
        )
        assertEquals(1_212_103_520L, ModelCatalog.default().stockFile.sizeBytes)
    }

    @Test
    fun stockFileSizesAreDeclaredForKnownEntries() {
        // Byte-exact values from the HF API (native/tools/fetch-sha256sums.sh):
        // 4B Q2_0 1_212_103_520, PQ2_0 1_146_465_120, PQ2_0-MTP-Q8_0 1_274_642_176.
        val m4 = ModelCatalog.byId(BonsaiModelId.BONSAI_4B)
        assertNotNull(m4.forkFile)
        assertNotNull(m4.forkMtpFile)
        assertEquals(1_146_465_120L, m4.forkFile.sizeBytes)
        assertEquals(1_274_642_176L, m4.forkMtpFile.sizeBytes)
        assertTrue(m4.mtpAvailable)
    }

    @Test
    fun sizesAndHashesAreCoherent() {
        // plan invariant: size > 0 everywhere; published hashes are 64 hex chars.
        for (model in ModelCatalog.ALL) {
            val files = listOfNotNull(model.stockFile, model.forkFile, model.forkMtpFile)
            assertTrue(files.isNotEmpty(), "${model.id}: no files")
            for (file in files) {
                assertTrue(file.sizeBytes > 0, "${model.id}/${file.fileName}: zero size")
                if (file.expectedSha256.isNotEmpty()) {
                    assertEquals(64, file.expectedSha256.length, "${file.fileName}: short hash")
                    assertTrue(
                        file.expectedSha256.all { it in '0'..'9' || it in 'a'..'f' },
                        "${file.fileName}: not hex",
                    )
                } else {
                    // Only the 2.5-27B repo publishes no SHA256SUMS; everything
                    // else must carry a hash so a corrupt blob is detected.
                    assertEquals(
                        BonsaiModelId.BONSAI_25_27B, model.id,
                        "${file.fileName}: missing sha256",
                    )
                }
            }
        }
    }

    @Test
    fun experimentalModelsHiddenByDefault() {
        val visible = ModelCatalog.visibleFor(deviceRamGb = 16, showExperimental = false)
        assertTrue(visible.none { it.id == BonsaiModelId.BONSAI_25_27B })
        val all = ModelCatalog.visibleFor(deviceRamGb = 16, showExperimental = true)
        assertTrue(all.any { it.id == BonsaiModelId.BONSAI_25_27B })
    }

    @Test
    fun idsRoundTripByName() {
        for (id in BonsaiModelId.entries) {
            assertEquals(id, BonsaiModelId.of(id.name))
        }
        assertNull(BonsaiModelId.of("NOPE"))
    }
}
