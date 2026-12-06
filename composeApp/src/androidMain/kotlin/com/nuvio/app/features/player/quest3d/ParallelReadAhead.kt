@file:OptIn(UnstableApi::class)

package com.nuvio.app.features.player.quest3d

import android.net.Uri
import android.os.Build
import android.os.SharedMemory
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.nuvio.app.features.player.Stereo3d
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

// Hosts tend to cap the speed of one connection, not of one viewer: several connections fill
// the buffer that many times faster.
private const val CONNECTIONS = 4

// Small enough that a connection is never far ahead of the viewer, large enough that a request
// per block costs nothing next to the download itself.
private const val BLOCK_BYTES = 4 shl 20
private const val SCRATCH_BYTES = 64 * 1024

private const val ATTEMPTS_PER_BLOCK = 3
private const val RETRY_DELAY_MS = 500L
private const val WORKERS_CLOSE_WAIT_MS = 500L
private const val NOTHING_READ_YET = Int.MIN_VALUE
private const val TAG = "NuvioReadAhead"

// Enough to tell a film from an error page or from the middle of nowhere: a Matroska cluster,
// which is where a player lands after a jump, starts 1F 43 B6 75.
private const val BYTES_TO_SHOW = 8

/**
 * Read-ahead over several connections, for the headset. Null where it does not apply, which
 * leaves the single-connection read-ahead in place.
 */
