package com.bonsai.chat.models

import kotlinx.serialization.Serializable

/**
 * A downloadable file belonging to a model. [expectedSha256] is the blob
 * sha256 published by the Hugging Face repo (SHA256SUMS / LFS oid), refreshed
 * by `native/tools/fetch-sha256sums.sh`. Empty means "hash check skipped" —
 * only used where the repo publishes no checksums (2.5-27B).
 */
@Serializable
data class ModelFile(
    val fileName: String,
    val sizeBytes: Long,
    val expectedSha256: String = "",
)

@Serializable
enum class BonsaiModelId {
    BONSAI_2B,
    BONSAI_4B,
    BONSAI_9B,
    BONSAI_25_27B;

    companion object {
        fun of(value: String): BonsaiModelId? =
            entries.firstOrNull { it.name == value }
    }
}

/**
 * Single source of truth mapping user-facing model names to Hugging Face
 * repos and files. The user-facing request was "bonsai2-4b / 7b / 13b";
 * the actually published family sizes are 2B, 4B, 9B and 2.5-27B, so
 * 7b -> 9B ("Bonsai 2 9B") and 13b -> 27B ("Bonsai 2.5 27B").
 *
 * Sizes and hashes below were read from the HF API (verified 2026): they are
 * byte-exact for the stock Q2_0 files the MVP downloads.
 */
@Serializable
data class BonsaiModel(
    val id: BonsaiModelId,
    val displayName: String,
    val hfRepo: String,
    /** Mainline-loadable quant used by the MVP stock build. */
    val stockFile: ModelFile,
    /** Fork-only ternary quant (PrismML branch `prism`), used once the fork
     * build lands — see native/PIN.md. */
    val forkFile: ModelFile? = null,
    /** Fork-only PQ2_0 + built-in MTP head for speculative decoding. */
    val forkMtpFile: ModelFile? = null,
    val mtpAvailable: Boolean = false,
    val minRamGb: Int,
    /** Gate the 27B behind explicit opt-in even on capable devices. */
    val experimental: Boolean = false,
) {
    val folderName: String get() = id.name.lowercase()

    companion object {
        const val STOCK_FILE_4B = "Ternary-Bonsai-2-4B-Q2_0.gguf"
    }
}

object ModelCatalog {

    val ALL: List<BonsaiModel> = listOf(
        BonsaiModel(
            id = BonsaiModelId.BONSAI_2B,
            displayName = "Bonsai 2 2B",
            hfRepo = "prism-ml/Ternary-Bonsai-2-2B-gguf",
            stockFile = ModelFile(
                "Ternary-Bonsai-2-2B-Q2_0.gguf",
                sizeBytes = 546_689_504L,
                expectedSha256 = "c2893fa6f951daee8b7263d5f49b455e57989ef56417a22125b03566dc560650",
            ),
            forkFile = ModelFile(
                "Ternary-Bonsai-2-2B-PQ2_0.gguf",
                sizeBytes = 517_312_992L,
                expectedSha256 = "d5f01a4ecaf49239653308ee732ad1a0c5f802c0ddb997549fc7b694c8b45928",
            ),
            minRamGb = 4,
        ),
        BonsaiModel(
            id = BonsaiModelId.BONSAI_4B,
            displayName = "Bonsai 2 4B",
            hfRepo = "prism-ml/Ternary-Bonsai-2-4B-gguf",
            stockFile = ModelFile(
                BonsaiModel.STOCK_FILE_4B,
                sizeBytes = 1_212_103_520L,
                expectedSha256 = "64a5183b44921bdb5ac4a6f5f92007821d6ebe5c66997d3c147fd214ab9433d4",
            ),
            forkFile = ModelFile(
                "Ternary-Bonsai-2-4B-PQ2_0.gguf",
                sizeBytes = 1_146_465_120L,
                expectedSha256 = "d406b1e912c0d2a4c124ad10bf38a76ae662fdc4d24b176451403dc7b7f30409",
            ),
            forkMtpFile = ModelFile(
                "Ternary-Bonsai-2-4B-PQ2_0-MTP-Q8_0.gguf",
                sizeBytes = 1_274_642_176L,
                expectedSha256 = "0acf517de1dc3d85c403a60df6b8b07a4878ac174f368d4390be98406a4d6c0d",
            ),
            mtpAvailable = true,
            minRamGb = 6,
        ),
        BonsaiModel(
            id = BonsaiModelId.BONSAI_9B,
            displayName = "Bonsai 2 9B",
            hfRepo = "prism-ml/Ternary-Bonsai-2-9B-gguf",
            stockFile = ModelFile(
                "Ternary-Bonsai-2-9B-Q2_0.gguf",
                sizeBytes = 2_556_640_128L,
                expectedSha256 = "1f884aa56aacd2bbbb2e4b7abaead2b1102b74a9c75a23fc33dab916813a384d",
            ),
            forkFile = ModelFile(
                "Ternary-Bonsai-2-9B-PQ2_0.gguf",
                sizeBytes = 2_416_851_840L,
                expectedSha256 = "7a89ab48f5038c704480f60781f9b8d4035351f5f6beb7d11fad80001fde23f9",
            ),
            forkMtpFile = ModelFile(
                "Ternary-Bonsai-2-9B-PQ2_0-MTP-Q8_0.gguf",
                sizeBytes = 2_675_410_720L,
                expectedSha256 = "c79fcdfaf6b7bf47089b50dadcfd11f9ce7d3e96adf3bbefde7912e5ef69e22b",
            ),
            mtpAvailable = true,
            minRamGb = 8,
        ),
        BonsaiModel(
            id = BonsaiModelId.BONSAI_25_27B,
            displayName = "Bonsai 2.5 27B",
            hfRepo = "prism-ml/Ternary-Bonsai-2.5-27B-GGUF",
            // this repo publishes no SHA256SUMS -> size-only verification
            stockFile = ModelFile("Ternary-Bonsai-2.5-27B-Q2_0.gguf", sizeBytes = 7_673_194_848L),
            forkFile = ModelFile("Ternary-Bonsai-2.5-27B-PQ2_0.gguf", sizeBytes = 7_253_354_848L),
            forkMtpFile = ModelFile("Ternary-Bonsai-2.5-27B-PQ2_0-mtp.gguf", sizeBytes = 7_492_338_944L),
            mtpAvailable = true,
            minRamGb = 12,
            experimental = true,
        ),
    )

    fun byId(id: BonsaiModelId): BonsaiModel =
        ALL.firstOrNull { it.id == id }
            ?: error("unknown model id: $id")

    fun default(): BonsaiModel = byId(BonsaiModelId.BONSAI_4B)

    /**
     * First-launch auto-selection: the 4B is the plan default; low-RAM
     * devices get the 2B; the 27B is never auto-selected (experimental).
     */
    fun recommendedFor(deviceRamGb: Int): BonsaiModel = when {
        deviceRamGb in 4..5 -> byId(BonsaiModelId.BONSAI_2B)
        else -> default()
    }

    /** Models visible in the picker for this device. */
    fun visibleFor(deviceRamGb: Int, showExperimental: Boolean): List<BonsaiModel> =
        ALL.filter { !it.experimental || showExperimental }
            .filter { !it.experimental || deviceRamGb >= it.minRamGb }
}
