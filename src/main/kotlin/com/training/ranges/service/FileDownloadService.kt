package com.training.ranges.service

import com.training.ranges.dto.FileChunk
import org.springframework.stereotype.Service
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@Service
class FileDownloadService(private val fileService: FileService) {

    private val out = Path.of("out")

    fun getChunk(fileName: String, chunkSize: Long): FileChunk? {
        val source = fileService.find(fileName) ?: return null
        Files.createDirectories(out)
        val total = fileSize(source)
        val ready = out.resolve(fileName)
        val part = out.resolve("$fileName.part")
        if (!Files.exists(part) && Files.isRegularFile(ready) && fileSize(ready) == total) {
            return done(ready, total)
        }
        val offset = if (Files.exists(part)) Files.size(part) else 0L
        if (offset >= total) {
            if (Files.exists(part)) {
                movePart(part, fileName)
            }
            return done(ready, total)
        }
        val length = minOf(chunkSize, total - offset)
        val body = readAt(source, offset, length)
        append(part, body)
        if (Files.size(part) >= total) {
            movePart(part, fileName)
            return done(ready, total)
        }
        return FileChunk(body, offset, offset + body.size - 1, total, null)
    }

    private fun done(ready: Path, total: Long): FileChunk {
        val end = if (total == 0L) -1L else total - 1
        return FileChunk(ByteArray(0), 0, end, total, ready)
    }

    private fun movePart(part: Path, fileName: String) {
        Files.move(
            part,
            out.resolve(fileName),
            StandardCopyOption.REPLACE_EXISTING
        )
    }

    private fun readAt(source: Path, offset: Long, length: Long): ByteArray {
        val body = ByteArray(length.toInt())
        FileChannel.open(source, StandardOpenOption.READ).use { channel ->
            channel.position(offset)
            val buffer = ByteBuffer.wrap(body)
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) < 0) {
                    break
                }
            }
        }
        return body
    }

    private fun append(part: Path, body: ByteArray) {
        FileChannel.open(
            part,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            StandardOpenOption.APPEND
        ).use { channel ->
            channel.write(ByteBuffer.wrap(body))
        }
    }

    private fun fileSize(path: Path): Long {
        try {
            return Files.size(path)
        } catch (exception: IOException) {
            throw UncheckedIOException(exception)
        }
    }

    fun getParallel(fileName: String, chunkSize: Long, threads: Int): Path? {
        val source = fileService.find(fileName) ?: return null
        val name = source.fileName.toString()
        Files.createDirectories(out)
        val total = fileSize(source)
        val ready = out.resolve(name)
        val parts = out.resolve("$name.parts")
        if (Files.isRegularFile(ready) && Files.size(ready) == total && !Files.exists(parts)) {
            return ready
        }
        Files.createDirectories(parts)
        val count = partCount(total, chunkSize)
        downloadMissing(source, parts, total, chunkSize, count, threads)
        if (!partsComplete(parts, total, chunkSize, count)) {
            throw UncheckedIOException(IOException("Part is short"))
        }
        join(ready, parts, total, chunkSize, count, threads)
        if (Files.size(ready) == total) {
            deleteParts(parts)
        }
        return ready
    }

    private fun downloadMissing(
        source: Path,
        parts: Path,
        total: Long,
        chunkSize: Long,
        count: Int,
        threads: Int
    ) {
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val tasks = mutableListOf<Callable<Unit>>()
            for (index in 0 until count) {
                val part = parts.resolve(index.toString())
                if (have(part) != expectedSize(index, chunkSize, total)) {
                    tasks.add(Callable { downloadPart(source, parts, index, chunkSize, total) })
                }
            }
            pool.invokeAll(tasks).forEach { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    private fun downloadPart(source: Path, parts: Path, index: Int, chunkSize: Long, total: Long) {
        val start = index.toLong() * chunkSize
        val expected = expectedSize(index, chunkSize, total)
        val part = parts.resolve(index.toString())
        var have = have(part)
        if (have > expected) {
            Files.delete(part)
            have = 0L
        }
        if (have == expected) {
            return
        }
        val body = readAt(source, start + have, expected - have)
        append(part, body)
    }

    private fun partsComplete(parts: Path, total: Long, chunkSize: Long, count: Int): Boolean {
        for (index in 0 until count) {
            val part = parts.resolve(index.toString())
            if (have(part) != expectedSize(index, chunkSize, total)) {
                return false
            }
        }
        return true
    }

    private fun join(ready: Path, parts: Path, total: Long, chunkSize: Long, count: Int, threads: Int) {
        allocate(ready, total)
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val tasks = mutableListOf<Callable<Unit>>()
            for (index in 0 until count) {
                tasks.add(Callable { writePart(ready, parts, index, chunkSize, total) })
            }
            pool.invokeAll(tasks).forEach { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    private fun allocate(ready: Path, total: Long) {
        FileChannel.open(ready, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.truncate(total)
            if (channel.size() < total) {
                channel.position(total - 1)
                channel.write(ByteBuffer.wrap(byteArrayOf(0)))
            }
        }
    }

    private fun writePart(ready: Path, parts: Path, index: Int, chunkSize: Long, total: Long) {
        val start = index.toLong() * chunkSize
        val expected = expectedSize(index, chunkSize, total)
        val part = parts.resolve(index.toString())
        FileChannel.open(ready, StandardOpenOption.WRITE).use { target ->
            FileChannel.open(part, StandardOpenOption.READ).use { source ->
                target.position(start)
                var sent = 0L
                while (sent < expected) {
                    val count = source.transferTo(sent, expected - sent, target)
                    if (count == 0L) {
                        return
                    }
                    sent += count
                }
            }
        }
    }

    private fun partCount(total: Long, chunkSize: Long): Int {
        var count = 0
        var start = 0L
        while (start < total) {
            count += 1
            start += chunkSize
        }
        return count
    }

    private fun expectedSize(index: Int, chunkSize: Long, total: Long): Long {
        val start = index.toLong() * chunkSize
        val end = minOf(start + chunkSize, total) - 1
        return end - start + 1
    }

    private fun have(part: Path): Long {
        if (!Files.exists(part)) {
            return 0L
        }
        return Files.size(part)
    }

    private fun deleteParts(parts: Path) {
        if (!Files.exists(parts)) {
            return
        }
        Files.walk(parts).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
        }
    }
}