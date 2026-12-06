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

}