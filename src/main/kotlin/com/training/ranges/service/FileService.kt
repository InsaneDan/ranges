package com.training.ranges.service

import com.training.ranges.FilesProperties
import com.training.ranges.dto.FileItem
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.exists
import kotlin.streams.asSequence

@Service
class FileService(private val properties: FilesProperties) {

    private val log = LoggerFactory.getLogger(FileService::class.java)
    val directory = Path.of(properties.directory)

    fun list(): List<FileItem> =
        directory
            .takeIf(Path::exists)
            ?.let { dir ->
                Files.list(dir).use { stream ->
                    stream.asSequence()
                        .mapNotNull(::toItem)
                        .sortedBy(FileItem::name)
                        .toList()
                }
            }
            .orEmpty()

    private fun toItem(path: Path): FileItem? =
        runCatching { Files.readAttributes(path, BasicFileAttributes::class.java) }
            .onFailure { log.warn("Error reading file: {}", path, it) }
            .getOrNull()
            ?.takeIf(BasicFileAttributes::isRegularFile)
            ?.let { attrs -> FileItem(path.fileName.toString(), attrs.size()) }

    fun find(fileName: String): Path? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) {
            return null
        }
        var base = Path.of(properties.directory).toAbsolutePath().normalize()
        val target = base.resolve(fileName).normalize()
        if (!target.startsWith(base) || !Files.isRegularFile(target)) {
            return null
        }
        return target
    }
}