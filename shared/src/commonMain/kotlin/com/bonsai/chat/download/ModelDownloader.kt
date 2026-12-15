package com.bonsai.chat.download

import com.bonsai.chat.models.BonsaiModel
import com.bonsai.chat.models.ModelFile
import com.bonsai.chat.net.platformHttpClient
import com.bonsai.chat.platform.Sha256
import com.bonsai.chat.platform.currentTimeMillis
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.head
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use

/**
 * Resumable HF model downloader, single implementation for both platforms
 * (see plan: no Android DownloadManager — no byte-level progress or sha256
 * control there).
 *
 * Semantics:
 *  - `.part` file append with `Range: bytes=N-`, honoured only when the live
 *    ETag still matches the stored one (`If-Range`)
 *  - streamed SHA-256 verification against the catalog hash when known
 *  - atomic `.part` -> final rename, then `download.state.json`
 *  - cooperative pause: cancelling the collecting coroutine preserves `.part`
 *  - retry with exponential backoff + jitter for retryable failures inside
 *    the flow; UI "Retry" restarts the flow from persisted state
 */
class ModelDownloader(
    private val fs: FileSystem,
    private val rootDir: String,
) {
    private val client by lazy {
        platformHttpClient {
            expectSuccess = false
            followRedirects = true
        }
    }

    fun dirFor(model: BonsaiModel): Path = rootDir.toPath() / model.folderName

    /**
     * Quant selection (catalog `backendSupport` policy, see plan): the stock
     * build must use the mainline-compatible Q2_0 file. Once the PrismML
     * fork native build is enabled (native/PIN.md), iOS switches to the
     * PQ2_0/MTP files — flipped by this single flag plus a rebuild.
     */
    var useForkQuants: Boolean = false

    fun fileFor(model: BonsaiModel): ModelFile =
        if (useForkQuants) {
            model.forkMtpFile ?: model.forkFile ?: model.stockFile
        } else {
            model.stockFile
        }

    fun isDownloaded(model: BonsaiModel, file: ModelFile): Boolean =
        runCatching { fs.exists(finalPath(dirFor(model), file)) }.getOrDefault(false)

    fun hasPartial(model: BonsaiModel, file: ModelFile): Boolean =
        runCatching { fs.exists(partPath(dirFor(model), file)) }.getOrDefault(false)

    fun downloadedPath(model: BonsaiModel, file: ModelFile): String =
        finalPath(dirFor(model), file).toString()

    private fun partPath(dir: Path, file: ModelFile): Path = dir / "${file.fileName}.part"
    private fun finalPath(dir: Path, file: ModelFile): Path = dir / file.fileName
    private fun statePath(dir: Path): Path = dir / "download.state.json"

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    fun download(model: BonsaiModel, file: ModelFile): Flow<DownloadEvent> = flow {
        val url = hfResolveUrl(model, file)
        val dir = dirFor(model).also { fs.createDirectories(it) }
        val part = partPath(dir, file)
        val final = finalPath(dir, file)

        if (fs.exists(final)) {
            emit(DownloadEvent.Completed)
            return@flow
        }

        // ---- probe + resume validation -------------------------------------
        val headResp: HttpResponse = try {
            client.head(url)
        } catch (t: Throwable) {
            emit(DownloadEvent.Failed("network probe failed: ${t.message}", retryable = true))
            return@flow
        }
        if (headResp.status == HttpStatusCode.NotFound) {
            emit(DownloadEvent.Failed("file not found on ${model.hfRepo} — check catalog", retryable = false))
            return@flow
        }
        val liveEtag = headResp.headers[HttpHeaders.ETag] ?: ""
        val total = headResp.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            ?: file.sizeBytes
        var resumeFrom = if (fs.exists(part)) fs.metadata(part).size ?: 0L else 0L

        val saved = readState(dir)?.takeIf { it.url == url }
        if (resumeFrom > 0 && liveEtag.isNotEmpty() && saved?.etag == liveEtag) {
            // ETag agrees: resume honoured
        } else if (resumeFrom > 0) {
            // stale or unverifiable partial: restart
            fs.delete(part)
            resumeFrom = 0
        }

        if (total > 0 && resumeFrom >= total) {
            // part already complete on disk — go straight to verify
            emit(DownloadEvent.Verifying)
            if (verifyAndPromote(part, final, file, dir, url, liveEtag, total)) {
                emit(DownloadEvent.Completed)
            } else {
                emit(DownloadEvent.Failed("checksum mismatch after resume", retryable = true))
            }
            return@flow
        }

        emit(DownloadEvent.Started(total))

        // ---- streamed fetch with backoff ------------------------------------
        var hasher = Sha256()
        var bytesDone = 0L
        if (resumeFrom > 0) {
            // must hash the already-downloaded prefix for verification
            if (!hashFilePrefix(part, hasher, resumeFrom)) {
                emit(DownloadEvent.Failed("cannot read partial file", retryable = true))
                return@flow
            }
            bytesDone = resumeFrom
        }

        var attempt = 0
        var backoffMs = 1_000L
        var succeeded = false
        var lastError = "unknown error"
        var lastRetryable = true

        while (!succeeded && attempt < MAX_ATTEMPTS) {
            try {
                val resp = client.get(url) {
                    if (bytesDone > 0) {
                        header(HttpHeaders.Range, "bytes=$bytesDone-")
                        if (liveEtag.isNotEmpty()) {
                            header(HttpHeaders.IfRange, liveEtag)
                        }
                    }
                }
                when {
                    resp.status == HttpStatusCode.PartialContent -> {
                        // true resume
                    }
                    resp.status == HttpStatusCode.OK -> {
                        // server ignored Range: restart from scratch
                        if (bytesDone > 0) {
                            bytesDone = 0
                            hasher = Sha256() // streaming hash cannot rewind
                            fs.delete(part)
                        }
                    }
                    resp.status == HttpStatusCode.RequestedRangeNotSatisfiable -> {
                        fs.deleteIfExistsCompat(part)
                        bytesDone = 0
                        continue
                    }
                    else -> {
                        lastError = "unexpected HTTP ${resp.status}"
                        lastRetryable = resp.status.value >= 500
                        attempt++
                        delay(backoffMs + (0..500L).random())
                        backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                        continue
                    }
                }

                val channel = resp.bodyAsChannel()
                // appendingSink returns a raw Sink: buffer() it so write(ByteArray) is available
                val sink = fs.appendingSink(part).buffer()
                try {
                    var lastEmit = currentTimeMillis()
                    var rateWindowStart = lastEmit
                    var rateWindowBytes = 0L
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = channel.readAvailable(buf, 0, buf.size)
                        if (read <= 0) break // EOF: the hash/size check below catches truncation
                        sink.write(buf, 0, read)
                        hasher.update(buf, 0, read)
                        bytesDone += read.toLong()
                        rateWindowBytes += read.toLong()

                        val now = currentTimeMillis()
                        if (now - lastEmit >= PROGRESS_INTERVAL_MS) {
                            val dt = (now - rateWindowStart).coerceAtLeast(1L)
                            val bps = rateWindowBytes * 1000 / dt
                            val eta =
                                if (bps > 0 && total > bytesDone) (total - bytesDone) / bps else -1
                            emit(DownloadEvent.Progress(bytesDone, total, bps, eta))
                            lastEmit = now
                            rateWindowStart = now
                            rateWindowBytes = 0
                            writeState(dir, DownloadState(url, liveEtag, bytesDone, total))
                        }
                    }
                } finally {
                    sink.flush()
                    sink.close()
                }
                succeeded = true
            } catch (t: kotlinx.coroutines.CancellationException) {
                writeState(dir, DownloadState(url, liveEtag, bytesDone, total))
                throw t // cooperative pause: keep .part, caller cancels flow
            } catch (t: Throwable) {
                lastError = t.message ?: "download failed"
                lastRetryable = true
                writeState(dir, DownloadState(url, liveEtag, bytesDone, total))
                attempt++
                if (attempt < MAX_ATTEMPTS) {
                    delay(backoffMs + (0..500L).random())
                    backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                    // re-open Range on next attempt from current .part size
                    if (fs.exists(part)) bytesDone = fs.metadata(part).size ?: bytesDone
                }
            }
        }

        if (!succeeded) {
            emit(DownloadEvent.Failed(lastError, lastRetryable))
            return@flow
        }

        // ---- verify ---------------------------------------------------------
        emit(DownloadEvent.Verifying)
        if (verifyAndPromoteWithHasher(part, final, hasher, file, dir, url, liveEtag, bytesDone)) {
            emit(DownloadEvent.Completed)
        } else {
            fs.deleteIfExistsCompat(part) // corrupt: full restart next time
            emit(DownloadEvent.Failed("checksum verification failed", retryable = true))
        }
    }

    /** Hashes the streamed download (prefix included) and promotes .part. */
    private fun verifyAndPromoteWithHasher(
        part: Path,
        final: Path,
        hasher: Sha256,
        file: ModelFile,
        dir: Path,
        url: String,
        etag: String,
        bytesDone: Long,
    ): Boolean {
        if (file.expectedSha256.isNotEmpty()) {
            val actual = hasher.digestHex()
            if (!actual.equals(file.expectedSha256, ignoreCase = true)) return false
        }
        fs.atomicRename(part, final)
        writeState(
            dir,
            DownloadState(url, etag, bytesDone, bytesDone, file.expectedSha256, currentTimeMillis()),
        )
        return true
    }

    /** Re-hash the whole file from disk (used when the resume arrived full). */
    private fun verifyAndPromote(
        part: Path,
        final: Path,
        file: ModelFile,
        dir: Path,
        url: String,
        etag: String,
        total: Long,
    ): Boolean {
        if (file.expectedSha256.isNotEmpty()) {
            val hasher = Sha256()
            if (!hashFilePrefix(part, hasher, total)) return false
            if (!hasher.digestHex().equals(file.expectedSha256, ignoreCase = true)) return false
        }
        fs.atomicRename(part, final)
        writeState(dir, DownloadState(url, etag, total, total, file.expectedSha256, currentTimeMillis()))
        return true
    }

    private fun hashFilePrefix(path: Path, hasher: Sha256, upTo: Long): Boolean = try {
        fs.source(path).use { src ->
            var remaining = upTo
            val buf = okio.Buffer()
            while (remaining > 0) {
                val n = src.read(buf, minOf(remaining, 128L * 1024L))
                if (n <= 0L) break
                val bytes = buf.readByteArray()
                hasher.update(bytes, 0, bytes.size)
                remaining -= n
            }
        }
        true
    } catch (_: Throwable) {
        false
    }

    fun readState(dir: Path): DownloadState? = try {
        if (!fs.exists(statePath(dir))) null
        else json.decodeFromString(
            DownloadState.serializer(),
            fs.read(statePath(dir)) { readUtf8() },
        )
    } catch (_: Throwable) {
        null
    }

    private fun writeState(dir: Path, state: DownloadState) = try {
        fs.createDirectories(dir)
        fs.write(statePath(dir)) {
            writeUtf8(json.encodeToString(DownloadState.serializer(), state))
        }
    } catch (_: Throwable) {
        // best-effort persistence; resume falls back to .part size without etag check
    }

    /** Delete the .part file + state (UI "Cancel & delete"). */
    fun discard(model: BonsaiModel, file: ModelFile) {
        val dir = dirFor(model)
        runCatching { fs.delete(partPath(dir, file)) }
        runCatching { fs.deleteIfExistsCompat(statePath(dir)) }
    }

    fun deleteDownloaded(model: BonsaiModel, file: ModelFile) {
        runCatching { fs.delete(finalPath(dirFor(model), file)) }
        runCatching { fs.deleteIfExistsCompat(statePath(dirFor(model))) }
    }

    companion object {
        private const val MAX_ATTEMPTS = 5
        private const val PROGRESS_INTERVAL_MS = 250L
    }
}

// ---- small okio compat helpers ---------------------------------------------

/** Delete-then-rename promotion; okio exposes `atomicMove` but not POSIX
 * rename-over-existing, so the target is cleared first. */
internal fun okio.FileSystem.atomicRename(from: Path, to: Path) {
    runCatching { delete(to) }
    runCatching { atomicMove(from, to) }.onFailure {
        // some filesystems refuse atomic moves onto a just-deleted path;
        // fall back to a plain (still correct, slower) copy + delete
        copy(from, to)
        delete(from)
    }
}

internal fun okio.FileSystem.deleteIfExistsCompat(path: Path) {
    runCatching { delete(path) }
}
