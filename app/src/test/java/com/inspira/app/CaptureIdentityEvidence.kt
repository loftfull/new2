package com.inspira.app

import java.io.File
import java.security.MessageDigest
import org.robolectric.RuntimeEnvironment

/** Binds a Roborazzi ACTUAL and its UI-tree to one protected test and runtime profile. */
internal class CaptureIdentityEvidence private constructor(
    private val screenId: String,
    private val actualFile: File,
    private val uiTreeFile: File,
    private val sidecarFile: File,
    private val captureTestId: String,
    private val profileId: String,
    private val sdk: Int,
    private val widthDp: Int,
    private val heightDp: Int,
    private val densityDpi: Int,
    private val runtimeQualifiers: String,
) {
    companion object {
        private const val PROFILE_ID = "canonical-phone-xhdpi-v2"
        private const val EXPECTED_SDK = 35
        private const val EXPECTED_WIDTH_DP = 384
        private const val EXPECTED_HEIGHT_DP = 740
        private const val EXPECTED_DENSITY_DPI = 320
        private val REQUIRED_QUALIFIER_COMPONENTS = setOf("w384dp", "h740dp", "xhdpi")

        private data class ExpectedCapture(val screenId: String, val captureTestId: String)

        private val expectedByActual = mapOf(
            "topics-home-actual.png" to ExpectedCapture("topics", "com.inspira.app.CanonicalHomeActualCaptureTest#captureCanonicalHomeActual"),
            "saved-grid-actual.png" to ExpectedCapture("saved", "com.inspira.app.CanonicalSavedActualCaptureTest#captureCanonicalSavedActual"),
            "tags-library-actual.png" to ExpectedCapture("tags", "com.inspira.app.CanonicalPhase1RemainingScreensCaptureTest#captureTagsActual"),
            "search-results-actual.png" to ExpectedCapture("search", "com.inspira.app.CanonicalPhase1RemainingScreensCaptureTest#captureSearchActual"),
            "material-detail-actual.png" to ExpectedCapture("material-detail", "com.inspira.app.CanonicalPhase1RemainingScreensCaptureTest#captureMaterialDetailActual"),
        )

        fun prepare(screenId: String, actualFileName: String, captureTestId: String): CaptureIdentityEvidence {
            require(actualFileName == File(actualFileName).name) { "ACTUAL capture name must be a basename" }
            val expected = requireNotNull(expectedByActual[actualFileName]) { "Unregistered protected ACTUAL: $actualFileName" }
            require(screenId == expected.screenId) { "screenId does not match protected ACTUAL mapping" }
            require(captureTestId == expected.captureTestId) { "captureTestId does not match protected ACTUAL mapping" }

            val outputDir = File("build/outputs/roborazzi/actual").canonicalFile
            val stem = actualFileName.removeSuffix(".png")
            val actualFile = File(outputDir, actualFileName).canonicalFile
            val uiTreeFile = File(outputDir, "$stem.uitree.json").canonicalFile
            val sidecarFile = File(outputDir, "$stem.capture.json").canonicalFile
            require(actualFile.parentFile == outputDir && uiTreeFile.parentFile == outputDir && sidecarFile.parentFile == outputDir)

            // Remove the previous evidence tuple before trusting the current
            // runtime. A profile mismatch must never leave old green evidence
            // available for the workflow to consume.
            deleteIfPresentOrFail(sidecarFile)
            deleteIfPresentOrFail(uiTreeFile)
            deleteIfPresentOrFail(actualFile)

            val resources = RuntimeEnvironment.getApplication().resources
            val configuration = resources.configuration
            val sdk = RuntimeEnvironment.getApiLevel()
            val widthDp = configuration.screenWidthDp
            val heightDp = configuration.screenHeightDp
            val densityDpi = resources.displayMetrics.densityDpi
            val runtimeQualifiers = RuntimeEnvironment.getQualifiers()
            val observedQualifierComponents = runtimeQualifiers.split("-").toSet()

            check(sdk == EXPECTED_SDK) {
                "Protected capture runtime SDK mismatch: $sdk != $EXPECTED_SDK"
            }
            check(widthDp == EXPECTED_WIDTH_DP) {
                "Protected capture runtime widthDp mismatch: $widthDp != $EXPECTED_WIDTH_DP"
            }
            check(heightDp == EXPECTED_HEIGHT_DP) {
                "Protected capture runtime heightDp mismatch: $heightDp != $EXPECTED_HEIGHT_DP"
            }
            check(densityDpi == EXPECTED_DENSITY_DPI) {
                "Protected capture runtime densityDpi mismatch: $densityDpi != $EXPECTED_DENSITY_DPI"
            }
            check(observedQualifierComponents.containsAll(REQUIRED_QUALIFIER_COMPONENTS)) {
                "Protected capture runtime qualifiers mismatch: $runtimeQualifiers does not contain $REQUIRED_QUALIFIER_COMPONENTS"
            }

            return CaptureIdentityEvidence(
                screenId = screenId,
                actualFile = actualFile,
                uiTreeFile = uiTreeFile,
                sidecarFile = sidecarFile,
                captureTestId = captureTestId,
                profileId = PROFILE_ID,
                sdk = sdk,
                widthDp = widthDp,
                heightDp = heightDp,
                densityDpi = densityDpi,
                runtimeQualifiers = runtimeQualifiers,
            )
        }

        private fun deleteIfPresentOrFail(file: File) {
            if (!file.exists()) return
            check(file.delete()) { "Unable to remove stale capture identity evidence: $file" }
        }
    }

    fun publishIfComplete() {
        if (!uiTreeFile.isFile) return
        check(actualFile.isFile) { "Roborazzi UI tree exists but ACTUAL is missing: $actualFile" }
        val payload = buildString {
            append("{\n")
            append("  \"schemaVersion\": 1,\n")
            append("  \"screenId\": ").append(jsonString(screenId)).append(",\n")
            append("  \"profileId\": ").append(jsonString(profileId)).append(",\n")
            append("  \"sdk\": ").append(sdk).append(",\n")
            append("  \"widthDp\": ").append(widthDp).append(",\n")
            append("  \"heightDp\": ").append(heightDp).append(",\n")
            append("  \"densityDpi\": ").append(densityDpi).append(",\n")
            append("  \"runtimeQualifiers\": ").append(jsonString(runtimeQualifiers)).append(",\n")
            append("  \"actualPath\": ").append(jsonString(actualFile.name)).append(",\n")
            append("  \"actualSha256\": ").append(jsonString(actualFile.sha256())).append(",\n")
            append("  \"uiTreePath\": ").append(jsonString(uiTreeFile.name)).append(",\n")
            append("  \"uiTreeSha256\": ").append(jsonString(uiTreeFile.sha256())).append(",\n")
            append("  \"captureTestId\": ").append(jsonString(captureTestId)).append("\n")
            append("}\n")
        }
        sidecarFile.writeText(payload, Charsets.UTF_8)
    }
}

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
}

private fun jsonString(value: String): String = buildString {
    append('"')
    value.forEach { ch ->
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(ch)
        }
    }
    append('"')
}
