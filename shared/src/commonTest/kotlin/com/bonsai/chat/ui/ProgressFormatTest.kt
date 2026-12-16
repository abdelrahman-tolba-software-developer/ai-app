package com.bonsai.chat.ui

import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.ui.common.bytesDoneOf
import com.bonsai.chat.ui.common.displayPercent
import com.bonsai.chat.ui.common.displayPercentLabel
import com.bonsai.chat.ui.common.etaLabel
import com.bonsai.chat.ui.common.etaOf
import com.bonsai.chat.ui.common.percentFor
import com.bonsai.chat.ui.common.percentLabel
import com.bonsai.chat.ui.common.phaseLabel
import com.bonsai.chat.ui.common.progressFraction
import com.bonsai.chat.ui.common.speedLabel
import com.bonsai.chat.ui.common.speedOf
import com.bonsai.chat.ui.common.totalBytesOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Guards the download readout contract: a percentage must exist from the moment
 * the downloader announces a total, not only after the first progress tick.
 */
class ProgressFormatTest {

    private val total = 546_000_000L

    @Test
    fun startedEventAlreadyYieldsZeroPercent() {
        val event = DownloadEvent.Started(totalBytes = total)
        assertEquals(0, percentFor(event))
        assertEquals("0%", percentLabel(event))
        assertEquals(0f, progressFraction(event))
        assertEquals(total, totalBytesOf(event))
        assertEquals(0L, bytesDoneOf(event))
    }

    @Test
    fun startedWithoutATotalStaysIndeterminate() {
        val event = DownloadEvent.Started(totalBytes = 0L)
        assertNull(percentFor(event))
        assertNull(progressFraction(event))
        assertEquals("Starting", phaseLabel(event))
    }

    @Test
    fun progressReportsClampedWholePercent() {
        val half = DownloadEvent.Progress(totalBytes = total, bytesDone = total / 2, bytesPerSec = 0L, etaSeconds = 0L)
        assertEquals(50, percentFor(half))
        assertEquals(0.5f, progressFraction(half)!!)

        // A resumed transfer can overshoot a stale Content-Length.
        val over = DownloadEvent.Progress(totalBytes = total, bytesDone = total * 2, bytesPerSec = 0L, etaSeconds = 0L)
        assertEquals(100, percentFor(over))
        assertEquals(1f, progressFraction(over)!!)
    }

    @Test
    fun verifyingAndCompletedReadAsFinished() {
        for (event in listOf<DownloadEvent>(DownloadEvent.Verifying, DownloadEvent.Completed)) {
            assertEquals(100, percentFor(event))
            assertEquals(1f, progressFraction(event)!!)
        }
        assertEquals("Verifying", phaseLabel(DownloadEvent.Verifying))
        assertEquals("Complete", phaseLabel(DownloadEvent.Completed))
    }

    @Test
    fun failureNeverInventsAPercent() {
        val event = DownloadEvent.Failed("checksum mismatch", retryable = false)
        assertNull(percentFor(event))
        assertNull(percentLabel(event))
        // The bar still has to render, and an empty determinate bar is honest.
        assertEquals(0f, progressFraction(event))
        assertEquals("Failed", phaseLabel(event))
    }

    @Test
    fun missingEventIsSilentRatherThanZero() {
        assertNull(percentFor(null))
        assertNull(progressFraction(null))
        assertEquals(0L, totalBytesOf(null))
        assertEquals("Queued", phaseLabel(null))
    }

    @Test
    fun speedAndEtaFallBackWhenThereAreNoSamples() {
        // Only a Progress event carries a rate, so everything before it is blank.
        assertEquals("-- MB/s", speedLabel(speedOf(DownloadEvent.Started(total))))
        assertEquals(-1L, etaOf(null))
        assertEquals("calculating…", etaLabel(etaOf(DownloadEvent.Started(total))))
        assertEquals("12.4 MB/s", speedLabel(12_400_000L))
    }

    @Test
    fun etaFormatsMinutesWithZeroPadding() {
        assertEquals("42s left", etaLabel(42L))
        assertEquals("3m 07s left", etaLabel(187L))
        assertEquals("1h 04m left", etaLabel(3840L))
        assertEquals("calculating…", etaLabel(-1L))
    }

    @Test
    fun statusFillsTheGapsTheEventStreamLeaves() {
        val half = DownloadEvent.Progress(
            totalBytes = total,
            bytesDone = total / 2,
            bytesPerSec = 5_000_000L,
            etaSeconds = 60L,
        )

        // Ready on disk, no tick this session: still 100%.
        assertEquals(100, displayPercent(ModelStatus.READY, null))
        // Live tick wins over whatever the status was a frame ago.
        assertEquals(50, displayPercent(ModelStatus.DOWNLOADING, half))
        // A corrupt file reports the failure, not the last known position.
        assertNull(displayPercent(ModelStatus.CORRUPT, half))
        // Queued/paused with nothing recorded stays blank rather than "0%".
        assertNull(displayPercent(ModelStatus.NOT_DOWNLOADED, null))
        assertNull(displayPercent(ModelStatus.PAUSED, null))
        val p42 = DownloadEvent.Progress(
            totalBytes = total,
            bytesDone = total * 42 / 100,
            bytesPerSec = 1L,
            etaSeconds = 1L,
        )
        assertEquals("42%", displayPercentLabel(ModelStatus.DOWNLOADING, p42))
    }
}
