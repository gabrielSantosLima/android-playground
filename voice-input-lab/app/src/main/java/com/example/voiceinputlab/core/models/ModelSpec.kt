package com.example.voiceinputlab.core.models

enum class ModelKind {
    STREAMING_ZIPFORMER,
    OFFLINE_PARAKEET,
    OFFLINE_MOONSHINE,
    OFFLINE_WHISPER,
    VAD_SILERO,
}

enum class ModelRole {
    STREAMING,
    OFFLINE,
    VAD,
}

data class ModelFile(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
)

data class ModelSpec(
    val id: String,
    val displayName: String,
    val kind: ModelKind,
    val role: ModelRole,
    val description: String,
    val files: List<ModelFile>,
    val license: String,
    val sourceUrl: String,
    val recommended: Boolean = false,
) {
    val totalBytes: Long
        get() = files.sumOf { it.sizeBytes }
}

/**
 * Catalog of pinned, checksum-verified models hosted on HuggingFace / GitHub releases.
 * Keep URLs, sizes and SHA-256 values in sync with the upstream files.
 */
object ModelCatalog {
    private const val HF = "https://huggingface.co"

    private fun hfFile(repo: String, name: String, sizeBytes: Long, sha256: String) =
        ModelFile(
            name = name,
            url = "$HF/$repo/resolve/main/$name",
            sizeBytes = sizeBytes,
            sha256 = sha256,
        )

    private const val ZIPFORMER_EN_REPO = "csukuangfj/sherpa-onnx-streaming-zipformer-en-2023-06-26"
    private const val PARAKEET_REPO = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8"
    private const val MOONSHINE_REPO = "csukuangfj/sherpa-onnx-moonshine-base-en-int8"
    private const val WHISPER_EN_REPO = "csukuangfj/sherpa-onnx-whisper-base.en"

    /** Lightweight English streaming model used for live partials (Apache-2.0). */
    val zipformerEnStreaming = ModelSpec(
        id = "zipformer-en-streaming-int8",
        displayName = "Zipformer Streaming EN (int8)",
        kind = ModelKind.STREAMING_ZIPFORMER,
        role = ModelRole.STREAMING,
        description = "Low-latency English streaming model for live partial results (~73 MB).",
        license = "Apache-2.0",
        sourceUrl = "$HF/$ZIPFORMER_EN_REPO",
        files = listOf(
            hfFile(
                ZIPFORMER_EN_REPO,
                "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                71_083_163,
                "563fde436d16cf7607cf408cd6b30909819d03162652ef389c2450ced3f45ac1",
            ),
            hfFile(
                ZIPFORMER_EN_REPO,
                "decoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                1_307_236,
                "98da299f471e38bb4e1a8df579b8cc9122d6039576a77e357b3c60f17dd83b02",
            ),
            hfFile(
                ZIPFORMER_EN_REPO,
                "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                259_335,
                "d944208d660d67c8d72cd2acaeac971fa5ceb8c80e76c1968148846fedd6e297",
            ),
            hfFile(
                ZIPFORMER_EN_REPO,
                "tokens.txt",
                5_048,
                "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb",
            ),
        ),
    )

    /** Best-accuracy English model (NVIDIA Parakeet TDT 0.6B v2, int8). */
    val parakeetV2Int8 = ModelSpec(
        id = "parakeet-tdt-0.6b-v2-int8",
        displayName = "Parakeet TDT 0.6B v2 (int8)",
        kind = ModelKind.OFFLINE_PARAKEET,
        role = ModelRole.OFFLINE,
        description = "Highest-accuracy English model for final transcripts (~632 MB). Needs a modern phone.",
        license = "CC-BY-4.0",
        sourceUrl = "$HF/$PARAKEET_REPO",
        recommended = true,
        files = listOf(
            hfFile(
                PARAKEET_REPO,
                "encoder.int8.onnx",
                652_282_309,
                "928beda4b0aeebed5f577a60d7047a798228073fc3d32782ed3e7526f5760353",
            ),
            hfFile(
                PARAKEET_REPO,
                "decoder.int8.onnx",
                7_257_753,
                "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41",
            ),
            hfFile(
                PARAKEET_REPO,
                "joiner.int8.onnx",
                1_739_080,
                "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428",
            ),
            hfFile(
                PARAKEET_REPO,
                "tokens.txt",
                9_384,
                "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d",
            ),
        ),
    )