internal fun parallelReadAhead(upstream: DataSource.Factory, capacityBytes: Long): DataSource.Factory? {
    if (Stereo3d.cinema == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null
    // Shared by every opening of the film: a player opens it several times before the first frame.
    val resolvedAddresses = ConcurrentHashMap<Uri, Uri>()
    return DataSource.Factory { ParallelReadAheadDataSource(upstream, capacityBytes, resolvedAddresses) }
}

/** A stretch of the stream, kept outside the Java heap. */
@RequiresApi(Build.VERSION_CODES.O_MR1)
private class Block {
    private val memory = SharedMemory.create("nuvio_parallel_read_ahead", BLOCK_BYTES)
    val buffer: ByteBuffer = memory.mapReadWrite()
    var written = 0

    fun free() {
        SharedMemory.unmap(buffer)
        memory.close()
    }
}

/**
 * One opening of the stream: the blocks ahead of the reader, and the workers that fill them.
 * Positions count from where the stream was opened. Every field is guarded by [lock].
 */
@RequiresApi(Build.VERSION_CODES.O_MR1)
private class ReadAheadSession(
    val dataSpec: DataSpec,
    val totalBytes: Long,
    private val capacityBlocks: Int,
    /** Runs once, when the reader has taken a whole block: the stream is being played, not probed. */
    private var onFirstBlockRead: (() -> Unit)?,
) {
    val lock = Object()
    private val blockCount = (totalBytes + BLOCK_BYTES - 1) / BLOCK_BYTES
    private val blocks = HashMap<Long, Block>()
    private val spareBlocks = ArrayDeque<Block>()
    private val openSources = HashSet<DataSource>()
    private var readPosition = 0L
    private var workersAlive = 0
    private var failure: IOException? = null
    private var released = false

    @Volatile
    var closed = false
        private set

    fun blockLength(index: Long): Int = minOf(BLOCK_BYTES.toLong(), totalBytes - index * BLOCK_BYTES).toInt()

    fun blockAt(index: Long): Block? = synchronized(lock) { blocks[index] }

    fun workerStarted() = synchronized(lock) { workersAlive++ }

    fun workerFinished() = synchronized(lock) {
        workersAlive--
        lock.notifyAll()
        releaseIfIdle()
    }

    /** The nearest block ahead of the reader that nobody is filling; waits for room, null when done. */
    fun claimNextBlock(): Long? = synchronized(lock) {
        while (!closed) {
            val firstWanted = readPosition / BLOCK_BYTES
            val endOfWindow = minOf(firstWanted + capacityBlocks, blockCount)
            for (index in firstWanted until endOfWindow) {
                if (index in blocks) continue
                blocks[index] = spareBlocks.removeLastOrNull()?.also { it.written = 0 } ?: newBlock()
                return@synchronized index
            }
            if (endOfWindow == blockCount) return@synchronized null
            lock.wait()
        }
        null
    }

    private fun newBlock(): Block =
        try {
            Block()
        } catch (error: Exception) {
            throw IOException("No memory for the read-ahead", error)
        }

    fun onWritten(block: Block, count: Int) = synchronized(lock) {
        block.written += count
        lock.notifyAll()
    }

    /**
     * Gives up a block so another worker takes it, unless this is the last worker. For hosts
     * that refuse more than a few connections.
     */
    fun retireWorker(index: Long): Boolean = synchronized(lock) {
        if (workersAlive <= 1) return@synchronized false
        blocks.remove(index)?.let(spareBlocks::addLast)
        lock.notifyAll()
        true
    }

    fun fail(error: IOException) = synchronized(lock) {
        if (failure == null) failure = error
        lock.notifyAll()
    }

    fun register(source: DataSource) = synchronized(lock) { openSources.add(source) }

    fun unregister(source: DataSource) = synchronized(lock) { openSources.remove(source) }

    fun read(target: ByteArray, offset: Int, length: Int): Int = synchronized(lock) {
        var result = NOTHING_READ_YET
        while (result == NOTHING_READ_YET) {
            if (closed) throw IOException("Read-ahead source is closed")
            if (readPosition >= totalBytes) {
                result = C.RESULT_END_OF_INPUT
                continue
            }
            val index = readPosition / BLOCK_BYTES
            val positionInBlock = (readPosition % BLOCK_BYTES).toInt()
            val block = blocks[index]
            if (block != null && block.written > positionInBlock) {
                val count = minOf(length, block.written - positionInBlock)
                block.buffer.duplicate().apply { position(positionInBlock) }.get(target, offset, count)
                readPosition += count
                if (positionInBlock + count == blockLength(index)) {
                    blocks.remove(index)
                    spareBlocks.addLast(block)
                    lock.notifyAll()
                    onFirstBlockRead?.invoke()
                    onFirstBlockRead = null
                }
                result = count
                continue
            }
            failure?.let { throw it }
            if (workersAlive == 0) throw IOException("Read-ahead stopped before the end of the stream")
            try {
                lock.wait()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            }
        }
        result
    }

    /** Stops the workers; returns the connections still open, to be closed off the lock. */
    fun close(): List<DataSource> = synchronized(lock) {
        closed = true
        lock.notifyAll()
        releaseIfIdle()
        openSources.toList()
    }

    // A worker may be writing to a block until it has finished, so the memory outlives it.
    private fun releaseIfIdle() {
        if (!closed || workersAlive > 0 || released) return
        released = true
        (blocks.values + spareBlocks).forEach(Block::free)
        blocks.clear()
        spareBlocks.clear()
    }
}

@RequiresApi(Build.VERSION_CODES.O_MR1)
private class ParallelReadAheadDataSource(
    private val upstream: DataSource.Factory,
    capacityBytes: Long,
    /** Where each address asked for so far turned out to lead. */
    private val resolvedAddresses: MutableMap<Uri, Uri>,
) : DataSource {
    private val capacityBlocks = (capacityBytes / BLOCK_BYTES).toInt().coerceAtLeast(CONNECTIONS)
    private val transferListeners = ArrayList<TransferListener>()
    private var session: ReadAheadSession? = null
    private var workers: List<Thread> = emptyList()

    /** Set when the stream cannot be read in ranges: it is then read straight through. */
    private var sequentialSource: DataSource? = null
    private var openedUri: Uri? = null
    private var openedPosition = 0L
    private var hasShownFirstBytes = true
    private var openedHeaders: Map<String, List<String>> = emptyMap()

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners.add(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        close()
        openedPosition = dataSpec.position
        hasShownFirstBytes = false
        val (firstSource, length) = connectWhereItLeads(dataSpec)
        openedUri = firstSource.uri
        openedHeaders = firstSource.responseHeaders
        if (length == C.LENGTH_UNSET.toLong() || length <= BLOCK_BYTES) {
            Log.i(TAG, "Open at ${dataSpec.position}: $length bytes, read straight through")
            sequentialSource = firstSource
            return length
        }
        Log.i(TAG, "Open at ${dataSpec.position}: $length bytes, up to $CONNECTIONS connections")
        // The address often only redirects to the file, and asking it again may lead elsewhere:
        // the other connections go straight to where the first one ended up.
        val resolvedSpec = firstSource.uri?.let { dataSpec.buildUpon().setUri(it).build() } ?: dataSpec
        // A player opens a film to read its header, then again for its index, and only then where
        // it plays from. The other connections wait until a whole block has been read, so the
        // first two openings cost one connection each instead of four.
        lateinit var current: ReadAheadSession
        current = ReadAheadSession(resolvedSpec, length, capacityBlocks) { startExtraWorkers(current) }
        // The connection that measured the stream is already receiving its first block. That block
        // is claimed here, before any worker runs: a worker that got there first would leave this
        // connection to fill some other block with the wrong part of the stream.
        val firstBlock = try {
            checkNotNull(current.claimNextBlock())
        } catch (error: IOException) {
            runCatching { firstSource.close() }
            throw error
        }
        session = current
        workers = listOf(startWorker(current, number = 0, readySource = firstSource, readyBlock = firstBlock))
        return length
    }

    /**
     * Opens the first connection, straight at the file when an earlier opening already found where
     * the address leads. A remembered address that no longer answers is asked for again.
     */
    private fun connectWhereItLeads(dataSpec: DataSpec): Pair<DataSource, Long> {
        val remembered = resolvedAddresses[dataSpec.uri]
        if (remembered != null) {
            try {
                return connect(dataSpec.withUri(remembered))
            } catch (error: IOException) {
                // The player dropping this opening, as it does when the viewer jumps again, says
                // nothing about the address.
                if (error is InterruptedIOException || error.cause is InterruptedIOException) throw error
                Log.i(TAG, "Remembered address no longer answers, asking again: $error")
                resolvedAddresses.remove(dataSpec.uri)
            }
        }
        val connection = connect(dataSpec)
        connection.first.uri?.let { resolvedAddresses[dataSpec.uri] = it }
        return connection
    }

    private fun connect(dataSpec: DataSpec): Pair<DataSource, Long> {
        val source = newSource()
        try {
            return source to source.open(dataSpec)
        } catch (error: IOException) {
            runCatching { source.close() }
            throw error
        }
    }

    private fun startExtraWorkers(current: ReadAheadSession) {
        workers = workers + (1 until CONNECTIONS).map { number -> startWorker(current, number) }
    }

    private fun startWorker(
        current: ReadAheadSession,
        number: Int,
        readySource: DataSource? = null,
        readyBlock: Long? = null,
    ): Thread {
        current.workerStarted()
        return Thread({ fill(current, readySource, readyBlock) }, "nuvio-parallel-read-ahead-$number").apply {
            isDaemon = true
            start()
        }
    }

    private fun newSource(): DataSource =
        upstream.createDataSource().also { source -> transferListeners.forEach(source::addTransferListener) }

    /** Fills blocks until the stream ends, starting with [readyBlock] from [readySource] when given. */
    private fun fill(current: ReadAheadSession, readySource: DataSource?, readyBlock: Long?) {
        var source = readySource
        var claimedBlock = readyBlock
        var hasConnected = readySource != null
        try {
            while (true) {
                val index = claimedBlock ?: current.claimNextBlock() ?: return
                claimedBlock = null
                var attempts = 0
                while (true) {
                    try {
                        download(current, index, source) { hasConnected = true }
                        source = null
                        break
                    } catch (error: IOException) {
                        source = null
                        if (current.closed) return
                        if (!hasConnected && current.retireWorker(index)) {
                            Log.i(TAG, "Host refused an extra connection: $error")
                            return
                        }
                        attempts++
                        Log.w(TAG, "Block $index failed, attempt $attempts: $error")
                        if (attempts == ATTEMPTS_PER_BLOCK) {
                            current.fail(error)
                            return
                        }
                        Thread.sleep(RETRY_DELAY_MS)
                    }
                }
            }
        } catch (_: InterruptedException) {
        } catch (error: Exception) {
            current.fail(IOException(error))
        } finally {
            current.workerFinished()
        }
    }

    /** Fills what is missing of a block, from [readySource] when it is already open at its start. */
    private fun download(current: ReadAheadSession, index: Long, readySource: DataSource?, onConnected: () -> Unit) {
        val block = current.blockAt(index) ?: return
        val blockLength = current.blockLength(index)
        val source = readySource ?: newSource()
        current.register(source)
        try {
            if (readySource == null) {
                val start = index * BLOCK_BYTES + block.written
                val wanted = (blockLength - block.written).toLong()
                val offered = source.open(current.dataSpec.subrange(start, wanted))
                // A host that answers with something else, such as an error page, would corrupt the film.
                if (offered != C.LENGTH_UNSET.toLong() && offered != wanted) {
                    throw IOException("Host offered $offered bytes for a block of $wanted")
                }
            }
            onConnected()
            val scratch = ByteArray(SCRATCH_BYTES)
            while (block.written < blockLength && !current.closed) {
                val read = source.read(scratch, 0, minOf(scratch.size, blockLength - block.written))
                if (read == C.RESULT_END_OF_INPUT) throw IOException("Stream ended inside a block")
                block.buffer.duplicate().apply { position(block.written) }.put(scratch, 0, read)
                current.onWritten(block, read)
            }
        } finally {
            current.unregister(source)
            runCatching { source.close() }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val read = sequentialSource?.read(buffer, offset, length)
            ?: session?.read(buffer, offset, length)
            ?: C.RESULT_END_OF_INPUT
        if (read > 0 && !hasShownFirstBytes) showFirstBytes(buffer, offset, read)
        return read
    }

    private fun showFirstBytes(buffer: ByteArray, offset: Int, count: Int) {
        hasShownFirstBytes = true
        val bytes = (0 until minOf(count, BYTES_TO_SHOW)).joinToString(" ") { "%02X".format(buffer[offset + it]) }
        Log.i(TAG, "First bytes at $openedPosition: $bytes")
    }

    override fun getUri(): Uri? = openedUri

    override fun getResponseHeaders(): Map<String, List<String>> = openedHeaders

    override fun close() {
        sequentialSource?.let { runCatching { it.close() } }
        sequentialSource = null
        // Closing a connection is what wakes a worker that is waiting on the network.
        session?.close()?.forEach { runCatching { it.close() } }
        session = null
        val deadline = System.currentTimeMillis() + WORKERS_CLOSE_WAIT_MS
        workers.forEach { worker ->
            val remaining = deadline - System.currentTimeMillis()
            if (remaining > 0 && worker.isAlive) worker.join(remaining)
        }
        workers = emptyList()
    }
}