    /** Fast, lightweight English model (Moonshine Base, int8). */
    val moonshineBaseEnInt8 = ModelSpec(
        id = "moonshine-base-en-int8",
        displayName = "Moonshine Base EN (int8)",
        kind = ModelKind.OFFLINE_MOONSHINE,
        role = ModelRole.OFFLINE,
        description = "Fast English model (~274 MB). Good default for the emulator and mid-range phones.",
        license = "MIT",
        sourceUrl = "$HF/$MOONSHINE_REPO",
        files = listOf(
            hfFile(
                MOONSHINE_REPO,
                "preprocess.onnx",
                14_077_290,
                "ffa630d395c5ccf76f5d4954be5b882df76aaf6491519ec01fd82ea7a3819fb2",
            ),
            hfFile(
                MOONSHINE_REPO,
                "encode.int8.onnx",
                50_311_494,
                "7e38770f776f2e5583a53b052936005df2ba5c833d7e09c2a5fd796b94bf73e2",
            ),
            hfFile(
                MOONSHINE_REPO,
                "uncached_decode.int8.onnx",
                122_120_451,
                "c01f4b35093bcac20d352d23a75a539e772964579f9d024a90e5e6f09cae9987",
            ),
            hfFile(
                MOONSHINE_REPO,
                "cached_decode.int8.onnx",
                99_983_837,
                "2db74e51cedf64a8b1be3c8192e0bb5e4923af0e90bd9e87f8e8771873f8ea03",
            ),
            hfFile(
                MOONSHINE_REPO,
                "tokens.txt",
                436_688,
                "1165c2aeb9f72f457a83be2d459a09054f27490acd9b41bd43794dfd25e296ea",
            ),
        ),
    )

    /** Lightweight English Whisper (Whisper Base.en, int8). */
    val whisperBaseEnInt8 = ModelSpec(
        id = "whisper-base-en-int8",
        displayName = "Whisper Base.en (int8)",
        kind = ModelKind.OFFLINE_WHISPER,
        role = ModelRole.OFFLINE,
        description = "Lightweight English Whisper (~153 MB). Alternative to Moonshine.",
        license = "MIT",
        sourceUrl = "$HF/$WHISPER_EN_REPO",
        files = listOf(
            hfFile(
                WHISPER_EN_REPO,
                "base.en-encoder.int8.onnx",
                29_120_534,
                "ef6b936f4c9b1d90a3b68634b60c4ed8576b26172b33c2535ec0e933c9edb823",
            ),
            hfFile(
                WHISPER_EN_REPO,
                "base.en-decoder.int8.onnx",
                130_669_978,
                "f7162ad6db2dbef16cfaeaa7f945b9d7dd9c1b8d472f6aca82f2273d185e4d41",
            ),
            hfFile(
                WHISPER_EN_REPO,
                "base.en-tokens.txt",
                835_554,
                "306cd27f03c1a714eca7108e03d66b7dc042abe8c258b44c199a7ed9838dd930",
            ),
        ),
    )

    /** Silero VAD used to segment speech for the hybrid pipeline. */
    val sileroVad = ModelSpec(
        id = "silero-vad",
        displayName = "Silero VAD",
        kind = ModelKind.VAD_SILERO,
        role = ModelRole.VAD,
        description = "Voice activity detector for speech segmentation (~0.6 MB).",
        license = "MIT",
        sourceUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models",
        files = listOf(
            ModelFile(
                name = "silero_vad.onnx",
                url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
                sizeBytes = 643_854,
                sha256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
            ),
        ),
    )

    val offlineModels: List<ModelSpec> = listOf(parakeetV2Int8, moonshineBaseEnInt8, whisperBaseEnInt8)
    val streamingModels: List<ModelSpec> = listOf(zipformerEnStreaming)
    val all: List<ModelSpec> = listOf(zipformerEnStreaming) + offlineModels + listOf(sileroVad)

    fun findById(id: String): ModelSpec? = all.firstOrNull { it.id == id }
}
